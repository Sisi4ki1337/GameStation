package com.example.core.streaming

import android.content.Context
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/**
 * Shared WebRTC PeerConnectionFactory & EglBase holder with hardware MediaCodec H.264 inspection,
 * LAN low-latency ICE/DSCP configuration, and SDP bitrate/H.264 profile tuning.
 */
class WebRtcFactoryHolder(context: Context) {

  data class HardwareCodecSupport(
    val encoderCodecs: List<String>,
    val decoderCodecs: List<String>,
    val hasHardwareH264Encoder: Boolean,
    val hasHardwareH264Decoder: Boolean,
  )

  val eglBase: EglBase by lazy { EglBase.create() }

  val hardwareSupport: HardwareCodecSupport by lazy {
    runCatching {
      val hwEnc = HardwareVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        .supportedCodecs.map { it.name }.distinct()
      val hwDec = HardwareVideoDecoderFactory(eglBase.eglBaseContext)
        .supportedCodecs.map { it.name }.distinct()
      HardwareCodecSupport(
        encoderCodecs = hwEnc,
        decoderCodecs = hwDec,
        hasHardwareH264Encoder = hwEnc.any { it.equals("H264", ignoreCase = true) },
        hasHardwareH264Decoder = hwDec.any { it.equals("H264", ignoreCase = true) },
      )
    }.getOrDefault(
      HardwareCodecSupport(
        encoderCodecs = emptyList(),
        decoderCodecs = emptyList(),
        hasHardwareH264Encoder = false,
        hasHardwareH264Decoder = false,
      ),
    )
  }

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

  fun buildLanRtcConfiguration(lowLatencyMode: Boolean = true): PeerConnection.RTCConfiguration {
    return PeerConnection.RTCConfiguration(emptyList()).apply {
      sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
      bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
      rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
      continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
      tcpCandidatePolicy = if (lowLatencyMode) {
        PeerConnection.TcpCandidatePolicy.DISABLED
      } else {
        PeerConnection.TcpCandidatePolicy.ENABLED
      }
      enableDscp = true
      suspendBelowMinBitrate = false
      screencastMinBitrate = if (lowLatencyMode) 1_000_000 else 500_000
      iceCheckMinInterval = if (lowLatencyMode) 40 else 100
      iceCheckIntervalStrongConnectivityMs = if (lowLatencyMode) 250 else 500
      keyType = PeerConnection.KeyType.ECDSA
    }
  }

  companion object {
    /**
     * Reorders m=video payload types to prefer H264 (hardware MediaCodec), placing
     * Constrained Baseline before High Profile in low-latency mode to avoid B-frame buffering
     * on Android 9 TV decoders, and injects x-google-* bitrate parameters + b=AS for crisp initial frames.
     */
    fun preferH264InSdp(
      sdp: String,
      targetBitrateKbps: Int = 6000,
      minBitrateKbps: Int = 1500,
      lowLatencyMode: Boolean = true,
    ): String {
      val lines = sdp.split("\r\n").toMutableList()
      val mVideoIndex = lines.indexOfFirst { it.startsWith("m=video ") }
      if (mVideoIndex == -1) return sdp

      val h264Payloads = mutableListOf<String>()
      val fmtpProfileByPt = mutableMapOf<String, String>()
      val rtpmapRegex = Regex("^a=rtpmap:(\\d+)\\s+H264/90000", RegexOption.IGNORE_CASE)
      val fmtpRegex = Regex("^a=fmtp:(\\d+)\\s+(.+)$", RegexOption.IGNORE_CASE)

      for (line in lines) {
        val rtpmapMatch = rtpmapRegex.find(line)
        if (rtpmapMatch != null) {
          h264Payloads.add(rtpmapMatch.groupValues[1])
        }
        val fmtpMatch = fmtpRegex.find(line)
        if (fmtpMatch != null) {
          fmtpProfileByPt[fmtpMatch.groupValues[1]] = fmtpMatch.groupValues[2]
        }
      }
      if (h264Payloads.isEmpty()) return sdp

      val prioritizedH264 = if (lowLatencyMode) {
        // Put Constrained Baseline (42e0) first, then Baseline (4200), then other 42*, before Main/High (4d/64)
        val constrainedBaseline = h264Payloads.filter { pt ->
          fmtpProfileByPt[pt]?.lowercase().orEmpty().contains("profile-level-id=42e0")
        }
        val baseline = h264Payloads.filter { pt ->
          pt !in constrainedBaseline &&
            fmtpProfileByPt[pt]?.lowercase().orEmpty().contains("profile-level-id=4200")
        }
        val otherBaseline = h264Payloads.filter { pt ->
          pt !in constrainedBaseline && pt !in baseline &&
            fmtpProfileByPt[pt]?.lowercase().orEmpty().contains("profile-level-id=42")
        }
        val others = h264Payloads.filterNot {
          it in constrainedBaseline || it in baseline || it in otherBaseline
        }
        constrainedBaseline + baseline + otherBaseline + others
      } else {
        h264Payloads
      }

      val parts = lines[mVideoIndex].split(" ").toMutableList()
      if (parts.size > 3) {
        val header = parts.take(3)
        val payloads = parts.drop(3)
        val reordered =
          prioritizedH264.filter { it in payloads } + payloads.filterNot { it in prioritizedH264 }
        lines[mVideoIndex] = (header + reordered).joinToString(" ")
      }

      val safeMaxKbps = targetBitrateKbps.coerceIn(1000, 20_000)
      val safeMinKbps = minBitrateKbps.coerceIn(500, safeMaxKbps)
      val safeStartKbps = ((safeMaxKbps * 3) / 4).coerceIn(safeMinKbps, safeMaxKbps)

      // Update or append x-google bitrate hints on H264 fmtp lines
      for (i in lines.indices) {
        val match = fmtpRegex.find(lines[i]) ?: continue
        val pt = match.groupValues[1]
        if (pt !in h264Payloads) continue
        val params = match.groupValues[2]
          .split(";")
          .map { it.trim() }
          .filter {
            it.isNotEmpty() &&
              !it.startsWith("x-google-min-bitrate=", true) &&
              !it.startsWith("x-google-max-bitrate=", true) &&
              !it.startsWith("x-google-start-bitrate=", true)
          }
          .toMutableList()
        params.add("x-google-min-bitrate=$safeMinKbps")
        params.add("x-google-start-bitrate=$safeStartKbps")
        params.add("x-google-max-bitrate=$safeMaxKbps")
        lines[i] = "a=fmtp:$pt ${params.joinToString(";")}"
      }

      // Inject or update b=AS:<targetBitrateKbps> right after c=IN inside the video m-line section
      val nextMediaIndex = lines.withIndex()
        .firstOrNull { (idx, line) -> idx > mVideoIndex && line.startsWith("m=") }
        ?.index ?: lines.size
      val existingBasIdx = (mVideoIndex until nextMediaIndex).firstOrNull { lines[it].startsWith("b=AS:") }
      if (existingBasIdx != null) {
        lines[existingBasIdx] = "b=AS:$safeMaxKbps"
      } else {
        val cLineIdx = (mVideoIndex until nextMediaIndex).firstOrNull { lines[it].startsWith("c=IN ") }
        val insertIdx = if (cLineIdx != null) cLineIdx + 1 else mVideoIndex + 1
        lines.add(insertIdx, "b=AS:$safeMaxKbps")
      }

      return lines.joinToString("\r\n")
    }

    /**
     * Classifies an active WebRTC encoder/decoder implementation name as hardware (true),
     * software fallback (false), or unknown/unreported (null).
     */
    fun classifyCodecImplementation(implementationName: String?): Boolean? {
      val name = implementationName?.trim().orEmpty()
      if (name.isEmpty() || name.equals("unknown", ignoreCase = true)) return null
      val lower = name.lowercase()
      if (
        lower.contains("openh264") ||
        lower.contains("libvpx") ||
        lower.contains("libaom") ||
        lower.contains("c2.android.") ||
        lower.contains("omx.google.") ||
        lower.contains("software")
      ) {
        return false
      }
      if (
        lower.contains("mediacodec") ||
        lower.contains("hardware") ||
        lower.contains("c2.qti") ||
        lower.contains("c2.mtk") ||
        lower.contains("c2.exynos") ||
        lower.contains("c2.hisilicon") ||
        lower.contains("c2.amlogic") ||
        lower.contains("c2.rk") ||
        lower.contains("omx.qcom") ||
        lower.contains("omx.mtk") ||
        lower.contains("omx.exynos") ||
        lower.contains("omx.amlogic") ||
        lower.contains("omx.rk") ||
        lower.contains("omx.brcm")
      ) {
        return true
      }
      return null
    }
  }
}

open class SimpleSdpObserver : SdpObserver {
  override fun onCreateSuccess(sdp: SessionDescription) = Unit
  override fun onSetSuccess() = Unit
  override fun onCreateFailure(error: String) = Unit
  override fun onSetFailure(error: String) = Unit
}
