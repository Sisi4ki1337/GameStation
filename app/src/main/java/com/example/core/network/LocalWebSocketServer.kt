package com.example.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure Kotlin RFC 6455 WebSocket server running over ServerSocket.
 * Designed for zero native dependencies and full compatibility across Android 9 (armeabi-v7a)
 * and Android 16 (arm64-v8a).
 */
class LocalWebSocketServer(
  private val port: Int,
  private val listener: Listener,
) {

  interface Listener {
    fun onClientConnected(session: ClientSession)
    fun onTextMessage(session: ClientSession, message: String)
    fun onClientDisconnected(session: ClientSession, reason: String)
    fun onServerError(error: Throwable)
  }

  class ClientSession internal constructor(
    val id: String,
    val remoteAddress: String,
    private val socket: Socket,
    private val output: OutputStream,
  ) {
    private val writeMutex = Mutex()
    @Volatile
    var isOpen: Boolean = true
      internal set

    suspend fun sendText(text: String): Boolean {
      if (!isOpen) return false
      return runCatching {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        writeFrame(opcode = OPCODE_TEXT, payload = bytes)
        true
      }.getOrElse {
        close("Send failed: ${it.message}")
        false
      }
    }

    suspend fun sendPong(payload: ByteArray = ByteArray(0)) {
      if (!isOpen) return
      runCatching {
        writeFrame(opcode = OPCODE_PONG, payload = payload)
      }
    }

    suspend fun close(reason: String = "Closed by server") {
      if (!isOpen) return
      isOpen = false
      runCatching {
        val reasonBytes = reason.toByteArray(StandardCharsets.UTF_8).take(120).toByteArray()
        val closePayload = ByteArray(2 + reasonBytes.size)
        closePayload[0] = 0x03
        closePayload[1] = 0xE8.toByte() // 1000 normal closure
        System.arraycopy(reasonBytes, 0, closePayload, 2, reasonBytes.size)
        writeFrame(opcode = OPCODE_CLOSE, payload = closePayload)
      }
      runCatching { socket.close() }
    }

    fun forceClose() {
      isOpen = false
      runCatching { socket.close() }
    }

    private suspend fun writeFrame(opcode: Int, payload: ByteArray) {
      writeMutex.withLock {
        if (socket.isClosed) throw IOException("Socket closed")
        val header = ByteArrayOutputStream()
        header.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
          len <= 125 -> header.write(len)
          len <= 65535 -> {
            header.write(126)
            header.write((len ushr 8) and 0xFF)
            header.write(len and 0xFF)
          }
          else -> {
            header.write(127)
            val longLen = len.toLong()
            for (shift in 56 downTo 0 step 8) {
              header.write(((longLen ushr shift) and 0xFF).toInt())
            }
          }
        }
        output.write(header.toByteArray())
        if (payload.isNotEmpty()) {
          output.write(payload)
        }
        output.flush()
      }
    }
  }

  private var scope: CoroutineScope? = null
  private var acceptJob: Job? = null
  private var serverSocket: ServerSocket? = null
  private val sessions = ConcurrentHashMap<String, ClientSession>()

  @Volatile
  var isRunning: Boolean = false
    private set

  @Volatile
  var boundPort: Int = port
    private set

  fun start() {
    if (isRunning) return
    val server = ServerSocket(port, 16, InetAddress.getByName("0.0.0.0"))
    serverSocket = server
    boundPort = server.localPort
    isRunning = true

    val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scope = serverScope

    acceptJob = serverScope.launch {
      try {
        while (isActive && !server.isClosed) {
          val clientSocket = server.accept()
          launch {
            handleClient(clientSocket, serverScope)
          }
        }
      } catch (t: Throwable) {
        if (isRunning) {
          listener.onServerError(t)
        }
      }
    }
  }

  fun stop() {
    isRunning = false
    runCatching { serverSocket?.close() }
    serverSocket = null
    sessions.values.forEach { session ->
      session.forceClose()
    }
    sessions.clear()
    acceptJob?.cancel()
    scope?.cancel()
    scope = null
  }

  fun activeSessionCount(): Int = sessions.size

  private suspend fun handleClient(socket: Socket, serverScope: CoroutineScope) {
    socket.tcpNoDelay = true
    val remoteAddress = socket.inetAddress?.hostAddress ?: "unknown"
    val sessionId = UUID.randomUUID().toString()
    var session: ClientSession? = null

    try {
      val input = BufferedInputStream(socket.getInputStream())
      val output = socket.getOutputStream()

      val headers = readHttpHeaders(input)
      val wsKey = headers["sec-websocket-key"]
      if (wsKey.isNullOrBlank()) {
        output.write(
          "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8)
        )
        output.flush()
        socket.close()
        return
      }

      val acceptKey = computeAcceptKey(wsKey.trim())
      val handshakeResponse = buildString {
        append("HTTP/1.1 101 Switching Protocols\r\n")
        append("Upgrade: websocket\r\n")
        append("Connection: Upgrade\r\n")
        append("Sec-WebSocket-Accept: $acceptKey\r\n\r\n")
      }
      output.write(handshakeResponse.toByteArray(StandardCharsets.UTF_8))
      output.flush()

      val createdSession = ClientSession(
        id = sessionId,
        remoteAddress = remoteAddress,
        socket = socket,
        output = output,
      )
      session = createdSession
      sessions[sessionId] = createdSession
      listener.onClientConnected(createdSession)

      val fragmentedBuffer = ByteArrayOutputStream()
      var fragmentedOpcode = -1

      while (serverScope.isActive && createdSession.isOpen && !socket.isClosed) {
        val frame = readFrame(input) ?: break
        when (frame.opcode) {
          OPCODE_CONTINUATION -> {
            fragmentedBuffer.write(frame.payload)
            if (frame.fin) {
              if (fragmentedOpcode == OPCODE_TEXT) {
                val msg = String(fragmentedBuffer.toByteArray(), StandardCharsets.UTF_8)
                listener.onTextMessage(createdSession, msg)
              }
              fragmentedBuffer.reset()
              fragmentedOpcode = -1
            }
          }
          OPCODE_TEXT -> {
            if (frame.fin) {
              val msg = String(frame.payload, StandardCharsets.UTF_8)
              listener.onTextMessage(createdSession, msg)
            } else {
              fragmentedBuffer.reset()
              fragmentedBuffer.write(frame.payload)
              fragmentedOpcode = OPCODE_TEXT
            }
          }
          OPCODE_PING -> createdSession.sendPong(frame.payload)
          OPCODE_PONG -> Unit
          OPCODE_CLOSE -> {
            createdSession.close("Client closed")
            break
          }
        }
      }
    } catch (t: Throwable) {
      // Normal socket EOF or client disconnect handled below
    } finally {
      session?.let { activeSession ->
        activeSession.isOpen = false
        sessions.remove(activeSession.id)
        listener.onClientDisconnected(activeSession, "Disconnected")
      }
      runCatching { socket.close() }
    }
  }

  private fun readHttpHeaders(input: InputStream): Map<String, String> {
    val buffer = ByteArrayOutputStream()
    var prev1 = 0
    var prev2 = 0
    var prev3 = 0
    while (buffer.size() < 16_384) {
      val b = input.read()
      if (b == -1) throw EOFException("Unexpected EOF during WebSocket handshake")
      buffer.write(b)
      if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
        break
      }
      prev3 = prev2
      prev2 = prev1
      prev1 = b
    }
    val raw = String(buffer.toByteArray(), StandardCharsets.UTF_8)
    val headers = mutableMapOf<String, String>()
    raw.split("\r\n").drop(1).forEach { line ->
      val idx = line.indexOf(':')
      if (idx > 0) {
        val name = line.substring(0, idx).trim().lowercase()
        val value = line.substring(idx + 1).trim()
        headers[name] = value
      }
    }
    return headers
  }

  private fun readFrame(input: InputStream): WebSocketFrame? {
    val first = input.read()
    if (first == -1) return null
    val second = input.read()
    if (second == -1) return null

    val fin = (first and 0x80) != 0
    val opcode = first and 0x0F
    val masked = (second and 0x80) != 0
    var length = (second and 0x7F).toLong()

    if (length == 126L) {
      val b0 = readByteOrThrow(input)
      val b1 = readByteOrThrow(input)
      length = ((b0 shl 8) or b1).toLong()
    } else if (length == 127L) {
      var acc = 0L
      repeat(8) {
        acc = (acc shl 8) or readByteOrThrow(input).toLong()
      }
      length = acc
    }

    if (length > 16 * 1024 * 1024) {
      throw IOException("Frame too large: $length")
    }

    val maskKey = if (masked) {
      ByteArray(4) { readByteOrThrow(input).toByte() }
    } else {
      null
    }

    val payload = ByteArray(length.toInt())
    var readTotal = 0
    while (readTotal < payload.size) {
      val count = input.read(payload, readTotal, payload.size - readTotal)
      if (count == -1) throw EOFException("Unexpected EOF reading WebSocket frame payload")
      readTotal += count
    }

    if (maskKey != null) {
      for (i in payload.indices) {
        payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
      }
    }

    return WebSocketFrame(fin = fin, opcode = opcode, payload = payload)
  }

  private fun readByteOrThrow(input: InputStream): Int {
    val value = input.read()
    if (value == -1) throw EOFException("Unexpected EOF")
    return value
  }

  private fun computeAcceptKey(key: String): String {
    val sha1 = MessageDigest.getInstance("SHA-1")
    val hash = sha1.digest((key + WS_GUID).toByteArray(StandardCharsets.UTF_8))
    return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
  }

  private data class WebSocketFrame(
    val fin: Boolean,
    val opcode: Int,
    val payload: ByteArray,
  )

  private companion object {
    const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    const val OPCODE_CONTINUATION = 0x0
    const val OPCODE_TEXT = 0x1
    const val OPCODE_CLOSE = 0x8
    const val OPCODE_PING = 0x9
    const val OPCODE_PONG = 0xA
  }
}
