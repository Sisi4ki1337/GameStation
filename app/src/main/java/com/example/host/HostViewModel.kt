package com.example.host

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.input.AndroidCompatibilityChecker
import com.example.core.model.AndroidCompatibilityReport
import com.example.core.model.ConnectedClientInfo
import com.example.core.model.DeviceProfile
import com.example.core.model.HostAccessibilityStatus
import com.example.core.model.HostAppInfo
import com.example.core.model.HostStreamingState
import com.example.core.model.LaunchFeedback
import com.example.core.model.ModuleReadiness
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.model.StreamStats
import com.example.core.network.DeviceProfileProvider
import com.example.host.input.HostInputServiceBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppCategoryFilter {
  ALL,
  GAMES,
  APPS,
  TV,
}

data class HostUiState(
  val deviceProfile: DeviceProfile,
  val isServerRunning: Boolean = false,
  val port: Int = 47680,
  val pairingPin: String = "",
  val connectedClients: List<ConnectedClientInfo> = emptyList(),
  val allApps: List<HostAppInfo> = emptyList(),
  val filteredApps: List<HostAppInfo> = emptyList(),
  val isLoadingApps: Boolean = true,
  val searchQuery: String = "",
  val categoryFilter: AppCategoryFilter = AppCategoryFilter.ALL,
  val lastLaunchFeedback: LaunchFeedback? = null,
  val errorMessage: String? = null,
  val streamConfig: StreamConfig = StreamConfig(),
  val streamingState: HostStreamingState = HostStreamingState.Idle,
  val streamStats: StreamStats = StreamStats(),
  val accessibilityStatus: HostAccessibilityStatus = HostAccessibilityStatus(),
  val compatibilityReport: AndroidCompatibilityReport = AndroidCompatibilityChecker.inspect(),
  val modules: List<ModuleReadiness> = emptyList(),
)

class HostViewModel(application: Application) : AndroidViewModel(application) {

  private val container = AppContainer.get(application)
  private val catalog = container.hostAppCatalog
  private val controller = container.hostController
  private val streamingManager = container.hostStreamingManager

  private val searchQuery = MutableStateFlow("")
  private val categoryFilter = MutableStateFlow(AppCategoryFilter.ALL)
  private val installedApps = MutableStateFlow<List<HostAppInfo>>(emptyList())
  private val isLoadingApps = MutableStateFlow(true)
  private val localLaunchFeedback = MutableStateFlow<LaunchFeedback?>(null)
  private val deviceProfile = MutableStateFlow(DeviceProfileProvider.getDeviceProfile(application))
  private val compatReport = AndroidCompatibilityChecker.inspect()

  val uiState: StateFlow<HostUiState> = combine(
    controller.state,
    installedApps,
    isLoadingApps,
    searchQuery,
    categoryFilter,
    localLaunchFeedback,
    deviceProfile,
    streamingManager.config,
    streamingManager.streamingState,
    streamingManager.stats,
    HostInputServiceBridge.status,
  ) { values ->
    val server = values[0] as HostServerController.ServerSnapshot
    @Suppress("UNCHECKED_CAST")
    val apps = values[1] as List<HostAppInfo>
    val loading = values[2] as Boolean
    val query = values[3] as String
    val filter = values[4] as AppCategoryFilter
    val localFeedback = values[5] as LaunchFeedback?
    val profile = values[6] as DeviceProfile
    val streamCfg = values[7] as StreamConfig
    val streamState = values[8] as HostStreamingState
    val stats = values[9] as StreamStats
    val a11yStatus = values[10] as HostAccessibilityStatus

    val filtered = apps.filter { app ->
      val matchesFilter = when (filter) {
        AppCategoryFilter.ALL -> true
        AppCategoryFilter.GAMES -> app.isGame
        AppCategoryFilter.APPS -> !app.isGame
        AppCategoryFilter.TV -> app.isTvOptimized
      }
      val q = query.trim()
      val matchesQuery = q.isEmpty() ||
        app.label.contains(q, ignoreCase = true) ||
        app.packageName.contains(q, ignoreCase = true)
      matchesFilter && matchesQuery
    }

    val isStreaming = streamState is HostStreamingState.Streaming
    val streamingModule = container.streamingInspector.inspectReadiness(
      isStreaming = isStreaming,
      statusOverride = when (streamState) {
        is HostStreamingState.Streaming -> "Активен (${streamState.width}×${streamState.height})"
        is HostStreamingState.Starting -> "Запуск MediaProjection…"
        is HostStreamingState.Error -> "Ошибка захвата"
        HostStreamingState.Idle -> null
      },
      liveStats = stats,
    )
    val inputModule = container.inputInspector.inspectReadiness(hostStatus = a11yStatus)

    val modules = listOf(
      ModuleReadiness(
        id = "network",
        title = "Network (WebSocket + ECDH)",
        statusText = if (server.isRunning) "Активен (:${server.port})" else "Остановлен",
        detail = "Локальный RFC 6455 сервер с обменом ключами ECDH P-256 и шифрованием AES-256-GCM.",
        isActive = server.isRunning,
        isSupportedOnDevice = true,
      ),
      ModuleReadiness(
        id = "discovery",
        title = "Device Discovery (LAN)",
        statusText = if (server.isRunning) "Вещание mDNS + UDP" else "Ожидание",
        detail = "Анонсирует устройство через NsdManager (_gamestation._tcp.) и UDP-маяк в локальной сети.",
        isActive = server.isRunning,
        isSupportedOnDevice = true,
      ),
      streamingModule,
      inputModule,
    )

    val feedback = listOfNotNull(server.lastLaunchFeedback, localFeedback)
      .maxByOrNull { it.timestampMs }

    HostUiState(
      deviceProfile = profile,
      isServerRunning = server.isRunning,
      port = server.port,
      pairingPin = server.pairingPin,
      connectedClients = server.connectedClients,
      allApps = apps,
      filteredApps = filtered,
      isLoadingApps = loading,
      searchQuery = query,
      categoryFilter = filter,
      lastLaunchFeedback = feedback,
      errorMessage = server.errorMessage,
      streamConfig = streamCfg,
      streamingState = streamState,
      streamStats = stats,
      accessibilityStatus = a11yStatus,
      compatibilityReport = compatReport,
      modules = modules,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000L),
    initialValue = HostUiState(
      deviceProfile = deviceProfile.value,
      compatibilityReport = compatReport,
    ),
  )

  init {
    HostInputServiceBridge.refreshSystemStatus(application)
    refreshApps(force = false)
  }

  fun refreshAccessibilityStatus() {
    HostInputServiceBridge.refreshSystemStatus(getApplication())
  }

  fun resetRemoteInput() {
    HostInputServiceBridge.resetAll("Ручной сброс клавиш на HOST")
  }

  fun toggleServer() {
    if (controller.state.value.isRunning) {
      HostScreenCaptureService.stop(getApplication())
      HostServerService.stop(getApplication())
    } else {
      deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
      HostServerService.start(getApplication())
    }
  }

  fun stopServerOnExit() {
    HostScreenCaptureService.stop(getApplication())
    if (controller.state.value.isRunning) {
      HostServerService.stop(getApplication())
    }
  }

  fun onMediaProjectionGranted(permissionData: Intent) {
    if (!controller.state.value.isRunning) {
      HostServerService.start(getApplication())
    }
    HostScreenCaptureService.start(getApplication(), permissionData)
  }

  fun stopStreaming() {
    HostScreenCaptureService.stop(getApplication())
  }

  fun updateResolution(resolution: StreamResolution) {
    streamingManager.updateConfig(streamingManager.config.value.copy(resolution = resolution))
  }

  fun updateFps(fps: Int) {
    streamingManager.updateConfig(streamingManager.config.value.copy(fps = fps))
  }

  fun updateBitrate(bitrateKbps: Int) {
    streamingManager.updateConfig(streamingManager.config.value.copy(bitrateKbps = bitrateKbps))
  }

  fun updateLowLatencyMode(enabled: Boolean) {
    streamingManager.updateConfig(streamingManager.config.value.copy(lowLatencyMode = enabled))
  }

  fun updateAdaptiveQuality(enabled: Boolean) {
    streamingManager.updateConfig(streamingManager.config.value.copy(adaptiveQuality = enabled))
  }

  fun regeneratePin() {
    controller.regeneratePin()
  }

  fun refreshNetworkInfo() {
    deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
    controller.refreshDiscoveryAdvertisement()
  }

  fun refreshApps(force: Boolean = true) {
    viewModelScope.launch {
      isLoadingApps.value = true
      installedApps.value = catalog.loadLaunchableApps(forceRefresh = force, includeIcons = true)
      isLoadingApps.value = false
    }
  }

  fun setSearchQuery(query: String) {
    searchQuery.value = query
  }

  fun setCategoryFilter(filter: AppCategoryFilter) {
    categoryFilter.value = filter
  }

  fun launchLocalApp(packageName: String) {
    val result = catalog.launchApp(packageName)
    localLaunchFeedback.value = LaunchFeedback(
      packageName = result.packageName,
      appLabel = result.appLabel,
      success = result.success,
      message = result.message,
      timestampMs = System.currentTimeMillis(),
    )
  }
}
