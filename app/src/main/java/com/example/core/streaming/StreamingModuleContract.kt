package com.example.core.streaming

import android.media.MediaCodecList
import android.os.Build
import com.example.core.model.ModuleReadiness
import com.example.core.model.StreamStats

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
    val codecs = runCatching {
      MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
    }.getOrDefault(emptyList())

    val avcEncoders = codecs.filter {
      it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) }
    }
    val avcDecoders = codecs.filter {
      !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) }
    }

    val hwEncoder = avcEncoders.firstOrNull { isHardwareAcceleratedCompat(it) }
    val hwDecoder = avcDecoders.firstOrNull { isHardwareAcceleratedCompat(it) }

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
          if (hwEncoder != null) {
            "H.264 HW Enc (${hwEncoder.name.take(24)})"
          } else if (avcEncoders.isNotEmpty()) {
            "H.264 SW Enc"
          } else {
            "H.264 Enc: —"
          },
        )
        append(" • ")
        append(
          if (hwDecoder != null) {
            "H.264 HW Dec (${hwDecoder.name.take(24)})"
          } else if (avcDecoders.isNotEmpty()) {
            "H.264 SW Dec"
          } else {
            "H.264 Dec: —"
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
      isSupportedOnDevice = avcEncoders.isNotEmpty() || avcDecoders.isNotEmpty(),
    )
  }

  private fun isHardwareAcceleratedCompat(info: android.media.MediaCodecInfo): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      info.isHardwareAccelerated
    } else {
      val name = info.name.lowercase()
      !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
    }
  }
}
