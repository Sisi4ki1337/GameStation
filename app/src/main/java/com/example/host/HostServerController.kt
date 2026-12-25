package com.example.host

import android.content.Context
import com.example.core.discovery.LanDeviceDiscovery
import com.example.core.model.ConnectedClientInfo
import com.example.core.model.LaunchFeedback
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.network.AppsListResponse
import com.example.core.network.AuthRequest
import com.example.core.network.AuthResult
import com.example.core.network.DeviceProfileProvider
import com.example.core.network.EncryptedEnvelope
import com.example.core.network.GameStationProtocol
import com.example.core.network.GetAppsRequest
import com.example.core.network.HelloChallenge
import com.example.core.network.HostAppDto
import com.example.core.network.LaunchAppRequest
import com.example.core.network.LaunchAppResponse
import com.example.core.network.LocalWebSocketServer
import com.example.core.network.PingPayload
import com.example.core.network.PongPayload
import com.example.core.network.RtcIceDto
import com.example.core.network.RtcSdpDto
import com.example.core.network.SecureCommandEnvelope
import com.example.core.network.StreamConfigDto
import com.example.core.network.StreamStatusDto
import com.example.core.network.StreamStopDto
import com.example.core.network.WireEnvelope
import com.example.core.security.SessionCryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.KeyPair
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class HostServerController(
  private val context: Context,
  private val appCatalog: HostAppCatalog,
  private val discovery: LanDeviceDiscovery,
  private val streamingManager: HostStreamingManager,
) {

  data class ServerSnapshot(
    val isRunning: Boolean = false,
    val port: Int = GameStationProtocol.DEFAULT_WS_PORT,
    val pairingPin: String = SessionCryptoManager.generatePairingPin(),
    val serverId: String = UUID.randomUUID().toString(),
    val connectedClients: List<ConnectedClientInfo> = emptyList(),
    val lastLaunchFeedback: LaunchFeedback? = null,
    val errorMessage: String? = null,
  )

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val moshi = GameStationProtocol.moshi
  private val wireAdapter = moshi.adapter(WireEnvelope::class.java)
  private val helloAdapter = moshi.adapter(HelloChallenge::class.java)
  private val authReqAdapter = moshi.adapter(AuthRequest::class.java)
  private val authResAdapter = moshi.adapter(AuthResult::class.java)
  private val encryptedAdapter = moshi.adapter(EncryptedEnvelope::class.java)
  private val commandAdapter = moshi.adapter(SecureCommandEnvelope::class.java)
  private val getAppsAdapter = moshi.adapter(GetAppsRequest::class.java)
  private val appsListAdapter = moshi.adapter(AppsListResponse::class.java)
  private val launchReqAdapter = moshi.adapter(LaunchAppRequest::class.java)
  private val launchResAdapter = moshi.adapter(LaunchAppResponse::class.java)
  private val pingAdapter = moshi.adapter(PingPayload::class.java)
  private val pongAdapter = moshi.adapter(PongPayload::class.java)
  private val streamConfigAdapter = moshi.adapter(StreamConfigDto::class.java)
  private val streamStatusAdapter = moshi.adapter(StreamStatusDto::class.java)
  private val streamStopAdapter = moshi.adapter(StreamStopDto::class.java)
  private val rtcSdpAdapter = moshi.adapter(RtcSdpDto::class.java)
  private val rtcIceAdapter = moshi.adapter(RtcIceDto::class.java)

  private val _state = MutableStateFlow(ServerSnapshot())
  val state: StateFlow<ServerSnapshot> = _state.asStateFlow()

  private class PendingHandshake(
    val keyPair: KeyPair,
    val saltBase64: String,
    val serverPublicKeyBase64: String,
  )

  private class AuthenticatedSession(
    val session: LocalWebSocketServer.ClientSession,
    val info: ConnectedClientInfo,
    val keys: SessionCryptoManager.SessionKeys,
  )

  private val pendingHandshakes = ConcurrentHashMap<String, PendingHandshake>()
  private val authenticatedSessions = ConcurrentHashMap<String, AuthenticatedSession>()

  private var wsServer: LocalWebSocketServer? = null

  init {
    streamingManager.signalingDelegate = object : HostStreamingManager.SignalingDelegate {
      override fun sendOffer(sessionId: String, sdp: RtcSdpDto) {
        val auth = authenticatedSessions[sessionId] ?: return
        scope.launch {
          sendEncryptedResponse(
            auth = auth,
            action = GameStationProtocol.ACTION_RTC_OFFER,
            bodyJson = rtcSdpAdapter.toJson(sdp),
          )
        }
      }

      override fun sendIceCandidate(sessionId: String, ice: RtcIceDto) {
        val auth = authenticatedSessions[sessionId] ?: return
        scope.launch {
          sendEncryptedResponse(
            auth = auth,
            action = GameStationProtocol.ACTION_RTC_ICE,
            bodyJson = rtcIceAdapter.toJson(ice),
          )
        }
      }

      override fun broadcastStreamStatus(status: StreamStatusDto) {
        val json = streamStatusAdapter.toJson(status)
        authenticatedSessions.values.forEach { auth ->
          scope.launch {
            sendEncryptedResponse(
              auth = auth,
              action = GameStationProtocol.ACTION_STREAM_STATUS,
              bodyJson = json,
            )
          }
        }
      }

      override fun sendStreamStatus(sessionId: String, status: StreamStatusDto) {
        val auth = authenticatedSessions[sessionId] ?: return
        scope.launch {
          sendEncryptedResponse(
            auth = auth,
            action = GameStationProtocol.ACTION_STREAM_STATUS,
            bodyJson = streamStatusAdapter.toJson(status),
          )
        }
      }

      override fun getAuthenticatedSessionIds(): List<String> {
        return authenticatedSessions.keys.toList()
      }
    }
  }

  fun startServer() {
    if (_state.value.isRunning) return
    val profile = DeviceProfileProvider.getDeviceProfile(context)
    val serverId = _state.value.serverId

    val listener = object : LocalWebSocketServer.Listener {
      override fun onClientConnected(session: LocalWebSocketServer.ClientSession) {
        val keyPair = SessionCryptoManager.generateEcKeyPair()
        val salt = SessionCryptoManager.generateSaltBase64()
        val serverPub = SessionCryptoManager.encodePublicKey(keyPair.public)
        pendingHandshakes[session.id] = PendingHandshake(
          keyPair = keyPair,
          saltBase64 = salt,
          serverPublicKeyBase64 = serverPub,
        )

        val currentProfile = DeviceProfileProvider.getDeviceProfile(context)
        val challenge = HelloChallenge(
          serverId = serverId,
          hostName = currentProfile.deviceName,
          hostModel = currentProfile.model,
          androidVersion = currentProfile.androidVersion,
          abi = currentProfile.primaryAbi,
          serverPublicKeyBase64 = serverPub,
          saltBase64 = salt,
        )
        val envelope = WireEnvelope(
          type = GameStationProtocol.TYPE_HELLO_CHALLENGE,
          payload = helloAdapter.toJson(challenge),
        )
        scope.launch {
          session.sendText(wireAdapter.toJson(envelope))
        }
      }

      override fun onTextMessage(session: LocalWebSocketServer.ClientSession, message: String) {
        scope.launch {
          handleIncomingMessage(session, message)
        }
      }

      override fun onClientDisconnected(session: LocalWebSocketServer.ClientSession, reason: String) {
        pendingHandshakes.remove(session.id)
        authenticatedSessions.remove(session.id)
        streamingManager.onClientDisconnected(session.id)
        publishConnectedClients()
      }

      override fun onServerError(error: Throwable) {
        _state.value = _state.value.copy(
          errorMessage = error.localizedMessage ?: "Ошибка локального сервера",
        )
      }
    }

    val server = runCatching {
      LocalWebSocketServer(GameStationProtocol.DEFAULT_WS_PORT, listener).apply { start() }
    }.getOrElse {
      runCatching {
        LocalWebSocketServer(0, listener).apply { start() }
      }.getOrElse { err ->
        _state.value = _state.value.copy(
          isRunning = false,
          errorMessage = "Не удалось запустить сервер: ${err.localizedMessage}",
        )
        return
      }
    }

    wsServer = server
    _state.value = _state.value.copy(
      isRunning = true,
      port = server.boundPort,
      errorMessage = null,
    )
    discovery.startHostBroadcast(serverId = serverId, profile = profile, wsPort = server.boundPort)
  }

  fun stopServer() {
    streamingManager.stopStreaming(notifyServiceStop = true)
    discovery.stopHostBroadcast()
    wsServer?.stop()
    wsServer = null
    pendingHandshakes.clear()
    authenticatedSessions.clear()
    _state.value = _state.value.copy(
      isRunning = false,
      connectedClients = emptyList(),
      errorMessage = null,
    )
  }

  fun regeneratePin() {
    _state.value = _state.value.copy(pairingPin = SessionCryptoManager.generatePairingPin())
  }

  fun refreshDiscoveryAdvertisement() {
    if (!_state.value.isRunning) return
    val profile = DeviceProfileProvider.getDeviceProfile(context)
    discovery.startHostBroadcast(
      serverId = _state.value.serverId,
      profile = profile,
      wsPort = _state.value.port,
    )
  }

  private suspend fun handleIncomingMessage(
    session: LocalWebSocketServer.ClientSession,
    raw: String,
  ) {
    val wire = runCatching { wireAdapter.fromJson(raw) }.getOrNull() ?: return
    when (wire.type) {
      GameStationProtocol.TYPE_AUTH_REQUEST -> {
        val pending = pendingHandshakes.remove(session.id) ?: return
        val req = runCatching { authReqAdapter.fromJson(wire.payload) }.getOrNull() ?: return
        val clientPub = runCatching {
          SessionCryptoManager.decodePublicKey(req.clientPublicKeyBase64)
        }.getOrNull()
        if (clientPub == null) {
          sendAuthFailure(session, "Некорректный открытый ключ клиента")
          return
        }

        val sessionKeys = SessionCryptoManager.deriveSessionKeys(
          localKeyPair = pending.keyPair,
          remotePublicKey = clientPub,
          pin = _state.value.pairingPin,
          saltBase64 = pending.saltBase64,
        )

        val expectedClientProof = SessionCryptoManager.computeAuthProof(
          authMacKey = sessionKeys.authMacKey,
          roleTag = "GAMESTATION_CLIENT_AUTH",
          serverPubBase64 = pending.serverPublicKeyBase64,
          clientPubBase64 = req.clientPublicKeyBase64,
          saltBase64 = pending.saltBase64,
        )

        if (!SessionCryptoManager.verifyAuthProof(expectedClientProof, req.proofMacBase64)) {
          sendAuthFailure(session, "Неверный PIN-код сопряжения")
          return
        }

        val serverProof = SessionCryptoManager.computeAuthProof(
          authMacKey = sessionKeys.authMacKey,
          roleTag = "GAMESTATION_SERVER_AUTH",
          serverPubBase64 = pending.serverPublicKeyBase64,
          clientPubBase64 = req.clientPublicKeyBase64,
          saltBase64 = pending.saltBase64,
        )

        val clientInfo = ConnectedClientInfo(
          clientId = req.clientId,
          deviceName = req.clientName,
          model = req.clientModel,
          remoteAddress = session.remoteAddress,
          abi = req.abi,
          androidVersion = req.androidVersion,
          connectedAtMs = System.currentTimeMillis(),
          keyFingerprint = sessionKeys.fingerprint,
        )
        authenticatedSessions[session.id] = AuthenticatedSession(
          session = session,
          info = clientInfo,
          keys = sessionKeys,
        )
        publishConnectedClients()

        val result = AuthResult(
          accepted = true,
          reason = "Сопряжение подтверждено",
          serverProofMacBase64 = serverProof,
          keyFingerprint = sessionKeys.fingerprint,
        )
        session.sendText(
          wireAdapter.toJson(
            WireEnvelope(
              type = GameStationProtocol.TYPE_AUTH_RESULT,
              payload = authResAdapter.toJson(result),
            ),
          ),
        )
        streamingManager.onClientAuthenticated(session.id)
      }

      GameStationProtocol.TYPE_ENCRYPTED -> {
        val auth = authenticatedSessions[session.id] ?: return
        val encrypted = runCatching { encryptedAdapter.fromJson(wire.payload) }.getOrNull() ?: return
        val plaintext = runCatching {
          SessionCryptoManager.decrypt(auth.keys.aesKey, encrypted.ivBase64, encrypted.ciphertextBase64)
        }.getOrNull() ?: return
        val command = runCatching { commandAdapter.fromJson(plaintext) }.getOrNull() ?: return
        handleSecureCommand(auth, command)
      }
    }
  }

  private suspend fun handleSecureCommand(
    auth: AuthenticatedSession,
    command: SecureCommandEnvelope,
  ) {
    when (command.action) {
      GameStationProtocol.ACTION_GET_APPS -> {
        val req = runCatching { getAppsAdapter.fromJson(command.bodyJson) }.getOrNull()
          ?: GetAppsRequest(includeIcons = true)
        val apps = appCatalog.loadLaunchableApps(includeIcons = req.includeIcons)
        val dtoList = apps.map { app ->
          HostAppDto(
            packageName = app.packageName,
            label = app.label,
            versionName = app.versionName,
            isGame = app.isGame,
            isTvOptimized = app.isTvOptimized,
            iconBase64 = app.iconBase64,
          )
        }
        sendEncryptedResponse(
          auth = auth,
          action = GameStationProtocol.ACTION_APPS_LIST,
          bodyJson = appsListAdapter.toJson(AppsListResponse(dtoList)),
        )
      }

      GameStationProtocol.ACTION_LAUNCH_APP -> {
        val req = runCatching { launchReqAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        val result = appCatalog.launchApp(req.packageName)
        _state.value = _state.value.copy(
          lastLaunchFeedback = LaunchFeedback(
            packageName = result.packageName,
            appLabel = result.appLabel,
            success = result.success,
            message = result.message,
            timestampMs = System.currentTimeMillis(),
          ),
        )
        sendEncryptedResponse(
          auth = auth,
          action = GameStationProtocol.ACTION_LAUNCH_RESULT,
          bodyJson = launchResAdapter.toJson(result),
        )
      }

      GameStationProtocol.ACTION_PING -> {
        val ping = runCatching { pingAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        sendEncryptedResponse(
          auth = auth,
          action = GameStationProtocol.ACTION_PONG,
          bodyJson = pongAdapter.toJson(PongPayload(echoedAtMs = ping.sentAtMs)),
        )
      }

      GameStationProtocol.ACTION_STREAM_REQUEST -> {
        val dto = runCatching { streamConfigAdapter.fromJson(command.bodyJson) }.getOrNull()
        val config = dto?.let { parseStreamConfig(it) }
        streamingManager.onClientRequestedStream(auth.session.id, config)
      }

      GameStationProtocol.ACTION_STREAM_SETTINGS -> {
        val dto = runCatching { streamConfigAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.updateConfig(parseStreamConfig(dto))
      }

      GameStationProtocol.ACTION_STREAM_STOP -> {
        val stop = runCatching { streamStopAdapter.fromJson(command.bodyJson) }.getOrNull()
        streamingManager.onClientDisconnected(auth.session.id)
        if (stop != null) {
          sendEncryptedResponse(
            auth = auth,
            action = GameStationProtocol.ACTION_STREAM_STATUS,
            bodyJson = streamStatusAdapter.toJson(
              StreamStatusDto(isStreaming = false, message = stop.reason),
            ),
          )
        }
      }

      GameStationProtocol.ACTION_RTC_ANSWER -> {
        val sdp = runCatching { rtcSdpAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.onAnswerReceived(auth.session.id, sdp)
      }

      GameStationProtocol.ACTION_RTC_ICE -> {
        val ice = runCatching { rtcIceAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.onIceCandidateReceived(auth.session.id, ice)
      }
    }
  }

  private fun parseStreamConfig(dto: StreamConfigDto): StreamConfig {
    val res = if (dto.resolution.equals("1080p", ignoreCase = true)) {
      StreamResolution.FHD_1080P
    } else {
      StreamResolution.HD_720P
    }
    val fps = if (dto.fps >= 50) 60 else 30
    val bitrate = dto.bitrateKbps.coerceIn(1500, 16000)
    return StreamConfig(resolution = res, fps = fps, bitrateKbps = bitrate)
  }

  private suspend fun sendEncryptedResponse(
    auth: AuthenticatedSession,
    action: String,
    bodyJson: String,
  ) {
    val inner = commandAdapter.toJson(SecureCommandEnvelope(action = action, bodyJson = bodyJson))
    val enc = SessionCryptoManager.encrypt(auth.keys.aesKey, inner)
    val envelope = WireEnvelope(
      type = GameStationProtocol.TYPE_ENCRYPTED,
      payload = encryptedAdapter.toJson(
        EncryptedEnvelope(ivBase64 = enc.ivBase64, ciphertextBase64 = enc.ciphertextBase64),
      ),
    )
    auth.session.sendText(wireAdapter.toJson(envelope))
  }

  private suspend fun sendAuthFailure(session: LocalWebSocketServer.ClientSession, reason: String) {
    val result = AuthResult(accepted = false, reason = reason)
    session.sendText(
      wireAdapter.toJson(
        WireEnvelope(
          type = GameStationProtocol.TYPE_AUTH_RESULT,
          payload = authResAdapter.toJson(result),
        ),
      ),
    )
    session.close(reason)
  }

  private fun publishConnectedClients() {
    _state.value = _state.value.copy(
      connectedClients = authenticatedSessions.values.map { it.info }.sortedByDescending { it.connectedAtMs },
    )
  }
}
