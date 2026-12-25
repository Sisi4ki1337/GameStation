package com.example.client

import com.example.core.model.ClientStreamingState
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
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import kotlin.math.roundToInt

class ClientStreamingManager(
  private val webRtcFactory: WebRtcFactoryHolder,
) {

  interface SignalingDelegate {
    fun sendAnswer(sdp: RtcSdpDto)
    fun sendIceCandidate(ice: RtcIceDto)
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

  private var peerConnection: PeerConnection? = null
  private var hasRemoteDescription: Boolean = false
  private val pendingRemoteIce = mutableListOf<IceCandidate>()
  private var statsJob: Job? = null
  private var lastBytesReceived: Long = 0L
  private var lastFramesDecoded: Long = 0L
  private var lastStatsTimeMs: Long = 0L

  fun onOfferReceived(dto: RtcSdpDto) {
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

    val offerSdp = SessionDescription(
      SessionDescription.Type.OFFER,
      WebRtcFactoryHolder.preferH264InSdp(dto.sdp),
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
              override fun onCreateSuccess(answer: SessionDescription) {
                val h264Answer = SessionDescription(
                  answer.type,
                  WebRtcFactoryHolder.preferH264InSdp(answer.description),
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
    _stats.value = StreamStats()
    _streamingState.value = nextState
  }

  private fun ensurePeerConnection(): PeerConnection? {
    peerConnection?.let { existing ->
      runCatching { existing.close() }
      runCatching { existing.dispose() }
      peerConnection = null
    }

    val factory = webRtcFactory.peerConnectionFactory
    val rtcConfig = webRtcFactory.buildLanRtcConfiguration()

    val created = factory.createPeerConnection(
      rtcConfig,
      object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
          _stats.value = _stats.value.copy(iceState = newState.name)
          when (newState) {
            PeerConnection.IceConnectionState.CONNECTED,
            PeerConnection.IceConnectionState.COMPLETED -> {
              if (_remoteVideoTrack.value != null) {
                _streamingState.value = ClientStreamingState.Streaming
              }
            }
            PeerConnection.IceConnectionState.DISCONNECTED -> {
              if (_streamingState.value is ClientStreamingState.Streaming) {
                _streamingState.value = ClientStreamingState.ReconnectingIce
              }
            }
            PeerConnection.IceConnectionState.FAILED -> {
              _streamingState.value = ClientStreamingState.ReconnectingIce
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
          val track = receiver.track()
          if (track is VideoTrack) {
            track.setEnabled(true)
            _remoteVideoTrack.value = track
            _streamingState.value = ClientStreamingState.Streaming
            startStatsPolling()
          }
        }

        override fun onTrack(transceiver: RtpTransceiver) {
          val track = transceiver.receiver.track()
          if (track is VideoTrack) {
            track.setEnabled(true)
            _remoteVideoTrack.value = track
            _streamingState.value = ClientStreamingState.Streaming
            startStatsPolling()
          }
        }
      },
    )

    peerConnection = created
    return created
  }

  private fun startStatsPolling() {
    statsJob?.cancel()
    lastBytesReceived = 0L
    lastFramesDecoded = 0L
    lastStatsTimeMs = System.currentTimeMillis()

    statsJob = scope.launch {
      while (isActive && peerConnection != null) {
        val pc = peerConnection ?: break
        pc.getStats { report ->
          var bytesReceived = 0L
          var framesDecoded = 0L
          var reportedFps = 0
          var width = 0
          var height = 0
          var decoder = ""
          var packetsLost = 0L

          report.statsMap.values.forEach { stat ->
            if (stat.type == "inbound-rtp") {
              val members = stat.members
              val kind = members["kind"]?.toString() ?: members["mediaType"]?.toString()
              if (kind == "video") {
                bytesReceived = (members["bytesReceived"] as? Number)?.toLong() ?: bytesReceived
                framesDecoded = (members["framesDecoded"] as? Number)?.toLong() ?: framesDecoded
                reportedFps = (members["framesPerSecond"] as? Number)?.toDouble()?.roundToInt() ?: 0
                width = (members["frameWidth"] as? Number)?.toInt() ?: width
                height = (members["frameHeight"] as? Number)?.toInt() ?: height
                decoder = members["decoderImplementation"]?.toString().orEmpty()
                packetsLost = (members["packetsLost"] as? Number)?.toLong() ?: packetsLost
              }
            }
          }

          val now = System.currentTimeMillis()
          val dtMs = (now - lastStatsTimeMs).coerceAtLeast(1L)
          val kbps = if (lastBytesReceived > 0L && bytesReceived >= lastBytesReceived) {
            (((bytesReceived - lastBytesReceived) * 8.0) / dtMs).roundToInt()
          } else {
            0
          }
          val fps = if (reportedFps > 0) {
            reportedFps
          } else if (lastFramesDecoded > 0L && framesDecoded >= lastFramesDecoded) {
            (((framesDecoded - lastFramesDecoded) * 1000.0) / dtMs).roundToInt()
          } else {
            0
          }

          lastBytesReceived = bytesReceived
          lastFramesDecoded = framesDecoded
          lastStatsTimeMs = now

          _stats.value = _stats.value.copy(
            fps = fps,
            bitrateKbps = kbps,
            width = width,
            height = height,
            codecName = decoder.ifBlank { "H.264" },
            iceState = pc.iceConnectionState().name,
            packetsLost = packetsLost,
          )
        }
        delay(1000L)
      }
    }
  }
}
