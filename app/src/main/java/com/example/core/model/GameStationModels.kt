package com.example.core.model

enum class DeviceRole {
  HOST,
  CLIENT,
}

enum class DiscoverySource {
  NSD_MDNS,
  UDP_BEACON,
  MANUAL_IP,
}

enum class StreamResolution(
  val label: String,
  val longEdge: Int,
  val shortEdge: Int,
  val userSelectable: Boolean = true,
) {
  FWVGA_480P(label = "480p", longEdge = 848, shortEdge = 480, userSelectable = false),
  QHD_528P(label = "528p", longEdge = 960, shortEdge = 540, userSelectable = false),
  HD_720P(label = "720p", longEdge = 1280, shortEdge = 720, userSelectable = true),
  FHD_1080P(label = "1080p", longEdge = 1920, shortEdge = 1080, userSelectable = true),
}

enum class MouseMode {
  CURSOR,
  CROSSHAIR,
}

enum class StreamBottleneck(val label: String) {
  NONE("Норма"),
  HOST_ENCODER("HOST (кодирование)"),
  NETWORK("Сеть (передача)"),
  CLIENT_DECODE("CLIENT (декодирование)"),
  CLIENT_RENDER("CLIENT (отображение)"),
}

data class StreamConfig(
  val resolution: StreamResolution = StreamResolution.HD_720P,
  val fps: Int = 30,
  val bitrateKbps: Int = 6000,
  val lowLatencyMode: Boolean = true,
  val adaptiveQuality: Boolean = true,
) {
  companion object {
    /** Balanced default profile avoiding aggressive max-everything spikes on Wi-Fi / Android TV. */
    fun recommendedBalanced(): StreamConfig = StreamConfig(
      resolution = StreamResolution.HD_720P,
      fps = 30,
      bitrateKbps = 6000,
      lowLatencyMode = true,
      adaptiveQuality = true,
    )
  }
}

data class StreamStats(
  val fps: Int = 0,
  val captureFps: Int = 0,
  val encodeFps: Int = 0,
  val decodeFps: Int = 0,
  val renderedFps: Int = 0,
  val bitrateKbps: Int = 0,
  val targetBitrateKbps: Int = 0,
  val availableBitrateKbps: Int = 0,
  val width: Int = 0,
  val height: Int = 0,
  val codecName: String = "",
  val codecMimeType: String = "",
  val isHardwareCodec: Boolean? = null,
  val codecDetail: String = "",
  val codecFallbackWarning: String = "",
  val mediaCodecMaxProfile: String = "",
  val iceState: String = "IDLE",
  val candidateType: String = "",
  val packetsLost: Long = 0L,
  val packetLossPercent: Double = 0.0,
  val rttMs: Long? = null,
  val jitterMs: Double? = null,
  val processingTimeMs: Double? = null,
  val frameSendDelayMs: Double? = null,
  val jitterBufferDelayMs: Double? = null,
  val framesDropped: Long = 0L,
  val keyFramesCount: Long = 0L,
  val nackCount: Long = 0L,
  val pliCount: Long = 0L,
  val freezeCount: Long = 0L,
  val freezeDurationMs: Long = 0L,
  val qualityLimitationReason: String = "",
  val adaptiveNote: String = "",
  val bottleneck: StreamBottleneck = StreamBottleneck.NONE,
  val bottleneckDetail: String = "",
  val videoScalingMismatch: Boolean = false,
  val renderResolutionChanges: Int = 0,
)

sealed interface HostStreamingState {
  data object Idle : HostStreamingState
  data object Starting : HostStreamingState
  data class Streaming(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateKbps: Int,
    val activePeerCount: Int,
    val lowLatencyMode: Boolean = true,
    val adaptiveQuality: Boolean = true,
    val adaptationSummary: String = "",
  ) : HostStreamingState
  data class Error(val message: String) : HostStreamingState
}

sealed interface ClientStreamingState {
  data object Idle : ClientStreamingState
  data class WaitingForHost(val message: String) : ClientStreamingState
  data object Negotiating : ClientStreamingState
  data object Streaming : ClientStreamingState
  data object ReconnectingIce : ClientStreamingState
  data class Error(val message: String) : ClientStreamingState
}

data class DeviceProfile(
  val deviceName: String,
  val manufacturer: String,
  val model: String,
  val androidVersion: String,
  val sdkInt: Int,
  val primaryAbi: String,
  val supportedAbis: List<String>,
  val isTv: Boolean,
  val localIpAddresses: List<String>,
)

data class DiscoveredHost(
  val id: String,
  val name: String,
  val model: String,
  val hostAddress: String,
  val port: Int,
  val androidVersion: String,
  val abi: String,
  val discoverySource: DiscoverySource,
  val lastSeenMs: Long,
)

data class HostAppInfo(
  val packageName: String,
  val label: String,
  val versionName: String,
  val isGame: Boolean,
  val isTvOptimized: Boolean,
  val iconBase64: String? = null,
)

data class ConnectedClientInfo(
  val clientId: String,
  val deviceName: String,
  val model: String,
  val remoteAddress: String,
  val abi: String,
  val androidVersion: String,
  val connectedAtMs: Long,
  val keyFingerprint: String,
)

sealed interface ClientConnectionState {
  data object Disconnected : ClientConnectionState
  data class Connecting(val hostAddress: String, val port: Int) : ClientConnectionState
  data class Handshaking(val hostName: String, val hostAddress: String) : ClientConnectionState
  data class Reconnecting(
    val host: DiscoveredHost,
    val attempt: Int,
    val maxAttempts: Int,
    val reason: String,
  ) : ClientConnectionState
  data class Connected(
    val host: DiscoveredHost,
    val keyFingerprint: String,
    val latencyMs: Long?,
  ) : ClientConnectionState
  data class Error(val message: String) : ClientConnectionState
}

data class ModuleReadiness(
  val id: String,
  val title: String,
  val statusText: String,
  val detail: String,
  val isActive: Boolean,
  val isSupportedOnDevice: Boolean,
)

data class LaunchFeedback(
  val packageName: String,
  val appLabel: String,
  val success: Boolean,
  val message: String,
  val timestampMs: Long,
)

data class InputDeviceStatus(
  val hasMouse: Boolean = false,
  val hasKeyboard: Boolean = false,
  val hasTvRemoteDpad: Boolean = false,
  val mouseNames: List<String> = emptyList(),
  val keyboardNames: List<String> = emptyList(),
)

data class HostAccessibilityStatus(
  val isServiceEnabledInSettings: Boolean = false,
  val isServiceConnected: Boolean = false,
  val supportsDragContinueApi26: Boolean = false,
  val supportsImeKeyEventsApi33: Boolean = false,
  val maxGestureStrokes: Int = 0,
  val activeTouchSlotsCount: Int = 0,
  val cursorXNorm: Float = 0.5f,
  val cursorYNorm: Float = 0.5f,
  val heldKeysCount: Int = 0,
  val heldButtonsCount: Int = 0,
  val eventsProcessed: Long = 0L,
  val lastEventSummary: String = "Ожидание команд ввода",
  val lastLimitationNotice: String? = null,
)

data class RemoteHostInputStatus(
  val serviceConnected: Boolean = false,
  val serviceEnabled: Boolean = false,
  val supportsImeKeyEvents: Boolean = false,
  val message: String = "Статус ввода HOST не получен",
)

data class AndroidCompatibilityReport(
  val sdkInt: Int,
  val androidVersion: String,
  val primaryAbi: String,
  val isSupportedRange: Boolean,
  val supportsMediaProjection: Boolean,
  val supportsGestureDispatch: Boolean,
  val supportsDragContinuation: Boolean,
  val supportsAccessibilityIme: Boolean,
  val summary: String,
)
