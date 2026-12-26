package com.example.ui.client

import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.client.ClientUiState
import com.example.client.ClientViewModel
import com.example.client.ClientWorkspaceTab
import com.example.core.model.ClientConnectionState
import com.example.core.model.ClientStreamingState
import com.example.core.model.DeviceRole
import com.example.core.model.DiscoveredHost
import com.example.core.model.DiscoverySource
import com.example.core.model.MouseMode
import com.example.core.model.StreamResolution
import com.example.ui.common.AppFilterBar
import com.example.ui.common.BadgePill
import com.example.ui.common.DeviceProfileStrip
import com.example.ui.common.GameStationTopBar
import com.example.ui.common.HostAppCard
import com.example.ui.common.LaunchFeedbackBanner
import com.example.ui.common.ModuleReadinessSection
import com.example.ui.input.TouchMappingCard
import com.example.ui.input.TouchMappingEditorDialog
import com.example.ui.streaming.FullscreenStreamOverlay
import com.example.ui.streaming.StreamSettingsControls
import com.example.ui.streaming.StreamTelemetryBadges
import com.example.ui.streaming.WebRtcVideoSurface
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineFocus
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import org.webrtc.EglBase

@Composable
fun ClientDashboardScreen(
  viewModel: ClientViewModel,
  onSwitchRole: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedHostForPin by remember { mutableStateOf<DiscoveredHost?>(null) }
  var showManualIpDialog by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    viewModel.startDiscovery()
    onDispose {
      viewModel.stopDiscovery()
    }
  }

  val connState = uiState.connectionState
  val wsRtt = (connState as? ClientConnectionState.Connected)?.latencyMs

  if (uiState.isFullscreen && connState is ClientConnectionState.Connected) {
    FullscreenStreamOverlay(
      videoTrack = uiState.remoteVideoTrack,
      eglContext = viewModel.eglContext,
      stats = uiState.streamStats,
      statusText = streamStatusTitle(uiState.streamingState),
      fallbackWsRttMs = wsRtt,
      inputDeviceStatus = uiState.inputDeviceStatus,
      remoteHostInputStatus = uiState.remoteHostInputStatus,
      inputForwardingEnabled = uiState.inputForwardingEnabled,
      pointerCaptureEnabled = uiState.pointerCaptureEnabled,
      systemPointerCaptureActive = uiState.systemPointerCaptureActive,
      mouseMode = uiState.mouseMode,
      cursorVisible = uiState.cursorVisible,
      captureRequestEpoch = uiState.captureRequestEpoch,
      releaseRequestEpoch = uiState.releaseRequestEpoch,
      aimSensitivityX = uiState.aimSensitivityX,
      aimSensitivityY = uiState.aimSensitivityY,
      hardwareScalerEnabled = uiState.hardwareScalerEnabled,
      touchMappingEnabled = uiState.touchMappingLibrary.enabled,
      activeTouchProfile = uiState.touchMappingLibrary.activeProfile(),
      onToggleInputForwarding = viewModel::setInputForwardingEnabled,
      onTogglePointerCapture = viewModel::setPointerCaptureEnabled,
      onToggleMouseMode = viewModel::toggleMouseMode,
      onAimSensitivityChange = viewModel::setAimSensitivity,
      onToggleHardwareScaler = viewModel::updateHardwareScalerEnabled,
      onRenderResolutionChanged = viewModel::onRenderResolutionChanged,
      onSystemPointerCaptureChanged = viewModel::onSystemPointerCaptureChanged,
      onWindowFocusLost = viewModel::onStreamWindowFocusLost,
      onOpenTouchEditor = viewModel::openTouchMappingEditor,
      onResetInputState = viewModel::resetInputState,
      onMotionEvent = viewModel.inputManager::handleMotionEvent,
      onKeyEvent = viewModel.inputManager::handleKeyEvent,
      onExitFullscreen = { viewModel.setFullscreen(false) },
      onStopStream = viewModel::stopStream,
    )
  } else {
    Column(
      modifier = modifier
        .fillMaxSize()
        .background(ObsidianBg),
    ) {
      GameStationTopBar(
        role = DeviceRole.CLIENT,
        onSwitchRole = onSwitchRole,
      )

      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 16.dp),
      ) {
        val isWide = maxWidth >= 760.dp

        if (connState is ClientConnectionState.Connected) {
          ConnectedClientWorkspace(
            uiState = uiState,
            connectedState = connState,
            eglContext = viewModel.eglContext,
            isWide = isWide,
            onDisconnect = viewModel::disconnect,
            onSelectTab = viewModel::setActiveTab,
            onRequestStartStream = viewModel::requestStartStream,
            onStopStream = viewModel::stopStream,
            onEnterFullscreen = { viewModel.setFullscreen(true) },
            onResolutionChange = viewModel::updateResolution,
            onFpsChange = viewModel::updateFps,
            onBitrateChange = viewModel::updateBitrate,
            onLowLatencyChange = viewModel::updateLowLatencyMode,
            onAdaptiveChange = viewModel::updateAdaptiveQuality,
            onToggleInputForwarding = viewModel::setInputForwardingEnabled,
            onTogglePointerCapture = viewModel::setPointerCaptureEnabled,
            onToggleMouseMode = viewModel::toggleMouseMode,
            onRenderResolutionChanged = viewModel::onRenderResolutionChanged,
            onSystemPointerCaptureChanged = viewModel::onSystemPointerCaptureChanged,
            onWindowFocusLost = viewModel::onStreamWindowFocusLost,
            onResetInputState = viewModel::resetInputState,
            onToggleTouchMapping = viewModel::setTouchMappingEnabled,
            onSelectTouchProfile = viewModel::selectTouchProfile,
            onCreateTouchProfile = viewModel::createTouchProfile,
            onDeleteTouchProfile = viewModel::deleteTouchProfile,
            onOpenTouchEditor = viewModel::openTouchMappingEditor,
            onMotionEvent = viewModel.inputManager::handleMotionEvent,
            onKeyEvent = viewModel.inputManager::handleKeyEvent,
            onRefreshApps = viewModel::refreshHostApps,
            onSearchChange = viewModel::setSearchQuery,
            onFilterSelect = viewModel::setCategoryFilter,
            onLaunchApp = viewModel::launchAppOnHost,
          )
        } else {
          DiscoveryAndConnectWorkspace(
            uiState = uiState,
            isWide = isWide,
            onRefreshScan = viewModel::refreshDiscovery,
            onOpenManualIp = {
              viewModel.clearError()
              showManualIpDialog = true
            },
            onSelectHost = { host ->
              viewModel.clearError()
              selectedHostForPin = host
            },
            onCancelReconnect = viewModel::disconnect,
            onDismissError = viewModel::clearError,
          )
        }
      }
    }
  }

  selectedHostForPin?.let { host ->
    PinPairingDialog(
      host = host,
      onConfirm = { pin ->
        selectedHostForPin = null
        viewModel.connectToHost(host, pin)
      },
      onDismiss = { selectedHostForPin = null },
    )
  }

  if (showManualIpDialog) {
    ManualIpDialog(
      onConfirm = { ip, port, pin ->
        showManualIpDialog = false
        viewModel.connectManualIp(ip, port, pin)
      },
      onDismiss = { showManualIpDialog = false },
    )
  }

  if (uiState.isTouchMappingEditorOpen) {
    TouchMappingEditorDialog(
      initialProfile = uiState.touchMappingLibrary.activeProfile(),
      onSave = { updated ->
        viewModel.saveTouchProfile(updated)
        viewModel.closeTouchMappingEditor()
      },
      onDismiss = viewModel::closeTouchMappingEditor,
    )
  }
}

@Composable
private fun DiscoveryAndConnectWorkspace(
  uiState: ClientUiState,
  isWide: Boolean,
  onRefreshScan: () -> Unit,
  onOpenManualIp: () -> Unit,
  onSelectHost: (DiscoveredHost) -> Unit,
  onCancelReconnect: () -> Unit,
  onDismissError: () -> Unit,
) {
  if (isWide) {
    Row(
      modifier = Modifier.fillMaxSize(),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      LazyColumn(
        modifier = Modifier
          .weight(0.45f)
          .fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        item {
          DiscoveryControlCard(
            uiState = uiState,
            onRefreshScan = onRefreshScan,
            onOpenManualIp = onOpenManualIp,
            onCancelReconnect = onCancelReconnect,
            onDismissError = onDismissError,
          )
        }
        item {
          DeviceProfileStrip(
            profile = uiState.deviceProfile,
            onRefresh = onRefreshScan,
          )
        }
        item { ModuleReadinessSection(uiState.modules) }
      }

      LazyColumn(
        modifier = Modifier
          .weight(0.55f)
          .fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        item {
          Text(
            text = "${stringResource(R.string.client_discovery_title)} (${uiState.discoveredHosts.size})",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
          )
        }
        if (uiState.discoveredHosts.isEmpty()) {
          item { EmptyHostsCard() }
        } else {
          items(uiState.discoveredHosts, key = { "${it.hostAddress}:${it.port}" }) { host ->
            DiscoveredHostCard(host = host, onConnectClick = { onSelectHost(host) })
          }
        }
        if (uiState.recentHosts.isNotEmpty()) {
          item {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "Недавние подключения",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
              )
            }
          }
          items(uiState.recentHosts, key = { it.id }) { host ->
            DiscoveredHostCard(host = host, onConnectClick = { onSelectHost(host) })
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
      item {
        DiscoveryControlCard(
          uiState = uiState,
          onRefreshScan = onRefreshScan,
          onOpenManualIp = onOpenManualIp,
          onCancelReconnect = onCancelReconnect,
          onDismissError = onDismissError,
        )
      }
      item {
        DeviceProfileStrip(
          profile = uiState.deviceProfile,
          onRefresh = onRefreshScan,
        )
      }
      item {
        Text(
          text = "${stringResource(R.string.client_discovery_title)} (${uiState.discoveredHosts.size})",
          style = MaterialTheme.typography.titleLarge,
          color = TextPrimary,
        )
      }
      if (uiState.discoveredHosts.isEmpty()) {
        item { EmptyHostsCard() }
      } else {
        items(uiState.discoveredHosts, key = { "${it.hostAddress}:${it.port}" }) { host ->
          DiscoveredHostCard(host = host, onConnectClick = { onSelectHost(host) })
        }
      }
      if (uiState.recentHosts.isNotEmpty()) {
        item {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.History,
              contentDescription = null,
              tint = TextSecondary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Недавние подключения",
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
            )
          }
        }
        items(uiState.recentHosts, key = { it.id }) { host ->
          DiscoveredHostCard(host = host, onConnectClick = { onSelectHost(host) })
        }
      }
      item { ModuleReadinessSection(uiState.modules) }
    }
  }
}

@Composable
private fun DiscoveryControlCard(
  uiState: ClientUiState,
  onRefreshScan: () -> Unit,
  onOpenManualIp: () -> Unit,
  onCancelReconnect: () -> Unit,
  onDismissError: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(1.dp, OutlineSubtle),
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
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (uiState.isScanning) {
            CircularProgressIndicator(
              color = ElectricCyan,
              strokeWidth = 2.5.dp,
              modifier = Modifier.size(20.dp),
            )
          } else {
            Icon(
              imageVector = Icons.Default.Radar,
              contentDescription = null,
              tint = ElectricCyan,
              modifier = Modifier.size(20.dp),
            )
          }
          Text(
            text = if (uiState.isScanning) "Поиск HOST в локальной сети…" else "Поиск остановлен",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
        }
      }

      when (val conn = uiState.connectionState) {
        is ClientConnectionState.Connecting -> {
          StatusAlertBox(
            text = "Подключение к ${conn.hostAddress}:${conn.port}…",
            bg = ElectricCyanContainer,
            fg = ElectricCyan,
          )
        }
        is ClientConnectionState.Handshaking -> {
          StatusAlertBox(
            text = "Проверка PIN и обмен ключами ECDH с ${conn.hostName}…",
            bg = ElectricCyanContainer,
            fg = ElectricCyan,
          )
        }
        is ClientConnectionState.Reconnecting -> {
          Surface(
            color = ObsidianSurfaceHigh,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
              ) {
                CircularProgressIndicator(
                  color = AmberWarn,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = "Потеряна связь с ${conn.host.name}. Попытка ${conn.attempt}/${conn.maxAttempts}…",
                  style = MaterialTheme.typography.bodyMedium,
                  color = AmberWarn,
                )
              }
              androidx.compose.material3.TextButton(onClick = onCancelReconnect) {
                Text(text = "Отмена", color = TextPrimary)
              }
            }
          }
        }
        is ClientConnectionState.Error -> {
          Surface(
            color = CrimsonContainer,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = conn.message,
                style = MaterialTheme.typography.bodyMedium,
                color = CrimsonError,
                modifier = Modifier.weight(1f),
              )
              androidx.compose.material3.TextButton(onClick = onDismissError) {
                Text(text = "OK", color = TextPrimary)
              }
            }
          }
        }
        else -> Unit
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          onClick = onRefreshScan,
          border = BorderStroke(1.dp, OutlineSubtle),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("client_scan_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = null,
            tint = ElectricCyan,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.client_scan_start),
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
          )
        }

        Button(
          onClick = onOpenManualIp,
          colors = ButtonDefaults.buttonColors(
            containerColor = ElectricCyan,
            contentColor = Color(0xFF081018),
          ),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("client_manual_ip_button"),
        ) {
          Icon(
            imageVector = Icons.Default.AddLink,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.client_manual_ip),
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }
    }
  }
}

@Composable
private fun StatusAlertBox(text: String, bg: Color, fg: Color) {
  Surface(
    color = bg,
    shape = MaterialTheme.shapes.small,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = fg,
      modifier = Modifier.padding(10.dp),
    )
  }
}

@Composable
private fun EmptyHostsCard() {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, OutlineSubtle),
  ) {
    Column(
      modifier = Modifier.padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = "Нет обнаруженных устройств HOST",
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Text(
        text = stringResource(R.string.client_no_devices),
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary,
      )
    }
  }
}

@Composable
private fun DiscoveredHostCard(
  host: DiscoveredHost,
  onConnectClick: () -> Unit,
) {
  var isFocused by remember { mutableStateOf(false) }
  val sourceLabel = when (host.discoverySource) {
    DiscoverySource.NSD_MDNS -> "mDNS"
    DiscoverySource.UDP_BEACON -> "LAN UDP"
    DiscoverySource.MANUAL_IP -> "Сохранён"
  }

  Card(
    onClick = onConnectClick,
    modifier = Modifier
      .fillMaxWidth()
      .onFocusChanged { isFocused = it.isFocused }
      .testTag("host_card_${host.hostAddress}"),
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) OutlineFocus else OutlineSubtle,
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.CastConnected,
            contentDescription = null,
            tint = ElectricCyan,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = host.name,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          BadgePill(
            text = sourceLabel,
            textColor = ElectricCyan,
            containerColor = ElectricCyanContainer,
          )
        }
        Text(
          text = "${host.hostAddress}:${host.port} • Android ${host.androidVersion} • ${host.abi}",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
      }

      Button(
        onClick = onConnectClick,
        colors = ButtonDefaults.buttonColors(
          containerColor = ElectricCyan,
          contentColor = Color(0xFF081018),
        ),
      ) {
        Text(text = "Войти", style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

@Composable
private fun ConnectedClientWorkspace(
  uiState: ClientUiState,
  connectedState: ClientConnectionState.Connected,
  eglContext: EglBase.Context,
  isWide: Boolean,
  onDisconnect: () -> Unit,
  onSelectTab: (ClientWorkspaceTab) -> Unit,
  onRequestStartStream: () -> Unit,
  onStopStream: () -> Unit,
  onEnterFullscreen: () -> Unit,
  onResolutionChange: (StreamResolution) -> Unit,
  onFpsChange: (Int) -> Unit,
  onBitrateChange: (Int) -> Unit,
  onLowLatencyChange: (Boolean) -> Unit,
  onAdaptiveChange: (Boolean) -> Unit,
  onToggleInputForwarding: (Boolean) -> Unit,
  onTogglePointerCapture: (Boolean) -> Unit,
  onToggleMouseMode: () -> Unit,
  onRenderResolutionChanged: (Int, Int, Int, Int) -> Unit,
  onSystemPointerCaptureChanged: (Boolean) -> Unit,
  onWindowFocusLost: () -> Unit,
  onResetInputState: () -> Unit,
  onToggleTouchMapping: (Boolean) -> Unit,
  onSelectTouchProfile: (String) -> Unit,
  onCreateTouchProfile: (String) -> Unit,
  onDeleteTouchProfile: (String) -> Unit,
  onOpenTouchEditor: () -> Unit,
  onMotionEvent: (MotionEvent, Int, Int) -> Boolean,
  onKeyEvent: (KeyEvent) -> Boolean,
  onRefreshApps: () -> Unit,
  onSearchChange: (String) -> Unit,
  onFilterSelect: (com.example.host.AppCategoryFilter) -> Unit,
  onLaunchApp: (String) -> Unit,
) {
  if (isWide) {
    Row(
      modifier = Modifier.fillMaxSize(),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      LazyColumn(
        modifier = Modifier
          .weight(0.55f)
          .fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        item { ConnectedHostBanner(connectedState, onDisconnect) }
        item {
          ClientVideoStreamCard(
            uiState = uiState,
            connectedState = connectedState,
            eglContext = eglContext,
            onRequestStartStream = onRequestStartStream,
            onStopStream = onStopStream,
            onEnterFullscreen = onEnterFullscreen,
            onResolutionChange = onResolutionChange,
            onFpsChange = onFpsChange,
            onBitrateChange = onBitrateChange,
            onLowLatencyChange = onLowLatencyChange,
            onAdaptiveChange = onAdaptiveChange,
            onRenderResolutionChanged = onRenderResolutionChanged,
            onSystemPointerCaptureChanged = onSystemPointerCaptureChanged,
            onWindowFocusLost = onWindowFocusLost,
            onMotionEvent = onMotionEvent,
            onKeyEvent = onKeyEvent,
          )
        }
        item {
          ClientInputStatusCard(
            uiState = uiState,
            onToggleInputForwarding = onToggleInputForwarding,
            onTogglePointerCapture = onTogglePointerCapture,
            onToggleMouseMode = onToggleMouseMode,
            onResetInputState = onResetInputState,
          )
        }
        item {
          TouchMappingCard(
            library = uiState.touchMappingLibrary,
            activeSlotsCount = uiState.activeTouchSlotsCount,
            onToggleEnabled = onToggleTouchMapping,
            onSelectProfile = onSelectTouchProfile,
            onOpenEditor = onOpenTouchEditor,
            onCreateProfile = onCreateTouchProfile,
            onDeleteProfile = onDeleteTouchProfile,
          )
        }
        item { ModuleReadinessSection(uiState.modules) }
      }

      LazyColumn(
        modifier = Modifier
          .weight(0.45f)
          .fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        item {
          ClientHostAppsHeader(
            uiState = uiState,
            onRefreshApps = onRefreshApps,
            onSearchChange = onSearchChange,
            onFilterSelect = onFilterSelect,
          )
        }
        uiState.launchFeedback?.let { feedback ->
          item { LaunchFeedbackBanner(feedback) }
        }
        if (uiState.isLoadingApps) {
          item {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator(color = ElectricCyan)
            }
          }
        } else {
          items(uiState.filteredHostApps, key = { it.packageName }) { app ->
            HostAppCard(
              app = app,
              actionLabel = stringResource(R.string.client_launch_app),
              accentColor = ElectricCyan,
              onAction = { onLaunchApp(app.packageName) },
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
      item { ConnectedHostBanner(connectedState, onDisconnect) }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = uiState.activeTab == ClientWorkspaceTab.STREAM,
            onClick = { onSelectTab(ClientWorkspaceTab.STREAM) },
            leadingIcon = {
              Icon(
                imageVector = Icons.Default.Tv,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
            },
            label = { Text("Видеопоток", style = MaterialTheme.typography.labelLarge) },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricCyanContainer,
              selectedLabelColor = ElectricCyan,
              containerColor = ObsidianSurfaceHigh,
              labelColor = TextSecondary,
            ),
            modifier = Modifier.testTag("client_tab_stream"),
          )
          FilterChip(
            selected = uiState.activeTab == ClientWorkspaceTab.APPS,
            onClick = { onSelectTab(ClientWorkspaceTab.APPS) },
            leadingIcon = {
              Icon(
                imageVector = Icons.Default.Apps,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
            },
            label = {
              Text(
                text = "Приложения (${uiState.hostApps.size})",
                style = MaterialTheme.typography.labelLarge,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricCyanContainer,
              selectedLabelColor = ElectricCyan,
              containerColor = ObsidianSurfaceHigh,
              labelColor = TextSecondary,
            ),
            modifier = Modifier.testTag("client_tab_apps"),
          )
        }
      }

      uiState.launchFeedback?.let { feedback ->
        item { LaunchFeedbackBanner(feedback) }
      }

      if (uiState.activeTab == ClientWorkspaceTab.STREAM) {
        item {
          ClientVideoStreamCard(
            uiState = uiState,
            connectedState = connectedState,
            eglContext = eglContext,
            onRequestStartStream = onRequestStartStream,
            onStopStream = onStopStream,
            onEnterFullscreen = onEnterFullscreen,
            onResolutionChange = onResolutionChange,
            onFpsChange = onFpsChange,
            onBitrateChange = onBitrateChange,
            onLowLatencyChange = onLowLatencyChange,
            onAdaptiveChange = onAdaptiveChange,
            onRenderResolutionChanged = onRenderResolutionChanged,
            onSystemPointerCaptureChanged = onSystemPointerCaptureChanged,
            onWindowFocusLost = onWindowFocusLost,
            onMotionEvent = onMotionEvent,
            onKeyEvent = onKeyEvent,
          )
        }
        item {
          ClientInputStatusCard(
            uiState = uiState,
            onToggleInputForwarding = onToggleInputForwarding,
            onTogglePointerCapture = onTogglePointerCapture,
            onToggleMouseMode = onToggleMouseMode,
            onResetInputState = onResetInputState,
          )
        }
        item {
          TouchMappingCard(
            library = uiState.touchMappingLibrary,
            activeSlotsCount = uiState.activeTouchSlotsCount,
            onToggleEnabled = onToggleTouchMapping,
            onSelectProfile = onSelectTouchProfile,
            onOpenEditor = onOpenTouchEditor,
            onCreateProfile = onCreateTouchProfile,
            onDeleteProfile = onDeleteTouchProfile,
          )
        }
        item { ModuleReadinessSection(uiState.modules) }
      } else {
        item {
          ClientHostAppsHeader(
            uiState = uiState,
            onRefreshApps = onRefreshApps,
            onSearchChange = onSearchChange,
            onFilterSelect = onFilterSelect,
          )
        }
        if (uiState.isLoadingApps) {
          item {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator(color = ElectricCyan)
            }
          }
        } else {
          items(uiState.filteredHostApps, key = { it.packageName }) { app ->
            HostAppCard(
              app = app,
              actionLabel = stringResource(R.string.client_launch_app),
              accentColor = ElectricCyan,
              onAction = { onLaunchApp(app.packageName) },
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientInputStatusCard(
  uiState: ClientUiState,
  onToggleInputForwarding: (Boolean) -> Unit,
  onTogglePointerCapture: (Boolean) -> Unit,
  onToggleMouseMode: () -> Unit,
  onResetInputState: () -> Unit,
) {
  val dev = uiState.inputDeviceStatus
  val hostStatus = uiState.remoteHostInputStatus

  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (hostStatus.serviceConnected) EmeraldPulse.copy(alpha = 0.55f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = "Управление (Мышь и клавиатура)",
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Surface(
          color = if (dev.hasMouse) EmeraldContainer else ObsidianSurfaceHigh,
          shape = RoundedCornerShape(6.dp),
          border = BorderStroke(1.dp, OutlineSubtle),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Mouse,
              contentDescription = null,
              tint = if (dev.hasMouse) EmeraldPulse else TextSecondary,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = if (dev.hasMouse) {
                "Мышь: ${dev.mouseNames.firstOrNull()?.take(18) ?: "подключена"}"
              } else {
                "Мышь: не обнаружена"
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (dev.hasMouse) EmeraldPulse else TextSecondary,
            )
          }
        }

        Surface(
          color = if (dev.hasKeyboard) EmeraldContainer else ObsidianSurfaceHigh,
          shape = RoundedCornerShape(6.dp),
          border = BorderStroke(1.dp, OutlineSubtle),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Keyboard,
              contentDescription = null,
              tint = if (dev.hasKeyboard) EmeraldPulse else TextSecondary,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = when {
                dev.hasKeyboard -> "Клавиатура: ${dev.keyboardNames.firstOrNull()?.take(18) ?: "подключена"}"
                dev.hasTvRemoteDpad -> "Клавиатура: TV-пульт"
                else -> "Клавиатура: не обнаружена"
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (dev.hasKeyboard) EmeraldPulse else TextSecondary,
            )
          }
        }
      }

      Surface(
        color = if (hostStatus.serviceConnected) EmeraldContainer else ObsidianSurfaceHigh,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "HOST AccessibilityService: ${hostStatus.message}",
          style = MaterialTheme.typography.labelMedium,
          color = if (hostStatus.serviceConnected) EmeraldPulse else AmberWarn,
          modifier = Modifier.padding(10.dp),
        )
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChip(
          selected = uiState.inputForwardingEnabled,
          onClick = { onToggleInputForwarding(!uiState.inputForwardingEnabled) },
          label = {
            Text(
              text = if (uiState.inputForwardingEnabled) "Передача ввода: ВКЛ" else "Передача ввода: ВЫКЛ",
              style = MaterialTheme.typography.labelMedium,
            )
          },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = ElectricCyanContainer,
            selectedLabelColor = ElectricCyan,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          modifier = Modifier.testTag("client_toggle_input"),
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || uiState.pointerCaptureEnabled || uiState.systemPointerCaptureActive) {
          val captureActive = uiState.pointerCaptureEnabled || uiState.systemPointerCaptureActive
          FilterChip(
            selected = captureActive,
            onClick = { onTogglePointerCapture(!captureActive) },
            label = {
              Text(
                text = if (captureActive) "Освободить мышь (СКМ)" else "Захват курсора (СКМ)",
                style = MaterialTheme.typography.labelMedium,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = CrimsonContainer,
              selectedLabelColor = CrimsonError,
              containerColor = ObsidianSurfaceHigh,
              labelColor = TextSecondary,
            ),
            modifier = Modifier.testTag("client_toggle_pointer_capture"),
          )
        }

        FilterChip(
          selected = uiState.mouseMode == MouseMode.CROSSHAIR,
          onClick = onToggleMouseMode,
          label = {
            Text(
              text = if (uiState.mouseMode == MouseMode.CROSSHAIR) "Режим: Прицел" else "Режим: Курсор",
              style = MaterialTheme.typography.labelMedium,
            )
          },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = EmeraldContainer,
            selectedLabelColor = EmeraldPulse,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          modifier = Modifier.testTag("client_toggle_mouse_mode"),
        )

        OutlinedButton(
          onClick = onResetInputState,
          border = BorderStroke(1.dp, OutlineSubtle),
          modifier = Modifier.testTag("client_reset_input_button"),
        ) {
          Icon(
            imageVector = Icons.Default.RestartAlt,
            contentDescription = null,
            tint = AmberWarn,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "Сброс клавиш (${uiState.heldInputsCount})",
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
          )
        }
      }

      Text(
        text = "Нажмите среднюю кнопку мыши (колёсико), чтобы захватить/освободить курсор. Клик СКМ в игру не передаётся. Автосброс срабатывает при потере фокуса, остановке потока и отключении.",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )

      uiState.pointerCaptureNotice?.let { notice ->
        Surface(
          color = ObsidianSurfaceHigh,
          shape = MaterialTheme.shapes.small,
          border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = notice,
            style = MaterialTheme.typography.labelSmall,
            color = ElectricCyan,
            modifier = Modifier.padding(8.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun ClientVideoStreamCard(
  uiState: ClientUiState,
  connectedState: ClientConnectionState.Connected,
  eglContext: EglBase.Context,
  onRequestStartStream: () -> Unit,
  onStopStream: () -> Unit,
  onEnterFullscreen: () -> Unit,
  onResolutionChange: (StreamResolution) -> Unit,
  onFpsChange: (Int) -> Unit,
  onBitrateChange: (Int) -> Unit,
  onLowLatencyChange: (Boolean) -> Unit,
  onAdaptiveChange: (Boolean) -> Unit,
  onRenderResolutionChanged: (Int, Int, Int, Int) -> Unit,
  onSystemPointerCaptureChanged: (Boolean) -> Unit,
  onWindowFocusLost: () -> Unit,
  onMotionEvent: (MotionEvent, Int, Int) -> Boolean,
  onKeyEvent: (KeyEvent) -> Boolean,
) {
  val videoTrack = uiState.remoteVideoTrack
  val streamState = uiState.streamingState

  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (videoTrack != null) ElectricCyan.copy(alpha = 0.6f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Видеопоток HOST (WebRTC)",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        if (videoTrack != null) {
          IconButton(
            onClick = onEnterFullscreen,
            modifier = Modifier.testTag("client_fullscreen_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Fullscreen,
              contentDescription = "На весь экран",
              tint = ElectricCyan,
            )
          }
        }
      }

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(16f / 9f)
          .clip(MaterialTheme.shapes.medium)
          .background(Color.Black),
        contentAlignment = Alignment.Center,
      ) {
        if (videoTrack != null) {
          WebRtcVideoSurface(
            videoTrack = videoTrack,
            eglContext = eglContext,
            enableInputCapture = uiState.inputForwardingEnabled,
            pointerCaptureEnabled = uiState.pointerCaptureEnabled,
            hideCursor = !uiState.cursorVisible,
            captureRequestEpoch = uiState.captureRequestEpoch,
            releaseRequestEpoch = uiState.releaseRequestEpoch,
            hardwareScalerEnabled = uiState.hardwareScalerEnabled,
            onRenderResolutionChanged = onRenderResolutionChanged,
            onMotionEvent = onMotionEvent,
            onKeyEvent = onKeyEvent,
            onSystemPointerCaptureChanged = onSystemPointerCaptureChanged,
            onWindowFocusLost = onWindowFocusLost,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (streamState is ClientStreamingState.Negotiating ||
              streamState is ClientStreamingState.ReconnectingIce
            ) {
              CircularProgressIndicator(color = ElectricCyan)
            } else {
              Icon(
                imageVector = Icons.Default.Tv,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(36.dp),
              )
            }
            Text(
              text = streamStatusTitle(streamState),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      }

      StreamTelemetryBadges(
        stats = uiState.streamStats,
        statusText = streamStatusTitle(streamState),
        isActive = videoTrack != null,
        fallbackWsRttMs = connectedState.latencyMs,
      )

      StreamSettingsControls(
        config = uiState.streamConfig,
        onResolutionChange = onResolutionChange,
        onFpsChange = onFpsChange,
        onBitrateChange = onBitrateChange,
        onLowLatencyChange = onLowLatencyChange,
        onAdaptiveQualityChange = onAdaptiveChange,
        accentColor = ElectricCyan,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (videoTrack != null) {
          Button(
            onClick = onEnterFullscreen,
            colors = ButtonDefaults.buttonColors(
              containerColor = ElectricCyan,
              contentColor = Color(0xFF081018),
            ),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("client_enter_fullscreen_cta"),
          ) {
            Icon(
              imageVector = Icons.Default.Fullscreen,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Полный экран", style = MaterialTheme.typography.labelLarge)
          }

          OutlinedButton(
            onClick = onStopStream,
            border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.6f)),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier
              .weight(0.75f)
              .testTag("client_stop_stream_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Stop,
              contentDescription = null,
              tint = CrimsonError,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Стоп", color = CrimsonError, style = MaterialTheme.typography.labelLarge)
          }
        } else {
          Button(
            onClick = onRequestStartStream,
            colors = ButtonDefaults.buttonColors(
              containerColor = ElectricCyan,
              contentColor = Color(0xFF081018),
            ),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_request_stream_button"),
          ) {
            Icon(
              imageVector = Icons.Default.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Запросить видеопоток", style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }
  }
}

private fun streamStatusTitle(state: ClientStreamingState): String {
  return when (state) {
    ClientStreamingState.Idle -> "Поток не запущен (включите трансляцию на HOST)"
    is ClientStreamingState.WaitingForHost -> state.message
    ClientStreamingState.Negotiating -> "Установка WebRTC соединения (SDP/ICE)…"
    ClientStreamingState.Streaming -> "Видеопоток активен"
    ClientStreamingState.ReconnectingIce -> "Восстановление ICE-соединения…"
    is ClientStreamingState.Error -> "Ошибка: ${state.message}"
  }
}

@Composable
private fun ConnectedHostBanner(
  connected: ClientConnectionState.Connected,
  onDisconnect: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(1.dp, EmeraldPulse.copy(alpha = 0.6f)),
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
        Surface(
          color = EmeraldContainer,
          shape = RoundedCornerShape(8.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Lock,
              contentDescription = null,
              tint = EmeraldPulse,
              modifier = Modifier.size(15.dp),
            )
            Text(
              text = "Защищено • ${connected.latencyMs?.let { "${it} мс" } ?: "LAN"}",
              style = MaterialTheme.typography.labelMedium,
              color = EmeraldPulse,
            )
          }
        }

        OutlinedButton(
          onClick = onDisconnect,
          border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
          modifier = Modifier.testTag("client_disconnect_button"),
        ) {
          Icon(
            imageVector = Icons.Default.LinkOff,
            contentDescription = null,
            tint = CrimsonError,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.client_disconnect),
            color = CrimsonError,
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }

      Text(
        text = connected.host.name,
        style = MaterialTheme.typography.headlineSmall,
        color = TextPrimary,
      )
      Text(
        text = "${connected.host.hostAddress}:${connected.host.port} • Android ${connected.host.androidVersion} • ${connected.host.abi}",
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary,
      )
      Text(
        text = "Отпечаток сессии: ${connected.keyFingerprint}",
        style = MaterialTheme.typography.labelMedium,
        color = ElectricCyan,
      )
    }
  }
}

@Composable
private fun ClientHostAppsHeader(
  uiState: ClientUiState,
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
        text = "${stringResource(R.string.client_host_apps_title)} (${uiState.filteredHostApps.size})",
        style = MaterialTheme.typography.titleLarge,
        color = TextPrimary,
      )
      IconButton(
        onClick = onRefreshApps,
        modifier = Modifier.testTag("client_refresh_apps_button"),
      ) {
        Icon(
          imageVector = Icons.Default.Refresh,
          contentDescription = "Обновить список приложений HOST",
          tint = ElectricCyan,
        )
      }
    }

    AppFilterBar(
      searchQuery = uiState.searchQuery,
      onSearchQueryChange = onSearchChange,
      selectedFilter = uiState.categoryFilter,
      onFilterSelected = onFilterSelect,
      totalCount = uiState.hostApps.size,
      gamesCount = uiState.hostApps.count { it.isGame },
      tvCount = uiState.hostApps.count { it.isTvOptimized },
    )
  }
}
