package com.example.client

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.client.input.ClientInputManager
import com.example.core.input.AndroidCompatibilityChecker
import com.example.core.input.TouchMappingLibrary
import com.example.core.input.TouchMappingProfile
import com.example.core.input.TouchMappingStore
import com.example.core.model.AndroidCompatibilityReport
import com.example.core.model.ClientConnectionState
import com.example.core.model.ClientStreamingState
import com.example.core.model.DeviceProfile
import com.example.core.model.DiscoveredHost
import com.example.core.model.DiscoverySource
import com.example.core.model.HostAppInfo
import com.example.core.model.InputDeviceStatus
import com.example.core.model.LaunchFeedback
import com.example.core.model.ModuleReadiness
import com.example.core.model.MouseMode
import com.example.core.model.RemoteHostInputStatus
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
  val hardwareScalerEnabled: Boolean = true,
  val inputDeviceStatus: InputDeviceStatus = InputDeviceStatus(),
  val remoteHostInputStatus: RemoteHostInputStatus = RemoteHostInputStatus(),
  val inputForwardingEnabled: Boolean = true,
  val pointerCaptureEnabled: Boolean = false,
  val systemPointerCaptureActive: Boolean = false,
  val cursorVisible: Boolean = true,
  val captureRequestEpoch: Int = 0,
  val releaseRequestEpoch: Int = 0,
  val pointerCaptureNotice: String? = null,
  val mouseMode: MouseMode = MouseMode.CURSOR,
  val aimSensitivityX: Float = 1.2f,
  val aimSensitivityY: Float = 1.2f,
  val heldInputsCount: Int = 0,
  val activeTouchSlotsCount: Int = 0,
  val touchMappingLibrary: TouchMappingLibrary = TouchMappingLibrary(),
  val isTouchMappingEditorOpen: Boolean = false,
  val compatibilityReport: AndroidCompatibilityReport = AndroidCompatibilityChecker.inspect(),
  val modules: List<ModuleReadiness> = emptyList(),
)

class ClientViewModel(application: Application) : AndroidViewModel(application) {

  private val container = AppContainer.get(application)
  private val discovery = container.discovery
  private val controller = container.clientController
  private val streamingManager = container.clientStreamingManager
  private val recentHostsStore = container.recentHostsStore
  private val touchMappingStore: TouchMappingStore = container.touchMappingStore
  val inputManager: ClientInputManager = container.clientInputManager

  val eglContext: EglBase.Context
    get() = streamingManager.eglContext

  private val searchQuery = MutableStateFlow("")
  private val categoryFilter = MutableStateFlow(AppCategoryFilter.ALL)
  private val deviceProfile = MutableStateFlow(DeviceProfileProvider.getDeviceProfile(application))
  private val activeTab = MutableStateFlow(ClientWorkspaceTab.STREAM)
  private val streamConfig = MutableStateFlow(StreamConfig())
  private val isFullscreen = MutableStateFlow(false)
  private val hardwareScalerEnabled = MutableStateFlow(true)
  private val isTouchMappingEditorOpen = MutableStateFlow(false)
  private val compatReport = AndroidCompatibilityChecker.inspect()

  private val cursorEpochBundleFlow = combine(
    inputManager.cursorVisible,
    inputManager.captureRequestEpoch,
    inputManager.releaseRequestEpoch,
  ) { visible, captureEpoch, releaseEpoch ->
    CursorEpochBundle(visible, captureEpoch, releaseEpoch)
  }

  private val mouseBundleFlow = combine(
    inputManager.mouseMode,
    inputManager.aimSensitivityX,
    inputManager.aimSensitivityY,
    inputManager.systemPointerCaptureActive,
    combine(hardwareScalerEnabled, cursorEpochBundleFlow) { hwScaler, cursorBundle ->
      hwScaler to cursorBundle
    },
  ) { mode, sensX, sensY, sysCapture, (hwScaler, cursorBundle) ->
    MouseUiBundle(
      mouseMode = mode,
      aimSensitivityX = sensX,
      aimSensitivityY = sensY,
      systemPointerCaptureActive = sysCapture,
      hardwareScalerEnabled = hwScaler,
      cursorVisible = cursorBundle.cursorVisible,
      captureRequestEpoch = cursorBundle.captureRequestEpoch,
      releaseRequestEpoch = cursorBundle.releaseRequestEpoch,
    )
  }

  private val inputFlow = combine(
    combine(
      inputManager.deviceStatus,
      inputManager.remoteHostStatus,
      inputManager.inputForwardingEnabled,
      inputManager.pointerCaptureEnabled,
      inputManager.heldInputsCount,
    ) { devStatus, hostStatus, forwarding, pointerCapture, heldCount ->
      InputCoreBundle(devStatus, hostStatus, forwarding, pointerCapture, heldCount)
    },
    combine(
      inputManager.pointerCaptureNotice,
      inputManager.activeTouchSlotsCount,
      touchMappingStore.library,
      isTouchMappingEditorOpen,
      mouseBundleFlow,
    ) { notice, activeSlots, library, editorOpen, mouseBundle ->
      InputExtraBundle(notice, activeSlots, library, editorOpen, mouseBundle)
    },
  ) { core, extra ->
    InputUiBundle(
      deviceStatus = core.deviceStatus,
      remoteHostStatus = core.remoteHostStatus,
      forwardingEnabled = core.forwardingEnabled,
      pointerCaptureEnabled = core.pointerCaptureEnabled,
      systemPointerCaptureActive = extra.mouseBundle.systemPointerCaptureActive,
      cursorVisible = extra.mouseBundle.cursorVisible,
      captureRequestEpoch = extra.mouseBundle.captureRequestEpoch,
      releaseRequestEpoch = extra.mouseBundle.releaseRequestEpoch,
      pointerCaptureNotice = extra.notice,
      mouseMode = extra.mouseBundle.mouseMode,
      aimSensitivityX = extra.mouseBundle.aimSensitivityX,
      aimSensitivityY = extra.mouseBundle.aimSensitivityY,
      hardwareScalerEnabled = extra.mouseBundle.hardwareScalerEnabled,
      heldCount = core.heldCount,
      activeTouchSlotsCount = extra.activeSlots,
      touchMappingLibrary = extra.library,
      isTouchMappingEditorOpen = extra.editorOpen,
    )
  }

  private data class CursorEpochBundle(
    val cursorVisible: Boolean,
    val captureRequestEpoch: Int,
    val releaseRequestEpoch: Int,
  )

  private data class MouseUiBundle(
    val mouseMode: MouseMode,
    val aimSensitivityX: Float,
    val aimSensitivityY: Float,
    val systemPointerCaptureActive: Boolean,
    val hardwareScalerEnabled: Boolean,
    val cursorVisible: Boolean,
    val captureRequestEpoch: Int,
    val releaseRequestEpoch: Int,
  )

  private data class InputExtraBundle(
    val notice: String?,
    val activeSlots: Int,
    val library: TouchMappingLibrary,
    val editorOpen: Boolean,
    val mouseBundle: MouseUiBundle,
  )

  private data class InputCoreBundle(
    val deviceStatus: InputDeviceStatus,
    val remoteHostStatus: RemoteHostInputStatus,
    val forwardingEnabled: Boolean,
    val pointerCaptureEnabled: Boolean,
    val heldCount: Int,
  )

  private data class InputUiBundle(
    val deviceStatus: InputDeviceStatus,
    val remoteHostStatus: RemoteHostInputStatus,
    val forwardingEnabled: Boolean,
    val pointerCaptureEnabled: Boolean,
    val systemPointerCaptureActive: Boolean,
    val cursorVisible: Boolean,
    val captureRequestEpoch: Int,
    val releaseRequestEpoch: Int,
    val pointerCaptureNotice: String?,
    val mouseMode: MouseMode,
    val aimSensitivityX: Float,
    val aimSensitivityY: Float,
    val hardwareScalerEnabled: Boolean,
    val heldCount: Int,
    val activeTouchSlotsCount: Int,
    val touchMappingLibrary: TouchMappingLibrary,
    val isTouchMappingEditorOpen: Boolean,
  )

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
    inputFlow,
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
    val inputUi = values[16] as InputUiBundle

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
      liveStats = stats,
    )
    val inputModule = container.inputInspector.inspectReadiness(
      clientDevices = inputUi.deviceStatus,
      isClientConnected = isConnected,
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
        detail = "Командный канал WebSocket (TCP_NODELAY) с проверкой PIN и автопереподключением.",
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
      hardwareScalerEnabled = inputUi.hardwareScalerEnabled,
      inputDeviceStatus = inputUi.deviceStatus,
      remoteHostInputStatus = inputUi.remoteHostStatus,
      inputForwardingEnabled = inputUi.forwardingEnabled,
      pointerCaptureEnabled = inputUi.pointerCaptureEnabled,
      systemPointerCaptureActive = inputUi.systemPointerCaptureActive,
      cursorVisible = inputUi.cursorVisible,
      captureRequestEpoch = inputUi.captureRequestEpoch,
      releaseRequestEpoch = inputUi.releaseRequestEpoch,
      pointerCaptureNotice = inputUi.pointerCaptureNotice,
      mouseMode = inputUi.mouseMode,
      aimSensitivityX = inputUi.aimSensitivityX,
      aimSensitivityY = inputUi.aimSensitivityY,
      heldInputsCount = inputUi.heldCount,
      activeTouchSlotsCount = inputUi.activeTouchSlotsCount,
      touchMappingLibrary = inputUi.touchMappingLibrary,
      isTouchMappingEditorOpen = inputUi.isTouchMappingEditorOpen,
      compatibilityReport = compatReport,
      modules = modules,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000L),
    initialValue = ClientUiState(
      deviceProfile = deviceProfile.value,
      compatibilityReport = compatReport,
    ),
  )

  init {
    inputManager.startDeviceMonitoring()
    val cam = touchMappingStore.library.value.activeProfile().cameraLook
    inputManager.setAimSensitivity(cam.sensitivityX, cam.sensitivityY)
  }

  fun startDiscovery() {
    deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
    discovery.startDiscovery()
    inputManager.refreshDevices()
  }

  fun refreshDiscovery() {
    deviceProfile.value = DeviceProfileProvider.getDeviceProfile(getApplication())
    inputManager.refreshDevices()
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
    if (!fullscreen) {
      inputManager.resetAll("Выход из полного экрана")
    }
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

  fun updateLowLatencyMode(enabled: Boolean) {
    val updated = streamConfig.value.copy(lowLatencyMode = enabled)
    streamConfig.value = updated
    controller.sendStreamSettings(updated)
  }

  fun updateAdaptiveQuality(enabled: Boolean) {
    val updated = streamConfig.value.copy(adaptiveQuality = enabled)
    streamConfig.value = updated
    controller.sendStreamSettings(updated)
  }

  fun setInputForwardingEnabled(enabled: Boolean) {
    inputManager.setInputForwardingEnabled(enabled)
  }

  fun setPointerCaptureEnabled(enabled: Boolean) {
    inputManager.setPointerCaptureEnabled(enabled)
  }

  fun setMouseMode(mode: MouseMode) {
    inputManager.setMouseMode(mode)
  }

  fun toggleMouseMode() {
    inputManager.toggleMouseMode()
  }

  fun setAimSensitivity(sensX: Float, sensY: Float) {
    inputManager.setAimSensitivity(sensX, sensY)
    val active = touchMappingStore.library.value.activeProfile()
    val avg = ((sensX + sensY) / 2f).coerceIn(0.15f, 4.0f)
    touchMappingStore.saveProfile(
      active.copy(
        cameraLook = active.cameraLook.copy(
          sensitivity = avg,
          sensitivityX = sensX.coerceIn(0.15f, 4.0f),
          sensitivityY = sensY.coerceIn(0.15f, 4.0f),
        ),
      ),
    )
  }

  fun updateHardwareScalerEnabled(enabled: Boolean) {
    hardwareScalerEnabled.value = enabled
  }

  fun onRenderResolutionChanged(videoWidth: Int, videoHeight: Int, viewWidth: Int, viewHeight: Int) {
    streamingManager.onRenderResolutionChanged(videoWidth, videoHeight, viewWidth, viewHeight)
  }

  fun onSystemPointerCaptureChanged(hasCapture: Boolean) {
    inputManager.onSystemPointerCaptureChanged(hasCapture)
  }

  fun onStreamWindowFocusLost() {
    inputManager.onWindowFocusLost()
  }

  fun setTouchMappingEnabled(enabled: Boolean) {
    touchMappingStore.setEnabled(enabled)
    if (!enabled) {
      inputManager.resetAll("Touch Mapping выключен")
    }
  }

  fun selectTouchProfile(profileId: String) {
    inputManager.resetAll("Смена профиля Touch Mapping")
    touchMappingStore.selectProfile(profileId)
    val cam = touchMappingStore.library.value.activeProfile().cameraLook
    inputManager.setAimSensitivity(cam.sensitivityX, cam.sensitivityY)
  }

  fun createTouchProfile(name: String) {
    val active = touchMappingStore.library.value.activeProfile()
    touchMappingStore.createProfile(name, basedOn = active)
    isTouchMappingEditorOpen.value = true
  }

  fun saveTouchProfile(profile: TouchMappingProfile) {
    touchMappingStore.saveProfile(profile)
    inputManager.setAimSensitivity(profile.cameraLook.sensitivityX, profile.cameraLook.sensitivityY)
  }

  fun deleteTouchProfile(profileId: String) {
    touchMappingStore.deleteProfile(profileId)
  }

  fun resetTouchProfilesToDefaults() {
    touchMappingStore.resetBuiltInDefaults()
  }

  fun openTouchMappingEditor() {
    inputManager.emergencyReleasePointerCapture("Открыт редактор Touch Mapping")
    isTouchMappingEditorOpen.value = true
  }

  fun closeTouchMappingEditor() {
    isTouchMappingEditorOpen.value = false
  }

  fun resetInputState() {
    inputManager.resetAll("Сброс пользователем на CLIENT")
  }

  fun disconnect() {
    isFullscreen.value = false
    isTouchMappingEditorOpen.value = false
    inputManager.emergencyReleasePointerCapture("Отключение от HOST")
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
    inputManager.stopDeviceMonitoring()
    super.onCleared()
  }
}
