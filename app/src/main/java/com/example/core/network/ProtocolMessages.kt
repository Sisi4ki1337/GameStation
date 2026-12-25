package com.example.core.network

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

object GameStationProtocol {
  const val DEFAULT_WS_PORT = 47680
  const val DISCOVERY_UDP_PORT = 47681
  const val NSD_SERVICE_TYPE = "_gamestation._tcp."

  const val TYPE_HELLO_CHALLENGE = "hello_challenge"
  const val TYPE_AUTH_REQUEST = "auth_request"
  const val TYPE_AUTH_RESULT = "auth_result"
  const val TYPE_ENCRYPTED = "encrypted"

  const val ACTION_GET_APPS = "get_apps"
  const val ACTION_APPS_LIST = "apps_list"
  const val ACTION_LAUNCH_APP = "launch_app"
  const val ACTION_LAUNCH_RESULT = "launch_result"
  const val ACTION_PING = "ping"
  const val ACTION_PONG = "pong"

  // Stage 2: Encrypted WebRTC signaling & stream control actions
  const val ACTION_STREAM_REQUEST = "stream_request"
  const val ACTION_STREAM_SETTINGS = "stream_settings"
  const val ACTION_STREAM_STOP = "stream_stop"
  const val ACTION_STREAM_STATUS = "stream_status"
  const val ACTION_RTC_OFFER = "rtc_offer"
  const val ACTION_RTC_ANSWER = "rtc_answer"
  const val ACTION_RTC_ICE = "rtc_ice"

  val moshi: Moshi = Moshi.Builder()
    .addLast(KotlinJsonAdapterFactory())
    .build()
}

@JsonClass(generateAdapter = true)
data class WireEnvelope(
  val type: String,
  val payload: String,
)

@JsonClass(generateAdapter = true)
data class HelloChallenge(
  val serverId: String,
  val hostName: String,
  val hostModel: String,
  val androidVersion: String,
  val abi: String,
  val serverPublicKeyBase64: String,
  val saltBase64: String,
)

@JsonClass(generateAdapter = true)
data class AuthRequest(
  val clientId: String,
  val clientName: String,
  val clientModel: String,
  val androidVersion: String,
  val abi: String,
  val clientPublicKeyBase64: String,
  val proofMacBase64: String,
)

@JsonClass(generateAdapter = true)
data class AuthResult(
  val accepted: Boolean,
  val reason: String,
  val serverProofMacBase64: String? = null,
  val keyFingerprint: String? = null,
)

@JsonClass(generateAdapter = true)
data class EncryptedEnvelope(
  val ivBase64: String,
  val ciphertextBase64: String,
)

@JsonClass(generateAdapter = true)
data class SecureCommandEnvelope(
  val action: String,
  val bodyJson: String,
)

@JsonClass(generateAdapter = true)
data class GetAppsRequest(
  val includeIcons: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class HostAppDto(
  val packageName: String,
  val label: String,
  val versionName: String,
  val isGame: Boolean,
  val isTvOptimized: Boolean,
  val iconBase64: String? = null,
)

@JsonClass(generateAdapter = true)
data class AppsListResponse(
  val apps: List<HostAppDto>,
)

@JsonClass(generateAdapter = true)
data class LaunchAppRequest(
  val packageName: String,
)

@JsonClass(generateAdapter = true)
data class LaunchAppResponse(
  val packageName: String,
  val appLabel: String,
  val success: Boolean,
  val message: String,
)

@JsonClass(generateAdapter = true)
data class PingPayload(
  val sentAtMs: Long,
)

@JsonClass(generateAdapter = true)
data class PongPayload(
  val echoedAtMs: Long,
)

@JsonClass(generateAdapter = true)
data class StreamConfigDto(
  val resolution: String,
  val fps: Int,
  val bitrateKbps: Int,
)

@JsonClass(generateAdapter = true)
data class StreamStopDto(
  val reason: String,
)

@JsonClass(generateAdapter = true)
data class StreamStatusDto(
  val isStreaming: Boolean,
  val width: Int = 0,
  val height: Int = 0,
  val fps: Int = 30,
  val bitrateKbps: Int = 6000,
  val message: String = "",
)

@JsonClass(generateAdapter = true)
data class RtcSdpDto(
  val type: String,
  val sdp: String,
)

@JsonClass(generateAdapter = true)
data class RtcIceDto(
  val sdpMid: String?,
  val sdpMLineIndex: Int,
  val candidate: String,
)

@JsonClass(generateAdapter = true)
data class DiscoveryBeaconPacket(
  val magic: String = "GAMESTATION_DISCOVERY_V1",
  val kind: String = "HOST_ANNOUNCE",
  val id: String = "",
  val name: String = "",
  val model: String = "",
  val port: Int = GameStationProtocol.DEFAULT_WS_PORT,
  val androidVersion: String = "",
  val abi: String = "",
)
