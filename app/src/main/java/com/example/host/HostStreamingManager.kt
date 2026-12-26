package com.example.host

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import android.view.WindowManager
import com.example.core.model.HostStreamingState
import com.example.core.model.StreamBottleneck
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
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
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class HostStreamingManager(
  private val context: Context,
  private val webRtcFactory: WebRtcFactoryHolder,
) {

  interface SignalingDelegate {
    fun sendOffer(sessionId: String, sdp: RtcSdpDto)
    fun sendIceCandidate(sessionId: String, ice: RtcIceDto)
    fun broadcastStreamStatus(status: StreamStatusDto)
    fun sendStreamStatus(sessionId: String, status: StreamStatusDto)
    fun getAuthenticatedSessionIds(): List<String>
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _config = MutableStateFlow(StreamConfig())
  val config: StateFlow<StreamConfig> = _config.asStateFlow()

  private val _streamingState = MutableStateFlow<HostStreamingState>(HostStreamingState.Idle)
  val streamingState: StateFlow<HostStreamingState> = _streamingState.asStateFlow()

  private val _stats = MutableStateFlow(StreamStats())
  val stats: StateFlow<StreamStats> = _stats.asStateFlow()

  @Volatile
  var signalingDelegate: SignalingDelegate? = null

  private var surfaceTextureHelper: SurfaceTextureHelper? = null
  private var videoCapturer: VideoCapturer? = null
  private var videoSource: VideoSource? = null
  private var localVideoTrack: VideoTrack? = null

  private var effectiveConfig: StreamConfig = StreamConfig()
  private var captureWidth: Int = 1280
  private var captureHeight: Int = 720
  private var statsJob: Job? = null
  private var lastBytesSent: Long = 0L
  private var lastFramesEncoded: Long = 0L
  private var lastEncodeTimeSec: Double = 0.0
  private var lastPacketsLost: Long = 0L
  private var lastStatsTimeMs: Long = 0L
  private var congestionStreak: Int = 0
  private var healthyStreak: Int = 0
  private var adaptiveNote: String = ""

  private class ClientRtcPeer(
    val sessionId: String,
    val peerConnection: PeerConnection,
    var videoSender: RtpSender?,
    var hasRemoteDescription: Boolean = false,
    val pendingRemoteIce: MutableList<IceCandidate> = mutableListOf(),
    var lastAppliedBitrateTuple: Triple<Int, Int, Int>? = null,
  )

  private val peers = ConcurrentHashMap<String, ClientRtcPeer>()

  fun updateConfig(newConfig: StreamConfig) {
    val previous = _config.value
    _config.value = newConfig
    effectiveConfig = newConfig
    congestionStreak = 0
    healthyStreak = 0
    adaptiveNote = ""

    val state = _streamingState.value
    if (state is HostStreamingState.Streaming) {
      if (previous.lowLatencyMode != newConfig.lowLatencyMode) {
        runCatching { videoSource?.setIsScreencast(!newConfig.lowLatencyMode) }
      }
      val (w, h) = computeCaptureDimensions(newConfig, currentScreenAspectRatio())
      val formatChanged =
        w != captureWidth || h != captureHeight || previous.fps != newConfig.fps
      captureWidth = w
      captureHeight = h
      if (formatChanged) {
        runCatching {
          videoSource?.adaptOutputFormat(w, h, newConfig.fps)
          videoCapturer?.changeCaptureFormat(w, h, newConfig.fps)
        }
      }
      peers.values.forEach { peer ->
        applySenderParameters(
          sender = peer.videoSender,
          cfg = newConfig,
          peer = peer,
          forceBitrateUpdate = previous.bitrateKbps != newConfig.bitrateKbps,
        )
      }
      _streamingState.value = state.copy(
        width = w,
        height = h,
        fps = newConfig.fps,
        bitrateKbps = newConfig.bitrateKbps,
        lowLatencyMode = newConfig.lowLatencyMode,
        adaptiveQuality = newConfig.adaptiveQuality,
        adaptationSummary = "",
      )
      broadcastCurrentStatus("Параметры потока обновлены")
    }
  }

  fun startCaptureWithPermissionData(permissionData: Intent) {
    stopCaptureResourcesOnly()
    _streamingState.value = HostStreamingState.Starting

    val currentConfig = _config.value
    effectiveConfig = currentConfig
    congestionStreak = 0
    healthyStreak = 0
    adaptiveNote = ""

    val (w, h) = computeCaptureDimensions(currentConfig, currentScreenAspectRatio())
    captureWidth = w
    captureHeight = h

    runCatching {
      val factory = webRtcFactory.peerConnectionFactory
      val eglContext = webRtcFactory.eglBase.eglBaseContext
      val textureHelper = SurfaceTextureHelper.create("GameStationScreenCapture", eglContext)
      // In low-latency gaming mode, disable screencast throttle so libwebrtc preserves target FPS
      val source = factory.createVideoSource(/* isScreencast = */ !currentConfig.lowLatencyMode)
      source.adaptOutputFormat(w, h, currentConfig.fps)

      val capturer = ScreenCapturerAndroid(
        permissionData,
        object : MediaProjection.Callback() {
          override fun onStop() {
            scope.launch {
              stopStreaming(
                notifyServiceStop = true,
                reason = "Захват экрана остановлен системой или пользователем",
              )
            }
          }

          override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val ratio = width.toFloat() / height.toFloat()
            val (newW, newH) = computeCaptureDimensions(effectiveConfig, ratio)
            if (newW != captureWidth || newH != captureHeight) {
              captureWidth = newW
              captureHeight = newH
              runCatching {
                videoSource?.adaptOutputFormat(newW, newH, effectiveConfig.fps)
                videoCapturer?.changeCaptureFormat(newW, newH, effectiveConfig.fps)
              }
              val cur = _streamingState.value
              if (cur is HostStreamingState.Streaming) {
                _streamingState.value = cur.copy(width = newW, height = newH)
              }
            }
          }
        },
      )

      capturer.initialize(textureHelper, context, source.capturerObserver)
      capturer.startCapture(w, h, currentConfig.fps)

      val track = factory.createVideoTrack("gamestation_screen_v0", source).apply {
        setEnabled(true)
      }

      surfaceTextureHelper = textureHelper
      videoSource = source
      videoCapturer = capturer
      localVideoTrack = track

      _streamingState.value = HostStreamingState.Streaming(
        width = w,
        height = h,
        fps = currentConfig.fps,
        bitrateKbps = currentConfig.bitrateKbps,
        activePeerCount = 0,
        lowLatencyMode = currentConfig.lowLatencyMode,
        adaptiveQuality = currentConfig.adaptiveQuality,
      )

      broadcastCurrentStatus("Трансляция экрана активна")
      val connectedIds = signalingDelegate?.getAuthenticatedSessionIds().orEmpty()
      connectedIds.forEach { sessionId ->
        ensurePeerOfferForClient(sessionId)
      }
      startStatsPolling()
    }.onFailure { error ->
      stopCaptureResourcesOnly()
      HostScreenCaptureService.stop(context)
      _streamingState.value = HostStreamingState.Error(
        error.localizedMessage ?: "Не удалось запустить захват экрана MediaProjection",
      )
      broadcastCurrentStatus("Ошибка захвата экрана: ${error.localizedMessage}")
    }
  }

  fun onClientAuthenticated(sessionId: String) {
    val state = _streamingState.value
    if (state is HostStreamingState.Streaming && localVideoTrack != null) {
      sendCurrentStatusTo(sessionId, "Трансляция экрана активна")
      ensurePeerOfferForClient(sessionId)
    } else {
      sendCurrentStatusTo(sessionId, "HOST не запустил захват экрана")
    }
  }

  fun onClientRequestedStream(sessionId: String, requested: StreamConfig?) {
    if (requested != null) {
      updateConfig(requested)
    }
    if (_streamingState.value is HostStreamingState.Streaming && localVideoTrack != null) {
      ensurePeerOfferForClient(sessionId)
    } else {
      sendCurrentStatusTo(
        sessionId,
        "Ожидание подтверждения захвата экрана на экране HOST",
      )
    }
  }

  fun onAnswerReceived(sessionId: String, dto: RtcSdpDto) {
    val peer = peers[sessionId] ?: return
    val desc = SessionDescription(SessionDescription.Type.ANSWER, dto.sdp)
    peer.peerConnection.setRemoteDescription(
      object : SimpleSdpObserver() {
        override fun onSetSuccess() {
          peer.hasRemoteDescription = true
          val queued = synchronized(peer.pendingRemoteIce) {
            val copy = peer.pendingRemoteIce.toList()
            peer.pendingRemoteIce.clear()
            copy
          }
          queued.forEach { peer.peerConnection.addIceCandidate(it) }
          applySenderParameters(peer.videoSender, effectiveConfig, peer, forceBitrateUpdate = true)
        }

        override fun onSetFailure(error: String) {
          _streamingState.value = HostStreamingState.Error("WebRTC Answer error: $error")
        }
      },
      desc,
    )
  }

  fun onIceCandidateReceived(sessionId: String, dto: RtcIceDto) {
    val peer = peers[sessionId] ?: return
    val candidate = IceCandidate(dto.sdpMid, dto.sdpMLineIndex, dto.candidate)
    if (peer.hasRemoteDescription) {
      peer.peerConnection.addIceCandidate(candidate)
    } else {
      synchronized(peer.pendingRemoteIce) {
        peer.pendingRemoteIce.add(candidate)
      }
    }
  }

  fun onClientDisconnected(sessionId: String) {
    peers.remove(sessionId)?.let { peer ->
      runCatching { peer.peerConnection.close() }
      runCatching { peer.peerConnection.dispose() }
    }
    updateActivePeerCount()
  }

  fun stopStreaming(
    notifyServiceStop: Boolean = true,
    reason: String = "Трансляция остановлена на HOST",
  ) {
    statsJob?.cancel()
    statsJob = null
    stopCaptureResourcesOnly()
    if (_streamingState.value !is HostStreamingState.Idle) {
      _streamingState.value = HostStreamingState.Idle
      _stats.value = StreamStats()
      broadcastCurrentStatus(reason)
    }
    if (notifyServiceStop) {
      HostScreenCaptureService.stop(context)
    }
  }

  private fun ensurePeerOfferForClient(sessionId: String) {
    val track = localVideoTrack ?: return
    peers.remove(sessionId)?.let { existing ->
      runCatching { existing.peerConnection.close() }
      runCatching { existing.peerConnection.dispose() }
    }

    val cfg = effectiveConfig
    val factory = webRtcFactory.peerConnectionFactory
    val rtcConfig = webRtcFactory.buildLanRtcConfiguration(lowLatencyMode = cfg.lowLatencyMode)

    val pc = factory.createPeerConnection(
      rtcConfig,
      object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
          _stats.value = _stats.value.copy(iceState = newState.name)
          if (newState == PeerConnection.IceConnectionState.FAILED) {
            scope.launch {
              if (_streamingState.value is HostStreamingState.Streaming) {
                createAndSendOffer(sessionId, restartIce = true)
              }
            }
          }
          updateActivePeerCount()
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
          signalingDelegate?.sendIceCandidate(
            sessionId,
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
        override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) = Unit
      },
    ) ?: return

    val sender = pc.addTrack(track, listOf("gamestation_stream"))
    val clientPeer = ClientRtcPeer(
      sessionId = sessionId,
      peerConnection = pc,
      videoSender = sender,
    )
    applySenderParameters(sender, cfg, clientPeer, forceBitrateUpdate = true)

    peers[sessionId] = clientPeer
    updateActivePeerCount()
    createAndSendOffer(sessionId, restartIce = false)
  }

  private fun createAndSendOffer(sessionId: String, restartIce: Boolean) {
    val peer = peers[sessionId] ?: return
    val cfg = effectiveConfig
    val constraints = MediaConstraints().apply {
      if (restartIce) {
        mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
      }
      mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
      mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
    }

    peer.peerConnection.createOffer(
      object : SimpleSdpObserver() {
        override fun onCreateSuccess(sdp: SessionDescription) {
          val minKbps = (cfg.bitrateKbps / 3).coerceAtLeast(800)
          val h264Sdp = WebRtcFactoryHolder.preferH264InSdp(
            sdp = sdp.description,
            targetBitrateKbps = cfg.bitrateKbps,
            minBitrateKbps = minKbps,
            lowLatencyMode = cfg.lowLatencyMode,
          )
          val modified = SessionDescription(sdp.type, h264Sdp)
          peer.peerConnection.setLocalDescription(
            object : SimpleSdpObserver() {
              override fun onSetSuccess() {
                signalingDelegate?.sendOffer(
                  sessionId,
                  RtcSdpDto(
                    type = modified.type.canonicalForm(),
                    sdp = modified.description,
                  ),
                )
              }
            },
            modified,
          )
        }
      },
      constraints,
    )
  }

  private fun applySenderParameters(
    sender: RtpSender?,
    cfg: StreamConfig,
    peer: ClientRtcPeer,
    forceBitrateUpdate: Boolean = false,
  ) {
    val maxBps = cfg.bitrateKbps.coerceIn(1000, 20_000) * 1000
    val minBps = (maxBps / 3).coerceAtLeast(500_000)
    val startBps = ((maxBps * 4) / 5).coerceIn(minBps, maxBps)

    if (sender != null) {
      runCatching {
        val params = sender.parameters
        params.degradationPreference = when {
          cfg.lowLatencyMode && !cfg.adaptiveQuality -> RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
          cfg.lowLatencyMode -> RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
          else -> RtpParameters.DegradationPreference.BALANCED
        }
        params.encodings.forEach { enc ->
          enc.maxBitrateBps = maxBps
          enc.minBitrateBps = minBps
          enc.maxFramerate = cfg.fps
          enc.bitratePriority = 4.0
          enc.networkPriority = 3
          if (!cfg.adaptiveQuality) {
            enc.scaleResolutionDownBy = 1.0
          }
          if (cfg.lowLatencyMode) {
            enc.numTemporalLayers = 1
          }
        }
        sender.parameters = params
      }
    }
    val tuple = Triple(minBps, startBps, maxBps)
    if (forceBitrateUpdate || peer.lastAppliedBitrateTuple != tuple) {
      peer.lastAppliedBitrateTuple = tuple
      runCatching {
        peer.peerConnection.setBitrate(minBps, startBps, maxBps)
      }
    }
  }

  private fun startStatsPolling() {
    statsJob?.cancel()
    lastBytesSent = 0L
    lastFramesEncoded = 0L
    lastEncodeTimeSec = 0.0
    lastPacketsLost = 0L
    lastStatsTimeMs = 0L
    statsJob = scope.launch {
      while (isActive && _streamingState.value is HostStreamingState.Streaming) {
        val peer = peers.values.firstOrNull()
        if (peer != null) {
          val report = collectStatsReport(peer.peerConnection)
          if (report != null && isActive) {
            processHostStatsReport(peer, report)
          }
        }
        val intervalMs = if (effectiveConfig.lowLatencyMode) 500L else 1000L
        delay(intervalMs)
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

  private fun processHostStatsReport(peer: ClientRtcPeer, report: RTCStatsReport) {
    val statsMap = report.statsMap
    var bytesSent = 0L
    var framesEncoded = 0L
    var encodeTimeSec = 0.0
    var fps = 0
    var width = captureWidth
    var height = captureHeight
    var encoder = ""
    var codecId: String? = null
    var limitationReason = ""
    var keyFramesEncoded = 0L
    var nackCount = 0L
    var pliCount = 0L
    var targetBitrateBps = 0L
    var rttMs: Long? = null
    var remotePacketsLost = 0L
    var remoteFractionLost: Double? = null
    var jitterMs: Double? = null
    var selectedPairId: String? = null
    var candidateType = ""

    statsMap.values.forEach { stat ->
      val members = stat.members
      when (stat.type) {
        "transport" -> {
          selectedPairId = members["selectedCandidatePairId"]?.toString() ?: selectedPairId
        }
        "outbound-rtp" -> {
          val kind = members["kind"]?.toString() ?: members["mediaType"]?.toString()
          if (kind == "video") {
            bytesSent = (members["bytesSent"] as? Number)?.toLong() ?: bytesSent
            framesEncoded = (members["framesEncoded"] as? Number)?.toLong() ?: framesEncoded
            encodeTimeSec = (members["totalEncodeTime"] as? Number)?.toDouble() ?: encodeTimeSec
            fps = (members["framesPerSecond"] as? Number)?.toDouble()?.roundToInt() ?: fps
            width = (members["frameWidth"] as? Number)?.toInt() ?: width
            height = (members["frameHeight"] as? Number)?.toInt() ?: height
            encoder = members["encoderImplementation"]?.toString().orEmpty()
            codecId = members["codecId"]?.toString() ?: codecId
            limitationReason = members["qualityLimitationReason"]?.toString().orEmpty()
            keyFramesEncoded = (members["keyFramesEncoded"] as? Number)?.toLong() ?: keyFramesEncoded
            nackCount = (members["nackCount"] as? Number)?.toLong() ?: nackCount
            pliCount = (members["pliCount"] as? Number)?.toLong() ?: pliCount
            targetBitrateBps = (members["targetBitrate"] as? Number)?.toLong() ?: targetBitrateBps
          }
        }
        "remote-inbound-rtp" -> {
          val kind = members["kind"]?.toString() ?: members["mediaType"]?.toString()
          if (kind == "video") {
            val rttSec = (members["roundTripTime"] as? Number)?.toDouble()
            if (rttSec != null && rttSec >= 0.0) {
              rttMs = (rttSec * 1000.0).roundToInt().toLong()
            }
            remotePacketsLost = (members["packetsLost"] as? Number)?.toLong() ?: remotePacketsLost
            remoteFractionLost = (members["fractionLost"] as? Number)?.toDouble()
            val j = (members["jitter"] as? Number)?.toDouble()
            if (j != null && j >= 0.0) {
              jitterMs = j * 1000.0
            }
          }
        }
      }
    }

    // Active transport candidate-pair RTT & candidate type (avoid stale candidate pairs)
    val selectedPairStat = selectedPairId?.let { statsMap[it] }
      ?: statsMap.values.firstOrNull { stat ->
        stat.type == "candidate-pair" &&
          (stat.members["nominated"] as? Boolean == true) &&
          (stat.members["writable"] as? Boolean == true || stat.members["state"]?.toString() == "succeeded")
      }
    if (selectedPairStat != null) {
      val cRttSec = (selectedPairStat.members["currentRoundTripTime"] as? Number)?.toDouble()
      if (cRttSec != null && cRttSec >= 0.0 && rttMs == null) {
        rttMs = (cRttSec * 1000.0).roundToInt().toLong()
      }
      val localCandId = selectedPairStat.members["localCandidateId"]?.toString()
      val localCand = localCandId?.let { statsMap[it] }
      candidateType = localCand?.members?.get("candidateType")?.toString().orEmpty()
    }

    val codecMime = codecId?.let { statsMap[it]?.members?.get("mimeType")?.toString() }
      ?.removePrefix("video/")
      .orEmpty()

    val now = System.currentTimeMillis()
    val kbps: Int
    val avgEncodeMs: Double?
    val computedFps: Int

    if (lastStatsTimeMs > 0L) {
      val dtMs = (now - lastStatsTimeMs).coerceAtLeast(1L)
      kbps = if (bytesSent >= lastBytesSent) {
        (((bytesSent - lastBytesSent) * 8.0) / dtMs).roundToInt()
      } else {
        0
      }
      computedFps = if (fps > 0) {
        fps
      } else if (framesEncoded >= lastFramesEncoded) {
        (((framesEncoded - lastFramesEncoded) * 1000.0) / dtMs).roundToInt()
      } else {
        0
      }
      avgEncodeMs = if (framesEncoded > lastFramesEncoded) {
        val dFrames = (framesEncoded - lastFramesEncoded).toDouble()
        val dSec = (encodeTimeSec - lastEncodeTimeSec).coerceAtLeast(0.0)
        (dSec / dFrames) * 1000.0
      } else {
        null
      }
    } else {
      kbps = 0
      computedFps = fps
      avgEncodeMs = null
    }

    val packetDelta = (remotePacketsLost - lastPacketsLost).coerceAtLeast(0L)
    val lossPercent = remoteFractionLost?.let { (it * 100.0).coerceIn(0.0, 100.0) } ?: 0.0

    lastBytesSent = bytesSent
    lastFramesEncoded = framesEncoded
    lastEncodeTimeSec = encodeTimeSec
    lastPacketsLost = remotePacketsLost
    lastStatsTimeMs = now

    if (_config.value.adaptiveQuality) {
      evaluateAdaptiveQuality(
        rttMs = rttMs,
        lossPercent = lossPercent,
        lostDelta = packetDelta,
        limitationReason = limitationReason,
        avgEncodeMs = avgEncodeMs,
      )
    }

    // Honest codec classification — never claim HW if encoderImplementation is unknown
    val hwClass = WebRtcFactoryHolder.classifyCodecImplementation(encoder)
    val resolvedImpl = when {
      encoder.isNotBlank() -> encoder
      codecMime.isNotBlank() -> codecMime
      else -> "Не определён"
    }

    val frameBudgetMs = 1000.0 / effectiveConfig.fps.coerceAtLeast(15)
    val encodeOverloaded = avgEncodeMs != null && avgEncodeMs > frameBudgetMs * 1.15

    val (bottleneck, bottleneckDetail) = when {
      limitationReason.equals("cpu", ignoreCase = true) ||
        encodeOverloaded ||
        hwClass == false -> {
        val reasonParts = buildList {
          if (limitationReason.equals("cpu", ignoreCase = true)) add("cpu")
          if (encodeOverloaded) {
            add(String.format("encode %.1f мс", avgEncodeMs))
          }
          if (hwClass == false) add("SW кодек")
        }
        StreamBottleneck.HOST_ENCODER to reasonParts.joinToString(", ")
      }
      lossPercent > 2.5 ||
        (rttMs != null && rttMs > 90L) ||
        limitationReason.equals("bandwidth", ignoreCase = true) -> {
        val reasonParts = buildList {
          if (lossPercent > 2.5) add(String.format("потери %.1f%%", lossPercent))
          if (rttMs != null && rttMs > 90L) add("RTT ${rttMs} мс")
          if (limitationReason.equals("bandwidth", ignoreCase = true)) add("bandwidth")
        }
        StreamBottleneck.NETWORK to reasonParts.joinToString(", ")
      }
      else -> StreamBottleneck.NONE to ""
    }

    _stats.value = _stats.value.copy(
      fps = computedFps,
      bitrateKbps = kbps,
      targetBitrateKbps = if (targetBitrateBps > 0L) (targetBitrateBps / 1000L).toInt() else effectiveConfig.bitrateKbps,
      width = width,
      height = height,
      codecName = resolvedImpl,
      codecMimeType = codecMime,
      isHardwareCodec = hwClass,
      codecDetail = encoder,
      iceState = peer.peerConnection.iceConnectionState().name,
      candidateType = candidateType,
      packetsLost = remotePacketsLost,
      packetLossPercent = lossPercent,
      rttMs = rttMs,
      jitterMs = jitterMs,
      processingTimeMs = avgEncodeMs,
      keyFramesCount = keyFramesEncoded,
      nackCount = nackCount,
      pliCount = pliCount,
      qualityLimitationReason = limitationReason,
      adaptiveNote = adaptiveNote,
      bottleneck = bottleneck,
      bottleneckDetail = bottleneckDetail,
      videoScalingMismatch = width > 0 && height > 0 && (width % 16 != 0 || height % 16 != 0),
    )
  }

  private fun evaluateAdaptiveQuality(
    rttMs: Long?,
    lossPercent: Double,
    lostDelta: Long,
    limitationReason: String,
    avgEncodeMs: Double?,
  ) {
    val target = _config.value
    val current = effectiveConfig
    val frameBudgetMs = 1000.0 / current.fps.coerceAtLeast(15)
    val encoderOverloaded = limitationReason.equals("cpu", ignoreCase = true) ||
      (avgEncodeMs != null && avgEncodeMs > frameBudgetMs * 1.15)
    val encoderComfortable = !limitationReason.equals("cpu", ignoreCase = true) &&
      (avgEncodeMs == null || avgEncodeMs < frameBudgetMs * 0.85)
    val networkCongested = lossPercent > 3.5 || lostDelta >= 8 || (rttMs != null && rttMs > 110L) ||
      limitationReason.equals("bandwidth", ignoreCase = true)
    val congested = encoderOverloaded || networkCongested

    if (congested) {
      congestionStreak++
      healthyStreak = 0
      if (congestionStreak >= 4) {
        congestionStreak = 0
        var updated = current
        var changed = false
        // Prefer stepping bitrate gently before dropping resolution or FPS unless encoder is CPU-limited at low bitrate.
        if (current.bitrateKbps > 2200) {
          val reduced = ((current.bitrateKbps * 85) / 100).coerceAtLeast(1800)
          updated = updated.copy(bitrateKbps = reduced)
          changed = true
          adaptiveNote = if (encoderOverloaded) {
            "Нагрузка кодера: битрейт → ${reduced / 1000.0} Мбит/с"
          } else {
            "Снижен битрейт → ${reduced / 1000.0} Мбит/с"
          }
        } else if (encoderOverloaded && current.fps > 30) {
          updated = updated.copy(fps = 30)
          changed = true
          adaptiveNote = "Нагрузка кодера: снижен FPS → 30"
        } else if (encoderOverloaded && current.resolution == StreamResolution.FHD_1080P) {
          updated = updated.copy(resolution = StreamResolution.HD_720P)
          changed = true
          adaptiveNote = "Нагрузка кодера: снижено → 720p"
        } else if (current.fps > 30) {
          updated = updated.copy(fps = 30)
          changed = true
          adaptiveNote = "Адаптивно снижен FPS → 30"
        } else if (current.resolution == StreamResolution.FHD_1080P) {
          updated = updated.copy(resolution = StreamResolution.HD_720P)
          changed = true
          adaptiveNote = "Адаптивно снижено → 720p"
        }
        if (changed) {
          applyEffectiveAdaptiveConfig(updated)
        }
      }
    } else if (lossPercent < 0.8 && (rttMs == null || rttMs < 45L) &&
      !limitationReason.equals("bandwidth", ignoreCase = true) &&
      encoderComfortable
    ) {
      congestionStreak = 0
      if (current != target) {
        healthyStreak++
        if (healthyStreak >= 8) {
          healthyStreak = 0
          val updated = when {
            current.resolution != target.resolution ->
              current.copy(resolution = target.resolution)
            current.fps != target.fps ->
              current.copy(fps = target.fps)
            current.bitrateKbps < target.bitrateKbps -> {
              val raised = ((current.bitrateKbps * 120) / 100)
                .coerceAtMost(target.bitrateKbps)
              current.copy(bitrateKbps = raised)
            }
            else -> target
          }
          adaptiveNote = if (updated == target) {
            ""
          } else {
            "Восстановление качества → ${updated.bitrateKbps / 1000.0} Мбит/с"
          }
          applyEffectiveAdaptiveConfig(updated)
        }
      } else {
        adaptiveNote = ""
      }
    }
  }

  private fun applyEffectiveAdaptiveConfig(updated: StreamConfig) {
    val previous = effectiveConfig
    effectiveConfig = updated
    val (w, h) = computeCaptureDimensions(updated, currentScreenAspectRatio())
    if (w != captureWidth || h != captureHeight || updated.fps != previous.fps) {
      captureWidth = w
      captureHeight = h
      runCatching {
        videoSource?.adaptOutputFormat(w, h, updated.fps)
        videoCapturer?.changeCaptureFormat(w, h, updated.fps)
      }
    }
    peers.values.forEach { peer ->
      applySenderParameters(
        sender = peer.videoSender,
        cfg = updated,
        peer = peer,
        forceBitrateUpdate = previous.bitrateKbps != updated.bitrateKbps,
      )
    }
    val state = _streamingState.value
    if (state is HostStreamingState.Streaming) {
      _streamingState.value = state.copy(
        width = w,
        height = h,
        fps = updated.fps,
        bitrateKbps = updated.bitrateKbps,
        adaptationSummary = adaptiveNote,
      )
      broadcastCurrentStatus(adaptiveNote.ifBlank { "Адаптивный режим активен" })
    }
  }

  private fun stopCaptureResourcesOnly() {
    peers.values.forEach { peer ->
      runCatching { peer.peerConnection.close() }
      runCatching { peer.peerConnection.dispose() }
    }
    peers.clear()

    runCatching { localVideoTrack?.setEnabled(false) }
    runCatching { localVideoTrack?.dispose() }
    localVideoTrack = null

    runCatching { videoCapturer?.stopCapture() }
    runCatching { videoCapturer?.dispose() }
    videoCapturer = null

    runCatching { videoSource?.dispose() }
    videoSource = null

    runCatching { surfaceTextureHelper?.dispose() }
    surfaceTextureHelper = null
  }

  private fun updateActivePeerCount() {
    val cur = _streamingState.value
    if (cur is HostStreamingState.Streaming) {
      _streamingState.value = cur.copy(activePeerCount = peers.size)
    }
  }

  private fun broadcastCurrentStatus(message: String) {
    signalingDelegate?.broadcastStreamStatus(buildStatusDto(message))
  }

  private fun sendCurrentStatusTo(sessionId: String, message: String) {
    signalingDelegate?.sendStreamStatus(sessionId, buildStatusDto(message))
  }

  private fun buildStatusDto(message: String): StreamStatusDto {
    val cur = _streamingState.value
    val s = _stats.value
    return if (cur is HostStreamingState.Streaming) {
      StreamStatusDto(
        isStreaming = true,
        width = cur.width,
        height = cur.height,
        fps = cur.fps,
        bitrateKbps = cur.bitrateKbps,
        lowLatencyMode = cur.lowLatencyMode,
        adaptiveQuality = cur.adaptiveQuality,
        codecName = s.codecName,
        isHardwareCodec = s.isHardwareCodec,
        message = message,
      )
    } else {
      val cfg = _config.value
      StreamStatusDto(
        isStreaming = false,
        width = 0,
        height = 0,
        fps = cfg.fps,
        bitrateKbps = cfg.bitrateKbps,
        lowLatencyMode = cfg.lowLatencyMode,
        adaptiveQuality = cfg.adaptiveQuality,
        codecName = s.codecName,
        isHardwareCodec = s.isHardwareCodec,
        message = message,
      )
    }
  }

  private fun currentScreenAspectRatio(): Float {
    val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
      val bounds = windowManager.currentWindowMetrics.bounds
      if (bounds.width() > 0 && bounds.height() > 0) {
        return bounds.width().toFloat() / bounds.height().toFloat()
      }
    }
    val dm = context.resources.displayMetrics
    return if (dm.widthPixels > 0 && dm.heightPixels > 0) {
      dm.widthPixels.toFloat() / dm.heightPixels.toFloat()
    } else {
      16f / 9f
    }
  }

  private fun computeCaptureDimensions(config: StreamConfig, aspectRatio: Float): Pair<Int, Int> {
    return alignCaptureDimensions(config, aspectRatio)
  }

  companion object {
    /**
     * Aligns capture width & height to multiples of 16 pixels so hardware H.264 encoders/decoders
     * (Qualcomm, MTK, Amlogic on Android 9 TV & Android 14-16 phones) avoid macroblock stride tearing.
     */
    fun alignCaptureDimensions(config: StreamConfig, aspectRatio: Float): Pair<Int, Int> {
      val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f
      val shortEdge = config.resolution.shortEdge
      val longEdge = config.resolution.longEdge
      val rawW: Int
      val rawH: Int
      if (safeAspect >= 1f) {
        rawH = shortEdge
        rawW = (shortEdge * safeAspect).roundToInt().coerceAtMost(longEdge)
      } else {
        rawW = shortEdge
        rawH = (shortEdge / safeAspect).roundToInt().coerceAtMost(longEdge)
      }
      val alignedW = (rawW and 15.inv()).coerceAtLeast(320)
      val alignedH = (rawH and 15.inv()).coerceAtLeast(320)
      return alignedW to alignedH
    }
  }
}
