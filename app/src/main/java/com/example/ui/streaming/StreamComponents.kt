package com.example.ui.streaming

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.core.model.InputDeviceStatus
import com.example.core.model.RemoteHostInputStatus
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.model.StreamStats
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
      StreamResolution.entries.forEach { res ->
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
      listOf(2000, 4000, 6000, 8000, 12000).forEach { kbps ->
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
    "$hwPrefix: ${stats.codecName.take(20)}"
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
      StatChip(
        label = formatBitrate(stats.bitrateKbps),
        textColor = TextPrimary,
        containerColor = ObsidianSurfaceHigh,
      )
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
      if (stats.processingTimeMs != null) {
        StatChip(
          label = String.format("Кодек: %.1f мс", stats.processingTimeMs),
          textColor = TextSecondary,
          containerColor = ObsidianSurfaceHigh,
        )
      }
      if (stats.jitterBufferDelayMs != null) {
        StatChip(
          label = String.format("Буфер: %.1f мс", stats.jitterBufferDelayMs),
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
      StatChip(
        label = "ICE: ${stats.iceState}",
        textColor = if (stats.iceState == "CONNECTED" || stats.iceState == "COMPLETED") EmeraldPulse else TextSecondary,
        containerColor = ObsidianSurfaceHigh,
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
  var renderer: SurfaceViewRenderer? = null

  init {
    isFocusable = true
    isFocusableInTouchMode = true
    descendantFocusability = FOCUS_BEFORE_DESCENDANTS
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
  onMotionEvent: ((MotionEvent, Int, Int) -> Boolean)? = null,
  onKeyEvent: ((KeyEvent) -> Boolean)? = null,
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

  DisposableEffect(pointerCaptureEnabled, enableInputCapture, containerRef.value) {
    val view = containerRef.value
    if (view != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      if (enableInputCapture && pointerCaptureEnabled) {
        view.requestFocus()
        runCatching { view.requestPointerCapture() }
      } else if (view.hasPointerCapture()) {
        runCatching { view.releasePointerCapture() }
      }
    }
    onDispose {
      if (view != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && view.hasPointerCapture()) {
        runCatching { view.releasePointerCapture() }
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      containerRef.value?.renderer?.let { renderer ->
        runCatching { renderer.release() }
      }
      containerRef.value = null
    }
  }

  AndroidView(
    factory = { ctx ->
      val surfaceRenderer = SurfaceViewRenderer(ctx).apply {
        init(
          eglContext,
          object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() = Unit
            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) = Unit
          },
        )
        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        setEnableHardwareScaler(true)
        disableFpsReduction()
        setMirror(false)
      }
      RemoteInputSurfaceContainer(ctx).apply {
        renderer = surfaceRenderer
        addView(
          surfaceRenderer,
          FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
          ),
        )
        this.onMotionEvent = if (enableInputCapture) onMotionEvent else null
        this.onKeyDispatch = if (enableInputCapture) onKeyEvent else null
        if (enableInputCapture) {
          requestFocus()
        }
        containerRef.value = this
      }
    },
    update = { container ->
      container.onMotionEvent = if (enableInputCapture) onMotionEvent else null
      container.onKeyDispatch = if (enableInputCapture) onKeyEvent else null
      if (containerRef.value !== container) {
        containerRef.value = container
      }
    },
    modifier = modifier.testTag("webrtc_video_surface"),
  )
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
  onToggleInputForwarding: (Boolean) -> Unit = {},
  onTogglePointerCapture: (Boolean) -> Unit = {},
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
      onMotionEvent = onMotionEvent,
      onKeyEvent = onKeyEvent,
      modifier = Modifier.fillMaxSize(),
    )

    AnimatedVisibility(
      visible = showHud,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth(),
    ) {
      Surface(
        color = ObsidianSurface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
        border = BorderStroke(1.dp, OutlineSubtle),
        modifier = Modifier
          .fillMaxWidth()
          .safeDrawingPadding()
          .padding(horizontal = 12.dp, vertical = 8.dp),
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

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              FilterChip(
                selected = pointerCaptureEnabled,
                onClick = { onTogglePointerCapture(!pointerCaptureEnabled) },
                label = {
                  Text(
                    text = if (pointerCaptureEnabled) "Захват мыши: ВКЛ" else "Захват мыши",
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

            Spacer(modifier = Modifier.weight(1f))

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

    if (!showHud) {
      Surface(
        color = ObsidianSurface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, OutlineSubtle),
        modifier = Modifier
          .align(Alignment.TopEnd)
          .safeDrawingPadding()
          .padding(12.dp),
      ) {
        IconButton(
          onClick = { showHud = true },
          modifier = Modifier.testTag("fullscreen_show_hud_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Visibility,
            contentDescription = "Показать панель телеметрии",
            tint = ElectricCyan,
          )
        }
      }
    }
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
