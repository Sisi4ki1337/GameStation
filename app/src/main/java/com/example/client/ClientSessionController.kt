package com.example.client

import android.content.Context
import com.example.client.input.ClientInputManager
import com.example.core.model.ClientConnectionState
import com.example.core.model.ClientStreamingState
import com.example.core.model.DiscoveredHost
import com.example.core.model.HostAppInfo
import com.example.core.model.LaunchFeedback
import com.example.core.model.RemoteHostInputStatus
import com.example.core.model.StreamConfig
import com.example.core.network.AppsListResponse
import com.example.core.network.AuthRequest
import com.example.core.network.AuthResult
import com.example.core.network.DeviceProfileProvider
import com.example.core.network.EncryptedEnvelope
import com.example.core.network.GameStationProtocol
import com.example.core.network.GetAppsRequest
import com.example.core.network.HelloChallenge
import com.example.core.network.HostInputStatusDto
import com.example.core.network.InputResetDto
import com.example.core.network.InputStateSyncDto
import com.example.core.network.KeyInputDto
import com.example.core.network.LaunchAppRequest
import com.example.core.network.LaunchAppResponse
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import com.example.core.network.PingPayload
import com.example.core.network.PongPayload
import com.example.core.network.RtcIceDto
import com.example.core.network.RtcSdpDto
import com.example.core.network.SecureCommandEnvelope
import com.example.core.network.StreamConfigDto
import com.example.core.network.StreamStatusDto
import com.example.core.network.StreamStopDto
import com.example.core.network.TouchResetDto
import com.example.core.network.TouchSlotsBatchDto
import com.example.core.network.WebSocketClientTransport
import com.example.core.network.WireEnvelope
import com.example.core.security.SessionCryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.KeyPair
import java.util.UUID

class ClientSessionController(
  private val context: Context,
  private val streamingManager: ClientStreamingManager,
  private val inputManager: ClientInputManager,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val transport = WebSocketClientTransport()
  private val clientId = UUID.randomUUID().toString()
  private val incomingQueue = Channel<String>(Channel.UNLIMITED)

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
  private val mouseMoveAdapter = moshi.adapter(MouseMoveInputDto::class.java)
  private val mouseButtonAdapter = moshi.adapter(MouseButtonInputDto::class.java)
  private val mouseScrollAdapter = moshi.adapter(MouseScrollInputDto::class.java)
  private val keyInputAdapter = moshi.adapter(KeyInputDto::class.java)
  private val inputSyncAdapter = moshi.adapter(InputStateSyncDto::class.java)
  private val inputResetAdapter = moshi.adapter(InputResetDto::class.java)
  private val touchSlotsAdapter = moshi.adapter(TouchSlotsBatchDto::class.java)
  private val touchResetAdapter = moshi.adapter(TouchResetDto::class.java)
  private val hostInputStatusAdapter = moshi.adapter(HostInputStatusDto::class.java)

  private val _connectionState = MutableStateFlow<ClientConnectionState>(ClientConnectionState.Disconnected)
  val connectionState: StateFlow<ClientConnectionState> = _connectionState.asStateFlow()

  private val _hostApps = MutableStateFlow<List<HostAppInfo>>(emptyList())
  val hostApps: StateFlow<List<HostAppInfo>> = _hostApps.asStateFlow()

  private val _isLoadingApps = MutableStateFlow(false)
  val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

  private val _launchFeedback = MutableStateFlow<LaunchFeedback?>(null)
  val launchFeedback: StateFlow<LaunchFeedback?> = _launchFeedback.asStateFlow()

  private var targetHost: DiscoveredHost? = null
  private var pendingPin: String = ""
  private var localKeyPair: KeyPair? = null
  private var serverPublicKeyBase64: String? = null
  private var saltBase64: String? = null

  @Volatile
  private var sessionKeys: SessionCryptoManager.SessionKeys? = null
  private var heartbeatJob: Job? = null
  private var reconnectJob: Job? = null

  @Volatile
  private var manualDisconnect = false

  @Volatile
  private var wasAuthenticatedOnce = false

  init {
    scope.launch {
      for (msg in incomingQueue) {
        handleMessage(msg)
      }
    }

    streamingManager.signalingDelegate = object : ClientStreamingManager.SignalingDelegate {
      override fun sendAnswer(sdp: RtcSdpDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_RTC_ANSWER,
          bodyJson = rtcSdpAdapter.toJson(sdp),
        )
      }

      override fun sendIceCandidate(ice: RtcIceDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_RTC_ICE,
          bodyJson = rtcIceAdapter.toJson(ice),
        )
      }

      override fun requestStreamRefresh() {
        requestStartStream(streamingManager.currentConfig)
      }
    }

    inputManager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_MOUSE_MOVE,
          bodyJson = mouseMoveAdapter.toJson(dto),
        )
      }

      override fun sendMouseButton(dto: MouseButtonInputDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_MOUSE_BUTTON,
          bodyJson = mouseButtonAdapter.toJson(dto),
        )
      }

      override fun sendMouseScroll(dto: MouseScrollInputDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_MOUSE_SCROLL,
          bodyJson = mouseScrollAdapter.toJson(dto),
        )
      }

      override fun sendKey(dto: KeyInputDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_KEY,
          bodyJson = keyInputAdapter.toJson(dto),
        )
      }

      override fun sendStateSync(dto: InputStateSyncDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_SYNC,
          bodyJson = inputSyncAdapter.toJson(dto),
        )
      }

      override fun sendInputReset(dto: InputResetDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_INPUT_RESET,
          bodyJson = inputResetAdapter.toJson(dto),
        )
      }

      override fun sendTouchSlots(dto: TouchSlotsBatchDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_TOUCH_SLOTS,
          bodyJson = touchSlotsAdapter.toJson(dto),
        )
      }

      override fun sendTouchReset(dto: TouchResetDto) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_TOUCH_RESET,
          bodyJson = touchResetAdapter.toJson(dto),
        )
      }
    }
  }

  fun connect(host: DiscoveredHost, pairingPin: String) {
    reconnectJob?.cancel()
    reconnectJob = null
    manualDisconnect = false
    wasAuthenticatedOnce = false
    _hostApps.value = emptyList()
    _launchFeedback.value = null
    inputManager.resetAll("Новое подключение")
    inputManager.updateRemoteHostStatus(RemoteHostInputStatus())
    streamingManager.stopStreaming(ClientStreamingState.Idle)
    openSocketAttempt(host, pairingPin.trim(), isReconnect = false)
  }

  private fun openSocketAttempt(host: DiscoveredHost, pin: String, isReconnect: Boolean) {
    heartbeatJob?.cancel()
    sessionKeys = null
    localKeyPair = null
    serverPublicKeyBase64 = null
    saltBase64 = null
    transport.disconnect()

    targetHost = host
    pendingPin = pin
    if (!isReconnect) {
      _connectionState.value = ClientConnectionState.Connecting(host.hostAddress, host.port)
    }

    transport.connect(
      hostAddress = host.hostAddress,
      port = host.port,
      listener = object : WebSocketClientTransport.Listener {
        override fun onOpen() {
          if (!isReconnect) {
            _connectionState.value = ClientConnectionState.Handshaking(host.name, host.hostAddress)
          }
        }

        override fun onMessage(text: String) {
          incomingQueue.trySend(text)
        }

        override fun onClosed(reason: String) {
          handleUnexpectedDisconnect(reason)
        }

        override fun onFailure(message: String) {
          handleUnexpectedDisconnect(message)
        }
      },
    )
  }

  private fun handleUnexpectedDisconnect(reason: String) {
    heartbeatJob?.cancel()
    sessionKeys = null
    inputManager.resetAll("Потеряно соединение")
    streamingManager.stopStreaming(ClientStreamingState.Idle)

    if (manualDisconnect) {
      _connectionState.value = ClientConnectionState.Disconnected
      return
    }

    val host = targetHost
    if (wasAuthenticatedOnce && host != null && pendingPin.length == 6) {
      scheduleAutoReconnect(host, pendingPin, reason)
    } else if (_connectionState.value !is ClientConnectionState.Error) {
      _connectionState.value = ClientConnectionState.Error(reason)
    }
  }

  private fun scheduleAutoReconnect(host: DiscoveredHost, pin: String, reason: String) {
    if (reconnectJob?.isActive == true) return
    reconnectJob = scope.launch {
      val maxAttempts = 5
      for (attempt in 1..maxAttempts) {
        if (!isActive || manualDisconnect) return@launch
        _connectionState.value = ClientConnectionState.Reconnecting(
          host = host,
          attempt = attempt,
          maxAttempts = maxAttempts,
          reason = reason,
        )
        delay(attempt * 1500L)
        if (!isActive || manualDisconnect) return@launch
        openSocketAttempt(host, pin, isReconnect = true)
        delay(4500L)
        if (_connectionState.value is ClientConnectionState.Connected) {
          return@launch
        }
        if (_connectionState.value is ClientConnectionState.Error) {
          return@launch
        }
      }
      if (!manualDisconnect && _connectionState.value !is ClientConnectionState.Connected) {
        _connectionState.value = ClientConnectionState.Error(
          "Потеряно соединение с ${host.name}: $reason",
        )
      }
    }
  }

  fun requestHostApps(includeIcons: Boolean = true) {
    if (sessionKeys == null) return
    _isLoadingApps.value = true
    sendEncryptedCommand(
      action = GameStationProtocol.ACTION_GET_APPS,
      bodyJson = getAppsAdapter.toJson(GetAppsRequest(includeIcons = includeIcons)),
    )
  }

  fun launchAppOnHost(packageName: String) {
    if (sessionKeys == null) return
    sendEncryptedCommand(
      action = GameStationProtocol.ACTION_LAUNCH_APP,
      bodyJson = launchReqAdapter.toJson(LaunchAppRequest(packageName = packageName)),
    )
  }

  fun requestStartStream(config: StreamConfig) {
    if (sessionKeys == null) return
    streamingManager.updateDesiredConfig(config)
    streamingManager.onWaitingForHost("Запрос запуска трансляции отправлен на HOST…")
    sendEncryptedCommand(
      action = GameStationProtocol.ACTION_STREAM_REQUEST,
      bodyJson = streamConfigAdapter.toJson(
        StreamConfigDto(
          resolution = config.resolution.label,
          fps = config.fps,
          bitrateKbps = config.bitrateKbps,
          lowLatencyMode = config.lowLatencyMode,
          adaptiveQuality = config.adaptiveQuality,
        ),
      ),
    )
  }

  fun sendStreamSettings(config: StreamConfig) {
    streamingManager.updateDesiredConfig(config)
    if (sessionKeys == null) return
    sendEncryptedCommand(
      action = GameStationProtocol.ACTION_STREAM_SETTINGS,
      bodyJson = streamConfigAdapter.toJson(
        StreamConfigDto(
          resolution = config.resolution.label,
          fps = config.fps,
          bitrateKbps = config.bitrateKbps,
          lowLatencyMode = config.lowLatencyMode,
          adaptiveQuality = config.adaptiveQuality,
        ),
      ),
    )
  }

  fun requestStopStream() {
    inputManager.resetAll("Трансляция остановлена на CLIENT")
    if (sessionKeys != null) {
      sendEncryptedCommand(
        action = GameStationProtocol.ACTION_STREAM_STOP,
        bodyJson = streamStopAdapter.toJson(StreamStopDto("Остановлено на CLIENT")),
      )
    }
    streamingManager.stopStreaming(ClientStreamingState.Idle)
  }

  fun disconnect() {
    manualDisconnect = true
    wasAuthenticatedOnce = false
    reconnectJob?.cancel()
    reconnectJob = null
    heartbeatJob?.cancel()
    heartbeatJob = null
    inputManager.resetAll("Отключение CLIENT")
    sessionKeys = null
    localKeyPair = null
    serverPublicKeyBase64 = null
    saltBase64 = null
    streamingManager.stopStreaming(ClientStreamingState.Idle)
    transport.disconnect()
    _hostApps.value = emptyList()
    _isLoadingApps.value = false
    inputManager.updateRemoteHostStatus(RemoteHostInputStatus())
    _connectionState.value = ClientConnectionState.Disconnected
  }

  fun clearError() {
    if (_connectionState.value is ClientConnectionState.Error) {
      _connectionState.value = ClientConnectionState.Disconnected
    }
  }

  private fun handleMessage(raw: String) {
    val wire = runCatching { wireAdapter.fromJson(raw) }.getOrNull() ?: return
    when (wire.type) {
      GameStationProtocol.TYPE_HELLO_CHALLENGE -> {
        val challenge = runCatching { helloAdapter.fromJson(wire.payload) }.getOrNull() ?: return
        val currentHost = targetHost ?: return
        targetHost = currentHost.copy(
          id = challenge.serverId,
          name = challenge.hostName,
          model = challenge.hostModel,
          androidVersion = challenge.androidVersion,
          abi = challenge.abi,
        )

        val kp = SessionCryptoManager.generateEcKeyPair()
        val serverPub = runCatching {
          SessionCryptoManager.decodePublicKey(challenge.serverPublicKeyBase64)
        }.getOrNull()
        if (serverPub == null) {
          _connectionState.value = ClientConnectionState.Error("Неверный ключ сервера HOST")
          manualDisconnect = true
          transport.disconnect()
          return
        }

        val clientPubBase64 = SessionCryptoManager.encodePublicKey(kp.public)
        val keys = SessionCryptoManager.deriveSessionKeys(
          localKeyPair = kp,
          remotePublicKey = serverPub,
          pin = pendingPin,
          saltBase64 = challenge.saltBase64,
        )

        localKeyPair = kp
        serverPublicKeyBase64 = challenge.serverPublicKeyBase64
        saltBase64 = challenge.saltBase64
        sessionKeys = keys

        val proof = SessionCryptoManager.computeAuthProof(
          authMacKey = keys.authMacKey,
          roleTag = "GAMESTATION_CLIENT_AUTH",
          serverPubBase64 = challenge.serverPublicKeyBase64,
          clientPubBase64 = clientPubBase64,
          saltBase64 = challenge.saltBase64,
        )

        val profile = DeviceProfileProvider.getDeviceProfile(context)
        val authRequest = AuthRequest(
          clientId = clientId,
          clientName = profile.deviceName,
          clientModel = profile.model,
          androidVersion = profile.androidVersion,
          abi = profile.primaryAbi,
          clientPublicKeyBase64 = clientPubBase64,
          proofMacBase64 = proof,
        )
        transport.send(
          wireAdapter.toJson(
            WireEnvelope(
              type = GameStationProtocol.TYPE_AUTH_REQUEST,
              payload = authReqAdapter.toJson(authRequest),
            ),
          ),
        )
      }

      GameStationProtocol.TYPE_AUTH_RESULT -> {
        val res = runCatching { authResAdapter.fromJson(wire.payload) }.getOrNull() ?: return
        if (!res.accepted) {
          sessionKeys = null
          wasAuthenticatedOnce = false
          reconnectJob?.cancel()
          _connectionState.value = ClientConnectionState.Error(res.reason)
          manualDisconnect = true
          transport.disconnect()
          return
        }

        val keys = sessionKeys ?: return
        val kp = localKeyPair ?: return
        val srvPub = serverPublicKeyBase64 ?: return
        val salt = saltBase64 ?: return
        val expectedServerProof = SessionCryptoManager.computeAuthProof(
          authMacKey = keys.authMacKey,
          roleTag = "GAMESTATION_SERVER_AUTH",
          serverPubBase64 = srvPub,
          clientPubBase64 = SessionCryptoManager.encodePublicKey(kp.public),
          saltBase64 = salt,
        )
        if (res.serverProofMacBase64 == null ||
          !SessionCryptoManager.verifyAuthProof(expectedServerProof, res.serverProofMacBase64)
        ) {
          sessionKeys = null
          _connectionState.value = ClientConnectionState.Error("Ошибка проверки подлинности сервера")
          manualDisconnect = true
          transport.disconnect()
          return
        }

        wasAuthenticatedOnce = true
        reconnectJob?.cancel()
        reconnectJob = null

        val connectedHost = targetHost ?: return
        _connectionState.value = ClientConnectionState.Connected(
          host = connectedHost,
          keyFingerprint = keys.fingerprint,
          latencyMs = null,
        )
        startHeartbeat()
        requestHostApps(includeIcons = true)
      }

      GameStationProtocol.TYPE_ENCRYPTED -> {
        val keys = sessionKeys ?: return
        val enc = runCatching { encryptedAdapter.fromJson(wire.payload) }.getOrNull() ?: return
        val plaintext = runCatching {
          SessionCryptoManager.decrypt(keys.aesKey, enc.ivBase64, enc.ciphertextBase64)
        }.getOrNull() ?: return
        val command = runCatching { commandAdapter.fromJson(plaintext) }.getOrNull() ?: return
        handleSecureCommand(command)
      }
    }
  }

  private fun handleSecureCommand(command: SecureCommandEnvelope) {
    when (command.action) {
      GameStationProtocol.ACTION_APPS_LIST -> {
        val payload = runCatching { appsListAdapter.fromJson(command.bodyJson) }.getOrNull()
        _isLoadingApps.value = false
        if (payload != null) {
          _hostApps.value = payload.apps.map { dto ->
            HostAppInfo(
              packageName = dto.packageName,
              label = dto.label,
              versionName = dto.versionName,
              isGame = dto.isGame,
              isTvOptimized = dto.isTvOptimized,
              iconBase64 = dto.iconBase64,
            )
          }
        }
      }

      GameStationProtocol.ACTION_LAUNCH_RESULT -> {
        val res = runCatching { launchResAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        _launchFeedback.value = LaunchFeedback(
          packageName = res.packageName,
          appLabel = res.appLabel,
          success = res.success,
          message = res.message,
          timestampMs = System.currentTimeMillis(),
        )
      }

      GameStationProtocol.ACTION_PONG -> {
        val pong = runCatching { pongAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        val rtt = (System.currentTimeMillis() - pong.echoedAtMs).coerceAtLeast(0L)
        val current = _connectionState.value
        if (current is ClientConnectionState.Connected) {
          _connectionState.value = current.copy(latencyMs = rtt)
        }
      }

      GameStationProtocol.ACTION_STREAM_STATUS -> {
        val status = runCatching { streamStatusAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.onHostStreamStatus(status)
      }

      GameStationProtocol.ACTION_RTC_OFFER -> {
        val offer = runCatching { rtcSdpAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.onOfferReceived(offer)
      }

      GameStationProtocol.ACTION_RTC_ICE -> {
        val ice = runCatching { rtcIceAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        streamingManager.onIceCandidateReceived(ice)
      }

      GameStationProtocol.ACTION_HOST_INPUT_STATUS -> {
        val dto = runCatching { hostInputStatusAdapter.fromJson(command.bodyJson) }.getOrNull() ?: return
        inputManager.updateRemoteHostStatus(
          RemoteHostInputStatus(
            serviceConnected = dto.serviceConnected,
            serviceEnabled = dto.serviceEnabled,
            supportsImeKeyEvents = dto.supportsImeKeyEvents,
            message = dto.message,
          ),
        )
      }
    }
  }

  private fun startHeartbeat() {
    heartbeatJob?.cancel()
    heartbeatJob = scope.launch {
      while (isActive && sessionKeys != null) {
        sendEncryptedCommand(
          action = GameStationProtocol.ACTION_PING,
          bodyJson = pingAdapter.toJson(PingPayload(sentAtMs = System.currentTimeMillis())),
        )
        inputManager.sendStateSyncIfNeeded()
        delay(2500L)
      }
    }
  }

  private fun sendEncryptedCommand(action: String, bodyJson: String) {
    val keys = sessionKeys ?: return
    val inner = commandAdapter.toJson(SecureCommandEnvelope(action = action, bodyJson = bodyJson))
    val enc = SessionCryptoManager.encrypt(keys.aesKey, inner)
    val envelope = WireEnvelope(
      type = GameStationProtocol.TYPE_ENCRYPTED,
      payload = encryptedAdapter.toJson(
        EncryptedEnvelope(ivBase64 = enc.ivBase64, ciphertextBase64 = enc.ciphertextBase64),
      ),
    )
    transport.send(wireAdapter.toJson(envelope))
  }
}
