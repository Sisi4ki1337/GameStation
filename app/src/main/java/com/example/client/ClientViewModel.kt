package com.example.client

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.model.ClientConnectionState
import com.example.core.model.ClientStreamingState
import com.example.core.model.DeviceProfile
import com.example.core.model.DiscoveredHost
import com.example.core.model.DiscoverySource
import com.example.core.model.HostAppInfo
import com.example.core.model.LaunchFeedback
import com.example.core.model.ModuleReadiness
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.model.StreamStats
import com.example.core.network.DeviceProfileProvider
import com.example.core.network.GameStationProtocol
import com.example.host.AppCategoryFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.VideoTrack

enum class ClientWorkspaceTab {
  STREAM,
  APPS,
}

data class ClientUiState(
  val deviceProfile: DeviceProfile,
  val isScanning: Boolean = false,
  val discoveredHosts: List<DiscoveredHost> = emptyList(),
  val recentHosts: List<DiscoveredHost> = emptyList(),
  val connectionState: ClientConnectionState = ClientConnectionState.Disconnected,
  val hostApps: List<HostAppInfo> = emptyList(),
  val filteredHostApps: List<HostAppInfo> = emptyList(),
  val isLoadingApps: Boolean = false,
  val searchQuery: String = "",
  val categoryFilter: AppCategoryFilter = AppCategoryFilter.ALL,
  val launchFeedback: LaunchFeedback? = null,
  val activeTab: ClientWorkspaceTab = ClientWorkspaceTab.STREAM,
  val streamConfig: StreamConfig = StreamConfig(),
  val streamingState: ClientStreamingState = ClientStreamingState.Idle,
  val streamStats: StreamStats = StreamStats(),
  val remoteVideoTrack: VideoTrack? = null,
  val isFullscreen: Boolean = false,
  val modules: List<ModuleReadiness> = emptyList(),
)

class ClientViewModel(application: Application) : AndroidViewModel(application) {

  private val container = AppContainer.get(application)
  private val discovery = container.discovery
  private val controller = container.clientController
  private val streamingManager = container.clientStreamingManager
  private val recentHostsStore = container.recentHostsStore

  val eglContext: EglBase.Context
    get() = streamingManager.eglContext

  private val searchQuery = MutableStateFlow("")
  private val categoryFilter = MutableStateFlow(AppCategoryFilter.ALL)
  private val deviceProfile = MutableStateFlow(DeviceProfileProvider.getDeviceProfile(application))
  private val activeTab = MutableStateFlow(ClientWorkspaceTab.STREAM)
  private val streamConfig = MutableStateFlow(StreamConfig())
  private val isFullscreen = MutableStateFlow(false)

  private val inputModule: ModuleReadiness = container.inputInspector.inspectReadiness()

  val uiState: StateFlow<ClientUiState> = combine(
    discovery.discoveredHosts,
    discovery.isScanning,
    recentHostsStore.recentHosts,
    controller.connectionState,
    controller.hostApps,
    controller.isLoadingApps,
    searchQuery,
    categoryFilter,
    controller.launchFeedback,
    deviceProfile,
    activeTab,
    streamConfig,
    streamingManager.streamingState,
    streamingManager.stats,
    streamingManager.remoteVideoTrack,
    isFullscreen,
  ) { values ->
    @Suppress("UNCHECKED_CAST")
    val hosts = values[0] as List<DiscoveredHost>
    val scanning = values[1] as Boolean
    @Suppress("UNCHECKED_CAST")
    val recent = values[2] as List<DiscoveredHost>
    val connState = values[3] as ClientConnectionState
    @Suppress("UNCHECKED_CAST")
    val apps = values[4] as List<HostAppInfo>
    val loadingApps = values[5] as Boolean
    val query = values[6] as String
    val filter = values[7] as AppCategoryFilter
    val feedback = values[8] as LaunchFeedback?
    val profile = values[9] as DeviceProfile
    val tab = values[10] as ClientWorkspaceTab
    val cfg = values[11] as StreamConfig
    val streamState = values[12] as ClientStreamingState
    val stats = values[13] as StreamStats
    val videoTrack = values[14] as VideoTrack?
    val fullscreen = values[15] as Boolean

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

    val isConnected = connState is ClientConnectionState.Connected
    val isStreaming = streamState is ClientStreamingState.Streaming
    val streamingModule = container.streamingInspector.inspectReadiness(
      isStreaming = isStreaming,
      statusOverride = when (streamState) {
        ClientStreamingState.Streaming -> "Приём ${stats.width}×${stats.height} • ${stats.fps} FPS"
        ClientStreamingState.Negotiating -> "Согласование SDP/ICE…"
        ClientStreamingState.ReconnectingIce -> "Восстановление ICE…"
        is ClientStreamingState.WaitingForHost -> "Ожидание HOST"
        is ClientStreamingState.Error -> "Ошибка WebRTC"
        ClientStreamingState.Idle -> null
      },
    )

    val modules = listOf(
      ModuleReadiness(
        id = "network",
        title = "Network (WebSocket + ECDH)",
        statusText = when (connState) {
          is ClientConnectionState.Connected -> "Защищено AES-256-GCM"
          is ClientConnectionState.Reconnecting -> "Переподключение ${connState.attempt}/${connState.maxAttempts}"
          else -> "Не подключено"
        },
        detail = "Командный канал WebSocket с аутентификацией по PIN и автопереподключением.",
        isActive = isConnected,
        isSupportedOnDevice = true,
      ),
      ModuleReadiness(
        id = "discovery",
        title = "Device Discovery (LAN)",
        statusText = if (scanning) "Сканирование mDNS + UDP" else "Пауза",
        detail = "Находит устройства HOST в локальной сети автоматически или через ручной ввод IP.",
        isActive = scanning,
        isSupportedOnDevice = true,
      ),
      streamingModule,
      inputModule,
    )

    ClientUiState(
      deviceProfile = profile,
      isScanning = scanning,
      discoveredHosts = hosts,
      recentHosts = recent,
      connectionState = connState,
      hostApps = apps,
      filteredHostApps = filtered,
      isLoadingApps = loadingApps,
      searchQuery = query,
      categoryFilter = filter,
      launchFeedback = feedback,
      activeTab = tab,
      streamConfig = cfg,
      streamingState = streamState,
      streamStats = stats,
      remoteVideoTrack = videoTrack,
      isFullscreen = fullscreen && isConnected,
      modules = modules,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000L),
    initialValue = ClientUiState(deviceProfile = deviceProfile.value),
  )

  fun startDiscovery() {
    deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
    discovery.startDiscovery()
  }

  fun refreshDiscovery() {
    deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
    if (!discovery.isScanning.value) {
      discovery.startDiscovery()
    } else {
      discovery.refreshProbe()
    }
  }

  fun stopDiscovery() {
    discovery.stopDiscovery()
  }

  fun connectToHost(host: DiscoveredHost, pin: String) {
    controller.connect(host, pin)
    viewModelScope.launch {
      recentHostsStore.saveHost(host.hostAddress, host.port, host.name)
    }
  }

  fun connectManualIp(ipAddress: String, portText: String, pin: String) {
    val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: GameStationProtocol.DEFAULT_WS_PORT
    val cleanIp = ipAddress.trim()
    val host = DiscoveredHost(
      id = "manual-$cleanIp:$port",
      name = cleanIp,
      model = "Ручной IP",
      hostAddress = cleanIp,
      port = port,
      androidVersion = "?",
      abi = "?",
      discoverySource = DiscoverySource.MANUAL_IP,
      lastSeenMs = System.currentTimeMillis(),
    )
    connectToHost(host, pin)
  }

  fun refreshHostApps() {
    controller.requestHostApps(includeIcons = true)
  }

  fun launchAppOnHost(packageName: String) {
    controller.launchAppOnHost(packageName)
  }

  fun setActiveTab(tab: ClientWorkspaceTab) {
    activeTab.value = tab
  }

  fun setFullscreen(fullscreen: Boolean) {
    isFullscreen.value = fullscreen
  }

  fun requestStartStream() {
    controller.requestStartStream(streamConfig.value)
  }

  fun stopStream() {
    isFullscreen.value = false
    controller.requestStopStream()
  }

  fun updateResolution(resolution: StreamResolution) {
    val updated = streamConfig.value.copy(resolution = resolution)
    streamConfig.value = updated
    controller.sendStreamSettings(updated)
  }

  fun updateFps(fps: Int) {
    val updated = streamConfig.value.copy(fps = fps)
    streamConfig.value = updated
    controller.sendStreamSettings(updated)
  }

  fun updateBitrate(bitrateKbps: Int) {
    val updated = streamConfig.value.copy(bitrateKbps = bitrateKbps)
    streamConfig.value = updated
    controller.sendStreamSettings(updated)
  }

  fun disconnect() {
    isFullscreen.value = false
    controller.disconnect()
  }

  fun clearError() {
    controller.clearError()
  }

  fun setSearchQuery(query: String) {
    searchQuery.value = query
  }

  fun setCategoryFilter(filter: AppCategoryFilter) {
    categoryFilter.value = filter
  }

  override fun onCleared() {
    stopDiscovery()
    super.onCleared()
  }
}
