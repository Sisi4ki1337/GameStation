package com.example.core.streaming

import android.media.MediaCodecList
import android.os.Build
import com.example.core.model.ModuleReadiness

/**
 * Contract for WebRTC video streaming module.
 * Inspects real device MediaCodec H.264 hardware/software capabilities and reports live state.
 */
interface StreamingEngineContract {
  fun inspectReadiness(isStreaming: Boolean = false, statusOverride: String? = null): ModuleReadiness
}

class AndroidStreamingCapabilityInspector : StreamingEngineContract {
  override fun inspectReadiness(
    isStreaming: Boolean,
    statusOverride: String?,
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

    val hasHwEncoder = avcEncoders.any { isHardwareAcceleratedCompat(it) }
    val hasHwDecoder = avcDecoders.any { isHardwareAcceleratedCompat(it) }

    val codecSummary = buildString {
      append(if (hasHwEncoder) "H.264 HW Enc" else if (avcEncoders.isNotEmpty()) "H.264 SW Enc" else "H.264 Enc: —")
      append(" • ")
      append(if (hasHwDecoder) "H.264 HW Dec" else if (avcDecoders.isNotEmpty()) "H.264 SW Dec" else "H.264 Dec: —")
      append(" • Звук: следующий этап")
    }

    return ModuleReadiness(
      id = "streaming",
      title = "Streaming (WebRTC H.264)",
      statusText = statusOverride ?: if (isStreaming) "Видеопоток активен" else "Готов к трансляции",
      detail = "MediaProjection + WebRTC H.264 по локальной сети. $codecSummary",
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
