package com.example.core.streaming

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import org.webrtc.VideoEncoder
import org.webrtc.VideoEncoderFactory

/**
 * Shared WebRTC PeerConnectionFactory & EglBase holder with hardware MediaCodec H.264 inspection,
 * transparent HW-first codec selection (preventing silent SW fallback), LAN low-latency ICE/DSCP
 * configuration, and SDP bitrate/H.264 profile tuning.
 */
class WebRtcFactoryHolder(context: Context) {

  private val appContext: Context = context.applicationContext

  data class HardwareCodecSupport(
    val encoderCodecs: List<String>,
    val decoderCodecs: List<String>,
    val hasHardwareH264Encoder: Boolean,
    val hasHardwareH264Decoder: Boolean,
  )

  /**
   * Version-safe Wi-Fi lock wrapper keeping the Wi-Fi radio responsive during low-latency streaming:
   * API 29+ (Android 10-16) uses WIFI_MODE_FULL_LOW_LATENCY; API 24-28 (incl. Android 9) uses WIFI_MODE_FULL_HIGH_PERF.
   */
  class StreamWifiLock internal constructor(
    context: Context,
    tag: String,
  ) {
    private val lock: WifiManager.WifiLock? = runCatching {
      val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
      wifiManager?.createWifiLock(preferredWifiLockMode(Build.VERSION.SDK_INT), tag)?.apply {
        setReferenceCounted(false)
      }
    }.getOrNull()

    fun acquire() {
      runCatching {
        if (lock != null && !lock.isHeld) {
          lock.acquire()
        }
      }
    }

    fun release() {
      runCatching {
        if (lock != null && lock.isHeld) {
          lock.release()
        }
      }
    }
  }

  fun createWifiLock(tag: String): StreamWifiLock = StreamWifiLock(appContext, tag)

  private val _activeEncoderFallbackReason = MutableStateFlow("")
  val activeEncoderFallbackReason: StateFlow<String> = _activeEncoderFallbackReason.asStateFlow()

  private val _activeDecoderFallbackReason = MutableStateFlow("")
  val activeDecoderFallbackReason: StateFlow<String> = _activeDecoderFallbackReason.asStateFlow()

  val eglBase: EglBase by lazy { EglBase.create() }

  val h264Capabilities: DeviceH264Capabilities by lazy {
    AndroidStreamingCapabilityInspector.inspectH264Capabilities()
  }

  private val hwEncoderFactory: HardwareVideoEncoderFactory by lazy {
    HardwareVideoEncoderFactory(
      eglBase.eglBaseContext,
      /* enableIntelVp8Encoder = */ false,
      /* enableH264HighProfile = */ Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
    )
  }

  private val hwDecoderFactory: HardwareVideoDecoderFactory by lazy {
    HardwareVideoDecoderFactory(eglBase.eglBaseContext)
  }

  val hardwareSupport: HardwareCodecSupport by lazy {
    runCatching {
      val hwEnc = hwEncoderFactory.supportedCodecs.map { it.name }.distinct()
      val hwDec = hwDecoderFactory.supportedCodecs.map { it.name }.distinct()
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
    val encoderFactory = HardwareFirstVideoEncoderFactory(
      hardwareFactory = hwEncoderFactory,
      softwareFactory = SoftwareVideoEncoderFactory(),
      onFallback = { reason ->
        _activeEncoderFallbackReason.value = reason
        if (reason.isNotBlank()) Log.w(TAG, "Encoder fallback: $reason")
      },
      api28RejectedHwEncoderName = resolveApi28RejectedEncoderName(h264Capabilities.encoder),
    )
    val decoderFactory = HardwareFirstVideoDecoderFactory(
      hardwareFactory = hwDecoderFactory,
      softwareFactory = SoftwareVideoDecoderFactory(),
      onFallback = { reason ->
        _activeDecoderFallbackReason.value = reason
        if (reason.isNotBlank()) Log.w(TAG, "Decoder fallback: $reason")
      },
    )
    PeerConnectionFactory.builder()
      .setVideoEncoderFactory(encoderFactory)
      .setVideoDecoderFactory(decoderFactory)
      .createPeerConnectionFactory()
  }

  private fun resolveApi28RejectedEncoderName(enc: H264CodecCapabilities?): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return null
    if (enc == null || !enc.isHardware) return null
    return enc.codecName.takeUnless { AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28(it) }
  }

  private class HardwareFirstVideoEncoderFactory(
    private val hardwareFactory: VideoEncoderFactory,
    private val softwareFactory: VideoEncoderFactory,
    private val onFallback: (String) -> Unit,
    private val api28RejectedHwEncoderName: String? = null,
  ) : VideoEncoderFactory {
    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
      val hwEncoder = runCatching { hardwareFactory.createEncoder(info) }.getOrNull()
      if (hwEncoder != null) {
        onFallback("")
        return hwEncoder
      }
      val swEncoder = runCatching { softwareFactory.createEncoder(info) }.getOrNull()
      if (swEncoder != null) {
        val reason = if (info.name.equals("H264", ignoreCase = true) && api28RejectedHwEncoderName != null) {
          "SW-кодировщик: WebRTC на Android ${Build.VERSION.RELEASE} отклоняет $api28RejectedHwEncoderName (разрешены только OMX.qcom/OMX.Exynos)"
        } else {
          "Аппаратный кодировщик ${info.name} недоступен — активен программный (SW)"
        }
        onFallback(reason)
      }
      return swEncoder
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
      val hw = runCatching { hardwareFactory.supportedCodecs }.getOrDefault(emptyArray())
      val sw = runCatching { softwareFactory.supportedCodecs }.getOrDefault(emptyArray())
      val seen = LinkedHashMap<String, VideoCodecInfo>()
      // Keep hardware codecs first so SDP negotiation always prioritizes HW H.264.
      hw.forEach { codec ->
        seen.putIfAbsent("${codec.name}:${codec.params["profile-level-id"].orEmpty()}", codec)
      }
      sw.forEach { codec ->
        seen.putIfAbsent("${codec.name}:${codec.params["profile-level-id"].orEmpty()}", codec)
      }
      return seen.values.toTypedArray()
    }
  }

  private class HardwareFirstVideoDecoderFactory(
    private val hardwareFactory: VideoDecoderFactory,
    private val softwareFactory: VideoDecoderFactory,
    private val onFallback: (String) -> Unit,
  ) : VideoDecoderFactory {
    override fun createDecoder(codecType: VideoCodecInfo): VideoDecoder? {
      val hwDecoder = runCatching { hardwareFactory.createDecoder(codecType) }.getOrNull()
      if (hwDecoder != null) {
        onFallback("")
        return hwDecoder
      }
      val swDecoder = runCatching { softwareFactory.createDecoder(codecType) }.getOrNull()
      if (swDecoder != null) {
        onFallback("Аппаратный декодер ${codecType.name} недоступен — активен программный (SW)")
      }
      return swDecoder
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
      val hw = runCatching { hardwareFactory.supportedCodecs }.getOrDefault(emptyArray())
      val sw = runCatching { softwareFactory.supportedCodecs }.getOrDefault(emptyArray())
      val seen = LinkedHashMap<String, VideoCodecInfo>()
      hw.forEach { codec ->
        seen.putIfAbsent("${codec.name}:${codec.params["profile-level-id"].orEmpty()}", codec)
      }
      sw.forEach { codec ->
        seen.putIfAbsent("${codec.name}:${codec.params["profile-level-id"].orEmpty()}", codec)
      }
      return seen.values.toTypedArray()
    }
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
      screencastMinBitrate = 500_000
      iceCheckMinInterval = if (lowLatencyMode) 40 else 100
      iceCheckIntervalStrongConnectivityMs = if (lowLatencyMode) 250 else 500
      keyType = PeerConnection.KeyType.ECDSA
    }
  }

  companion object {
    private const val TAG = "GameStationWebRTC"

    @Suppress("DEPRECATION")
    fun preferredWifiLockMode(sdkInt: Int): Int {
      return if (sdkInt >= Build.VERSION_CODES.Q) {
        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
      } else {
        WifiManager.WIFI_MODE_FULL_HIGH_PERF
      }
    }

    /**
     * Derives (minBps, startBps, maxBps) from resolution tier and adaptive flag instead of
     * a rigid maxBps/3 floor. Uses a gentler 60% start bitrate in low-latency mode to avoid
     * overflowing Wi-Fi or older Android 9 encoder queues on the initial IDR burst.
     */
    fun computeBitrateBoundsBps(cfg: StreamConfig): Triple<Int, Int, Int> {
      val maxBps = cfg.bitrateKbps.coerceIn(900, 20_000) * 1000
      val tierFloorBps = when (cfg.resolution) {
        StreamResolution.FWVGA_480P -> 500_000
        StreamResolution.QHD_528P -> 650_000
        StreamResolution.HD_720P -> 900_000
        StreamResolution.FHD_1080P -> 1_500_000
      }
      val minBps = if (cfg.adaptiveQuality) {
        tierFloorBps.coerceAtMost(maxBps / 2).coerceAtLeast(500_000)
      } else {
        ((maxBps * 2) / 3).coerceAtLeast(500_000)
      }
      val startPct = if (cfg.lowLatencyMode) 60 else 75
      val startBps = ((maxBps.toLong() * startPct) / 100L).toInt().coerceIn(minBps, maxBps)
      return Triple(minBps, startBps, maxBps)
    }

    /**
     * Clamps requested StreamConfig to the device's real MediaCodec H.264 encoder limits
     * and optionally to the physical display resolution so low-resolution TVs (e.g. 1280×720)
     * never waste GPU/CPU upscaling capture frames to 1080p.
     */
    fun clampToEncoderCapabilities(
      requested: StreamConfig,
      caps: H264CodecCapabilities?,
      physicalLongEdge: Int = 0,
      physicalShortEdge: Int = 0,
    ): Pair<StreamConfig, String> {
      var updated = requested
      val notes = mutableListOf<String>()

      if (physicalLongEdge > 0 && physicalShortEdge > 0 && updated.resolution == StreamResolution.FHD_1080P) {
        val displaySupports1080 = physicalLongEdge >= 1600 && physicalShortEdge >= 900
        if (!displaySupports1080) {
          updated = updated.copy(resolution = StreamResolution.HD_720P)
          notes.add("экран ${physicalLongEdge}×${physicalShortEdge} → без апскейла в 1080p (720p)")
        }
      }

      if (caps != null) {
        if (caps.maxWidth > 0 && caps.maxHeight > 0 && updated.resolution == StreamResolution.FHD_1080P) {
          val supports1080 = (caps.maxWidth >= 1920 && caps.maxHeight >= 1072) ||
            (caps.maxWidth >= 1072 && caps.maxHeight >= 1920)
          if (!supports1080) {
            updated = updated.copy(resolution = StreamResolution.HD_720P)
            notes.add("1080p не поддерживается HW кодером → 720p")
          }
        }

        val tierMaxFps = if (updated.resolution == StreamResolution.FHD_1080P) {
          caps.maxFpsAt1080p
        } else {
          caps.maxFpsAt720p
        }
        if (tierMaxFps in 15 until updated.fps) {
          val safeFps = if (tierMaxFps >= 30) 30 else tierMaxFps
          updated = updated.copy(fps = safeFps)
          notes.add("${requested.fps} FPS превышает лимит кодера → $safeFps FPS")
        }

        if (caps.maxBitrateKbps in 1000 until updated.bitrateKbps) {
          updated = updated.copy(bitrateKbps = caps.maxBitrateKbps)
          notes.add("битрейт ограничен HW кодером → ${caps.maxBitrateKbps / 1000.0} Мбит/с")
        }
      }

      return updated to notes.joinToString("; ")
    }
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

      val safeMaxKbps = targetBitrateKbps.coerceIn(900, 20_000)
      val safeMinKbps = minBitrateKbps.coerceIn(500, safeMaxKbps)
      val startPct = if (lowLatencyMode) 60 else 75
      val safeStartKbps = ((safeMaxKbps * startPct) / 100).coerceIn(safeMinKbps, safeMaxKbps)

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
        lower.contains("c2.hisi") ||
        lower.contains("c2.hisilicon") ||
        lower.contains("c2.amlogic") ||
        lower.contains("c2.rk") ||
        lower.contains("omx.qcom") ||
        lower.contains("omx.mtk") ||
        lower.contains("omx.exynos") ||
        lower.contains("omx.hisi") ||
        lower.contains("omx.hisilicon") ||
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
