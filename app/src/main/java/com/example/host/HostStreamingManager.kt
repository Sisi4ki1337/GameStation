package com.example.host

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import android.view.WindowManager
import com.example.core.model.HostStreamingState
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
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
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

  private var captureWidth: Int = 1280
  private var captureHeight: Int = 720
  private var statsJob: Job? = null
  private var lastBytesSent: Long = 0L
  private var lastStatsTimeMs: Long = 0L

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
    val state = _streamingState.value
    if (state is HostStreamingState.Streaming) {
      val (w, h) = computeCaptureDimensions(newConfig, currentScreenAspectRatio())
      captureWidth = w
      captureHeight = h
      if (previous.resolution != newConfig.resolution || previous.fps != newConfig.fps) {
        runCatching {
          videoCapturer?.changeCaptureFormat(w, h, newConfig.fps)
        }
      }
      peers.values.forEach { peer ->
        applySenderParameters(peer.videoSender, newConfig)
      }
      _streamingState.value = state.copy(
        width = w,
        height = h,
        fps = newConfig.fps,
        bitrateKbps = newConfig.bitrateKbps,
      )
      broadcastCurrentStatus("Параметры потока обновлены")
    }
  }

  fun startCaptureWithPermissionData(permissionData: Intent) {
    stopCaptureResourcesOnly()
    _streamingState.value = HostStreamingState.Starting

    val currentConfig = _config.value
    val (w, h) = computeCaptureDimensions(currentConfig, currentScreenAspectRatio())
    captureWidth = w
    captureHeight = h

    runCatching {
      val factory = webRtcFactory.peerConnectionFactory
      val eglContext = webRtcFactory.eglBase.eglBaseContext
      val textureHelper = SurfaceTextureHelper.create("GameStationScreenCapture", eglContext)
      val source = factory.createVideoSource(/* isScreencast = */ true)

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
            val (newW, newH) = computeCaptureDimensions(_config.value, ratio)
            if (newW != captureWidth || newH != captureHeight) {
              captureWidth = newW
              captureHeight = newH
              runCatching {
                videoCapturer?.changeCaptureFormat(newW, newH, _config.value.fps)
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

    val factory = webRtcFactory.peerConnectionFactory
    val rtcConfig = webRtcFactory.buildLanRtcConfiguration()

    var createdPeer: ClientRtcPeer? = null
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
    applySenderParameters(sender, _config.value)

    createdPeer = ClientRtcPeer(
      sessionId = sessionId,
      peerConnection = pc,
      videoSender = sender,
    )
    peers[sessionId] = createdPeer
    updateActivePeerCount()
    createAndSendOffer(sessionId, restartIce = false)
  }

  private fun createAndSendOffer(sessionId: String, restartIce: Boolean) {
    val peer = peers[sessionId] ?: return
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
          val h264Sdp = WebRtcFactoryHolder.preferH264InSdp(sdp.description)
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

  private fun applySenderParameters(sender: RtpSender?, cfg: StreamConfig) {
    if (sender == null) return
    runCatching {
      val params = sender.parameters
      params.encodings.forEach { enc ->
        enc.maxBitrateBps = cfg.bitrateKbps * 1000
        enc.minBitrateBps = (cfg.bitrateKbps * 250).coerceAtLeast(300_000)
        enc.maxFramerate = cfg.fps
      }
      sender.parameters = params
    }
  }

  private fun startStatsPolling() {
    statsJob?.cancel()
    lastBytesSent = 0L
    lastStatsTimeMs = System.currentTimeMillis()
    statsJob = scope.launch {
      while (isActive && _streamingState.value is HostStreamingState.Streaming) {
        val peer = peers.values.firstOrNull()
        if (peer != null) {
          peer.peerConnection.getStats { report ->
            var bytesSent = 0L
            var fps = 0
            var width = captureWidth
            var height = captureHeight
            var encoder = ""
            report.statsMap.values.forEach { stat ->
              if (stat.type == "outbound-rtp") {
                val members = stat.members
                val kind = members["kind"]?.toString() ?: members["mediaType"]?.toString()
                if (kind == "video") {
                  bytesSent = (members["bytesSent"] as? Number)?.toLong() ?: bytesSent
                  fps = (members["framesPerSecond"] as? Number)?.toDouble()?.roundToInt() ?: fps
                  width = (members["frameWidth"] as? Number)?.toInt() ?: width
                  height = (members["frameHeight"] as? Number)?.toInt() ?: height
                  encoder = members["encoderImplementation"]?.toString().orEmpty()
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
            lastBytesSent = bytesSent
            lastStatsTimeMs = now
            _stats.value = _stats.value.copy(
              fps = fps,
              bitrateKbps = kbps,
              width = width,
              height = height,
              codecName = encoder.ifBlank { "H.264" },
              iceState = peer.peerConnection.iceConnectionState().name,
            )
          }
        }
        delay(1000L)
      }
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
    return if (cur is HostStreamingState.Streaming) {
      StreamStatusDto(
        isStreaming = true,
        width = cur.width,
        height = cur.height,
        fps = cur.fps,
        bitrateKbps = cur.bitrateKbps,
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
