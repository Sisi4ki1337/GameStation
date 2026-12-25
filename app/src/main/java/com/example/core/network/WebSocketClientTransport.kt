package com.example.core.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class WebSocketClientTransport {

  interface Listener {
    fun onOpen()
    fun onMessage(text: String)
    fun onClosed(reason: String)
    fun onFailure(message: String)
  }

  private class TcpNoDelaySocketFactory : SocketFactory() {
    private val delegate = getDefault()

    private fun tune(socket: Socket): Socket {
      runCatching { socket.tcpNoDelay = true }
      return socket
    }

    override fun createSocket(): Socket = tune(delegate.createSocket())

    override fun createSocket(host: String?, port: Int): Socket =
      tune(delegate.createSocket(host, port))

    override fun createSocket(
      host: String?,
      port: Int,
      localHost: InetAddress?,
      localPort: Int,
    ): Socket = tune(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress?, port: Int): Socket =
      tune(delegate.createSocket(host, port))

    override fun createSocket(
      address: InetAddress?,
      port: Int,
      localAddress: InetAddress?,
      localPort: Int,
    ): Socket = tune(delegate.createSocket(address, port, localAddress, localPort))
  }

  private val client = OkHttpClient.Builder()
    .socketFactory(TcpNoDelaySocketFactory())
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS)
    .pingInterval(12, TimeUnit.SECONDS)
    .build()

  @Volatile
  private var activeSocket: WebSocket? = null

  fun connect(hostAddress: String, port: Int, listener: Listener) {
    disconnect()
    val url = "ws://$hostAddress:$port"
    val request = Request.Builder().url(url).build()
    activeSocket = client.newWebSocket(
      request,
      object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
          listener.onOpen()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
          listener.onMessage(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
          webSocket.close(1000, null)
          listener.onClosed(reason.ifBlank { "Соединение закрыто" })
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
          listener.onClosed(reason.ifBlank { "Соединение закрыто" })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          listener.onFailure(t.message ?: "Ошибка подключения WebSocket")
        }
      },
    )
  }

  fun send(text: String): Boolean {
    return activeSocket?.send(text) ?: false
  }

  fun disconnect() {
    runCatching { activeSocket?.close(1000, "Client disconnected") }
    activeSocket = null
  }
}
