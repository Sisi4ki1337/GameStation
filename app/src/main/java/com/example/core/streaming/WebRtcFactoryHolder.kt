package com.example.core.streaming

import android.content.Context
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/**
 * Shared WebRTC PeerConnectionFactory & EglBase holder with hardware MediaCodec H.264 preference
 * and LAN-only ICE configuration (no external STUN/TURN servers required).
 */
class WebRtcFactoryHolder(context: Context) {

  val eglBase: EglBase by lazy { EglBase.create() }

  val peerConnectionFactory: PeerConnectionFactory by lazy {
    PeerConnectionFactory.initialize(
      PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
        .setEnableInternalTracer(false)
        .createInitializationOptions(),
    )
    val encoderFactory = DefaultVideoEncoderFactory(
      eglBase.eglBaseContext,
      /* enableIntelVp8Encoder = */ true,
      /* enableH264HighProfile = */ true,
    )
    val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
    PeerConnectionFactory.builder()
      .setVideoEncoderFactory(encoderFactory)
      .setVideoDecoderFactory(decoderFactory)
      .createPeerConnectionFactory()
  }

  fun buildLanRtcConfiguration(): PeerConnection.RTCConfiguration {
    return PeerConnection.RTCConfiguration(emptyList()).apply {
      sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
      continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
      tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
      keyType = PeerConnection.KeyType.ECDSA
    }
  }

  companion object {
    /**
     * Reorders m=video payload types to prefer H264 (hardware MediaCodec) while keeping fallback codecs.
     */
    fun preferH264InSdp(sdp: String): String {
      val lines = sdp.split("\r\n").toMutableList()
      val mVideoIndex = lines.indexOfFirst { it.startsWith("m=video ") }
      if (mVideoIndex == -1) return sdp

      val h264Payloads = mutableListOf<String>()
      val rtpmapRegex = Regex("^a=rtpmap:(\\d+)\\s+H264/90000", RegexOption.IGNORE_CASE)
      for (line in lines) {
        val match = rtpmapRegex.find(line)
        if (match != null) {
          h264Payloads.add(match.groupValues[1])
        }
      }
      if (h264Payloads.isEmpty()) return sdp

      val parts = lines[mVideoIndex].split(" ").toMutableList()
      if (parts.size <= 3) return sdp
      val header = parts.take(3)
      val payloads = parts.drop(3)
      val reordered = h264Payloads.filter { it in payloads } + payloads.filterNot { it in h264Payloads }
      lines[mVideoIndex] = (header + reordered).joinToString(" ")
      return lines.joinToString("\r\n")
    }
  }
}

open class SimpleSdpObserver : SdpObserver {
  override fun onCreateSuccess(sdp: SessionDescription) = Unit
  override fun onSetSuccess() = Unit
  override fun onCreateFailure(error: String) = Unit
  override fun onSetFailure(error: String) = Unit
}
