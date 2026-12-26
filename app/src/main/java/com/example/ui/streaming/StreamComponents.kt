package com.example.ui.streaming

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.core.input.TouchMappingProfile
import com.example.core.model.InputDeviceStatus
import com.example.core.model.MouseMode
import com.example.core.model.RemoteHostInputStatus
import com.example.core.model.StreamBottleneck
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.model.StreamStats
import com.example.ui.input.TouchMappingOverlayPreview
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamSettingsControls(
  config: StreamConfig,
  onResolutionChange: (StreamResolution) -> Unit,
  onFpsChange: (Int) -> Unit,
  onBitrateChange: (Int) -> Unit,
  onLowLatencyChange: (Boolean) -> Unit = {},
  onAdaptiveQualityChange: (Boolean) -> Unit = {},
  accentColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Tune,
        contentDescription = null,
        tint = accentColor,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = "Параметры видеопотока",
        style = MaterialTheme.typography.labelLarge,
        color = TextPrimary,
      )
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      StreamResolution.entries.filter { it.userSelectable }.forEach { res ->
        val selected = config.resolution == res
        FilterChip(
          selected = selected,
          onClick = { onResolutionChange(res) },
          label = { Text(res.label, style = MaterialTheme.typography.labelLarge) },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor.copy(alpha = 0.2f),
            selectedLabelColor = accentColor,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = OutlineSubtle,
            selectedBorderColor = accentColor,
          ),
          modifier = Modifier.testTag("stream_res_${res.label}"),
        )
      }

      listOf(30, 60).forEach { fps ->
        val selected = config.fps == fps
        FilterChip(
          selected = selected,
          onClick = { onFpsChange(fps) },
          label = { Text("$fps FPS", style = MaterialTheme.typography.labelLarge) },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor.copy(alpha = 0.2f),
            selectedLabelColor = accentColor,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = OutlineSubtle,
            selectedBorderColor = accentColor,
          ),
          modifier = Modifier.testTag("stream_fps_$fps"),
        )
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      listOf(2000, 3000, 4000, 6000, 8000, 12000).forEach { kbps ->
        val selected = config.bitrateKbps == kbps
        val label = "${kbps / 1000} Мбит/с"
        FilterChip(
          selected = selected,
          onClick = { onBitrateChange(kbps) },
          label = { Text(label, style = MaterialTheme.typography.labelMedium) },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor.copy(alpha = 0.2f),
            selectedLabelColor = accentColor,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = OutlineSubtle,
            selectedBorderColor = accentColor,
          ),
          modifier = Modifier.testTag("stream_bitrate_$kbps"),
        )
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      FilterChip(
        selected = config.lowLatencyMode,
        onClick = { onLowLatencyChange(!config.lowLatencyMode) },
        leadingIcon = {
          Icon(
            imageVector = Icons.Default.Speed,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
        },
        label = { Text("Низкая задержка", style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
          selectedContainerColor = EmeraldContainer,
          selectedLabelColor = EmeraldPulse,
          containerColor = ObsidianSurfaceHigh,
          labelColor = TextSecondary,
        ),
        border = FilterChipDefaults.filterChipBorder(
          enabled = true,
          selected = config.lowLatencyMode,
          borderColor = OutlineSubtle,
          selectedBorderColor = EmeraldPulse,
        ),
        modifier = Modifier.testTag("stream_low_latency_toggle"),
      )

      FilterChip(
        selected = config.adaptiveQuality,
        onClick = { onAdaptiveQualityChange(!config.adaptiveQuality) },
        label = { Text("Адаптивный битрейт", style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
          selectedContainerColor = accentColor.copy(alpha = 0.2f),
          selectedLabelColor = accentColor,
          containerColor = ObsidianSurfaceHigh,
          labelColor = TextSecondary,
        ),
        border = FilterChipDefaults.filterChipBorder(
          enabled = true,
          selected = config.adaptiveQuality,
          borderColor = OutlineSubtle,
          selectedBorderColor = accentColor,
        ),
        modifier = Modifier.testTag("stream_adaptive_toggle"),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamTelemetryBadges(
  stats: StreamStats,
  statusText: String,
  isActive: Boolean,
  fallbackWsRttMs: Long? = null,
  modifier: Modifier = Modifier,
) {
  val statusBg = if (isActive) EmeraldContainer else ObsidianSurfaceHigh
  val statusFg = if (isActive) EmeraldPulse else AmberWarn
  val effectiveRtt = stats.rttMs ?: fallbackWsRttMs
  val rttLabel = effectiveRtt?.let { "RTT: $it мс" } ?: "RTT: —"
  val lossLabel = if (stats.packetsLost > 0L || stats.packetLossPercent > 0.0) {
    String.format("Потери: %.1f%% (%d)", stats.packetLossPercent, stats.packetsLost)
  } else {
    "Потери: 0%"
  }

  val codecLabel = if (stats.codecName.isNotBlank()) {
    val hwPrefix = when (stats.isHardwareCodec) {
      true -> "HW"
      false -> "SW"
      null -> "Codec"
    }
    val mimePart = if (stats.codecMimeType.isNotBlank() &&
      !stats.codecName.contains(stats.codecMimeType, ignoreCase = true)
    ) {
      " (${stats.codecMimeType})"
    } else {
      ""
    }
    "$hwPrefix: ${stats.codecName.take(20)}$mimePart"
  } else {
    null
  }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      StatChip(label = statusText, textColor = statusFg, containerColor = statusBg)
      if (stats.width > 0 && stats.height > 0) {
        StatChip(
          label = "${stats.width}×${stats.height}",
          textColor = TextPrimary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      StatChip(
        label = "${stats.fps} FPS",
        textColor = ElectricCyan,
        containerColor = ElectricCyanContainer,
      )
      if (stats.captureFps > 0 && stats.captureFps != stats.encodeFps) {
        StatChip(
          label = "Захват: ${stats.captureFps} FPS",
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.encodeFps > 0) {
        StatChip(
          label = "Кодер: ${stats.encodeFps} FPS",
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.decodeFps > 0) {
        StatChip(
          label = "Декод: ${stats.decodeFps} FPS",
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.renderedFps > 0) {
        StatChip(
          label = "Рендер: ${stats.renderedFps} FPS",
          textColor = if (stats.fps >= 12 && stats.renderedFps < stats.fps - 6) AmberWarn else EmeraldPulse,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      val bitrateText = if (stats.targetBitrateKbps > 0) {
        "${formatBitrate(stats.bitrateKbps)} / ${formatBitrate(stats.targetBitrateKbps)}"
      } else {
        formatBitrate(stats.bitrateKbps)
      }
      StatChip(
        label = bitrateText,
        textColor = TextPrimary,
        containerColor = ObsidianSurfaceHigh,
      )
      if (stats.availableBitrateKbps > 0) {
        StatChip(
          label = "Канал: ${formatBitrate(stats.availableBitrateKbps)}",
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      StatChip(
        label = rttLabel,
        textColor = when {
          effectiveRtt == null -> TextSecondary
          effectiveRtt <= 25L -> EmeraldPulse
          effectiveRtt <= 65L -> AmberWarn
          else -> CrimsonError
        },
        containerColor = ObsidianSurfaceHigh,
      )
      StatChip(
        label = lossLabel,
        textColor = if (stats.packetLossPercent > 2.0) CrimsonError else TextSecondary,
        containerColor = ObsidianSurfaceHigh,
      )
      if (stats.jitterMs != null) {
        StatChip(
          label = String.format("Jitter: %.1f мс", stats.jitterMs),
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.processingTimeMs != null) {
        StatChip(
          label = String.format("Кодек: %.1f мс", stats.processingTimeMs),
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.frameSendDelayMs != null) {
        StatChip(
          label = String.format("Очередь: %.1f мс", stats.frameSendDelayMs),
          textColor = if (stats.frameSendDelayMs > 30.0) AmberWarn else TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.jitterBufferDelayMs != null) {
        StatChip(
          label = String.format("Буфер: %.1f мс", stats.jitterBufferDelayMs),
          textColor = if (stats.jitterBufferDelayMs > 60.0) AmberWarn else TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.framesDropped > 0L) {
        StatChip(
          label = "Дропы: ${stats.framesDropped}",
          textColor = AmberWarn,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.freezeCount > 0L) {
        StatChip(
          label = "Фризы: ${stats.freezeCount} (${stats.freezeDurationMs} мс)",
          textColor = CrimsonError,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.nackCount > 0L || stats.pliCount > 0L) {
        StatChip(
          label = "NACK:${stats.nackCount} PLI:${stats.pliCount}",
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (codecLabel != null) {
        StatChip(
          label = codecLabel,
          textColor = when (stats.isHardwareCodec) {
            true -> EmeraldPulse
            false -> AmberWarn
            null -> TextSecondary
          },
          containerColor = ObsidianSurfaceHigh,
        )
      }
      val iceText = if (stats.candidateType.isNotBlank()) {
        "ICE: ${stats.iceState} (${stats.candidateType})"
      } else {
        "ICE: ${stats.iceState}"
      }
      StatChip(
        label = iceText,
        textColor = if (stats.iceState == "CONNECTED" || stats.iceState == "COMPLETED") EmeraldPulse else TextSecondary,
        containerColor = ObsidianSurfaceHigh,
      )
    }

    if (stats.bottleneck != StreamBottleneck.NONE) {
      val detailSuffix = if (stats.bottleneckDetail.isNotBlank()) " (${stats.bottleneckDetail})" else ""
      Text(
        text = "Узкое место: ${stats.bottleneck.label}$detailSuffix",
        style = MaterialTheme.typography.labelSmall,
        color = if (stats.bottleneck == StreamBottleneck.NETWORK || stats.bottleneck == StreamBottleneck.CLIENT_DECODE) {
          CrimsonError
        } else {
          AmberWarn
        },
        modifier = Modifier.testTag("stream_bottleneck_label"),
      )
    }
    if (stats.videoScalingMismatch) {
      Text(
        text = "Масштабирование/выравнивание кадра не оптимально (${stats.width}×${stats.height}, смен: ${stats.renderResolutionChanges}). Попробуйте переключить HW/GPU Scaler.",
        style = MaterialTheme.typography.labelSmall,
        color = AmberWarn,
      )
    }
    if (stats.qualityLimitationReason.isNotBlank() &&
      !stats.qualityLimitationReason.equals("none", ignoreCase = true)
    ) {
      Text(
        text = "Ограничение кодера: ${stats.qualityLimitationReason}",
        style = MaterialTheme.typography.labelSmall,
        color = AmberWarn,
      )
    }
    if (stats.codecFallbackWarning.isNotBlank()) {
      Text(
        text = stats.codecFallbackWarning,
        style = MaterialTheme.typography.labelSmall,
        color = CrimsonError,
        modifier = Modifier.testTag("stream_codec_fallback_warning"),
      )
    }
    if (stats.adaptiveNote.isNotBlank()) {
      Text(
        text = stats.adaptiveNote,
        style = MaterialTheme.typography.labelSmall,
        color = AmberWarn,
      )
    }
  }
}

@Composable
private fun StatChip(
  label: String,
  textColor: Color,
  containerColor: Color,
) {
  Surface(
    color = containerColor,
    shape = RoundedCornerShape(6.dp),
    border = BorderStroke(1.dp, OutlineSubtle),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = textColor,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

private class RemoteInputSurfaceContainer(context: Context) : FrameLayout(context) {
  var onMotionEvent: ((MotionEvent, Int, Int) -> Boolean)? = null
  var onKeyDispatch: ((KeyEvent) -> Boolean)? = null
  var onSystemPointerCaptureChanged: ((Boolean) -> Unit)? = null
  var onWindowFocusLost: (() -> Unit)? = null
  var wantPointerCapture: Boolean = false
  var enableInputCapture: Boolean = false
  var shouldHideCursor: Boolean = false
  var renderer: SurfaceViewRenderer? = null
  var lastHwScalerEnabled: Boolean? = null
  var lastCaptureEpochHandled: Int = 0
  var lastReleaseEpochHandled: Int = 0
  private var lastCursorHiddenApplied: Boolean? = null
  private var lastVideoW: Int = 0
  private var lastVideoH: Int = 0
  private var pendingCaptureRunnable: Runnable? = null

  init {
    isFocusable = true
    isFocusableInTouchMode = true
    descendantFocusability = FOCUS_BEFORE_DESCENDANTS
  }

  fun cancelPendingCaptureRequest() {
    pendingCaptureRunnable?.let { removeCallbacks(it) }
    pendingCaptureRunnable = null
  }

  fun applyCursorVisibility(hidden: Boolean, force: Boolean = false) {
    shouldHideCursor = hidden
    if (!force && lastCursorHiddenApplied == hidden) return
    lastCursorHiddenApplied = hidden
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      val icon = if (hidden) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
      } else {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
      }
      pointerIcon = icon
      renderer?.pointerIcon = icon
      runCatching {
        Log.d(
          "GameStationInput",
          "surfaceCursorApplied | cursorVisible=${!hidden} | pointerCaptured=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) hasPointerCapture() else false} | wantCapture=$wantPointerCapture | touchInputEnabled=$enableInputCapture",
        )
      }
    }
  }

  fun requestUserPointerCapture() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    cancelPendingCaptureRequest()
    val task = Runnable {
      pendingCaptureRunnable = null
      if (!isAttachedToWindow || !enableInputCapture || !wantPointerCapture) return@Runnable
      if (hasWindowFocus()) {
        requestFocus()
        if (!hasPointerCapture()) {
          runCatching { requestPointerCapture() }
        }
      }
    }
    pendingCaptureRunnable = task
    post(task)
  }

  fun forceReleaseSystemPointerCapture() {
    cancelPendingCaptureRequest()
    wantPointerCapture = false
    applyCursorVisibility(hidden = false, force = true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      runCatching {
        // Release from container, child renderer, or whichever focused view holds OS capture.
        if (hasPointerCapture()) {
          releasePointerCapture()
        }
        renderer?.let { r ->
          if (r.hasPointerCapture()) r.releasePointerCapture()
        }
        findFocus()?.let { focused ->
          if (focused.hasPointerCapture()) focused.releasePointerCapture()
        }
      }
      runCatching {
        Log.d(
          "GameStationInput",
          "surfaceForceRelease | pointerCaptured=${hasPointerCapture()} | cursorVisible=true | touchInputEnabled=$enableInputCapture",
        )
      }
    }
  }

  fun notifyVideoResolution(displayW: Int, displayH: Int, callback: ((Int, Int, Int, Int) -> Unit)?) {
    val changed = displayW > 0 && displayH > 0 && (displayW != lastVideoW || displayH != lastVideoH)
    if (changed) {
      lastVideoW = displayW
      lastVideoH = displayH
      post {
        requestLayout()
        callback?.invoke(displayW, displayH, width, height)
      }
    }
  }

  override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      if (enableInputCapture && shouldHideCursor) {
        return PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
      }
      return PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
    }
    return super.onResolvePointerIcon(event, pointerIndex)
  }

  override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
    // Intercept mouse button/hover/scroll before Compose or parent FrameLayout can consume BUTTON_TERTIARY (Android 14-16).
    val isMouseAction = event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS ||
      event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE ||
      event.actionMasked == MotionEvent.ACTION_SCROLL ||
      event.actionMasked == MotionEvent.ACTION_HOVER_MOVE
    if (isMouseAction && onMotionEvent != null) {
      if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && !hasFocus()) {
        requestFocus()
      }
      if (onMotionEvent?.invoke(event, width, height) == true) {
        return true
      }
    }
    return super.dispatchGenericMotionEvent(event)
  }

  override fun onGenericMotionEvent(event: MotionEvent): Boolean {
    if (onMotionEvent?.invoke(event, width, height) == true) {
      return true
    }
    return super.onGenericMotionEvent(event)
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
      requestFocus()
    }
    if (onMotionEvent?.invoke(event, width, height) == true) {
      return true
    }
    return super.onTouchEvent(event)
  }

  override fun onCapturedPointerEvent(event: MotionEvent): Boolean {
    if (onMotionEvent?.invoke(event, width, height) == true) {
      return true
    }
    return super.onCapturedPointerEvent(event)
  }

  override fun onPointerCaptureChange(hasCapture: Boolean) {
    super.onPointerCaptureChange(hasCapture)
    if (hasCapture && !wantPointerCapture) {
      // Never remain captured if user did not request / already released capture.
      forceReleaseSystemPointerCapture()
      onSystemPointerCaptureChanged?.invoke(false)
      return
    }
    applyCursorVisibility(hidden = hasCapture && shouldHideCursor, force = true)
    onSystemPointerCaptureChanged?.invoke(hasCapture)
  }

  override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
    super.onWindowFocusChanged(hasWindowFocus)
    if (!hasWindowFocus) {
      cancelPendingCaptureRequest()
      applyCursorVisibility(hidden = false, force = true)
      onWindowFocusLost?.invoke()
    }
    // Never auto re-capture on focus regain without an explicit user capture command.
  }

  override fun onDetachedFromWindow() {
    cancelPendingCaptureRequest()
    applyCursorVisibility(hidden = false, force = true)
    super.onDetachedFromWindow()
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (onKeyDispatch?.invoke(event) == true) {
      return true
    }
    return super.dispatchKeyEvent(event)
  }
}

@Composable
fun WebRtcVideoSurface(
  videoTrack: VideoTrack?,
  eglContext: EglBase.Context,
  modifier: Modifier = Modifier,
  enableInputCapture: Boolean = false,
  pointerCaptureEnabled: Boolean = false,
  hideCursor: Boolean = pointerCaptureEnabled,
  captureRequestEpoch: Int = 0,
  releaseRequestEpoch: Int = 0,
  hardwareScalerEnabled: Boolean = true,
  onRenderResolutionChanged: ((videoW: Int, videoH: Int, viewW: Int, viewH: Int) -> Unit)? = null,
  onMotionEvent: ((MotionEvent, Int, Int) -> Boolean)? = null,
  onKeyEvent: ((KeyEvent) -> Boolean)? = null,
  onSystemPointerCaptureChanged: ((Boolean) -> Unit)? = null,
  onWindowFocusLost: (() -> Unit)? = null,
) {
  val containerRef = remember { mutableStateOf<RemoteInputSurfaceContainer?>(null) }

  DisposableEffect(videoTrack, containerRef.value) {
    val renderer = containerRef.value?.renderer
    if (renderer != null && videoTrack != null) {
      runCatching { videoTrack.addSink(renderer) }
    }
    onDispose {
      if (renderer != null && videoTrack != null) {
        runCatching { videoTrack.removeSink(renderer) }
      }
    }
  }

  DisposableEffect(
    pointerCaptureEnabled,
    enableInputCapture,
    hideCursor,
    captureRequestEpoch,
    releaseRequestEpoch,
    containerRef.value,
  ) {
    val view = containerRef.value
    if (view != null) {
      view.enableInputCapture = enableInputCapture
      view.wantPointerCapture = enableInputCapture && pointerCaptureEnabled
      val targetHidden = enableInputCapture && hideCursor
      if (releaseRequestEpoch != view.lastReleaseEpochHandled || !enableInputCapture || !pointerCaptureEnabled) {
        view.lastReleaseEpochHandled = releaseRequestEpoch
        view.cancelPendingCaptureRequest()
        if (!pointerCaptureEnabled || !enableInputCapture) {
          view.forceReleaseSystemPointerCapture()
        }
        view.applyCursorVisibility(hidden = targetHidden, force = true)
      } else {
        view.applyCursorVisibility(hidden = targetHidden)
      }
      if (enableInputCapture && pointerCaptureEnabled && captureRequestEpoch != view.lastCaptureEpochHandled) {
        view.lastCaptureEpochHandled = captureRequestEpoch
        view.requestUserPointerCapture()
      }
    }
    onDispose {
      // Do not auto re-capture on disposal; force-release only when leaving composition or turning off capture
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      containerRef.value?.let { view ->
        view.forceReleaseSystemPointerCapture()
        view.renderer?.let { renderer ->
          runCatching { renderer.release() }
        }
      }
      containerRef.value = null
    }
  }

  AndroidView(
    factory = { ctx ->
      lateinit var container: RemoteInputSurfaceContainer
      val surfaceRenderer = SurfaceViewRenderer(ctx).apply {
        init(
          eglContext,
          object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() = Unit

            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
              val isRotated = rotation == 90 || rotation == 270
              val displayW = if (isRotated) videoHeight else videoWidth
              val displayH = if (isRotated) videoWidth else videoHeight
              container.notifyVideoResolution(displayW, displayH, onRenderResolutionChanged)
            }
          },
        )
        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        setEnableHardwareScaler(hardwareScalerEnabled)
        disableFpsReduction()
        setMirror(false)
        // Keep SurfaceView on the dedicated HWC overlay plane to avoid extra GPU alpha blending/tearing
        setZOrderOnTop(false)
        setZOrderMediaOverlay(false)
      }
      container = RemoteInputSurfaceContainer(ctx).apply {
        renderer = surfaceRenderer
        lastHwScalerEnabled = hardwareScalerEnabled
        lastCaptureEpochHandled = captureRequestEpoch
        lastReleaseEpochHandled = releaseRequestEpoch
        addView(
          surfaceRenderer,
          FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
          ),
        )
        this.enableInputCapture = enableInputCapture
        this.wantPointerCapture = enableInputCapture && pointerCaptureEnabled
        this.onMotionEvent = if (enableInputCapture) onMotionEvent else null
        this.onKeyDispatch = if (enableInputCapture) onKeyEvent else null
        this.onSystemPointerCaptureChanged = onSystemPointerCaptureChanged
        this.onWindowFocusLost = onWindowFocusLost
        applyCursorVisibility(hidden = enableInputCapture && hideCursor, force = true)
        if (enableInputCapture) {
          requestFocus()
        }
        containerRef.value = this
      }
      container
    },
    update = { container ->
      container.enableInputCapture = enableInputCapture
      container.wantPointerCapture = enableInputCapture && pointerCaptureEnabled
      container.onMotionEvent = if (enableInputCapture) onMotionEvent else null
      container.onKeyDispatch = if (enableInputCapture) onKeyEvent else null
      container.onSystemPointerCaptureChanged = onSystemPointerCaptureChanged
      container.onWindowFocusLost = onWindowFocusLost
      if (container.lastHwScalerEnabled != hardwareScalerEnabled) {
        container.lastHwScalerEnabled = hardwareScalerEnabled
        runCatching {
          container.renderer?.setEnableHardwareScaler(hardwareScalerEnabled)
          container.renderer?.requestLayout()
        }
      }
      container.applyCursorVisibility(hidden = enableInputCapture && hideCursor)
      if (containerRef.value !== container) {
        containerRef.value = container
      }
    },
    modifier = modifier.testTag("webrtc_video_surface"),
  )
}

@Composable
fun CrosshairOverlay(
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.testTag("crosshair_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.size(32.dp)) {
      val cx = size.width / 2f
      val cy = size.height / 2f
      val gap = 4.dp.toPx()
      val arm = 10.dp.toPx()
      val outlineWidth = 3.dp.toPx()
      val lineWidth = 1.6.dp.toPx()
      val outlineColor = Color.Black.copy(alpha = 0.72f)

      // Dark outline for contrast against bright and dark game frames
      drawLine(outlineColor, Offset(cx - gap - arm, cy), Offset(cx - gap, cy), outlineWidth)
      drawLine(outlineColor, Offset(cx + gap, cy), Offset(cx + gap + arm, cy), outlineWidth)
      drawLine(outlineColor, Offset(cx, cy - gap - arm), Offset(cx, cy - gap), outlineWidth)
      drawLine(outlineColor, Offset(cx, cy + gap), Offset(cx, cy + gap + arm), outlineWidth)

      // Crisp cyan crosshair lines + center dot
      drawLine(ElectricCyan, Offset(cx - gap - arm, cy), Offset(cx - gap, cy), lineWidth)
      drawLine(ElectricCyan, Offset(cx + gap, cy), Offset(cx + gap + arm, cy), lineWidth)
      drawLine(ElectricCyan, Offset(cx, cy - gap - arm), Offset(cx, cy - gap), lineWidth)
      drawLine(ElectricCyan, Offset(cx, cy + gap), Offset(cx, cy + gap + arm), lineWidth)
      drawCircle(outlineColor, radius = 2.6.dp.toPx(), center = Offset(cx, cy))
      drawCircle(ElectricCyan, radius = 1.4.dp.toPx(), center = Offset(cx, cy))
    }
  }
}

@Composable
fun FloatingStreamControlPanel(
  pointerCaptureEnabled: Boolean,
  mouseMode: MouseMode,
  aimSensitivityX: Float,
  aimSensitivityY: Float,
  hardwareScalerEnabled: Boolean,
  showHud: Boolean,
  onTogglePointerCapture: (Boolean) -> Unit,
  onToggleMouseMode: () -> Unit,
  onAimSensitivityChange: (Float, Float) -> Unit,
  onToggleHardwareScaler: (Boolean) -> Unit,
  onToggleHud: () -> Unit,
  onOpenTouchEditor: () -> Unit,
  onResetInputState: () -> Unit,
  onReturnToMenu: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  var showInlineSettings by remember { mutableStateOf(false) }

  Column(
    modifier = modifier.testTag("floating_control_panel"),
    horizontalAlignment = Alignment.End,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Surface(
      color = ObsidianSurface.copy(alpha = 0.80f),
      shape = RoundedCornerShape(14.dp),
      border = BorderStroke(
        width = 1.dp,
        color = if (pointerCaptureEnabled || mouseMode == MouseMode.CROSSHAIR) {
          ElectricCyan.copy(alpha = 0.7f)
        } else {
          OutlineSubtle
        },
      ),
    ) {
      IconButton(
        onClick = {
          expanded = !expanded
          if (!expanded) showInlineSettings = false
        },
        modifier = Modifier.testTag("floating_panel_toggle"),
      ) {
        Box {
          Icon(
            imageVector = if (expanded) Icons.Default.Close else Icons.Default.Menu,
            contentDescription = if (expanded) "Свернуть панель управления" else "Открыть панель управления",
            tint = ElectricCyan,
          )
          if (!expanded && (pointerCaptureEnabled || mouseMode == MouseMode.CROSSHAIR)) {
            Box(
              modifier = Modifier
                .size(8.dp)
                .align(Alignment.TopEnd)
                .background(
                  color = if (pointerCaptureEnabled) CrimsonError else EmeraldPulse,
                  shape = CircleShape,
                ),
            )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = expanded,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      Surface(
        color = ObsidianSurface.copy(alpha = 0.92f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, OutlineSubtle),
        modifier = Modifier.widthIn(min = 240.dp, max = 300.dp),
      ) {
        Column(
          modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Button(
            onClick = { onTogglePointerCapture(!pointerCaptureEnabled) },
            colors = ButtonDefaults.buttonColors(
              containerColor = if (pointerCaptureEnabled) CrimsonContainer else ElectricCyanContainer,
              contentColor = if (pointerCaptureEnabled) CrimsonError else ElectricCyan,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("floating_toggle_pointer_capture"),
          ) {
            Icon(
              imageVector = Icons.Default.Mouse,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = if (pointerCaptureEnabled) "Освободить мышь" else "Захват мыши",
              style = MaterialTheme.typography.labelLarge,
            )
          }

          Button(
            onClick = onToggleMouseMode,
            colors = ButtonDefaults.buttonColors(
              containerColor = if (mouseMode == MouseMode.CROSSHAIR) EmeraldContainer else ObsidianSurfaceHigh,
              contentColor = if (mouseMode == MouseMode.CROSSHAIR) EmeraldPulse else TextPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("floating_toggle_mouse_mode"),
          ) {
            Icon(
              imageVector = if (mouseMode == MouseMode.CROSSHAIR) Icons.Default.GpsFixed else Icons.Default.Mouse,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = if (mouseMode == MouseMode.CROSSHAIR) "Режим: Прицел" else "Режим: Курсор",
              style = MaterialTheme.typography.labelLarge,
            )
          }

          OutlinedButton(
            onClick = { showInlineSettings = !showInlineSettings },
            border = BorderStroke(1.dp, if (showInlineSettings) ElectricCyan else OutlineSubtle),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("floating_open_control_settings"),
          ) {
            Icon(
              imageVector = Icons.Default.Settings,
              contentDescription = null,
              tint = ElectricCyan,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Настройки управления",
              style = MaterialTheme.typography.labelLarge,
              color = TextPrimary,
            )
          }

          AnimatedVisibility(visible = showInlineSettings) {
            Surface(
              color = ObsidianSurfaceHigh,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, OutlineSubtle),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  text = "Чувствительность X: ${String.format("%.2f×", aimSensitivityX)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextPrimary,
                )
                Slider(
                  value = aimSensitivityX,
                  onValueChange = { onAimSensitivityChange(it, aimSensitivityY) },
                  valueRange = 0.2f..3.5f,
                  modifier = Modifier.testTag("floating_sens_x_slider"),
                )
                Text(
                  text = "Чувствительность Y: ${String.format("%.2f×", aimSensitivityY)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextPrimary,
                )
                Slider(
                  value = aimSensitivityY,
                  onValueChange = { onAimSensitivityChange(aimSensitivityX, it) },
                  valueRange = 0.2f..3.5f,
                  modifier = Modifier.testTag("floating_sens_y_slider"),
                )
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  FilterChip(
                    selected = hardwareScalerEnabled,
                    onClick = { onToggleHardwareScaler(!hardwareScalerEnabled) },
                    label = {
                      Text(
                        text = if (hardwareScalerEnabled) "HW Scaler" else "GPU EGL",
                        style = MaterialTheme.typography.labelSmall,
                      )
                    },
                    modifier = Modifier.testTag("floating_hw_scaler_toggle"),
                  )
                  FilterChip(
                    selected = showHud,
                    onClick = onToggleHud,
                    leadingIcon = {
                      Icon(
                        imageVector = if (showHud) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                      )
                    },
                    label = {
                      Text(
                        text = if (showHud) "HUD: ВКЛ" else "HUD: ВЫКЛ",
                        style = MaterialTheme.typography.labelSmall,
                      )
                    },
                    modifier = Modifier.testTag("floating_toggle_hud"),
                  )
                }
                OutlinedButton(
                  onClick = {
                    expanded = false
                    showInlineSettings = false
                    onOpenTouchEditor()
                  },
                  border = BorderStroke(1.dp, OutlineSubtle),
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("floating_open_touch_editor"),
                ) {
                  Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Раскладка Touch Mapping", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                }
                OutlinedButton(
                  onClick = onResetInputState,
                  border = BorderStroke(1.dp, OutlineSubtle),
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("floating_reset_input"),
                ) {
                  Icon(
                    imageVector = Icons.Default.RestartAlt,
                    contentDescription = null,
                    tint = AmberWarn,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Сброс клавиш", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                }
              }
            }
          }

          HorizontalDivider(color = OutlineSubtle)

          OutlinedButton(
            onClick = {
              expanded = false
              showInlineSettings = false
              onReturnToMenu()
            },
            border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.55f)),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("floating_return_menu"),
          ) {
            Icon(
              imageVector = Icons.Default.FullscreenExit,
              contentDescription = null,
              tint = CrimsonError,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "В меню GameStation",
              style = MaterialTheme.typography.labelLarge,
              color = CrimsonError,
            )
          }
        }
      }
    }
  }
}

@Composable
fun FullscreenStreamOverlay(
  videoTrack: VideoTrack?,
  eglContext: EglBase.Context,
  stats: StreamStats,
  statusText: String,
  fallbackWsRttMs: Long? = null,
  inputDeviceStatus: InputDeviceStatus = InputDeviceStatus(),
  remoteHostInputStatus: RemoteHostInputStatus = RemoteHostInputStatus(),
  inputForwardingEnabled: Boolean = true,
  pointerCaptureEnabled: Boolean = false,
  systemPointerCaptureActive: Boolean = false,
  mouseMode: MouseMode = MouseMode.CURSOR,
  cursorVisible: Boolean = !pointerCaptureEnabled && mouseMode != MouseMode.CROSSHAIR,
  captureRequestEpoch: Int = 0,
  releaseRequestEpoch: Int = 0,
  aimSensitivityX: Float = 1.2f,
  aimSensitivityY: Float = 1.2f,
  hardwareScalerEnabled: Boolean = true,
  touchMappingEnabled: Boolean = false,
  activeTouchProfile: TouchMappingProfile? = null,
  onToggleInputForwarding: (Boolean) -> Unit = {},
  onTogglePointerCapture: (Boolean) -> Unit = {},
  onToggleMouseMode: () -> Unit = {},
  onAimSensitivityChange: (Float, Float) -> Unit = { _, _ -> },
  onToggleHardwareScaler: (Boolean) -> Unit = {},
  onRenderResolutionChanged: ((videoW: Int, videoH: Int, viewW: Int, viewH: Int) -> Unit)? = null,
  onSystemPointerCaptureChanged: (Boolean) -> Unit = {},
  onWindowFocusLost: () -> Unit = {},
  onOpenTouchEditor: () -> Unit = {},
  onResetInputState: () -> Unit = {},
  onMotionEvent: (MotionEvent, Int, Int) -> Boolean = { _, _, _ -> false },
  onKeyEvent: (KeyEvent) -> Boolean = { false },
  onExitFullscreen: () -> Unit,
  onStopStream: () -> Unit,
) {
  val context = LocalContext.current
  val view = LocalView.current
  var showHud by remember { mutableStateOf(true) }

  BackHandler {
    onTogglePointerCapture(false)
    onResetInputState()
    onExitFullscreen()
  }

  DisposableEffect(Unit) {
    val activity = context as? Activity
    val window = activity?.window
    if (window != null) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      val controller = WindowCompat.getInsetsController(window, view)
      controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    onDispose {
      onTogglePointerCapture(false)
      onResetInputState()
      if (window != null) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = WindowCompat.getInsetsController(window, view)
        controller.show(WindowInsetsCompat.Type.systemBars())
      }
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .testTag("fullscreen_stream_container"),
  ) {
    WebRtcVideoSurface(
      videoTrack = videoTrack,
      eglContext = eglContext,
      enableInputCapture = inputForwardingEnabled,
      pointerCaptureEnabled = pointerCaptureEnabled,
      hideCursor = !cursorVisible,
      captureRequestEpoch = captureRequestEpoch,
      releaseRequestEpoch = releaseRequestEpoch,
      hardwareScalerEnabled = hardwareScalerEnabled,
      onRenderResolutionChanged = onRenderResolutionChanged,
      onMotionEvent = onMotionEvent,
      onKeyEvent = onKeyEvent,
      onSystemPointerCaptureChanged = onSystemPointerCaptureChanged,
      onWindowFocusLost = onWindowFocusLost,
      modifier = Modifier.fillMaxSize(),
    )

    if (touchMappingEnabled && activeTouchProfile != null) {
      TouchMappingOverlayPreview(
        profile = activeTouchProfile,
        modifier = Modifier.fillMaxSize(),
      )
    }

    if (mouseMode == MouseMode.CROSSHAIR) {
      CrosshairOverlay(modifier = Modifier.align(Alignment.Center))
    }

    // Prominent on-screen emergency release pill while mouse is captured (logical or OS)
    if (pointerCaptureEnabled || systemPointerCaptureActive) {
      Surface(
        color = CrimsonContainer.copy(alpha = 0.90f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.7f)),
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .safeDrawingPadding()
          .padding(bottom = 12.dp),
      ) {
        Button(
          onClick = { onTogglePointerCapture(false) },
          colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = CrimsonError,
          ),
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
          modifier = Modifier.testTag("fullscreen_release_mouse_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Mouse,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "Освободить мышь (СКМ)",
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }
    }

    AnimatedVisibility(
      visible = showHud,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .padding(end = 68.dp),
    ) {
      Surface(
        color = ObsidianSurface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
        border = BorderStroke(1.dp, OutlineSubtle),
        modifier = Modifier
          .fillMaxWidth()
          .safeDrawingPadding()
          .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              StreamTelemetryBadges(
                stats = stats,
                statusText = statusText,
                isActive = videoTrack != null,
                fallbackWsRttMs = fallbackWsRttMs,
              )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              IconButton(
                onClick = { showHud = false },
                modifier = Modifier.testTag("fullscreen_hide_hud_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.VisibilityOff,
                  contentDescription = "Скрыть панель телеметрии",
                  tint = TextSecondary,
                )
              }

              Button(
                onClick = onStopStream,
                colors = ButtonDefaults.buttonColors(
                  containerColor = CrimsonContainer,
                  contentColor = CrimsonError,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.testTag("fullscreen_stop_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.Stop,
                  contentDescription = "Остановить трансляцию",
                  modifier = Modifier.size(18.dp),
                )
              }

              IconButton(
                onClick = onExitFullscreen,
                modifier = Modifier.testTag("fullscreen_exit_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.FullscreenExit,
                  contentDescription = "Выйти из полного экрана",
                  tint = TextPrimary,
                )
              }
            }
          }

          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            FilterChip(
              selected = inputForwardingEnabled,
              onClick = { onToggleInputForwarding(!inputForwardingEnabled) },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Default.Mouse,
                  contentDescription = null,
                  modifier = Modifier.size(15.dp),
                )
              },
              label = {
                Text(
                  text = if (inputForwardingEnabled) "Ввод: ВКЛ" else "Ввод: ВЫКЛ",
                  style = MaterialTheme.typography.labelSmall,
                )
              },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = EmeraldContainer,
                selectedLabelColor = EmeraldPulse,
                containerColor = ObsidianSurfaceHigh,
                labelColor = TextSecondary,
              ),
              modifier = Modifier.testTag("fullscreen_toggle_input"),
            )

            FilterChip(
              selected = pointerCaptureEnabled,
              onClick = { onTogglePointerCapture(!pointerCaptureEnabled) },
              label = {
                Text(
                  text = if (pointerCaptureEnabled) "Освободить мышь (СКМ)" else "Захват мыши (СКМ)",
                  style = MaterialTheme.typography.labelSmall,
                )
              },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = ElectricCyanContainer,
                selectedLabelColor = ElectricCyan,
                containerColor = ObsidianSurfaceHigh,
                labelColor = TextSecondary,
              ),
              modifier = Modifier.testTag("fullscreen_toggle_pointer"),
            )

            FilterChip(
              selected = mouseMode == MouseMode.CROSSHAIR,
              onClick = onToggleMouseMode,
              leadingIcon = {
                Icon(
                  imageVector = Icons.Default.GpsFixed,
                  contentDescription = null,
                  modifier = Modifier.size(15.dp),
                )
              },
              label = {
                Text(
                  text = if (mouseMode == MouseMode.CROSSHAIR) "Прицел" else "Курсор",
                  style = MaterialTheme.typography.labelSmall,
                )
              },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = EmeraldContainer,
                selectedLabelColor = EmeraldPulse,
                containerColor = ObsidianSurfaceHigh,
                labelColor = TextSecondary,
              ),
              modifier = Modifier.testTag("fullscreen_toggle_mouse_mode"),
            )

            OutlinedButton(
              onClick = onOpenTouchEditor,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              border = BorderStroke(1.dp, OutlineSubtle),
              modifier = Modifier.testTag("fullscreen_touch_editor_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Gamepad,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(15.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text("Раскладка", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
            }

            OutlinedButton(
              onClick = onResetInputState,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              border = BorderStroke(1.dp, OutlineSubtle),
              modifier = Modifier.testTag("fullscreen_reset_input"),
            ) {
              Icon(
                imageVector = Icons.Default.RestartAlt,
                contentDescription = null,
                tint = AmberWarn,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text("Сброс клавиш", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = null,
                tint = if (inputDeviceStatus.hasKeyboard) EmeraldPulse else TextSecondary,
                modifier = Modifier.size(16.dp),
              )
              Icon(
                imageVector = Icons.Default.Mouse,
                contentDescription = null,
                tint = if (inputDeviceStatus.hasMouse) EmeraldPulse else TextSecondary,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = if (remoteHostInputStatus.serviceConnected) "HOST A11y OK" else "HOST A11y OFF",
                style = MaterialTheme.typography.labelSmall,
                color = if (remoteHostInputStatus.serviceConnected) EmeraldPulse else AmberWarn,
              )
            }
          }
        }
      }
    }

    // Compact collapsible control panel stays accessible even when telemetry HUD is hidden
    FloatingStreamControlPanel(
      pointerCaptureEnabled = pointerCaptureEnabled,
      mouseMode = mouseMode,
      aimSensitivityX = aimSensitivityX,
      aimSensitivityY = aimSensitivityY,
      hardwareScalerEnabled = hardwareScalerEnabled,
      showHud = showHud,
      onTogglePointerCapture = onTogglePointerCapture,
      onToggleMouseMode = onToggleMouseMode,
      onAimSensitivityChange = onAimSensitivityChange,
      onToggleHardwareScaler = onToggleHardwareScaler,
      onToggleHud = { showHud = !showHud },
      onOpenTouchEditor = onOpenTouchEditor,
      onResetInputState = onResetInputState,
      onReturnToMenu = onExitFullscreen,
      modifier = Modifier
        .align(Alignment.TopEnd)
        .safeDrawingPadding()
        .padding(top = 8.dp, end = 12.dp),
    )
  }
}

private fun formatBitrate(kbps: Int): String {
  return if (kbps >= 1000) {
    val mbps = kbps / 1000.0
    String.format("%.1f Мбит/с", mbps)
  } else {
    "$kbps кбит/с"
  }
}
