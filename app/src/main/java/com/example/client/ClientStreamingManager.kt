package com.example.client

import com.example.core.model.ClientStreamingState
import com.example.core.model.StreamBottleneck
import com.example.core.model.StreamConfig
import com.example.core.model.StreamStats
import com.example.core.network.RtcIceDto
import com.example.core.network.RtcSdpDto
import com.example.core.network.StreamStatusDto
import com.example.core.streaming.SimpleSdpObserver
import com.example.core.streaming.WebRtcFactoryHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsReport
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

class ClientStreamingManager(
  private val webRtcFactory: WebRtcFactoryHolder,
) {

  interface SignalingDelegate {
    fun sendAnswer(sdp: RtcSdpDto)
    fun sendIceCandidate(ice: RtcIceDto)
    fun requestStreamRefresh()
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val eglContext: EglBase.Context
    get() = webRtcFactory.eglBase.eglBaseContext

  private val _streamingState = MutableStateFlow<ClientStreamingState>(ClientStreamingState.Idle)
  val streamingState: StateFlow<ClientStreamingState> = _streamingState.asStateFlow()

  private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
  val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

  private val _stats = MutableStateFlow(StreamStats())
  val stats: StateFlow<StreamStats> = _stats.asStateFlow()

  @Volatile
  var signalingDelegate: SignalingDelegate? = null

  @Volatile
  var currentConfig: StreamConfig = StreamConfig()

  private var peerConnection: PeerConnection? = null
  private var hasRemoteDescription: Boolean = false
  private val pendingRemoteIce = mutableListOf<IceCandidate>()
  private var statsJob: Job? = null
  private var iceRecoveryJob: Job? = null
  private val wifiLock by lazy { webRtcFactory.createWifiLock("GameStationClientStream") }

  private var lastBytesReceived: Long = 0L
  private var lastFramesDecoded: Long = 0L
  private var lastFramesRendered: Long = 0L
  private var lastFramesDropped: Long = 0L
  private var lastFreezeCount: Long = 0L
  private var lastDecodeTimeSec: Double = 0.0
  private var lastJitterBufferDelaySec: Double = 0.0
  private var lastJitterEmittedCount: Long = 0L
  private var lastPacketsLost: Long = 0L
  private var lastPacketsReceived: Long = 0L
  private var lastStatsTimeMs: Long = 0L

  private val renderResolutionChanges = AtomicInteger(0)
  @Volatile private var lastVideoWidth: Int = 0
  @Volatile private var lastVideoHeight: Int = 0
  @Volatile private var lastViewWidth: Int = 0
  @Volatile private var lastViewHeight: Int = 0

  fun updateDesiredConfig(config: StreamConfig) {
    currentConfig = config
  }

  fun onRenderResolutionChanged(videoWidth: Int, videoHeight: Int, viewWidth: Int, viewHeight: Int) {
    if (videoWidth > 0 && videoHeight > 0) {
      if (lastVideoWidth > 0 && lastVideoHeight > 0 &&
        (lastVideoWidth != videoWidth || lastVideoHeight != videoHeight)
      ) {
        renderResolutionChanges.incrementAndGet()
      }
      lastVideoWidth = videoWidth
      lastVideoHeight = videoHeight
    }
    if (viewWidth > 0 && viewHeight > 0) {
      lastViewWidth = viewWidth
      lastViewHeight = viewHeight
    }
  }

  fun onOfferReceived(dto: RtcSdpDto) {
    iceRecoveryJob?.cancel()
    iceRecoveryJob = null
    _streamingState.value = ClientStreamingState.Negotiating
    val pc = ensurePeerConnection()
    if (pc == null) {
      _streamingState.value = ClientStreamingState.Error("Не удалось инициализировать WebRTC")
      return
    }

    hasRemoteDescription = false
    synchronized(pendingRemoteIce) {
      pendingRemoteIce.clear()
    }

    val cfg = currentConfig
    val minKbps = (WebRtcFactoryHolder.computeBitrateBoundsBps(cfg).first / 1000).coerceAtLeast(500)
    val offerSdp = SessionDescription(
      SessionDescription.Type.OFFER,
      WebRtcFactoryHolder.preferH264InSdp(
        sdp = dto.sdp,
        targetBitrateKbps = cfg.bitrateKbps,
        minBitrateKbps = minKbps,
        lowLatencyMode = cfg.lowLatencyMode,
      ),
    )

    pc.setRemoteDescription(
      object : SimpleSdpObserver() {
        override fun onSetSuccess() {
          hasRemoteDescription = true
          val queued = synchronized(pendingRemoteIce) {
            val copy = pendingRemoteIce.toList()
            pendingRemoteIce.clear()
            copy
          }
          queued.forEach { pc.addIceCandidate(it) }

          val answerConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
          }
          pc.createAnswer(
            object : SimpleSdpObserver() {
              override fun onCreateSuccess(sdp: SessionDescription) {
                val h264Answer = SessionDescription(
                  sdp.type,
                  WebRtcFactoryHolder.preferH264InSdp(
                    sdp = sdp.description,
                    targetBitrateKbps = cfg.bitrateKbps,
                    minBitrateKbps = minKbps,
                    lowLatencyMode = cfg.lowLatencyMode,
                  ),
                )
                pc.setLocalDescription(
                  object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                      signalingDelegate?.sendAnswer(
                        RtcSdpDto(
                          type = h264Answer.type.canonicalForm(),
                          sdp = h264Answer.description,
                        ),
                      )
                    }
                  },
                  h264Answer,
                )
              }

              override fun onCreateFailure(error: String) {
                _streamingState.value = ClientStreamingState.Error("SDP Answer error: $error")
              }
            },
            answerConstraints,
          )
        }

        override fun onSetFailure(error: String) {
          _streamingState.value = ClientStreamingState.Error("SDP Offer error: $error")
        }
      },
      offerSdp,
    )
  }

  fun onIceCandidateReceived(dto: RtcIceDto) {
    val candidate = IceCandidate(dto.sdpMid, dto.sdpMLineIndex, dto.candidate)
    val pc = peerConnection
    if (pc != null && hasRemoteDescription) {
      pc.addIceCandidate(candidate)
    } else {
      synchronized(pendingRemoteIce) {
        pendingRemoteIce.add(candidate)
      }
    }
  }

  fun onHostStreamStatus(status: StreamStatusDto) {
    if (!status.isStreaming) {
      stopStreaming(nextState = ClientStreamingState.WaitingForHost(status.message))
    } else if (_remoteVideoTrack.value == null &&
      _streamingState.value !is ClientStreamingState.Negotiating
    ) {
      _streamingState.value = ClientStreamingState.WaitingForHost(status.message)
    }
  }

  fun onWaitingForHost(message: String) {
    if (_remoteVideoTrack.value == null) {
      _streamingState.value = ClientStreamingState.WaitingForHost(message)
    }
  }

  fun stopStreaming(nextState: ClientStreamingState = ClientStreamingState.Idle) {
    wifiLock.release()
    iceRecoveryJob?.cancel()
    iceRecoveryJob = null
    statsJob?.cancel()
    statsJob = null
    _remoteVideoTrack.value = null
    hasRemoteDescription = false
    synchronized(pendingRemoteIce) {
      pendingRemoteIce.clear()
    }
    peerConnection?.let { pc ->
      runCatching { pc.close() }
      runCatching { pc.dispose() }
    }
    peerConnection = null
    lastFramesRendered = 0L
    renderResolutionChanges.set(0)
    lastVideoWidth = 0
    lastVideoHeight = 0
    lastViewWidth = 0
    lastViewHeight = 0
    _stats.value = StreamStats()
    _streamingState.value = nextState
  }

  private fun ensurePeerConnection(): PeerConnection? {
    statsJob?.cancel()
    statsJob = null
    peerConnection?.let { existing ->
      runCatching { existing.close() }
      runCatching { existing.dispose() }
      peerConnection = null
    }

    val factory = webRtcFactory.peerConnectionFactory
    val rtcConfig = webRtcFactory.buildLanRtcConfiguration(lowLatencyMode = currentConfig.lowLatencyMode)

    val created = factory.createPeerConnection(
      rtcConfig,
      object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
          _stats.value = _stats.value.copy(iceState = newState.name)
          when (newState) {
            PeerConnection.IceConnectionState.CONNECTED,
            PeerConnection.IceConnectionState.COMPLETED -> {
              iceRecoveryJob?.cancel()
              iceRecoveryJob = null
              if (_remoteVideoTrack.value != null) {
                _streamingState.value = ClientStreamingState.Streaming
              }
            }
            PeerConnection.IceConnectionState.DISCONNECTED -> {
              if (_streamingState.value is ClientStreamingState.Streaming) {
                _streamingState.value = ClientStreamingState.ReconnectingIce
                scheduleIceRecovery(delayMs = 2500L)
              }
            }
            PeerConnection.IceConnectionState.FAILED -> {
              _streamingState.value = ClientStreamingState.ReconnectingIce
              scheduleIceRecovery(delayMs = 800L)
            }
            else -> Unit
          }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
          signalingDelegate?.sendIceCandidate(
            RtcIceDto(
              sdpMid = candidate.sdpMid,
              sdpMLineIndex = candidate.sdpMLineIndex,
              candidate = candidate.sdp,
            ),
          )
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(dataChannel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
          attachRemoteTrack(receiver.track() as? VideoTrack)
        }

        override fun onTrack(transceiver: RtpTransceiver) {
          attachRemoteTrack(transceiver.receiver.track() as? VideoTrack)
        }
      },
    )

    peerConnection = created
    return created
  }

  private fun attachRemoteTrack(track: VideoTrack?) {
    if (track == null) return
    val isSameTrack = _remoteVideoTrack.value === track
    track.setEnabled(true)
    _remoteVideoTrack.value = track
    _streamingState.value = ClientStreamingState.Streaming
    wifiLock.acquire()
    if (!isSameTrack || statsJob?.isActive != true) {
      startStatsPolling()
    }
  }

  private fun scheduleIceRecovery(delayMs: Long) {
    if (iceRecoveryJob?.isActive == true) return
    iceRecoveryJob = scope.launch {
      delay(delayMs)
      if (!isActive) return@launch
      if (_streamingState.value is ClientStreamingState.ReconnectingIce) {
        signalingDelegate?.requestStreamRefresh()
      }
    }
  }

  private fun startStatsPolling() {
    statsJob?.cancel()
    lastBytesReceived = 0L
    lastFramesDecoded = 0L
    lastFramesDropped = 0L
    lastFreezeCount = 0L
    lastDecodeTimeSec = 0.0
    lastJitterBufferDelaySec = 0.0
    lastJitterEmittedCount = 0L
    lastPacketsLost = 0L
    lastPacketsReceived = 0L
    lastFramesRendered = 0L
    lastStatsTimeMs = 0L

    statsJob = scope.launch {
      while (isActive && peerConnection != null) {
        val pc = peerConnection ?: break
        val report = collectStatsReport(pc)
        if (report != null && isActive) {
          processClientStatsReport(pc, report)
        }
        delay(500L)
      }
    }
  }

  private suspend fun collectStatsReport(pc: PeerConnection): RTCStatsReport? =
    suspendCancellableCoroutine { cont ->
      runCatching {
        pc.getStats { report ->
          if (cont.isActive) cont.resume(report)
        }
      }.onFailure {
        if (cont.isActive) cont.resume(null)
      }
    }

  private fun processClientStatsReport(pc: PeerConnection, report: RTCStatsReport) {
    val statsMap = report.statsMap
    var bytesReceived = 0L
    var framesDecoded = 0L
    var framesRendered = 0L
    var framesDropped = 0L
    var reportedFps = 0
    var width = 0
    var height = 0
    var decoder = ""
    var codecId: String? = null
    var packetsLost = 0L
    var packetsReceived = 0L
    var jitterMs: Double? = null
    var decodeTimeSec = 0.0
    var jitterBufferDelaySec = 0.0
    var jitterEmitted = 0L
    var keyFramesDecoded = 0L
    var nackCount = 0L
    var pliCount = 0L
    var freezeCount = 0L
    var totalFreezesDurationSec = 0.0
    var rttMs: Long? = null
    var selectedPairId: String? = null
    var candidateType = ""

    statsMap.values.forEach { stat ->
      val members = stat.members
      when (stat.type) {
        "transport" -> {
          selectedPairId = members["selectedCandidatePairId"]?.toString() ?: selectedPairId
        }
        "inbound-rtp" -> {
          val kind = members["kind"]?.toString() ?: members["mediaType"]?.toString()
          if (kind == "video") {
            bytesReceived = (members["bytesReceived"] as? Number)?.toLong() ?: bytesReceived
            framesDecoded = (members["framesDecoded"] as? Number)?.toLong() ?: framesDecoded
            framesDropped = (members["framesDropped"] as? Number)?.toLong() ?: framesDropped
            val framesRenderedVal = (members["framesRendered"] as? Number)?.toLong()
            if (framesRenderedVal != null && framesRenderedVal >= 0L) {
              framesRendered = framesRenderedVal
            }
            reportedFps = (members["framesPerSecond"] as? Number)?.toDouble()?.roundToInt() ?: 0
            width = (members["frameWidth"] as? Number)?.toInt() ?: width
            height = (members["frameHeight"] as? Number)?.toInt() ?: height
            decoder = members["decoderImplementation"]?.toString().orEmpty()
            codecId = members["codecId"]?.toString() ?: codecId
            packetsLost = (members["packetsLost"] as? Number)?.toLong() ?: packetsLost
            packetsReceived = (members["packetsReceived"] as? Number)?.toLong() ?: packetsReceived
            decodeTimeSec = (members["totalDecodeTime"] as? Number)?.toDouble() ?: decodeTimeSec
            jitterBufferDelaySec =
              (members["jitterBufferDelay"] as? Number)?.toDouble() ?: jitterBufferDelaySec
            jitterEmitted =
              (members["jitterBufferEmittedCount"] as? Number)?.toLong() ?: jitterEmitted
            keyFramesDecoded = (members["keyFramesDecoded"] as? Number)?.toLong() ?: keyFramesDecoded
            nackCount = (members["nackCount"] as? Number)?.toLong() ?: nackCount
            pliCount = (members["pliCount"] as? Number)?.toLong() ?: pliCount
            freezeCount = (members["freezeCount"] as? Number)?.toLong() ?: freezeCount
            totalFreezesDurationSec =
              (members["totalFreezesDuration"] as? Number)?.toDouble() ?: totalFreezesDurationSec
            val j = (members["jitter"] as? Number)?.toDouble()
            if (j != null && j >= 0.0) {
              jitterMs = j * 1000.0
            }
          }
        }
      }
    }

    val selectedPairStat = selectedPairId?.let { statsMap[it] }
      ?: statsMap.values.firstOrNull { stat ->
        stat.type == "candidate-pair" &&
          (stat.members["nominated"] as? Boolean == true) &&
          (stat.members["writable"] as? Boolean == true || stat.members["state"]?.toString() == "succeeded")
      }
    if (selectedPairStat != null) {
      val cRttSec = (selectedPairStat.members["currentRoundTripTime"] as? Number)?.toDouble()
      if (cRttSec != null && cRttSec >= 0.0) {
        rttMs = (cRttSec * 1000.0).roundToInt().toLong()
      }
      val localCandId = selectedPairStat.members["localCandidateId"]?.toString()
      candidateType = localCandId?.let { statsMap[it]?.members?.get("candidateType")?.toString() }.orEmpty()
    }

    val codecMime = codecId?.let { statsMap[it]?.members?.get("mimeType")?.toString() }
      ?.removePrefix("video/")
      .orEmpty()

    val now = System.currentTimeMillis()
    val kbps: Int
    val fps: Int
    val avgDecodeMs: Double?
    val avgJitterBufferMs: Double?
    val lossPercent: Double

    if (lastStatsTimeMs > 0L) {
      val dtMs = (now - lastStatsTimeMs).coerceAtLeast(1L)
      kbps = if (bytesReceived >= lastBytesReceived) {
        (((bytesReceived - lastBytesReceived) * 8.0) / dtMs).roundToInt()
      } else {
        0
      }
      fps = if (reportedFps > 0) {
        reportedFps
      } else if (framesDecoded >= lastFramesDecoded) {
        (((framesDecoded - lastFramesDecoded) * 1000.0) / dtMs).roundToInt()
      } else {
        0
      }
      avgDecodeMs = if (framesDecoded > lastFramesDecoded) {
        val dFrames = (framesDecoded - lastFramesDecoded).toDouble()
        val dSec = (decodeTimeSec - lastDecodeTimeSec).coerceAtLeast(0.0)
        (dSec / dFrames) * 1000.0
      } else {
        null
      }
      avgJitterBufferMs = if (jitterEmitted > lastJitterEmittedCount) {
        val dEmitted = (jitterEmitted - lastJitterEmittedCount).toDouble()
        val dSec = (jitterBufferDelaySec - lastJitterBufferDelaySec).coerceAtLeast(0.0)
        (dSec / dEmitted) * 1000.0
      } else {
        null
      }
      val deltaLost = (packetsLost - lastPacketsLost).coerceAtLeast(0L)
      val deltaRx = (packetsReceived - lastPacketsReceived).coerceAtLeast(0L)
      val intervalTotal = deltaLost + deltaRx
      lossPercent = if (intervalTotal > 0L) {
        ((deltaLost.toDouble() / intervalTotal.toDouble()) * 100.0).coerceIn(0.0, 100.0)
      } else if (packetsReceived + packetsLost > 0L) {
        ((packetsLost.toDouble() / (packetsReceived + packetsLost).toDouble()) * 100.0)
          .coerceIn(0.0, 100.0)
      } else {
        0.0
      }
    } else {
      kbps = 0
      fps = reportedFps
      avgDecodeMs = null
      avgJitterBufferMs = null
      lossPercent = 0.0
    }

    val renderedFps: Int
    val droppedDelta: Long
    val freezeDelta: Long

    if (lastStatsTimeMs > 0L) {
      val dtMs = (now - lastStatsTimeMs).coerceAtLeast(1L)
      renderedFps = if (framesRendered > 0L && framesRendered >= lastFramesRendered) {
        (((framesRendered - lastFramesRendered) * 1000.0) / dtMs).roundToInt()
      } else {
        0
      }
      droppedDelta = (framesDropped - lastFramesDropped).coerceAtLeast(0L)
      freezeDelta = (freezeCount - lastFreezeCount).coerceAtLeast(0L)
    } else {
      renderedFps = 0
      droppedDelta = 0L
      freezeDelta = 0L
    }

    lastBytesReceived = bytesReceived
    lastFramesDecoded = framesDecoded
    lastFramesRendered = framesRendered
    lastFramesDropped = framesDropped
    lastFreezeCount = freezeCount
    lastDecodeTimeSec = decodeTimeSec
    lastJitterBufferDelaySec = jitterBufferDelaySec
    lastJitterEmittedCount = jitterEmitted
    lastPacketsLost = packetsLost
    lastPacketsReceived = packetsReceived
    lastStatsTimeMs = now

    // Honest classification strictly from reported decoderImplementation
    val hwClass = WebRtcFactoryHolder.classifyCodecImplementation(decoder)
    val factoryFallback = webRtcFactory.activeDecoderFallbackReason.value
    val resolvedCodec = when {
      decoder.isNotBlank() -> decoder
      codecMime.isNotBlank() -> codecMime
      else -> "Не определён"
    }
    val codecFallbackWarning = when {
      factoryFallback.isNotBlank() -> factoryFallback
      hwClass == false -> "Внимание: активен программный декодер ($resolvedCodec) — аппаратный H.264 не используется"
      else -> ""
    }

    val effectiveVideoW = if (width > 0) width else lastVideoWidth
    val effectiveVideoH = if (height > 0) height else lastVideoHeight
    val nonAlignedFrame = effectiveVideoW > 0 && effectiveVideoH > 0 &&
      (effectiveVideoW % 16 != 0 || effectiveVideoH % 16 != 0)
    val aspectMismatch = if (effectiveVideoW > 0 && effectiveVideoH > 0 && lastViewWidth > 0 && lastViewHeight > 0) {
      val videoRatio = effectiveVideoW.toFloat() / effectiveVideoH.toFloat()
      val viewRatio = lastViewWidth.toFloat() / lastViewHeight.toFloat()
      abs(videoRatio - viewRatio) / viewRatio > 0.16f
    } else {
      false
    }
    val scalingMismatch = nonAlignedFrame || aspectMismatch

    val (bottleneck, bottleneckDetail) = when {
      lossPercent > 2.0 ||
        (rttMs != null && rttMs > 90L) ||
        (avgJitterBufferMs != null && avgJitterBufferMs > 65.0) ||
        (jitterMs != null && jitterMs > 30.0) -> {
        val parts = buildList {
          if (lossPercent > 2.0) add(String.format("потери %.1f%%", lossPercent))
          if (rttMs != null && rttMs > 90L) add("RTT ${rttMs} мс")
          if (avgJitterBufferMs != null && avgJitterBufferMs > 65.0) {
            add(String.format("буфер %.0f мс", avgJitterBufferMs))
          }
          if (jitterMs != null && jitterMs > 30.0) add(String.format("jitter %.0f мс", jitterMs))
        }
        StreamBottleneck.NETWORK to parts.joinToString(", ")
      }
      (avgDecodeMs != null && avgDecodeMs > 28.0) ||
        hwClass == false ||
        droppedDelta >= 4L ||
        freezeDelta > 0L -> {
        val parts = buildList {
          if (avgDecodeMs != null && avgDecodeMs > 28.0) {
            add(String.format("decode %.1f мс", avgDecodeMs))
          }
          if (hwClass == false) add("SW декодер")
          if (droppedDelta >= 4L) add("дропы +$droppedDelta")
          if (freezeDelta > 0L) add("фриз +$freezeDelta")
        }
        StreamBottleneck.CLIENT_DECODE to parts.joinToString(", ")
      }
      (fps >= 12 && framesRendered > 0L && renderedFps < fps - 6) || nonAlignedFrame -> {
        val parts = buildList {
          if (fps >= 12 && framesRendered > 0L && renderedFps < fps - 6) {
            add("рендер $renderedFps/$fps FPS")
          }
          if (nonAlignedFrame) add("размер ${effectiveVideoW}×${effectiveVideoH} не кратен 16")
        }
        StreamBottleneck.CLIENT_RENDER to parts.joinToString(", ")
      }
      fps in 1..18 &&
        lossPercent < 1.0 &&
        (avgDecodeMs == null || avgDecodeMs < 18.0) &&
        (avgJitterBufferMs == null || avgJitterBufferMs < 40.0) -> {
        StreamBottleneck.HOST_ENCODER to "низкий входной FPS ($fps)"
      }
      else -> StreamBottleneck.NONE to if (aspectMismatch) "пропорции видео/экрана различаются" else ""
    }

    val decoderCapsSummary = webRtcFactory.h264Capabilities.decoder?.maxProfileSummary().orEmpty()
    _stats.value = _stats.value.copy(
      fps = fps,
      decodeFps = fps,
      renderedFps = renderedFps,
      bitrateKbps = kbps,
      width = width,
      height = height,
      codecName = resolvedCodec,
      codecMimeType = codecMime,
      isHardwareCodec = hwClass,
      codecDetail = decoder,
      codecFallbackWarning = codecFallbackWarning,
      mediaCodecMaxProfile = decoderCapsSummary,
      iceState = pc.iceConnectionState().name,
      candidateType = candidateType,
      packetsLost = packetsLost,
      packetLossPercent = lossPercent,
      rttMs = rttMs,
      jitterMs = jitterMs,
      processingTimeMs = avgDecodeMs,
      jitterBufferDelayMs = avgJitterBufferMs,
      framesDropped = framesDropped,
      keyFramesCount = keyFramesDecoded,
      nackCount = nackCount,
      pliCount = pliCount,
      freezeCount = freezeCount,
      freezeDurationMs = (totalFreezesDurationSec * 1000.0).roundToInt().toLong(),
      bottleneck = bottleneck,
      bottleneckDetail = bottleneckDetail,
      videoScalingMismatch = scalingMismatch,
      renderResolutionChanges = renderResolutionChanges.get(),
    )
  }
}
