package com.example.ui.host

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.ConnectedClientInfo
import com.example.core.model.DeviceRole
import com.example.core.model.HostStreamingState
import com.example.core.model.StreamResolution
import com.example.host.HostUiState
import com.example.host.HostViewModel
import com.example.ui.common.AppFilterBar
import com.example.ui.common.DeviceProfileStrip
import com.example.ui.common.GameStationTopBar
import com.example.ui.common.HostAppCard
import com.example.ui.common.LaunchFeedbackBanner
import com.example.ui.common.ModuleReadinessSection
import com.example.ui.streaming.StreamSettingsControls
import com.example.ui.streaming.StreamTelemetryBadges
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.HostCoral
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun HostDashboardScreen(
  viewModel: HostViewModel,
  onSwitchRole: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAccessibilityStatus()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val notificationLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) {
    viewModel.toggleServer()
  }

  val mediaProjectionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) { result ->
    val data = result.data
    if (result.resultCode == Activity.RESULT_OK && data != null) {
      viewModel.onMediaProjectionGranted(data)
    }
  }

  val onStartOrStopServer = {
    if (!uiState.isServerRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      } else {
        viewModel.toggleServer()
      }
    } else {
      viewModel.toggleServer()
    }
  }

  val onToggleScreenStream = {
    if (uiState.streamingState is HostStreamingState.Streaming ||
      uiState.streamingState is HostStreamingState.Starting
    ) {
      viewModel.stopStreaming()
    } else {
      val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
      if (projectionManager != null) {
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
      }
    }
  }

  val onOpenAccessibilitySettings = {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
    Unit
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBg),
  ) {
    GameStationTopBar(
      role = DeviceRole.HOST,
      onSwitchRole = onSwitchRole,
    )

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 16.dp),
    ) {
      val isWide = maxWidth >= 760.dp
      if (isWide) {
        Row(
          modifier = Modifier.fillMaxSize(),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          LazyColumn(
            modifier = Modifier
              .weight(0.44f)
              .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
          ) {
            item { HostServerControlCard(uiState, onStartOrStopServer, viewModel::regeneratePin) }
            item {
              HostScreenBroadcastCard(
                uiState = uiState,
                onToggleScreenStream = onToggleScreenStream,
                onResolutionChange = viewModel::updateResolution,
                onFpsChange = viewModel::updateFps,
                onBitrateChange = viewModel::updateBitrate,
                onLowLatencyChange = viewModel::updateLowLatencyMode,
                onAdaptiveChange = viewModel::updateAdaptiveQuality,
              )
            }
            item {
              HostAccessibilityInputCard(
                uiState = uiState,
                onOpenSettings = onOpenAccessibilitySettings,
                onResetInput = viewModel::resetRemoteInput,
              )
            }
            item {
              DeviceProfileStrip(
                profile = uiState.deviceProfile,
                onRefresh = viewModel::refreshNetworkInfo,
              )
            }
            item { ConnectedClientsCard(uiState.connectedClients) }
            item { ModuleReadinessSection(uiState.modules) }
          }

          LazyColumn(
            modifier = Modifier
              .weight(0.56f)
              .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
          ) {
            item {
              HostAppsHeaderAndFilter(
                uiState = uiState,
                onRefreshApps = { viewModel.refreshApps(force = true) },
                onSearchChange = viewModel::setSearchQuery,
                onFilterSelect = viewModel::setCategoryFilter,
              )
            }
            uiState.lastLaunchFeedback?.let { feedback ->
              item { LaunchFeedbackBanner(feedback) }
            }
            if (uiState.isLoadingApps) {
              item { LoadingAppsBox() }
            } else {
              items(uiState.filteredApps, key = { it.packageName }) { app ->
                HostAppCard(
                  app = app,
                  actionLabel = "Тест",
                  accentColor = HostCoral,
                  onAction = { viewModel.launchLocalApp(app.packageName) },
                )
              }
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          contentPadding = PaddingValues(bottom = 24.dp),
        ) {
          item { HostServerControlCard(uiState, onStartOrStopServer, viewModel::regeneratePin) }
          item {
            HostScreenBroadcastCard(
              uiState = uiState,
              onToggleScreenStream = onToggleScreenStream,
              onResolutionChange = viewModel::updateResolution,
              onFpsChange = viewModel::updateFps,
              onBitrateChange = viewModel::updateBitrate,
              onLowLatencyChange = viewModel::updateLowLatencyMode,
              onAdaptiveChange = viewModel::updateAdaptiveQuality,
            )
          }
          item {
            HostAccessibilityInputCard(
              uiState = uiState,
              onOpenSettings = onOpenAccessibilitySettings,
              onResetInput = viewModel::resetRemoteInput,
            )
          }
          item {
            DeviceProfileStrip(
              profile = uiState.deviceProfile,
              onRefresh = viewModel::refreshNetworkInfo,
            )
          }
          item { ConnectedClientsCard(uiState.connectedClients) }
          uiState.lastLaunchFeedback?.let { feedback ->
            item { LaunchFeedbackBanner(feedback) }
          }
          item {
            HostAppsHeaderAndFilter(
              uiState = uiState,
              onRefreshApps = { viewModel.refreshApps(force = true) },
              onSearchChange = viewModel::setSearchQuery,
              onFilterSelect = viewModel::setCategoryFilter,
            )
          }
          if (uiState.isLoadingApps) {
            item { LoadingAppsBox() }
          } else {
            items(uiState.filteredApps, key = { it.packageName }) { app ->
              HostAppCard(
                app = app,
                actionLabel = "Тест",
                accentColor = HostCoral,
                onAction = { viewModel.launchLocalApp(app.packageName) },
              )
            }
          }
          item { ModuleReadinessSection(uiState.modules) }
        }
      }
    }
  }
}

@Composable
private fun HostAccessibilityInputCard(
  uiState: HostUiState,
  onOpenSettings: () -> Unit,
  onResetInput: () -> Unit,
) {
  val status = uiState.accessibilityStatus
  val activeColor = when {
    status.isServiceConnected -> EmeraldPulse
    status.isServiceEnabledInSettings -> AmberWarn
    else -> HostCoral
  }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (status.isServiceConnected) EmeraldPulse.copy(alpha = 0.6f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.AccessibilityNew,
            contentDescription = null,
            tint = activeColor,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Удалённый ввод (AccessibilityService)",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
        }
        Surface(
          color = if (status.isServiceConnected) EmeraldContainer else ObsidianSurfaceHigh,
          shape = RoundedCornerShape(6.dp),
        ) {
          Text(
            text = when {
              status.isServiceConnected -> "Активен"
              status.isServiceEnabledInSettings -> "Ожидание"
              else -> "Выключен"
            },
            style = MaterialTheme.typography.labelSmall,
            color = activeColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }

      Text(
        text = if (status.isServiceConnected) {
          "Служба подключена. Обработано событий: ${status.eventsProcessed} • Зажато клавиш/кнопок: ${status.heldKeysCount + status.heldButtonsCount} • Тач-слотов: ${status.activeTouchSlotsCount}/${status.maxGestureStrokes}. Последнее: ${status.lastEventSummary}"
        } else {
          "Как включить без root и ADB:\n1. Нажмите кнопку ниже «Открыть настройки Accessibility».\n2. Выберите «Скачанные приложения» / «Специальные возможности».\n3. Включите «GameStation Удалённый ввод» и подтвердите разрешение."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = if (status.isServiceConnected) TextPrimary else TextSecondary,
      )

      Text(
        text = "Ограничения Android: без root клики/прокрутка/навигация работают системно (API 24+), ввод клавиш поддерживается через IME InputConnection на Android 13+ (API 33+) и в текстовых полях; часть сторонних игр с прямым NDK-вводом может игнорировать программные события.",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )

      status.lastLimitationNotice?.let { notice ->
        Surface(
          color = ObsidianSurfaceHigh,
          shape = MaterialTheme.shapes.small,
          border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = notice,
            style = MaterialTheme.typography.labelSmall,
            color = AmberWarn,
            modifier = Modifier.padding(8.dp),
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onOpenSettings,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (status.isServiceConnected) ObsidianSurfaceHigh else HostCoral,
            contentColor = if (status.isServiceConnected) TextPrimary else Color(0xFF1A0703),
          ),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("host_open_accessibility_settings"),
        ) {
          Icon(
            imageVector = Icons.Default.Settings,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (status.isServiceConnected) "Настройки Accessibility" else "Включить Accessibility",
            style = MaterialTheme.typography.labelLarge,
          )
        }

        OutlinedButton(
          onClick = onResetInput,
          border = BorderStroke(1.dp, OutlineSubtle),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
          modifier = Modifier.testTag("host_reset_input_button"),
        ) {
          Icon(
            imageVector = Icons.Default.RestartAlt,
            contentDescription = "Сбросить клавиши",
            tint = AmberWarn,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun HostScreenBroadcastCard(
  uiState: HostUiState,
  onToggleScreenStream: () -> Unit,
  onResolutionChange: (StreamResolution) -> Unit,
  onFpsChange: (Int) -> Unit,
  onBitrateChange: (Int) -> Unit,
  onLowLatencyChange: (Boolean) -> Unit,
  onAdaptiveChange: (Boolean) -> Unit,
) {
  val streamState = uiState.streamingState
  val isStreaming = streamState is HostStreamingState.Streaming
  val isStarting = streamState is HostStreamingState.Starting

  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (isStreaming) ElectricCyan.copy(alpha = 0.6f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Cast,
            contentDescription = null,
            tint = ElectricCyan,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Трансляция экрана (WebRTC)",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
        }
      }

      when (streamState) {
        is HostStreamingState.Streaming -> {
          StreamTelemetryBadges(
            stats = uiState.streamStats,
            statusText = "Захват: ${streamState.width}×${streamState.height} (${streamState.activePeerCount} кл.)",
            isActive = true,
          )
        }
        is HostStreamingState.Starting -> {
          Text(
            text = "Инициализация MediaProjection и кодера H.264…",
            style = MaterialTheme.typography.bodyMedium,
            color = ElectricCyan,
          )
        }
        is HostStreamingState.Error -> {
          Surface(
            color = CrimsonContainer,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = streamState.message,
              style = MaterialTheme.typography.bodyMedium,
              color = CrimsonError,
              modifier = Modifier.padding(10.dp),
            )
          }
        }
        HostStreamingState.Idle -> {
          Text(
            text = "Android запросит системное разрешение на захват экрана. После запуска видео H.264 передаётся подключённому CLIENT по WebRTC (LAN UDP).",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
          )
        }
      }

      StreamSettingsControls(
        config = uiState.streamConfig,
        onResolutionChange = onResolutionChange,
        onFpsChange = onFpsChange,
        onBitrateChange = onBitrateChange,
        onLowLatencyChange = onLowLatencyChange,
        onAdaptiveQualityChange = onAdaptiveChange,
        accentColor = HostCoral,
      )

      Button(
        onClick = onToggleScreenStream,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (isStreaming || isStarting) CrimsonContainer else ElectricCyan,
          contentColor = if (isStreaming || isStarting) CrimsonError else Color(0xFF081018),
        ),
        contentPadding = PaddingValues(vertical = 14.dp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("host_toggle_stream_button"),
      ) {
        Icon(
          imageVector = if (isStreaming || isStarting) Icons.Default.Stop else Icons.Default.Cast,
          contentDescription = null,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (isStreaming || isStarting) {
            "Остановить трансляцию экрана"
          } else {
            "Начать трансляцию экрана"
          },
          style = MaterialTheme.typography.labelLarge,
        )
      }
    }
  }
}

@Composable
private fun HostServerControlCard(
  uiState: HostUiState,
  onToggleServer: () -> Unit,
  onRefreshPin: () -> Unit,
) {
  val statusColor = if (uiState.isServerRunning) EmeraldPulse else TextSecondary
  val statusBg = if (uiState.isServerRunning) EmeraldContainer else ObsidianSurfaceHigh

  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (uiState.isServerRunning) EmeraldPulse.copy(alpha = 0.55f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Surface(
          color = statusBg,
          shape = RoundedCornerShape(8.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(statusColor),
            )
            Text(
              text = if (uiState.isServerRunning) {
                "${stringResource(R.string.host_server_running)} :${uiState.port}"
              } else {
                stringResource(R.string.host_server_stopped)
              },
              style = MaterialTheme.typography.labelMedium,
              color = statusColor,
            )
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = null,
            tint = ElectricCyan,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "ECDH + AES-GCM",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricCyan,
          )
        }
      }

      Surface(
        modifier = Modifier.fillMaxWidth(),
        color = ObsidianSurfaceHigh,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, OutlineSubtle),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = stringResource(R.string.host_pairing_pin),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
            Text(
              text = uiState.pairingPin.chunked(3).joinToString(" "),
              style = MaterialTheme.typography.headlineMedium,
              color = HostCoral,
              modifier = Modifier.testTag("host_pairing_pin"),
            )
          }
          OutlinedButton(
            onClick = onRefreshPin,
            border = BorderStroke(1.dp, OutlineSubtle),
            modifier = Modifier.testTag("host_refresh_pin_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = stringResource(R.string.host_refresh_pin),
              tint = TextPrimary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.host_refresh_pin),
              style = MaterialTheme.typography.labelLarge,
              color = TextPrimary,
            )
          }
        }
      }

      uiState.errorMessage?.let { error ->
        Surface(
          color = CrimsonContainer,
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = error,
            style = MaterialTheme.typography.bodyMedium,
            color = CrimsonError,
            modifier = Modifier.padding(10.dp),
          )
        }
      }

      Button(
        onClick = onToggleServer,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (uiState.isServerRunning) CrimsonContainer else HostCoral,
          contentColor = if (uiState.isServerRunning) CrimsonError else Color(0xFF1A0703),
        ),
        contentPadding = PaddingValues(vertical = 14.dp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("host_toggle_server_button"),
      ) {
        Icon(
          imageVector = if (uiState.isServerRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
          contentDescription = null,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (uiState.isServerRunning) {
            stringResource(R.string.host_server_stop)
          } else {
            stringResource(R.string.host_server_start)
          },
          style = MaterialTheme.typography.labelLarge,
        )
      }
    }
  }
}

@Composable
private fun ConnectedClientsCard(clients: List<ConnectedClientInfo>) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, OutlineSubtle),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Devices,
          contentDescription = null,
          tint = ElectricCyan,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "${stringResource(R.string.host_clients_title)} (${clients.size})",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
      }

      if (clients.isEmpty()) {
        Text(
          text = stringResource(R.string.host_no_clients),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
      } else {
        clients.forEach { client ->
          Surface(
            color = ObsidianSurfaceHigh,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = "${client.deviceName} (${client.remoteAddress})",
                style = MaterialTheme.typography.labelLarge,
                color = EmeraldPulse,
              )
              Text(
                text = "Android ${client.androidVersion} • ${client.abi} • Ключ: ${client.keyFingerprint}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun HostAppsHeaderAndFilter(
  uiState: HostUiState,
  onRefreshApps: () -> Unit,
  onSearchChange: (String) -> Unit,
  onFilterSelect: (com.example.host.AppCategoryFilter) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "${stringResource(R.string.host_apps_title)} (${uiState.filteredApps.size})",
        style = MaterialTheme.typography.titleLarge,
        color = TextPrimary,
      )
      IconButton(
        onClick = onRefreshApps,
        modifier = Modifier.testTag("host_refresh_apps_button"),
      ) {
        Icon(
          imageVector = Icons.Default.Refresh,
          contentDescription = "Обновить список приложений",
          tint = HostCoral,
        )
      }
    }

    AppFilterBar(
      searchQuery = uiState.searchQuery,
      onSearchQueryChange = onSearchChange,
      selectedFilter = uiState.categoryFilter,
      onFilterSelected = onFilterSelect,
      totalCount = uiState.allApps.size,
      gamesCount = uiState.allApps.count { it.isGame },
      tvCount = uiState.allApps.count { it.isTvOptimized },
    )
  }
}

@Composable
private fun LoadingAppsBox() {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(120.dp),
    contentAlignment = Alignment.Center,
  ) {
    CircularProgressIndicator(color = HostCoral)
  }
}
