package com.example

import android.app.Application
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.client.input.ClientInputManager
import com.example.core.input.MouseButtons
import com.example.core.input.RemoteInputStateTracker
import com.example.core.model.DeviceRole
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.network.EncryptedEnvelope
import com.example.core.network.GameStationProtocol
import com.example.core.network.InputResetDto
import com.example.core.network.InputStateSyncDto
import com.example.core.network.KeyInputDto
import com.example.core.network.LocalWebSocketServer
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import com.example.core.network.SecureCommandEnvelope
import com.example.core.network.WebSocketClientTransport
import com.example.core.network.WireEnvelope
import com.example.core.security.SessionCryptoManager
import com.example.core.streaming.WebRtcFactoryHolder
import com.example.ui.role.RoleSelectionScreen
import com.example.ui.streaming.StreamSettingsControls
import com.example.ui.theme.GameStationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GameStationRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `ecdh pin-bound session keys encrypt and reject wrong pin`() {
    val serverKp = SessionCryptoManager.generateEcKeyPair()
    val clientKp = SessionCryptoManager.generateEcKeyPair()
    val salt = SessionCryptoManager.generateSaltBase64()
    val serverPubB64 = SessionCryptoManager.encodePublicKey(serverKp.public)
    val clientPubB64 = SessionCryptoManager.encodePublicKey(clientKp.public)

    val serverKeys = SessionCryptoManager.deriveSessionKeys(
      localKeyPair = serverKp,
      remotePublicKey = SessionCryptoManager.decodePublicKey(clientPubB64),
      pin = "482910",
      saltBase64 = salt,
    )
    val clientKeys = SessionCryptoManager.deriveSessionKeys(
      localKeyPair = clientKp,
      remotePublicKey = SessionCryptoManager.decodePublicKey(serverPubB64),
      pin = "482910",
      saltBase64 = salt,
    )
    val wrongPinKeys = SessionCryptoManager.deriveSessionKeys(
      localKeyPair = clientKp,
      remotePublicKey = SessionCryptoManager.decodePublicKey(serverPubB64),
      pin = "000000",
      saltBase64 = salt,
    )

    assertEquals(serverKeys.fingerprint, clientKeys.fingerprint)

    val expectedProof = SessionCryptoManager.computeAuthProof(
      authMacKey = serverKeys.authMacKey,
      roleTag = "GAMESTATION_CLIENT_AUTH",
      serverPubBase64 = serverPubB64,
      clientPubBase64 = clientPubB64,
      saltBase64 = salt,
    )
    val validProof = SessionCryptoManager.computeAuthProof(
      authMacKey = clientKeys.authMacKey,
      roleTag = "GAMESTATION_CLIENT_AUTH",
      serverPubBase64 = serverPubB64,
      clientPubBase64 = clientPubB64,
      saltBase64 = salt,
    )
    val invalidProof = SessionCryptoManager.computeAuthProof(
      authMacKey = wrongPinKeys.authMacKey,
      roleTag = "GAMESTATION_CLIENT_AUTH",
      serverPubBase64 = serverPubB64,
      clientPubBase64 = clientPubB64,
      saltBase64 = salt,
    )

    assertTrue(SessionCryptoManager.verifyAuthProof(expectedProof, validProof))
    assertFalse(SessionCryptoManager.verifyAuthProof(expectedProof, invalidProof))

    val secretText = """{"action":"launch_app","packageName":"com.example.game"}"""
    val encrypted = SessionCryptoManager.encrypt(clientKeys.aesKey, secretText)
    val decrypted = SessionCryptoManager.decrypt(
      aesKey = serverKeys.aesKey,
      ivBase64 = encrypted.ivBase64,
      ciphertextBase64 = encrypted.ciphertextBase64,
    )
    assertEquals(secretText, decrypted)
  }

  @Test
  fun `local websocket server and okhttp client exchange messages`() {
    val latch = CountDownLatch(1)
    val echoed = AtomicReference("")

    val server = LocalWebSocketServer(
      port = 0,
      listener = object : LocalWebSocketServer.Listener {
        override fun onClientConnected(session: LocalWebSocketServer.ClientSession) = Unit

        override fun onTextMessage(session: LocalWebSocketServer.ClientSession, message: String) {
          runBlocking {
            session.sendText("ECHO:$message")
          }
        }

        override fun onClientDisconnected(session: LocalWebSocketServer.ClientSession, reason: String) = Unit
        override fun onServerError(error: Throwable) = Unit
      },
    )
    server.start()
    val client = WebSocketClientTransport()

    try {
      client.connect(
        hostAddress = "127.0.0.1",
        port = server.boundPort,
        listener = object : WebSocketClientTransport.Listener {
          override fun onOpen() {
            client.send("PING_GAMESTATION")
          }

          override fun onMessage(text: String) {
            echoed.set(text)
            latch.countDown()
          }

          override fun onClosed(reason: String) = Unit
          override fun onFailure(message: String) = Unit
        },
      )

      assertTrue("Expected WebSocket echo within timeout", latch.await(5, TimeUnit.SECONDS))
      assertEquals("ECHO:PING_GAMESTATION", echoed.get())
    } finally {
      client.disconnect()
      server.stop()
    }
  }

  @Test
  fun `encrypted remote input commands preserve order across websocket transport`() {
    val serverKp = SessionCryptoManager.generateEcKeyPair()
    val clientKp = SessionCryptoManager.generateEcKeyPair()
    val salt = SessionCryptoManager.generateSaltBase64()
    val serverKeys = SessionCryptoManager.deriveSessionKeys(
      localKeyPair = serverKp,
      remotePublicKey = clientKp.public,
      pin = "654321",
      saltBase64 = salt,
    )
    val clientKeys = SessionCryptoManager.deriveSessionKeys(
      localKeyPair = clientKp,
      remotePublicKey = serverKp.public,
      pin = "654321",
      saltBase64 = salt,
    )

    val wireAdapter = GameStationProtocol.moshi.adapter(WireEnvelope::class.java)
    val encryptedAdapter = GameStationProtocol.moshi.adapter(EncryptedEnvelope::class.java)
    val commandAdapter = GameStationProtocol.moshi.adapter(SecureCommandEnvelope::class.java)
    val moveAdapter = GameStationProtocol.moshi.adapter(MouseMoveInputDto::class.java)
    val btnAdapter = GameStationProtocol.moshi.adapter(MouseButtonInputDto::class.java)
    val keyAdapter = GameStationProtocol.moshi.adapter(KeyInputDto::class.java)

    val latch = CountDownLatch(3)
    val receivedActions = Collections.synchronizedList(mutableListOf<String>())
    val decodedKey = AtomicReference<KeyInputDto?>(null)
    val decodedMove = AtomicReference<MouseMoveInputDto?>(null)

    val server = LocalWebSocketServer(
      port = 0,
      listener = object : LocalWebSocketServer.Listener {
        override fun onClientConnected(session: LocalWebSocketServer.ClientSession) = Unit

        override fun onTextMessage(session: LocalWebSocketServer.ClientSession, message: String) {
          val wire = wireAdapter.fromJson(message) ?: return
          if (wire.type != GameStationProtocol.TYPE_ENCRYPTED) return
          val enc = encryptedAdapter.fromJson(wire.payload) ?: return
          val clearJson = SessionCryptoManager.decrypt(
            aesKey = serverKeys.aesKey,
            ivBase64 = enc.ivBase64,
            ciphertextBase64 = enc.ciphertextBase64,
          )
          val cmd = commandAdapter.fromJson(clearJson) ?: return
          receivedActions.add(cmd.action)
          when (cmd.action) {
            GameStationProtocol.ACTION_INPUT_MOUSE_MOVE -> decodedMove.set(moveAdapter.fromJson(cmd.bodyJson))
            GameStationProtocol.ACTION_INPUT_KEY -> decodedKey.set(keyAdapter.fromJson(cmd.bodyJson))
          }
          latch.countDown()
        }

        override fun onClientDisconnected(session: LocalWebSocketServer.ClientSession, reason: String) = Unit
        override fun onServerError(error: Throwable) = Unit
      },
    )
    server.start()
    val client = WebSocketClientTransport()

    fun sendEncrypted(action: String, bodyJson: String) {
      val cmdJson = commandAdapter.toJson(SecureCommandEnvelope(action, bodyJson))
      val enc = SessionCryptoManager.encrypt(clientKeys.aesKey, cmdJson)
      val encJson = encryptedAdapter.toJson(EncryptedEnvelope(enc.ivBase64, enc.ciphertextBase64))
      client.send(wireAdapter.toJson(WireEnvelope(GameStationProtocol.TYPE_ENCRYPTED, encJson)))
    }

    try {
      client.connect(
        hostAddress = "127.0.0.1",
        port = server.boundPort,
        listener = object : WebSocketClientTransport.Listener {
          override fun onOpen() {
            sendEncrypted(
              GameStationProtocol.ACTION_INPUT_MOUSE_MOVE,
              moveAdapter.toJson(MouseMoveInputDto(seq = 1L, xNorm = 0.75f, yNorm = 0.25f)),
            )
            sendEncrypted(
              GameStationProtocol.ACTION_INPUT_MOUSE_BUTTON,
              btnAdapter.toJson(MouseButtonInputDto(seq = 2L, button = MouseButtons.LEFT, isDown = true, xNorm = 0.75f, yNorm = 0.25f)),
            )
            sendEncrypted(
              GameStationProtocol.ACTION_INPUT_KEY,
              keyAdapter.toJson(KeyInputDto(seq = 3L, keyCode = KeyEvent.KEYCODE_W, isDown = true)),
            )
          }

          override fun onMessage(text: String) = Unit
          override fun onClosed(reason: String) = Unit
          override fun onFailure(message: String) = Unit
        },
      )

      assertTrue("Expected 3 encrypted input packets within timeout", latch.await(5, TimeUnit.SECONDS))
      assertEquals(
        listOf(
          GameStationProtocol.ACTION_INPUT_MOUSE_MOVE,
          GameStationProtocol.ACTION_INPUT_MOUSE_BUTTON,
          GameStationProtocol.ACTION_INPUT_KEY,
        ),
        receivedActions,
      )
      assertEquals(0.75f, decodedMove.get()?.xNorm ?: -1f, 0.001f)
      assertEquals(KeyEvent.KEYCODE_W, decodedKey.get()?.keyCode)
      assertTrue(decodedKey.get()?.isDown == true)
    } finally {
      client.disconnect()
      server.stop()
    }
  }

  @Test
  fun `remote input state tracker reconciles stale keys and isolates sessions on disconnect`() {
    val tracker = RemoteInputStateTracker()
    tracker.onKeyChanged(KeyEvent.KEYCODE_W, isDown = true, sessionId = "s1")
    tracker.onKeyChanged(KeyEvent.KEYCODE_SPACE, isDown = true, sessionId = "s1")
    tracker.onKeyChanged(KeyEvent.KEYCODE_SHIFT_LEFT, isDown = true, sessionId = "s2")
    tracker.onMouseButtonChanged(MouseButtons.LEFT, isDown = true, sessionId = "s1")

    // Reconcile when client only reports SPACE still held -> W and LEFT mouse button must be flagged for release
    val delta = tracker.reconcileWithRemote(
      remotePressedKeys = setOf(KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SHIFT_LEFT),
      remotePressedButtons = emptySet(),
    )
    assertEquals(listOf(KeyEvent.KEYCODE_W), delta.keysToRelease)
    assertEquals(listOf(MouseButtons.LEFT), delta.buttonsToRelease)

    // Disconnecting session s1 releases SPACE without dropping s2's SHIFT_LEFT
    val disconnectDelta = tracker.releaseSession("s1")
    assertEquals(listOf(KeyEvent.KEYCODE_SPACE), disconnectDelta.keysToRelease)
    assertEquals(listOf(KeyEvent.KEYCODE_SHIFT_LEFT), tracker.getPressedKeysSnapshot())

    val fullReset = tracker.resetAll()
    assertEquals(listOf(KeyEvent.KEYCODE_SHIFT_LEFT), fullReset.keysToRelease)
    assertTrue(tracker.getPressedKeysSnapshot().isEmpty())
    assertTrue(tracker.getPressedButtonsSnapshot().isEmpty())
  }

  @Test
  fun `client input manager tracks keys and dispatches reset on stop`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    val sentKeys = mutableListOf<KeyInputDto>()
    val sentResets = mutableListOf<InputResetDto>()

    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) = Unit
      override fun sendMouseButton(dto: MouseButtonInputDto) = Unit
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) {
        sentKeys.add(dto)
      }

      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) {
        sentResets.add(dto)
      }
    }

    assertTrue(manager.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))
    assertEquals(1, manager.heldInputsCount.value)
    assertEquals(1, sentKeys.size)
    assertTrue(sentKeys.first().isDown)
    assertEquals(KeyEvent.KEYCODE_A, sentKeys.first().keyCode)

    manager.resetAll("Disconnect cleanup")
    assertEquals(0, manager.heldInputsCount.value)
    assertEquals("Disconnect cleanup", sentResets.last().reason)

    assertTrue(manager.handleKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A)))
    assertEquals(0, manager.heldInputsCount.value)
    assertFalse(sentKeys.last().isDown)
  }

  @Test
  fun `preferH264InSdp prioritizes constrained baseline and injects bitrate caps`() {
    val sampleSdp = listOf(
      "v=0",
      "m=video 9 UDP/TLS/RTP/SAVPF 96 98 100 102",
      "c=IN IP4 192.168.1.10",
      "a=rtpmap:96 VP8/90000",
      "a=rtpmap:98 VP9/90000",
      "a=rtpmap:100 H264/90000",
      "a=fmtp:100 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640c1f",
      "a=rtpmap:102 H264/90000",
      "a=fmtp:102 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f",
    ).joinToString("\r\n")

    val updated = WebRtcFactoryHolder.preferH264InSdp(
      sdp = sampleSdp,
      targetBitrateKbps = 8000,
      minBitrateKbps = 1500,
      lowLatencyMode = true,
    )
    val lines = updated.split("\r\n")
    val mVideoLine = lines.first { it.startsWith("m=video ") }
    assertEquals("m=video 9 UDP/TLS/RTP/SAVPF 102 100 96 98", mVideoLine)
    assertTrue(lines.any { it == "b=AS:8000" })
    assertTrue(
      lines.any {
        it.startsWith("a=fmtp:102 ") &&
          it.contains("x-google-min-bitrate=1500") &&
          it.contains("x-google-max-bitrate=8000")
      },
    )
  }

  @Test
  fun `classifyCodecImplementation distinguishes hardware software and unknown`() {
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("MediaCodecVideoEncoder (c2.qti.avc.encoder)"))
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("OMX.MTK.VIDEO.DECODER.AVC"))
    assertEquals(false, WebRtcFactoryHolder.classifyCodecImplementation("libopenh264"))
    assertEquals(false, WebRtcFactoryHolder.classifyCodecImplementation("c2.android.avc.encoder"))
    assertEquals(false, WebRtcFactoryHolder.classifyCodecImplementation("OMX.google.h264.decoder"))
    assertNull(WebRtcFactoryHolder.classifyCodecImplementation("unknown"))
    assertNull(WebRtcFactoryHolder.classifyCodecImplementation(""))
  }

  @Test
  fun `stream settings controls update resolution fps bitrate low latency and adaptive quality`() {
    var config by mutableStateOf(StreamConfig())
    composeTestRule.setContent {
      GameStationTheme {
        StreamSettingsControls(
          config = config,
          onResolutionChange = { config = config.copy(resolution = it) },
          onFpsChange = { config = config.copy(fps = it) },
          onBitrateChange = { config = config.copy(bitrateKbps = it) },
          onLowLatencyChange = { config = config.copy(lowLatencyMode = it) },
          onAdaptiveQualityChange = { config = config.copy(adaptiveQuality = it) },
          accentColor = Color.Cyan,
        )
      }
    }

    composeTestRule.waitForIdle()
    assertEquals(StreamResolution.HD_720P, config.resolution)
    assertEquals(30, config.fps)
    assertTrue(config.lowLatencyMode)
    assertTrue(config.adaptiveQuality)

    composeTestRule.onNodeWithTag("stream_res_1080p").performClick()
    composeTestRule.onNodeWithTag("stream_fps_60").performClick()
    composeTestRule.onNodeWithTag("stream_bitrate_8000").performClick()
    composeTestRule.onNodeWithTag("stream_low_latency_toggle").performClick()
    composeTestRule.onNodeWithTag("stream_adaptive_toggle").performClick()

    assertEquals(StreamResolution.FHD_1080P, config.resolution)
    assertEquals(60, config.fps)
    assertEquals(8000, config.bitrateKbps)
    assertFalse(config.lowLatencyMode)
    assertFalse(config.adaptiveQuality)
  }

  @Test
  fun `role selection screen displays and dispatches host and client roles`() {
    var selectedRole: DeviceRole? = null
    composeTestRule.setContent {
      GameStationTheme {
        RoleSelectionScreen(onSelectRole = { selectedRole = it })
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("role_host_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("role_host_card").performClick()
    assertEquals(DeviceRole.HOST, selectedRole)

    composeTestRule.onNodeWithTag("role_client_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("role_client_card").performClick()
    assertEquals(DeviceRole.CLIENT, selectedRole)
  }
}
