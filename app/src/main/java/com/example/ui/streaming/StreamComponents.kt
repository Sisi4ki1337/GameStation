package com.example.ui.streaming

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamTelemetryBadges(
  stats: StreamStats,
  statusText: String,
  isActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val statusBg = if (isActive) EmeraldContainer else ObsidianSurfaceHigh
  val statusFg = if (isActive) EmeraldPulse else AmberWarn

  FlowRow(
    modifier = modifier.fillMaxWidth(),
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
    if (stats.codecName.isNotBlank()) {
      StatChip(
        label = stats.codecName.take(22),
        textColor = TextSecondary,
        containerColor = ObsidianSurfaceHigh,
      )
    }
    StatChip(
      label = "ICE: ${stats.iceState}",
      textColor = if (stats.iceState == "CONNECTED" || stats.iceState == "COMPLETED") EmeraldPulse else TextSecondary,
      containerColor = ObsidianSurfaceHigh,
    )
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

@Composable
fun WebRtcVideoSurface(
  videoTrack: VideoTrack?,
  eglContext: EglBase.Context,
  modifier: Modifier = Modifier,
) {
  val rendererRef = remember { mutableStateOf<SurfaceViewRenderer?>(null) }

  DisposableEffect(videoTrack, rendererRef.value) {
    val renderer = rendererRef.value
    if (renderer != null && videoTrack != null) {
      runCatching { videoTrack.addSink(renderer) }
    }
    onDispose {
      if (renderer != null && videoTrack != null) {
        runCatching { videoTrack.removeSink(renderer) }
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      rendererRef.value?.let { renderer ->
        runCatching { renderer.release() }
      }
      rendererRef.value = null
    }
  }

  AndroidView(
    factory = { ctx ->
      SurfaceViewRenderer(ctx).apply {
        init(eglContext, null)
        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        setEnableHardwareScaler(true)
        setMirror(false)
        rendererRef.value = this
      }
    },
    update = { renderer ->
      if (rendererRef.value !== renderer) {
        rendererRef.value = renderer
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
  onExitFullscreen: () -> Unit,
  onStopStream: () -> Unit,
) {
  val context = LocalContext.current
  val view = LocalView.current
  var showHud by remember { mutableStateOf(true) }

  BackHandler {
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
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) {
        showHud = !showHud
      }
      .testTag("fullscreen_stream_container"),
  ) {
    WebRtcVideoSurface(
      videoTrack = videoTrack,
      eglContext = eglContext,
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
        color = ObsidianSurface.copy(alpha = 0.85f),
        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
        border = BorderStroke(1.dp, OutlineSubtle),
        modifier = Modifier
          .fillMaxWidth()
          .safeDrawingPadding()
          .padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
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
            )
          }

          Spacer(modifier = Modifier.width(10.dp))

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
