package com.example.core.streaming

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import com.example.core.model.ModuleReadiness
import com.example.core.model.StreamStats
import kotlin.math.roundToInt

/**
 * Real MediaCodec video/avc capabilities queried from the device without hardcoded assumptions.
 */
data class H264CodecCapabilities(
  val codecName: String,
  val isHardware: Boolean,
  val maxWidth: Int,
  val maxHeight: Int,
  val maxFpsAt720p: Int,
  val maxFpsAt1080p: Int,
  val maxBitrateKbps: Int,
  val supportedProfiles: List<String>,
  val supportsSurfaceInput: Boolean = false,
) {
  fun supportsFpsFor(width: Int, height: Int, fps: Int): Boolean {
    if (width <= 0 || height <= 0 || fps <= 0) return true
    val maxForTier = if (maxOf(width, height) > 1400 || minOf(width, height) > 800) {
      maxFpsAt1080p
    } else {
      maxFpsAt720p
    }
    return maxForTier <= 0 || fps <= maxForTier
  }

  fun maxProfileSummary(): String {
    val tier = when {
      maxWidth > 0 && maxHeight > 0 && maxFpsAt1080p > 0 -> "${maxWidth}×${maxHeight} (1080p@${maxFpsAt1080p})"
      maxWidth > 0 && maxHeight > 0 && maxFpsAt720p > 0 -> "${maxWidth}×${maxHeight} (720p@${maxFpsAt720p})"
      maxWidth > 0 && maxHeight > 0 -> "${maxWidth}×${maxHeight}"
      else -> "Неизвестно"
    }
    val profiles = if (supportedProfiles.isNotEmpty()) " • ${supportedProfiles.joinToString("/")}" else ""
    val surface = if (supportsSurfaceInput) " • Surface" else ""
    return "$tier$profiles$surface"
  }
}

data class DeviceH264Capabilities(
  val encoder: H264CodecCapabilities?,
  val decoder: H264CodecCapabilities?,
  val availableEncoderNames: List<String> = emptyList(),
  val availableDecoderNames: List<String> = emptyList(),
)

/**
 * Contract for WebRTC video streaming module.
 * Inspects real device MediaCodec H.264 hardware/software capabilities and reports live state.
 */
interface StreamingEngineContract {
  fun inspectReadiness(
    isStreaming: Boolean = false,
    statusOverride: String? = null,
    liveStats: StreamStats? = null,
  ): ModuleReadiness
}

class AndroidStreamingCapabilityInspector : StreamingEngineContract {
  override fun inspectReadiness(
    isStreaming: Boolean,
    statusOverride: String?,
    liveStats: StreamStats?,
  ): ModuleReadiness {
    val caps = inspectH264Capabilities()
    val enc = caps.encoder
    val dec = caps.decoder

    val codecSummary = buildString {
      if (isStreaming && liveStats != null && liveStats.codecName.isNotBlank()) {
        val hwTag = when (liveStats.isHardwareCodec) {
          true -> "HW"
          false -> "SW"
          null -> "Auto"
        }
        append("Активен: $hwTag (${liveStats.codecName})")
      } else {
        append(
          when {
            enc != null && enc.isHardware -> "H.264 HW Enc (${enc.codecName.take(22)} • ${enc.maxProfileSummary()})"
            enc != null -> "H.264 SW Enc (${enc.codecName.take(22)})"
            else -> "H.264 Enc: —"
          },
        )
        append(" • ")
        append(
          when {
            dec != null && dec.isHardware -> "H.264 HW Dec (${dec.codecName.take(22)} • ${dec.maxProfileSummary()})"
            dec != null -> "H.264 SW Dec (${dec.codecName.take(22)})"
            else -> "H.264 Dec: —"
          },
        )
      }
    }

    return ModuleReadiness(
      id = "streaming",
      title = "Streaming (WebRTC H.264 Low-Latency)",
      statusText = statusOverride ?: if (isStreaming) "Видеопоток активен" else "Готов к трансляции",
      detail = "LAN WebRTC H.264 (UDP, адаптивный битрейт). $codecSummary",
      isActive = isStreaming,
      isSupportedOnDevice = enc != null || dec != null,
    )
  }

  companion object {
    private const val TAG = "GameStationCodec"

    /**
     * Reflects io.getstream:stream-webrtc-android:1.3.10 HardwareVideoEncoderFactory allowlist
     * on Android API < 29 (Android 9 TV boxes such as HiSilicon Hi3751V350).
     */
    fun isAcceptedByWebRtcHwEncoderOnApi28(codecName: String): Boolean {
      return codecName.startsWith("OMX.qcom.") || codecName.startsWith("OMX.Exynos.")
    }

    fun inspectH264Capabilities(): DeviceH264Capabilities {
      val codecs = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
      }.getOrDefault(emptyList())

      val avcEncoders = codecs.filter {
        it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) }
      }
      val avcDecoders = codecs.filter {
        !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) }
      }

      val chosenEnc = avcEncoders.firstOrNull { isHardwareAcceleratedCompat(it) }
        ?: avcEncoders.firstOrNull()
      val chosenDec = avcDecoders.firstOrNull { isHardwareAcceleratedCompat(it) }
        ?: avcDecoders.firstOrNull()

      runCatching {
        val encNames = avcEncoders.joinToString { "${it.name}(hw=${isHardwareAcceleratedCompat(it)})" }
        val decNames = avcDecoders.joinToString { "${it.name}(hw=${isHardwareAcceleratedCompat(it)})" }
        Log.i(TAG, "AVC encoders: [$encNames] | AVC decoders: [$decNames] | sdk=${Build.VERSION.SDK_INT}")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
          chosenEnc != null &&
          isHardwareAcceleratedCompat(chosenEnc) &&
          !isAcceptedByWebRtcHwEncoderOnApi28(chosenEnc.name)
        ) {
          Log.w(
            TAG,
            "WebRTC HardwareVideoEncoderFactory on API ${Build.VERSION.SDK_INT} rejects ${chosenEnc.name} " +
              "(allows only OMX.qcom./OMX.Exynos.); software encoding fallback is expected.",
          )
        }
      }

      return DeviceH264Capabilities(
        encoder = chosenEnc?.let(::extractCapabilities),
        decoder = chosenDec?.let(::extractCapabilities),
        availableEncoderNames = avcEncoders.map { it.name },
        availableDecoderNames = avcDecoders.map { it.name },
      )
    }

    private fun extractCapabilities(info: MediaCodecInfo): H264CodecCapabilities {
      val isHw = isHardwareAcceleratedCompat(info)
      val caps = runCatching { info.getCapabilitiesForType("video/avc") }.getOrNull()
      val videoCaps = caps?.videoCapabilities

      val maxW = runCatching { videoCaps?.supportedWidths?.upper ?: 0 }.getOrDefault(0)
      val maxH = runCatching { videoCaps?.supportedHeights?.upper ?: 0 }.getOrDefault(0)
      val maxBitrateKbps = runCatching {
        val upperBps = videoCaps?.bitrateRange?.upper ?: 0
        if (upperBps > 0) (upperBps / 1000).coerceAtLeast(1000) else 0
      }.getOrDefault(0)

      val maxFps720 = safeSupportedFps(videoCaps, 1280, 720)
      val maxFps1080 = safeSupportedFps(videoCaps, 1920, 1080)

      val supportsSurface = runCatching {
        caps?.colorFormats?.any { it == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface } == true
      }.getOrDefault(false)

      val profileNames = buildList {
        val profiles = caps?.profileLevels?.map { it.profile }?.distinct().orEmpty()
        if (profiles.any { it == MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline }) add("CB")
        if (profiles.any { it == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline }) add("B")
        if (profiles.any { it == MediaCodecInfo.CodecProfileLevel.AVCProfileMain }) add("M")
        if (profiles.any { it == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh }) add("H")
        if (profiles.any { it == MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh }) add("CH")
      }

      return H264CodecCapabilities(
        codecName = info.name,
        isHardware = isHw,
        maxWidth = maxW,
        maxHeight = maxH,
        maxFpsAt720p = maxFps720,
        maxFpsAt1080p = maxFps1080,
        maxBitrateKbps = maxBitrateKbps,
        supportedProfiles = profileNames,
        supportsSurfaceInput = supportsSurface,
      )
    }

    private fun safeSupportedFps(
      videoCaps: MediaCodecInfo.VideoCapabilities?,
      width: Int,
      height: Int,
    ): Int {
      if (videoCaps == null) return 0
      return runCatching {
        val supported = videoCaps.isSizeSupported(width, height) || videoCaps.isSizeSupported(height, width)
        if (!supported) {
          0
        } else {
          val w = if (videoCaps.isSizeSupported(width, height)) width else height
          val h = if (w == width) height else width
          videoCaps.getSupportedFrameRatesFor(w, h).upper.roundToInt().coerceIn(0, 240)
        }
      }.getOrDefault(0)
    }

    fun isHardwareAcceleratedCompat(info: MediaCodecInfo): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        info.isHardwareAccelerated
      } else {
        val name = info.name.lowercase()
        !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
      }
    }
  }
}
