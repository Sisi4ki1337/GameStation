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
) {
  HD_720P(label = "720p", longEdge = 1280, shortEdge = 720),
  FHD_1080P(label = "1080p", longEdge = 1920, shortEdge = 1080),
}

data class StreamConfig(
  val resolution: StreamResolution = StreamResolution.HD_720P,
  val fps: Int = 30,
  val bitrateKbps: Int = 6000,
)

data class StreamStats(
  val fps: Int = 0,
  val bitrateKbps: Int = 0,
  val width: Int = 0,
  val height: Int = 0,
  val codecName: String = "",
  val iceState: String = "IDLE",
  val packetsLost: Long = 0L,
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
