package com.example.host

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import android.view.WindowManager
import com.example.core.model.HostStreamingState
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
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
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
          videoCapturer?.changeCaptureFormat(w, h, newConfig.fps)
        }
      }
      peers.values.forEach { peer ->
        applySenderParameters(peer.videoSender, newConfig, peer.peerConnection)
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
      // In low-latency gaming mode, treat as real-time video so libwebrtc maintains 30/60 FPS
      // without slideshow bitrate throttling.
      val source = factory.createVideoSource(/* isScreencast = */ !currentConfig.lowLatencyMode)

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
          applySenderParameters(peer.videoSender, effectiveConfig, peer.peerConnection)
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
    applySenderParameters(sender, cfg, pc)

    peers[sessionId] = ClientRtcPeer(
      sessionId = sessionId,
      peerConnection = pc,
      videoSender = sender,
    )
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
    peerConnection: PeerConnection? = null,
  ) {
    val maxBps = cfg.bitrateKbps.coerceIn(1000, 20_000) * 1000
    val minBps = (maxBps / 3).coerceAtLeast(500_000)
    val startBps = ((maxBps * 3) / 4).coerceIn(minBps, maxBps)

    if (sender != null) {
      runCatching {
        val params = sender.parameters
        params.degradationPreference = if (cfg.lowLatencyMode) {
          RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
        } else {
          RtpParameters.DegradationPreference.BALANCED
        }
        params.encodings.forEach { enc ->
          enc.maxBitrateBps = maxBps
          enc.minBitrateBps = minBps
          enc.maxFramerate = cfg.fps
          enc.bitratePriority = 4.0
          enc.networkPriority = 3
          if (cfg.lowLatencyMode) {
            enc.numTemporalLayers = 1
          }
        }
        sender.parameters = params
      }
    }
    runCatching {
      peerConnection?.setBitrate(minBps, startBps, maxBps)
    }
  }

  private fun startStatsPolling() {
    statsJob?.cancel()
    lastBytesSent = 0L
    lastFramesEncoded = 0L
    lastEncodeTimeSec = 0.0
    lastPacketsLost = 0L
    lastStatsTimeMs = System.currentTimeMillis()
    statsJob = scope.launch {
      while (isActive && _streamingState.value is HostStreamingState.Streaming) {
        val peer = peers.values.firstOrNull()
        if (peer != null) {
          peer.peerConnection.getStats { report ->
            var bytesSent = 0L
            var framesEncoded = 0L
            var encodeTimeSec = 0.0
            var fps = 0
            var width = captureWidth
            var height = captureHeight
            var encoder = ""
            var limitationReason = ""
            var rttMs: Long? = null
            var remotePacketsLost = 0L
            var remoteFractionLost: Double? = null
            var jitterMs: Double? = null

            report.statsMap.values.forEach { stat ->
              val members = stat.members
              when (stat.type) {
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
                    limitationReason = members["qualityLimitationReason"]?.toString().orEmpty()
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
                "candidate-pair" -> {
                  val state = members["state"]?.toString()
                  val nominated = members["nominated"] as? Boolean ?: false
                  if (state == "succeeded" || nominated) {
                    val cRttSec = (members["currentRoundTripTime"] as? Number)?.toDouble()
                    if (cRttSec != null && cRttSec >= 0.0 && rttMs == null) {
                      rttMs = (cRttSec * 1000.0).roundToInt().toLong()
                    }
                  }
                }
              }
            }

            val now = System.currentTimeMillis()
            val dtMs = (now - lastStatsTimeMs).coerceAtLeast(1L)
            val kbps = if (lastBytesSent > 0L && bytesSent >= lastBytesSent) {
              (((bytesSent - lastBytesSent) * 8.0) / dtMs).roundToInt()
            } else {
              0
            }
            val avgEncodeMs = if (lastFramesEncoded > 0L && framesEncoded > lastFramesEncoded) {
              val dFrames = (framesEncoded - lastFramesEncoded).toDouble()
              val dSec = (encodeTimeSec - lastEncodeTimeSec).coerceAtLeast(0.0)
              (dSec / dFrames) * 1000.0
            } else {
              null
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
              )
            }

            val resolvedImpl = encoder.ifBlank {
              if (webRtcFactory.hardwareSupport.hasHardwareH264Encoder) "MediaCodec H.264" else "H.264"
            }
            val hwClass = WebRtcFactoryHolder.classifyCodecImplementation(encoder)
              ?: if (encoder.isBlank()) webRtcFactory.hardwareSupport.hasHardwareH264Encoder else null

            _stats.value = _stats.value.copy(
              fps = fps,
              bitrateKbps = kbps,
              width = width,
              height = height,
              codecName = resolvedImpl,
              isHardwareCodec = hwClass,
              codecDetail = encoder,
              iceState = peer.peerConnection.iceConnectionState().name,
              packetsLost = remotePacketsLost,
              packetLossPercent = lossPercent,
              rttMs = rttMs,
              jitterMs = jitterMs,
              processingTimeMs = avgEncodeMs,
              qualityLimitationReason = limitationReason,
              adaptiveNote = adaptiveNote,
            )
          }
        }
        val intervalMs = if (effectiveConfig.lowLatencyMode) 500L else 1000L
        delay(intervalMs)
      }
    }
  }

  private fun evaluateAdaptiveQuality(
    rttMs: Long?,
    lossPercent: Double,
    lostDelta: Long,
    limitationReason: String,
  ) {
    val target = _config.value
    val current = effectiveConfig
    val congested = lossPercent > 3.0 || lostDelta >= 5 || (rttMs != null && rttMs > 90L) ||
      limitationReason.equals("bandwidth", ignoreCase = true)

    if (congested) {
      congestionStreak++
      healthyStreak = 0
      if (congestionStreak >= 2) {
        congestionStreak = 0
        var updated = current
        var changed = false
        if (current.bitrateKbps > 1800) {
          val reduced = ((current.bitrateKbps * 4) / 5).coerceAtLeast(1500)
          updated = updated.copy(bitrateKbps = reduced)
          changed = true
          adaptiveNote = "Снижен битрейт → ${reduced / 1000.0} Мбит/с"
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
    } else if (lossPercent < 0.8 && (rttMs == null || rttMs < 40L) &&
      !limitationReason.equals("bandwidth", ignoreCase = true)
    ) {
      congestionStreak = 0
      if (current != target) {
        healthyStreak++
        if (healthyStreak >= 6) {
          healthyStreak = 0
          val updated = when {
            current.resolution != target.resolution ->
              current.copy(resolution = target.resolution)
            current.fps != target.fps ->
              current.copy(fps = target.fps)
            current.bitrateKbps < target.bitrateKbps -> {
              val raised = ((current.bitrateKbps * 115) / 100)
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
        videoCapturer?.changeCaptureFormat(w, h, updated.fps)
      }
    }
    peers.values.forEach { peer ->
      applySenderParameters(peer.videoSender, updated, peer.peerConnection)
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
    val shortEdge = config.resolution.shortEdge
    val longEdge = config.resolution.longEdge
    val rawW: Int
    val rawH: Int
    if (aspectRatio >= 1f) {
      rawH = shortEdge
      rawW = (shortEdge * aspectRatio).roundToInt().coerceAtMost(longEdge)
    } else {
      rawW = shortEdge
      rawH = (shortEdge / aspectRatio).roundToInt().coerceAtMost(longEdge)
    }
    val evenW = (rawW and 1.inv()).coerceAtLeast(320)
    val evenH = (rawH and 1.inv()).coerceAtLeast(320)
    return evenW to evenH
  }
}
