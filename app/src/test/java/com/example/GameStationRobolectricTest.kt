package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.model.DeviceRole
import com.example.core.model.StreamConfig
import com.example.core.model.StreamResolution
import com.example.core.network.LocalWebSocketServer
import com.example.core.network.WebSocketClientTransport
import com.example.core.security.SessionCryptoManager
import com.example.core.streaming.WebRtcFactoryHolder
import com.example.ui.role.RoleSelectionScreen
import com.example.ui.streaming.StreamSettingsControls
import com.example.ui.theme.GameStationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
    val echoed = AtomicReference<String>("")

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
  fun `preferH264InSdp prioritizes h264 payloads before vp8`() {
    val sampleSdp = listOf(
      "v=0",
      "m=video 9 UDP/TLS/RTP/SAVPF 96 98 100",
      "a=rtpmap:96 VP8/90000",
      "a=rtpmap:98 VP9/90000",
      "a=rtpmap:100 H264/90000",
    ).joinToString("\r\n")

    val updated = WebRtcFactoryHolder.preferH264InSdp(sampleSdp)
    val mVideoLine = updated.split("\r\n").first { it.startsWith("m=video ") }
    assertEquals("m=video 9 UDP/TLS/RTP/SAVPF 100 96 98", mVideoLine)
  }

  @Test
  fun `stream settings controls update resolution fps and bitrate`() {
    var config by mutableStateOf(StreamConfig())
    composeTestRule.setContent {
      GameStationTheme {
        StreamSettingsControls(
          config = config,
          onResolutionChange = { config = config.copy(resolution = it) },
          onFpsChange = { config = config.copy(fps = it) },
          onBitrateChange = { config = config.copy(bitrateKbps = it) },
          accentColor = Color.Cyan,
        )
      }
    }

    composeTestRule.waitForIdle()
    assertEquals(StreamResolution.HD_720P, config.resolution)
    assertEquals(30, config.fps)

    composeTestRule.onNodeWithTag("stream_res_1080p").performClick()
    composeTestRule.onNodeWithTag("stream_fps_60").performClick()
    composeTestRule.onNodeWithTag("stream_bitrate_8000").performClick()

    assertEquals(StreamResolution.FHD_1080P, config.resolution)
    assertEquals(60, config.fps)
    assertEquals(8000, config.bitrateKbps)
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
