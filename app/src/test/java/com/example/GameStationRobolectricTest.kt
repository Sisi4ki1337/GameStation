package com.example

import android.app.Application
import android.net.wifi.WifiManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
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
import com.example.core.input.TouchMappingDefaults
import com.example.core.input.TouchMappingEvaluator
import com.example.core.input.TouchMappingLibrary
import com.example.core.model.DeviceRole
import com.example.core.model.MouseMode
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.model.StreamStats
import com.example.host.HostStreamingManager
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
import com.example.core.network.TouchResetDto
import com.example.core.network.TouchSlotDto
import com.example.core.network.TouchSlotsBatchDto
import com.example.core.network.WebSocketClientTransport
import com.example.core.network.WireEnvelope
import com.example.core.security.SessionCryptoManager
import com.example.core.streaming.AndroidStreamingCapabilityInspector
import com.example.core.streaming.H264CodecCapabilities
import com.example.core.streaming.WebRtcFactoryHolder
import com.example.ui.input.TouchMappingCard
import com.example.ui.role.RoleSelectionScreen
import com.example.ui.streaming.FullscreenStreamOverlay
import com.example.ui.streaming.StreamSettingsControls
import com.example.ui.theme.GameStationTheme
import kotlinx.coroutines.runBlocking
import org.webrtc.EglBase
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

  @Test
  fun `middle click toggles pointer capture without forwarding and releases stuck buttons`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    var fakeClockMs = 1_000L
    manager.setClockForTests { fakeClockMs }

    val sentButtons = mutableListOf<MouseButtonInputDto>()
    val sentMoves = mutableListOf<MouseMoveInputDto>()
    val sentResets = mutableListOf<InputResetDto>()

    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) {
        sentMoves.add(dto)
      }

      override fun sendMouseButton(dto: MouseButtonInputDto) {
        sentButtons.add(dto)
      }

      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) {
        sentResets.add(dto)
      }
    }

    fun mouseMotion(
      action: Int,
      x: Float,
      y: Float,
      buttonState: Int,
      source: Int = InputDevice.SOURCE_MOUSE,
    ): MotionEvent {
      val props = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
      })
      val coords = arrayOf(MotionEvent.PointerCoords().apply {
        this.x = x
        this.y = y
      })
      return MotionEvent.obtain(
        fakeClockMs,
        fakeClockMs,
        action,
        1,
        props,
        coords,
        0,
        buttonState,
        1f,
        1f,
        0,
        0,
        source,
        0,
      )
    }

    // Hold left mouse button first, then press middle wheel -> must release LEFT and NOT forward MIDDLE
    val leftDown = mouseMotion(MotionEvent.ACTION_DOWN, 100f, 100f, MotionEvent.BUTTON_PRIMARY)
    assertTrue(manager.handleMotionEvent(leftDown, 1000, 500))
    leftDown.recycle()
    assertEquals(1, sentButtons.size)
    assertTrue(sentButtons.last().isDown)
    assertEquals(MouseButtons.LEFT, sentButtons.last().button)

    val middleDown = mouseMotion(MotionEvent.ACTION_DOWN, 100f, 100f, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(middleDown, 1000, 500))
    middleDown.recycle()
    assertTrue(manager.pointerCaptureEnabled.value)
    assertFalse(sentButtons.any { it.button == MouseButtons.MIDDLE })
    assertEquals(MouseButtons.LEFT, sentButtons.last().button)
    assertFalse(sentButtons.last().isDown)

    // Duplicate ACTION_DOWN while latched must NOT double-toggle capture off
    val dupDown = mouseMotion(MotionEvent.ACTION_DOWN, 100f, 100f, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(dupDown, 1000, 500))
    dupDown.recycle()
    assertTrue(manager.pointerCaptureEnabled.value)

    val middleUp = mouseMotion(MotionEvent.ACTION_UP, 100f, 100f, 0)
    assertTrue(manager.handleMotionEvent(middleUp, 1000, 500))
    middleUp.recycle()
    assertTrue(manager.pointerCaptureEnabled.value)
    assertFalse(sentButtons.any { it.button == MouseButtons.MIDDLE })

    // Relative moves within 8ms throttle window must accumulate deltas
    fakeClockMs = 1_010L
    val rel1 = mouseMotion(MotionEvent.ACTION_MOVE, 12f, -4f, 0, source = InputDevice.SOURCE_MOUSE_RELATIVE)
    assertTrue(manager.handleMotionEvent(rel1, 1000, 500))
    rel1.recycle()
    assertEquals(1, sentMoves.size)
    assertEquals(12f, sentMoves.last().dx, 0.001f)
    assertEquals(-4f, sentMoves.last().dy, 0.001f)
    assertTrue(sentMoves.last().isRelative)
    assertTrue(sentMoves.last().pointerCaptureActive)

    fakeClockMs = 1_012L // throttled
    val rel2 = mouseMotion(MotionEvent.ACTION_MOVE, 5f, 3f, 0, source = InputDevice.SOURCE_MOUSE_RELATIVE)
    assertTrue(manager.handleMotionEvent(rel2, 1000, 500))
    rel2.recycle()
    assertEquals(1, sentMoves.size)

    fakeClockMs = 1_020L // flush accumulated (5+7, 3+2)
    val rel3 = mouseMotion(MotionEvent.ACTION_MOVE, 7f, 2f, 0, source = InputDevice.SOURCE_MOUSE_RELATIVE)
    assertTrue(manager.handleMotionEvent(rel3, 1000, 500))
    rel3.recycle()
    assertEquals(2, sentMoves.size)
    assertEquals(12f, sentMoves.last().dx, 0.001f)
    assertEquals(5f, sentMoves.last().dy, 0.001f)

    // Second middle click turns capture OFF
    val middleDown2 = mouseMotion(MotionEvent.ACTION_DOWN, 100f, 100f, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(middleDown2, 1000, 500))
    middleDown2.recycle()
    assertFalse(manager.pointerCaptureEnabled.value)
    assertFalse(sentButtons.any { it.button == MouseButtons.MIDDLE })

    val middleUp2 = mouseMotion(MotionEvent.ACTION_UP, 100f, 100f, 0)
    assertTrue(manager.handleMotionEvent(middleUp2, 1000, 500))
    middleUp2.recycle()

    // System capture race: false BEFORE OS granted capture must NOT kill logical capture (Android 16 fix)
    manager.setPointerCaptureEnabled(true)
    assertTrue(manager.pointerCaptureEnabled.value)
    manager.onSystemPointerCaptureChanged(false)
    assertTrue(manager.pointerCaptureEnabled.value)

    // Once OS actually grants capture, revoking it MUST disable logical capture
    manager.onSystemPointerCaptureChanged(true)
    assertTrue(manager.systemPointerCaptureActive.value)
    manager.onSystemPointerCaptureChanged(false)
    assertFalse(manager.systemPointerCaptureActive.value)
    assertFalse(manager.pointerCaptureEnabled.value)

    manager.setPointerCaptureEnabled(true)
    manager.onWindowFocusLost()
    assertFalse(manager.pointerCaptureEnabled.value)
    assertTrue(sentResets.isNotEmpty())
  }

  @Test
  fun `middle click latch never gets stuck after ACTION_MOVE zero mask or ACTION_BUTTON_PRESS`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    val fakeClockMs = 2_000L
    manager.setClockForTests { fakeClockMs }

    val sentButtons = mutableListOf<MouseButtonInputDto>()
    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) = Unit
      override fun sendMouseButton(dto: MouseButtonInputDto) {
        sentButtons.add(dto)
      }
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) = Unit
    }

    fun mouseEvent(action: Int, buttonState: Int, actionButton: Int = 0): MotionEvent {
      val props = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
      })
      val coords = arrayOf(MotionEvent.PointerCoords().apply {
        x = 120f
        y = 120f
      })
      val event = MotionEvent.obtain(
        fakeClockMs, fakeClockMs, action, 1, props, coords, 0, buttonState, 1f, 1f, 0, 0,
        InputDevice.SOURCE_MOUSE, 0,
      )
      if (actionButton != 0) {
        // Robolectric supports setActionButton via MotionEvent shadow / hidden method
        runCatching {
          MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
            .invoke(event, actionButton)
        }
      }
      return event
    }

    // Sequence 1: ACTION_DOWN(TERTIARY) -> ACTION_MOVE(0) -> ACTION_UP(0)
    val down1 = mouseEvent(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(down1, 1280, 720))
    down1.recycle()
    assertTrue(manager.pointerCaptureEnabled.value)

    val moveZero = mouseEvent(MotionEvent.ACTION_MOVE, 0)
    assertTrue(manager.handleMotionEvent(moveZero, 1280, 720))
    moveZero.recycle()

    val upZero = mouseEvent(MotionEvent.ACTION_UP, 0)
    assertTrue(manager.handleMotionEvent(upZero, 1280, 720))
    upZero.recycle()
    assertFalse("MIDDLE must never be forwarded", sentButtons.any { it.button == MouseButtons.MIDDLE })
    assertFalse("Fake LEFT UP must not be sent after middle click", sentButtons.any { it.button == MouseButtons.LEFT })

    // Sequence 2: Next middle click must STILL work (latch was cleared!)
    val press2 = mouseEvent(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(press2, 1280, 720))
    press2.recycle()
    assertFalse("Second middle click should toggle capture OFF", manager.pointerCaptureEnabled.value)

    val release2 = mouseEvent(MotionEvent.ACTION_BUTTON_RELEASE, 0, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(release2, 1280, 720))
    release2.recycle()

    // Sequence 3: Third click toggles ON again
    val down3 = mouseEvent(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_TERTIARY)
    assertTrue(manager.handleMotionEvent(down3, 1280, 720))
    down3.recycle()
    assertTrue(manager.pointerCaptureEnabled.value)
    assertFalse(sentButtons.any { it.button == MouseButtons.MIDDLE })
  }

  @Test
  fun `crosshair mode drives camera touch deltas with independent XY sensitivity and releases on switch`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    var fakeClockMs = 5_000L
    manager.setClockForTests { fakeClockMs }

    // Even when touchMapping library is disabled and cameraLook is disabled, CROSSHAIR must drive camera
    val disabledProfile = TouchMappingDefaults.actionRpgProfile()
    assertFalse(disabledProfile.cameraLook.enabled)
    manager.touchMappingProvider = { TouchMappingLibrary(enabled = false, profiles = listOf(disabledProfile), activeProfileId = disabledProfile.id) }

    val sentBatches = mutableListOf<TouchSlotsBatchDto>()
    val sentMoves = mutableListOf<MouseMoveInputDto>()
    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) { sentMoves.add(dto) }
      override fun sendMouseButton(dto: MouseButtonInputDto) = Unit
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) = Unit
      override fun sendTouchSlots(dto: TouchSlotsBatchDto) { sentBatches.add(dto) }
    }

    manager.setAimSensitivity(sensX = 2.0f, sensY = 0.5f)
    manager.setMouseMode(MouseMode.CROSSHAIR)
    assertEquals(MouseMode.CROSSHAIR, manager.mouseMode.value)

    fun relMove(dx: Float, dy: Float): MotionEvent {
      val props = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
      })
      val coords = arrayOf(MotionEvent.PointerCoords().apply {
        x = dx
        y = dy
      })
      return MotionEvent.obtain(
        fakeClockMs, fakeClockMs, MotionEvent.ACTION_MOVE, 1, props, coords, 0, 0, 1f, 1f, 0, 0,
        InputDevice.SOURCE_MOUSE_RELATIVE, 0,
      )
    }

    fakeClockMs = 5_020L
    val m1 = relMove(10f, 20f)
    assertTrue(manager.handleMotionEvent(m1, 1280, 720))
    m1.recycle()

    assertTrue("Crosshair mode should not emit clamped cursor moves", sentMoves.isEmpty())
    assertEquals(1, sentBatches.size)
    assertTrue(sentBatches.last().hideCursor)
    val camSlot = sentBatches.last().slots.single()
    assertTrue(camSlot.isCamera)
    assertEquals(TouchMappingEvaluator.PHASE_DOWN, camSlot.phase)
    assertEquals(20f, camSlot.dx, 0.001f) // 10 * 2.0
    assertEquals(10f, camSlot.dy, 0.001f) // 20 * 0.5

    // Second move continues with PHASE_MOVE
    fakeClockMs = 5_040L
    val m2 = relMove(-5f, -10f)
    assertTrue(manager.handleMotionEvent(m2, 1280, 720))
    m2.recycle()
    assertEquals(TouchMappingEvaluator.PHASE_MOVE, sentBatches.last().slots.single().phase)
    assertEquals(-10f, sentBatches.last().slots.single().dx, 0.001f)
    assertEquals(-5f, sentBatches.last().slots.single().dy, 0.001f)

    // Switching back to CURSOR lifts the camera finger (PHASE_UP)
    manager.setMouseMode(MouseMode.CURSOR)
    assertEquals(TouchMappingEvaluator.PHASE_UP, sentBatches.last().slots.single().phase)
  }

  @Test
  fun `capture dimensions align to 16 pixel macroblocks for hardware H264 stability`() {
    val hd16x9 = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.HD_720P), 16f / 9f)
    assertEquals(1280, hd16x9.first)
    assertEquals(720, hd16x9.second)
    assertEquals(0, hd16x9.first % 16)
    assertEquals(0, hd16x9.second % 16)

    val fhd16x9 = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.FHD_1080P), 16f / 9f)
    assertEquals(0, fhd16x9.first % 16)
    assertEquals(0, fhd16x9.second % 16)
    assertEquals(1920, fhd16x9.first)
    assertEquals(1072, fhd16x9.second)

    val phone20x9 = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.HD_720P), 20f / 9f)
    assertEquals(0, phone20x9.first % 16)
    assertEquals(0, phone20x9.second % 16)

    val portrait = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.FHD_1080P), 9f / 20f)
    assertEquals(0, portrait.first % 16)
    assertEquals(0, portrait.second % 16)
  }

  @Test
  fun `touch mapping evaluator normalizes wasd diagonal runs simultaneous buttons and camera`() {
    val profile = TouchMappingDefaults.shooterProfile()
    val evaluator = TouchMappingEvaluator()

    // Press W -> DOWN at center then MOVE up
    val wDown = evaluator.processKey(profile, KeyEvent.KEYCODE_W, isDown = true)
    assertTrue(wDown.consumed)
    assertEquals(2, wDown.slots.size)
    assertEquals(TouchMappingEvaluator.PHASE_DOWN, wDown.slots[0].phase)
    assertEquals(TouchMappingEvaluator.SLOT_WASD_STICK, wDown.slots[0].slotId)
    assertEquals(TouchMappingEvaluator.PHASE_MOVE, wDown.slots[1].phase)
    assertTrue(wDown.slots[1].yNorm < profile.wasdJoystick.centerY)

    // Add D -> normalized diagonal (offset equals radiusNorm, not sqrt(2)*radiusNorm)
    val dDown = evaluator.processKey(profile, KeyEvent.KEYCODE_D, isDown = true)
    assertEquals(1, dDown.slots.size)
    val diag = dDown.slots[0]
    val dx = diag.xNorm - profile.wasdJoystick.centerX
    val dy = diag.yNorm - profile.wasdJoystick.centerY
    assertEquals(profile.wasdJoystick.radiusNorm, kotlin.math.hypot(dx, dy), 0.002f)

    // Press Jump (Space) simultaneously with WASD active
    val spaceDown = evaluator.processKey(profile, KeyEvent.KEYCODE_SPACE, isDown = true)
    assertTrue(spaceDown.consumed)
    assertEquals(TouchMappingEvaluator.PHASE_DOWN, spaceDown.slots.single().phase)
    assertEquals(2, evaluator.activeSlotCount())

    // Camera relative move emits DOWN then MOVE
    val cam1 = evaluator.processCameraDelta(profile, 15f, -8f)
    assertEquals(TouchMappingEvaluator.PHASE_DOWN, cam1?.phase)
    assertTrue(cam1?.isCamera == true)
    val cam2 = evaluator.processCameraDelta(profile, 10f, 4f)
    assertEquals(TouchMappingEvaluator.PHASE_MOVE, cam2?.phase)
    assertEquals(3, evaluator.activeSlotCount())

    // Releasing camera leaves WASD + Space active
    val camUp = evaluator.releaseCamera()
    assertEquals(1, camUp.size)
    assertEquals(TouchMappingEvaluator.PHASE_UP, camUp[0].phase)
    assertEquals(2, evaluator.activeSlotCount())

    // resetAll emits UP for remaining stick + button
    val resetSlots = evaluator.resetAll(profile)
    assertEquals(2, resetSlots.size)
    assertTrue(resetSlots.all { it.phase == TouchMappingEvaluator.PHASE_UP })
    assertEquals(0, evaluator.activeSlotCount())
  }

  @Test
  fun `encrypted touch mapping batches preserve order across websocket transport`() {
    val serverKp = SessionCryptoManager.generateEcKeyPair()
    val clientKp = SessionCryptoManager.generateEcKeyPair()
    val salt = SessionCryptoManager.generateSaltBase64()
    val serverKeys = SessionCryptoManager.deriveSessionKeys(serverKp, clientKp.public, "135790", salt)
    val clientKeys = SessionCryptoManager.deriveSessionKeys(clientKp, serverKp.public, "135790", salt)

    val wireAdapter = GameStationProtocol.moshi.adapter(WireEnvelope::class.java)
    val encryptedAdapter = GameStationProtocol.moshi.adapter(EncryptedEnvelope::class.java)
    val commandAdapter = GameStationProtocol.moshi.adapter(SecureCommandEnvelope::class.java)
    val touchAdapter = GameStationProtocol.moshi.adapter(TouchSlotsBatchDto::class.java)
    val resetAdapter = GameStationProtocol.moshi.adapter(TouchResetDto::class.java)

    val latch = CountDownLatch(2)
    val receivedActions = Collections.synchronizedList(mutableListOf<String>())
    val decodedBatch = AtomicReference<TouchSlotsBatchDto?>(null)

    val server = LocalWebSocketServer(
      port = 0,
      listener = object : LocalWebSocketServer.Listener {
        override fun onClientConnected(session: LocalWebSocketServer.ClientSession) = Unit
        override fun onTextMessage(session: LocalWebSocketServer.ClientSession, message: String) {
          val wire = wireAdapter.fromJson(message) ?: return
          val enc = encryptedAdapter.fromJson(wire.payload) ?: return
          val clear = SessionCryptoManager.decrypt(serverKeys.aesKey, enc.ivBase64, enc.ciphertextBase64)
          val cmd = commandAdapter.fromJson(clear) ?: return
          receivedActions.add(cmd.action)
          if (cmd.action == GameStationProtocol.ACTION_TOUCH_SLOTS) {
            decodedBatch.set(touchAdapter.fromJson(cmd.bodyJson))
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
              GameStationProtocol.ACTION_TOUCH_SLOTS,
              touchAdapter.toJson(
                TouchSlotsBatchDto(
                  seq = 10L,
                  slots = listOf(
                    TouchSlotDto(
                      slotId = TouchMappingEvaluator.SLOT_WASD_STICK,
                      phase = TouchMappingEvaluator.PHASE_DOWN,
                      xNorm = 0.17f,
                      yNorm = 0.72f,
                    ),
                    TouchSlotDto(
                      slotId = TouchMappingEvaluator.SLOT_CAMERA_LOOK,
                      phase = TouchMappingEvaluator.PHASE_MOVE,
                      xNorm = 0.72f,
                      yNorm = 0.44f,
                      dx = 14f,
                      dy = -6f,
                      isCamera = true,
                    ),
                  ),
                  hideCursor = true,
                ),
              ),
            )
            sendEncrypted(
              GameStationProtocol.ACTION_TOUCH_RESET,
              resetAdapter.toJson(TouchResetDto(reason = "Session ended")),
            )
          }

          override fun onMessage(text: String) = Unit
          override fun onClosed(reason: String) = Unit
          override fun onFailure(message: String) = Unit
        },
      )

      assertTrue("Expected 2 encrypted touch packets", latch.await(5, TimeUnit.SECONDS))
      assertEquals(
        listOf(GameStationProtocol.ACTION_TOUCH_SLOTS, GameStationProtocol.ACTION_TOUCH_RESET),
        receivedActions,
      )
      assertEquals(2, decodedBatch.get()?.slots?.size)
      assertTrue(decodedBatch.get()?.hideCursor == true)
    } finally {
      client.disconnect()
      server.stop()
    }
  }

  @Test
  fun `touch mapping card toggles enabled state and opens editor`() {
    var library by mutableStateOf(TouchMappingLibrary())
    var editorOpened = false

    composeTestRule.setContent {
      GameStationTheme {
        TouchMappingCard(
          library = library,
          activeSlotsCount = 0,
          onToggleEnabled = { library = library.copy(enabled = it) },
          onSelectProfile = { library = library.copy(activeProfileId = it) },
          onOpenEditor = { editorOpened = true },
          onCreateProfile = {},
          onDeleteProfile = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    assertFalse(library.enabled)
    composeTestRule.onNodeWithTag("touch_mapping_toggle").performClick()
    assertTrue(library.enabled)

    composeTestRule.onNodeWithTag("touch_mapping_open_editor").performClick()
    assertTrue(editorOpened)
  }

  @Test
  fun `fullscreen overlay shows emergency mouse release button when pointer captured`() {
    var captured by mutableStateOf(true)
    val eglBase = EglBase.create()
    try {
      composeTestRule.setContent {
        GameStationTheme {
          FullscreenStreamOverlay(
            videoTrack = null,
            eglContext = eglBase.eglBaseContext,
            stats = StreamStats(),
            statusText = "Видеопоток активен",
            pointerCaptureEnabled = captured,
            onTogglePointerCapture = { captured = it },
            onExitFullscreen = {},
            onStopStream = {},
          )
        }
      }

      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("fullscreen_release_mouse_button").assertIsDisplayed()
      composeTestRule.onNodeWithTag("fullscreen_release_mouse_button").performClick()
      assertFalse(captured)
    } finally {
      eglBase.release()
    }
  }

  @Test
  fun `floating control panel works when telemetry hud is hidden and toggles crosshair and capture`() {
    var captured by mutableStateOf(false)
    var mouseMode by mutableStateOf(MouseMode.CURSOR)
    var exited = false
    var hwScaler by mutableStateOf(true)
    val eglBase = EglBase.create()
    try {
      composeTestRule.setContent {
        GameStationTheme {
          FullscreenStreamOverlay(
            videoTrack = null,
            eglContext = eglBase.eglBaseContext,
            stats = StreamStats(fps = 30, renderedFps = 30),
            statusText = "Видеопоток активен",
            pointerCaptureEnabled = captured,
            mouseMode = mouseMode,
            hardwareScalerEnabled = hwScaler,
            onTogglePointerCapture = { captured = it },
            onToggleMouseMode = {
              mouseMode = if (mouseMode == MouseMode.CURSOR) MouseMode.CROSSHAIR else MouseMode.CURSOR
            },
            onToggleHardwareScaler = { hwScaler = it },
            onExitFullscreen = { exited = true },
            onStopStream = {},
          )
        }
      }

      composeTestRule.waitForIdle()
      // Hide HUD telemetry bar first; floating panel must remain accessible
      composeTestRule.onNodeWithTag("fullscreen_hide_hud_button").performClick()
      composeTestRule.onNodeWithTag("floating_panel_toggle").assertIsDisplayed().performClick()

      // Toggle mouse capture & crosshair mode via floating panel
      composeTestRule.onNodeWithTag("floating_toggle_pointer_capture").assertIsDisplayed().performClick()
      assertTrue(captured)

      composeTestRule.onNodeWithTag("floating_toggle_mouse_mode").assertIsDisplayed().performClick()
      assertEquals(MouseMode.CROSSHAIR, mouseMode)
      composeTestRule.onNodeWithTag("crosshair_overlay").assertIsDisplayed()

      // Open inline control settings -> X/Y sensitivity sliders + HW/GPU scaler toggle
      composeTestRule.onNodeWithTag("floating_open_control_settings").performScrollTo().assertIsDisplayed().performClick()
      composeTestRule.onNodeWithTag("floating_sens_x_slider").performScrollTo().assertIsDisplayed()
      composeTestRule.onNodeWithTag("floating_sens_y_slider").performScrollTo().assertIsDisplayed()
      composeTestRule.onNodeWithTag("floating_hw_scaler_toggle").performScrollTo().assertIsDisplayed().performClick()
      assertFalse(hwScaler)

      // Return to GameStation menu button
      composeTestRule.onNodeWithTag("floating_return_menu").performScrollTo().assertIsDisplayed().performClick()
      assertTrue(exited)
    } finally {
      eglBase.release()
    }
  }

  @Test
  fun `mouse release always increments release epoch and restores cursor visibility`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val input = ClientInputManager(app)
    val initialReleaseEpoch = input.releaseRequestEpoch.value

    // Even when logical capture is already false, explicit release forces OS release epoch
    input.setPointerCaptureEnabled(false, "Повторное освобождение")
    assertTrue(input.releaseRequestEpoch.value > initialReleaseEpoch)
    assertFalse(input.pointerCaptureEnabled.value)
    assertFalse(input.systemPointerCaptureActive.value)
    assertTrue(input.cursorVisible.value)

    // Capture hides cursor and emits capture epoch
    val captureBefore = input.captureRequestEpoch.value
    input.setPointerCaptureEnabled(true, "Тест захвата")
    assertTrue(input.pointerCaptureEnabled.value)
    assertFalse(input.cursorVisible.value)
    assertTrue(input.captureRequestEpoch.value > captureBefore)

    // Release restores cursor and emits release epoch
    val releaseBefore = input.releaseRequestEpoch.value
    input.setPointerCaptureEnabled(false, "Освобождено пользователем")
    assertFalse(input.pointerCaptureEnabled.value)
    assertTrue(input.cursorVisible.value)
    assertTrue(input.releaseRequestEpoch.value > releaseBefore)

    // Unwanted OS capture callback while logical flag is false must emit force-release epoch
    val releaseBeforeOs = input.releaseRequestEpoch.value
    input.onSystemPointerCaptureChanged(true)
    assertTrue(input.releaseRequestEpoch.value > releaseBeforeOs)
    assertTrue(input.cursorVisible.value)
  }

  @Test
  fun `switching back to cursor mode releases capture restores cursor and sends hideCursor false`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val input = ClientInputManager(app)
    val sentBatches = mutableListOf<TouchSlotsBatchDto>()
    input.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) = Unit
      override fun sendMouseButton(dto: MouseButtonInputDto) = Unit
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendTouchSlots(dto: TouchSlotsBatchDto) {
        sentBatches.add(dto)
      }
      override fun sendTouchReset(dto: TouchResetDto) = Unit
      override fun sendInputReset(dto: InputResetDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
    }

    input.touchMappingProvider = { TouchMappingLibrary(enabled = true) }
    input.setPointerCaptureEnabled(true)
    input.setMouseMode(MouseMode.CROSSHAIR)
    assertFalse(input.cursorVisible.value)

    // Produce camera move so switching back lifts active camera slot
    val move = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, 24f, 12f, 0).apply {
      source = InputDevice.SOURCE_MOUSE
    }
    try {
      input.handleMotionEvent(move, 1280, 720)
    } finally {
      move.recycle()
    }

    val releaseBefore = input.releaseRequestEpoch.value
    input.setMouseMode(MouseMode.CURSOR)
    assertEquals(MouseMode.CURSOR, input.mouseMode.value)
    assertFalse(input.pointerCaptureEnabled.value)
    assertFalse(input.systemPointerCaptureActive.value)
    assertTrue(input.cursorVisible.value)
    assertTrue(input.releaseRequestEpoch.value > releaseBefore)
    assertTrue(
      sentBatches.lastOrNull()?.hideCursor == false || sentBatches.isEmpty(),
    )

    // resetAll and setInputForwardingEnabled(false) must restore normal cursor state
    input.setPointerCaptureEnabled(true)
    input.setMouseMode(MouseMode.CROSSHAIR)
    input.setInputForwardingEnabled(false)
    assertEquals(MouseMode.CURSOR, input.mouseMode.value)
    assertFalse(input.pointerCaptureEnabled.value)
    assertTrue(input.cursorVisible.value)

    input.setInputForwardingEnabled(true)
    input.setPointerCaptureEnabled(true)
    input.setMouseMode(MouseMode.CROSSHAIR)
    input.resetAll("Тестовый сброс")
    assertEquals(MouseMode.CURSOR, input.mouseMode.value)
    assertFalse(input.pointerCaptureEnabled.value)
    assertTrue(input.cursorVisible.value)
  }

  @Test
  fun `preferH264InSdp orders 42e0 before 4200 4280 and 640c and balanced default is 6000 kbps`() {
    val sdp = listOf(
      "v=0",
      "m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99",
      "c=IN IP4 0.0.0.0",
      "a=rtpmap:96 H264/90000",
      "a=fmtp:96 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640c1f",
      "a=rtpmap:97 H264/90000",
      "a=fmtp:97 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42801f",
      "a=rtpmap:98 H264/90000",
      "a=fmtp:98 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42001f",
      "a=rtpmap:99 H264/90000",
      "a=fmtp:99 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f",
    ).joinToString("\r\n")

    val rewritten = WebRtcFactoryHolder.preferH264InSdp(
      sdp = sdp,
      targetBitrateKbps = 6000,
      minBitrateKbps = 2000,
      lowLatencyMode = true,
    )
    val mVideoLine = rewritten.split("\r\n").first { it.startsWith("m=video ") }
    assertEquals("m=video 9 UDP/TLS/RTP/SAVPF 99 98 97 96", mVideoLine)
    assertTrue(rewritten.contains("x-google-max-bitrate=6000"))
    assertTrue(rewritten.contains("b=AS:6000"))
    assertEquals(6000, StreamConfig().bitrateKbps)
    assertEquals(6000, StreamConfig.recommendedBalanced().bitrateKbps)
  }

  @Test
  fun `clampToEncoderCapabilities respects weak Android 9 TV H264 encoder limits without capping capable phones`() {
    val requested = StreamConfig(
      resolution = StreamResolution.FHD_1080P,
      fps = 60,
      bitrateKbps = 8000,
    )
    val tvCaps = H264CodecCapabilities(
      codecName = "OMX.amlogic.avc.encoder",
      isHardware = true,
      maxWidth = 1280,
      maxHeight = 720,
      maxFpsAt720p = 30,
      maxFpsAt1080p = 0,
      maxBitrateKbps = 4000,
      supportedProfiles = listOf("CB", "B"),
    )
    val (clampedTv, noteTv) = WebRtcFactoryHolder.clampToEncoderCapabilities(requested, tvCaps)
    assertEquals(StreamResolution.HD_720P, clampedTv.resolution)
    assertEquals(30, clampedTv.fps)
    assertEquals(4000, clampedTv.bitrateKbps)
    assertTrue(noteTv.isNotBlank())

    val phoneCaps = H264CodecCapabilities(
      codecName = "c2.qti.avc.encoder",
      isHardware = true,
      maxWidth = 3840,
      maxHeight = 2160,
      maxFpsAt720p = 120,
      maxFpsAt1080p = 60,
      maxBitrateKbps = 40000,
      supportedProfiles = listOf("CB", "M", "H"),
    )
    val (clampedPhone, notePhone) = WebRtcFactoryHolder.clampToEncoderCapabilities(requested, phoneCaps)
    assertEquals(requested, clampedPhone)
    assertTrue(notePhone.isEmpty())
  }

  @Test
  fun `evaluateAdaptiveStep uses encode frame budget and available bitrate without premature resolution drops`() {
    val target = StreamConfig(
      resolution = StreamResolution.FHD_1080P,
      fps = 30,
      bitrateKbps = 6000,
    )

    // 25ms encode at 30fps is inside 33.3ms frame budget -> must stay healthy and not downgrade
    val normalDecision = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = target,
      congestionStreak = 3,
      healthyStreak = 0,
      rttMs = 15L,
      jitterMs = 4.0,
      lossPercent = 0.0,
      lostDelta = 0L,
      nackDelta = 0L,
      pliDelta = 0L,
      limitationReason = "none",
      avgEncodeMs = 25.0,
      avgSendDelayMs = 4.0,
      availableBitrateKbps = 8000,
    )
    assertEquals(target, normalDecision.nextConfig)
    assertEquals(0, normalDecision.nextCongestionStreak)

    // GCC reports lower available bitrate (3500 kbps) -> steps bitrate down gently first, keeps 1080p30
    val bwDecision = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = target,
      congestionStreak = 3,
      healthyStreak = 0,
      rttMs = 22L,
      jitterMs = 6.0,
      lossPercent = 0.5,
      lostDelta = 0L,
      nackDelta = 0L,
      pliDelta = 0L,
      limitationReason = "bandwidth",
      avgEncodeMs = 12.0,
      avgSendDelayMs = 5.0,
      availableBitrateKbps = 3500,
    )
    assertEquals(StreamResolution.FHD_1080P, bwDecision.nextConfig.resolution)
    assertEquals(30, bwDecision.nextConfig.fps)
    assertTrue(bwDecision.nextConfig.bitrateKbps in 1800 until target.bitrateKbps)

    // Severe loss (>8%) triggers reaction faster (at streak 2 instead of 4)
    val severeDecision = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = target,
      congestionStreak = 1,
      healthyStreak = 0,
      rttMs = 120L,
      jitterMs = 35.0,
      lossPercent = 10.5,
      lostDelta = 20L,
      nackDelta = 25L,
      pliDelta = 3L,
      limitationReason = "bandwidth",
      avgEncodeMs = 12.0,
      avgSendDelayMs = 10.0,
      availableBitrateKbps = 2500,
    )
    assertTrue(severeDecision.nextConfig.bitrateKbps < target.bitrateKbps)

    // Recovery refuses to jump back to 1080p while available bandwidth is below 4500 kbps
    val lowered = StreamConfig(
      resolution = StreamResolution.HD_720P,
      fps = 30,
      bitrateKbps = 2400,
    )
    val holdResDecision = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = lowered,
      congestionStreak = 0,
      healthyStreak = 7,
      rttMs = 10L,
      jitterMs = 2.0,
      lossPercent = 0.0,
      lostDelta = 0L,
      nackDelta = 0L,
      pliDelta = 0L,
      limitationReason = "none",
      avgEncodeMs = 8.0,
      avgSendDelayMs = 2.0,
      availableBitrateKbps = 2800,
    )
    assertEquals(StreamResolution.HD_720P, holdResDecision.nextConfig.resolution)
    assertEquals(2688, holdResDecision.nextConfig.bitrateKbps)
  }

  @Test
  fun `evaluateAdaptiveStep uses smooth 1080p 720p 528p 480p ladder and aligns intermediate dimensions`() {
    assertFalse(StreamResolution.QHD_528P.userSelectable)
    assertFalse(StreamResolution.FWVGA_480P.userSelectable)
    assertTrue(StreamResolution.HD_720P.userSelectable)
    assertTrue(StreamResolution.FHD_1080P.userSelectable)

    val dims528 = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.QHD_528P), 16f / 9f)
    assertEquals(960 to 528, dims528)
    assertEquals(0, dims528.first % 16)
    assertEquals(0, dims528.second % 16)

    val dims480 = HostStreamingManager.alignCaptureDimensions(StreamConfig(StreamResolution.FWVGA_480P), 16f / 9f)
    assertEquals(848 to 480, dims480)
    assertEquals(0, dims480.first % 16)
    assertEquals(0, dims480.second % 16)

    val target = StreamConfig(resolution = StreamResolution.FHD_1080P, fps = 30, bitrateKbps = 6000)

    // Downgrade ladder at each tier's bitrate floor: 1080p -> 720p -> 528p -> 480p -> stay 480p
    fun stepDown(current: StreamConfig): StreamConfig = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = current,
      congestionStreak = 3,
      healthyStreak = 0,
      rttMs = 130L,
      jitterMs = 35.0,
      lossPercent = 5.0,
      lostDelta = 10L,
      nackDelta = 22L,
      pliDelta = 1L,
      limitationReason = "bandwidth",
      avgEncodeMs = 12.0,
      avgSendDelayMs = 10.0,
      availableBitrateKbps = 800,
    ).nextConfig

    val d720 = stepDown(StreamConfig(StreamResolution.FHD_1080P, fps = 30, bitrateKbps = 1800))
    assertEquals(StreamResolution.HD_720P, d720.resolution)
    val d528 = stepDown(StreamConfig(StreamResolution.HD_720P, fps = 30, bitrateKbps = 1400))
    assertEquals(StreamResolution.QHD_528P, d528.resolution)
    val d480 = stepDown(StreamConfig(StreamResolution.QHD_528P, fps = 30, bitrateKbps = 1100))
    assertEquals(StreamResolution.FWVGA_480P, d480.resolution)
    val dFloor = stepDown(StreamConfig(StreamResolution.FWVGA_480P, fps = 30, bitrateKbps = 900))
    assertEquals(StreamResolution.FWVGA_480P, dFloor.resolution)

    // Recovery ladder obeys bandwidth gates: 480p -> 528p (>=1800) -> 720p (>=2600) -> 1080p (>=4500)
    fun stepUp(current: StreamConfig, availableKbps: Int): StreamConfig = HostStreamingManager.evaluateAdaptiveStep(
      target = target,
      current = current,
      congestionStreak = 0,
      healthyStreak = 7,
      rttMs = 10L,
      jitterMs = 2.0,
      lossPercent = 0.0,
      lostDelta = 0L,
      nackDelta = 0L,
      pliDelta = 0L,
      limitationReason = "none",
      avgEncodeMs = 8.0,
      avgSendDelayMs = 2.0,
      availableBitrateKbps = availableKbps,
    ).nextConfig

    val rHold480 = stepUp(StreamConfig(StreamResolution.FWVGA_480P, fps = 30, bitrateKbps = 1400), availableKbps = 1500)
    assertEquals(StreamResolution.FWVGA_480P, rHold480.resolution)
    val rTo528 = stepUp(StreamConfig(StreamResolution.FWVGA_480P, fps = 30, bitrateKbps = 1700), availableKbps = 1800)
    assertEquals(StreamResolution.QHD_528P, rTo528.resolution)
    val rHold528 = stepUp(StreamConfig(StreamResolution.QHD_528P, fps = 30, bitrateKbps = 2300), availableKbps = 2500)
    assertEquals(StreamResolution.QHD_528P, rHold528.resolution)
    val rTo720 = stepUp(StreamConfig(StreamResolution.QHD_528P, fps = 30, bitrateKbps = 2400), availableKbps = 2600)
    assertEquals(StreamResolution.HD_720P, rTo720.resolution)
    val rHold720 = stepUp(StreamConfig(StreamResolution.HD_720P, fps = 30, bitrateKbps = 4000), availableKbps = 4400)
    assertEquals(StreamResolution.HD_720P, rHold720.resolution)
    val rTo1080 = stepUp(StreamConfig(StreamResolution.HD_720P, fps = 30, bitrateKbps = 4200), availableKbps = 4500)
    assertEquals(StreamResolution.FHD_1080P, rTo1080.resolution)
  }

  @Test
  fun `computeBitrateBoundsBps avoids rigid one third floor when adaptive quality is enabled`() {
    val (adaptiveMin1080, adaptiveStart1080, adaptiveMax1080) = HostStreamingManager.computeBitrateBoundsBps(
      StreamConfig(resolution = StreamResolution.FHD_1080P, bitrateKbps = 12_000, adaptiveQuality = true),
    )
    assertEquals(1_500_000, adaptiveMin1080)
    assertEquals(7_200_000, adaptiveStart1080)
    assertEquals(12_000_000, adaptiveMax1080)

    val (adaptiveMin480, _, adaptiveMax480) = HostStreamingManager.computeBitrateBoundsBps(
      StreamConfig(resolution = StreamResolution.FWVGA_480P, bitrateKbps = 1200, adaptiveQuality = true),
    )
    assertEquals(500_000, adaptiveMin480)
    assertEquals(1_200_000, adaptiveMax480)

    val (fixedMin, _, fixedMax) = HostStreamingManager.computeBitrateBoundsBps(
      StreamConfig(resolution = StreamResolution.FHD_1080P, bitrateKbps = 12_000, adaptiveQuality = false),
    )
    assertEquals(8_000_000, fixedMin)
    assertEquals(12_000_000, fixedMax)
  }

  @Test
  fun `client input manager accumulates batched historical relative mouse deltas without inflating absolute moves`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    var fakeClockMs = 3_000L
    manager.setClockForTests { fakeClockMs }

    val sentMoves = mutableListOf<MouseMoveInputDto>()
    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) {
        sentMoves.add(dto)
      }
      override fun sendMouseButton(dto: MouseButtonInputDto) = Unit
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) = Unit
    }

    val props = arrayOf(
      MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
      },
    )
    val relEvent = MotionEvent.obtain(
      fakeClockMs,
      fakeClockMs,
      MotionEvent.ACTION_MOVE,
      1,
      props,
      arrayOf(MotionEvent.PointerCoords().apply { x = 4f; y = -2f }),
      0,
      0,
      1f,
      1f,
      0,
      0,
      InputDevice.SOURCE_MOUSE_RELATIVE,
      0,
    )
    relEvent.addBatch(fakeClockMs + 2L, arrayOf(MotionEvent.PointerCoords().apply { x = 6f; y = 3f }), 0)
    relEvent.addBatch(fakeClockMs + 4L, arrayOf(MotionEvent.PointerCoords().apply { x = 10f; y = -5f }), 0)
    try {
      assertEquals(2, relEvent.historySize)
      assertTrue(manager.handleMotionEvent(relEvent, 1280, 720))
    } finally {
      relEvent.recycle()
    }
    assertEquals(1, sentMoves.size)
    assertTrue(sentMoves.single().isRelative)
    assertEquals(20f, sentMoves.single().dx, 0.001f)
    assertEquals(-4f, sentMoves.single().dy, 0.001f)

    // Absolute cursor move with history must still emit net displacement from lastNorm (0.5, 0.5) to final (0.75, 0.5)
    fakeClockMs = 3_050L
    val absEvent = MotionEvent.obtain(
      fakeClockMs,
      fakeClockMs,
      MotionEvent.ACTION_HOVER_MOVE,
      1,
      props,
      arrayOf(MotionEvent.PointerCoords().apply { x = 700f; y = 360f }),
      0,
      0,
      1f,
      1f,
      0,
      0,
      InputDevice.SOURCE_MOUSE,
      0,
    )
    absEvent.addBatch(fakeClockMs + 2L, arrayOf(MotionEvent.PointerCoords().apply { x = 800f; y = 360f }), 0)
    absEvent.addBatch(fakeClockMs + 4L, arrayOf(MotionEvent.PointerCoords().apply { x = 960f; y = 360f }), 0)
    try {
      assertTrue(manager.handleMotionEvent(absEvent, 1280, 720))
    } finally {
      absEvent.recycle()
    }
    // Absolute cursor move with history must emit net displacement from updated lastNorm (660, 356) to final (960, 360)
    assertEquals(2, sentMoves.size)
    assertFalse(sentMoves.last().isRelative)
    assertEquals(0.75f, sentMoves.last().xNorm, 0.001f)
    assertEquals(300f, sentMoves.last().dx, 0.5f)
    assertEquals(4f, sentMoves.last().dy, 0.5f)
  }

  @Test
  fun `classifyCodecImplementation recognizes HiSilicon hardware codecs and preferredWifiLockMode matches SDK`() {
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("OMX.hisi.video.encoder.avc"))
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("OMX.hisilicon.video.decoder.avc"))
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("c2.hisi.avc.encoder"))
    assertEquals(true, WebRtcFactoryHolder.classifyCodecImplementation("c2.hisilicon.avc.decoder"))

    @Suppress("DEPRECATION")
    assertEquals(WifiManager.WIFI_MODE_FULL_HIGH_PERF, WebRtcFactoryHolder.preferredWifiLockMode(28))
    assertEquals(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WebRtcFactoryHolder.preferredWifiLockMode(29))
    assertEquals(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WebRtcFactoryHolder.preferredWifiLockMode(36))
  }

  @Test
  fun `api28 tv encoder allowlist physical display anti-upscale clamp and start bitrate guard`() {
    assertTrue(AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28("OMX.qcom.video.encoder.avc"))
    assertTrue(AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28("OMX.Exynos.AVC.Encoder"))
    assertFalse(AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28("OMX.hisi.video.encoder.avc"))
    assertFalse(AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28("OMX.hisilicon.video.encoder.avc"))
    assertFalse(AndroidStreamingCapabilityInspector.isAcceptedByWebRtcHwEncoderOnApi28("OMX.amlogic.avc.encoder"))

    // 720p TV panel must never upscale 720p -> 1080p even if MediaCodec advertises 1080p support
    val capableCaps = H264CodecCapabilities(
      codecName = "OMX.hisi.video.encoder.avc",
      isHardware = true,
      maxWidth = 1920,
      maxHeight = 1080,
      maxFpsAt720p = 30,
      maxFpsAt1080p = 30,
      maxBitrateKbps = 20_000,
      supportedProfiles = listOf("CB", "B", "M"),
      supportsSurfaceInput = true,
    )
    val (clampedTv, noteTv) = WebRtcFactoryHolder.clampToEncoderCapabilities(
      requested = StreamConfig(resolution = StreamResolution.FHD_1080P, fps = 30, bitrateKbps = 6000),
      caps = capableCaps,
      physicalLongEdge = 1280,
      physicalShortEdge = 720,
    )
    assertEquals(StreamResolution.HD_720P, clampedTv.resolution)
    assertTrue(noteTv.contains("1280×720"))

    // 1080p phone panel stays 1080p
    val (clampedPhone, notePhone) = WebRtcFactoryHolder.clampToEncoderCapabilities(
      requested = StreamConfig(resolution = StreamResolution.FHD_1080P, fps = 30, bitrateKbps = 6000),
      caps = capableCaps,
      physicalLongEdge = 2400,
      physicalShortEdge = 1080,
    )
    assertEquals(StreamResolution.FHD_1080P, clampedPhone.resolution)
    assertTrue(notePhone.isEmpty())

    // Low-latency SDP start bitrate is 60% of target to avoid initial burst overflow on Wi-Fi
    val sdp = listOf(
      "v=0",
      "m=video 9 UDP/TLS/RTP/SAVPF 96",
      "c=IN IP4 0.0.0.0",
      "a=rtpmap:96 H264/90000",
      "a=fmtp:96 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f",
    ).joinToString("\r\n")
    val tuned = WebRtcFactoryHolder.preferH264InSdp(
      sdp = sdp,
      targetBitrateKbps = 6000,
      minBitrateKbps = 900,
      lowLatencyMode = true,
    )
    assertTrue(tuned.contains("x-google-min-bitrate=900"))
    assertTrue(tuned.contains("x-google-start-bitrate=3600"))
    assertTrue(tuned.contains("x-google-max-bitrate=6000"))

    // 34 ms encode at 30 FPS exceeds 33.3 * 0.98 budget and triggers downgrade after streak
    val target30 = StreamConfig(StreamResolution.HD_720P, fps = 30, bitrateKbps = 4000)
    val overload = HostStreamingManager.evaluateAdaptiveStep(
      target = target30,
      current = target30,
      congestionStreak = 3,
      healthyStreak = 0,
      rttMs = 15L,
      jitterMs = 3.0,
      lossPercent = 0.0,
      lostDelta = 0L,
      nackDelta = 0L,
      pliDelta = 0L,
      limitationReason = "none",
      avgEncodeMs = 34.0,
      avgSendDelayMs = 4.0,
      availableBitrateKbps = 8000,
    )
    assertTrue(overload.nextConfig.bitrateKbps < target30.bitrateKbps)
  }

  @Test
  fun `absolute cursor trailing edge flush preserves final resting position inside throttle window`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = ClientInputManager(app)
    var fakeClockMs = 4_000L
    manager.setClockForTests { fakeClockMs }

    val sentMoves = mutableListOf<MouseMoveInputDto>()
    manager.transportDelegate = object : ClientInputManager.TransportDelegate {
      override fun sendMouseMove(dto: MouseMoveInputDto) {
        sentMoves.add(dto)
      }
      override fun sendMouseButton(dto: MouseButtonInputDto) = Unit
      override fun sendMouseScroll(dto: MouseScrollInputDto) = Unit
      override fun sendKey(dto: KeyInputDto) = Unit
      override fun sendStateSync(dto: InputStateSyncDto) = Unit
      override fun sendInputReset(dto: InputResetDto) = Unit
    }

    val props = arrayOf(
      MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
      },
    )
    fun hover(x: Float, y: Float): MotionEvent = MotionEvent.obtain(
      fakeClockMs, fakeClockMs, MotionEvent.ACTION_HOVER_MOVE, 1, props,
      arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y }),
      0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
    )

    val e1 = hover(640f, 360f)
    assertTrue(manager.handleMotionEvent(e1, 1280, 720))
    e1.recycle()
    assertEquals(1, sentMoves.size)

    // Move again only 2ms later (throttled) -> must be buffered and emitted on flush
    fakeClockMs = 4_002L
    val e2 = hover(960f, 180f)
    assertTrue(manager.handleMotionEvent(e2, 1280, 720))
    e2.recycle()
    assertEquals(1, sentMoves.size)

    fakeClockMs = 4_010L
    manager.flushPendingAbsMove()
    assertEquals(2, sentMoves.size)
    assertEquals(0.75f, sentMoves.last().xNorm, 0.001f)
    assertEquals(0.25f, sentMoves.last().yNorm, 0.001f)
    assertEquals(320f, sentMoves.last().dx, 0.5f)
    assertEquals(-180f, sentMoves.last().dy, 0.5f)
  }
}
