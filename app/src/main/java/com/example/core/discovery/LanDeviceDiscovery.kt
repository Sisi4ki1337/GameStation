package com.example.core.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.example.core.model.DeviceProfile
import com.example.core.model.DiscoveredHost
import com.example.core.model.DiscoverySource
import com.example.core.network.DeviceProfileProvider
import com.example.core.network.DiscoveryBeaconPacket
import com.example.core.network.GameStationProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dual-engine LAN discovery combining Android NsdManager (mDNS _gamestation._tcp.)
 * and UDP LAN broadcast beacons for reliable discovery across Android 9 TV and Android 16 phones.
 */
class LanDeviceDiscovery(private val context: Context) {

  private val nsdManager: NsdManager? =
    context.getSystemService(Context.NSD_SERVICE) as? NsdManager
  private val wifiManager: WifiManager? =
    context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

  private val beaconAdapter = GameStationProtocol.moshi.adapter(DiscoveryBeaconPacket::class.java)

  private val _discoveredHosts = MutableStateFlow<List<DiscoveredHost>>(emptyList())
  val discoveredHosts: StateFlow<List<DiscoveredHost>> = _discoveredHosts.asStateFlow()

  private val _isScanning = MutableStateFlow(false)
  val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

  private val _isAdvertising = MutableStateFlow(false)
  val isAdvertising: StateFlow<Boolean> = _isAdvertising.asStateFlow()

  private val hostCache = ConcurrentHashMap<String, DiscoveredHost>()

  // Host advertisement state
  private var advertiseScope: CoroutineScope? = null
  private var advertiseUdpSocket: DatagramSocket? = null
  private var registrationListener: NsdManager.RegistrationListener? = null
  private var multicastLockHost: WifiManager.MulticastLock? = null

  // Client discovery state
  private var scanScope: CoroutineScope? = null
  private var scanUdpSocket: DatagramSocket? = null
  private var discoveryListener: NsdManager.DiscoveryListener? = null
  private var multicastLockClient: WifiManager.MulticastLock? = null
  private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
  private val isResolving = AtomicBoolean(false)
  private var pruneJob: Job? = null

  fun startHostBroadcast(
    serverId: String,
    profile: DeviceProfile,
    wsPort: Int,
  ) {
    stopHostBroadcast()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    advertiseScope = scope
    _isAdvertising.value = true

    acquireHostMulticastLock()
    registerNsdService(serverId, profile, wsPort)

    val announcePacket = DiscoveryBeaconPacket(
      kind = "HOST_ANNOUNCE",
      id = serverId,
      name = profile.deviceName,
      model = profile.model,
      port = wsPort,
      androidVersion = profile.androidVersion,
      abi = profile.primaryAbi,
    )
    val announceBytes = beaconAdapter.toJson(announcePacket).toByteArray(StandardCharsets.UTF_8)

    scope.launch {
      val socket = runCatching {
        DatagramSocket(null).apply {
          reuseAddress = true
          broadcast = true
          bind(InetSocketAddress(GameStationProtocol.DISCOVERY_UDP_PORT))
          soTimeout = 1500
        }
      }.getOrNull()
      advertiseUdpSocket = socket

      // Listener for active client discovery probes
      if (socket != null) {
        launch {
          val buffer = ByteArray(2048)
          while (isActive && !socket.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            val received = runCatching { socket.receive(packet) }.isSuccess
            if (!received) continue
            val text = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
            val parsed = runCatching { beaconAdapter.fromJson(text) }.getOrNull()
            if (parsed?.magic == "GAMESTATION_DISCOVERY_V1" && parsed.kind == "CLIENT_PROBE") {
              runCatching {
                val reply = DatagramPacket(announceBytes, announceBytes.size, packet.address, packet.port)
                socket.send(reply)
              }
            }
          }
        }
      }

      // Periodic LAN announce
      val sendSocket = socket ?: runCatching { DatagramSocket().apply { broadcast = true } }.getOrNull()
      while (isActive) {
        val targets = DeviceProfileProvider.findBroadcastAddresses()
        targets.forEach { target ->
          runCatching {
            sendSocket?.send(
              DatagramPacket(
                announceBytes,
                announceBytes.size,
                target,
                GameStationProtocol.DISCOVERY_UDP_PORT,
              ),
            )
          }
        }
        delay(2500L)
      }
      if (sendSocket != null && sendSocket !== socket) {
        runCatching { sendSocket.close() }
      }
    }
  }

  fun stopHostBroadcast() {
    _isAdvertising.value = false
    registrationListener?.let { listener ->
      runCatching { nsdManager?.unregisterService(listener) }
    }
    registrationListener = null
    runCatching { advertiseUdpSocket?.close() }
    advertiseUdpSocket = null
    advertiseScope?.let { s -> runCatching { s.coroutineContext[Job]?.cancel() } }
    advertiseScope = null
    runCatching {
      if (multicastLockHost?.isHeld == true) multicastLockHost?.release()
    }
    multicastLockHost = null
  }

  fun startDiscovery() {
    stopDiscovery()
    hostCache.clear()
    _discoveredHosts.value = emptyList()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scanScope = scope
    _isScanning.value = true

    acquireClientMulticastLock()
    startNsdDiscovery()
    startUdpDiscovery(scope)

    pruneJob = scope.launch {
      while (isActive) {
        delay(3000L)
        val now = System.currentTimeMillis()
        var removed = false
        hostCache.entries.removeIf { entry ->
          val stale = (now - entry.value.lastSeenMs) > 15_000L
          if (stale) removed = true
          stale
        }
        if (removed) {
          publishHosts()
        }
      }
    }
  }

  fun refreshProbe() {
    val scope = scanScope ?: return
    scope.launch {
      sendProbePackets()
    }
  }

  fun stopDiscovery() {
    _isScanning.value = false
    discoveryListener?.let { listener ->
      runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }
    discoveryListener = null
    resolveQueue.clear()
    isResolving.set(false)
    runCatching { scanUdpSocket?.close() }
    scanUdpSocket = null
    pruneJob?.cancel()
    pruneJob = null
    scanScope?.let { s -> runCatching { s.coroutineContext[Job]?.cancel() } }
    scanScope = null
    runCatching {
      if (multicastLockClient?.isHeld == true) multicastLockClient?.release()
    }
    multicastLockClient = null
  }

  private fun registerNsdService(serverId: String, profile: DeviceProfile, wsPort: Int) {
    val manager = nsdManager ?: return
    val safeName = "GameStation-${profile.deviceName}".take(48)
    val serviceInfo = NsdServiceInfo().apply {
      serviceName = safeName
      serviceType = GameStationProtocol.NSD_SERVICE_TYPE
      port = wsPort
      setAttribute("id", serverId.take(36))
      setAttribute("model", profile.model.take(32))
      setAttribute("ver", profile.androidVersion.take(12))
      setAttribute("abi", profile.primaryAbi.take(16))
    }

    val listener = object : NsdManager.RegistrationListener {
      override fun onServiceRegistered(info: NsdServiceInfo) = Unit
      override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
      override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
      override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
    }
    registrationListener = listener
    runCatching {
      manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
    }
  }

  private fun startNsdDiscovery() {
    val manager = nsdManager ?: return
    val listener = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(regType: String) = Unit

      override fun onServiceFound(serviceInfo: NsdServiceInfo) {
        if (serviceInfo.serviceType?.contains("_gamestation") == true) {
          resolveQueue.offer(serviceInfo)
          drainResolveQueue()
        }
      }

      override fun onServiceLost(serviceInfo: NsdServiceInfo) {
        hostCache.entries.removeIf { it.value.name == serviceInfo.serviceName }
        publishHosts()
      }

      override fun onDiscoveryStopped(serviceType: String) = Unit
      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    discoveryListener = listener
    runCatching {
      manager.discoverServices(GameStationProtocol.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }
  }

  @Suppress("DEPRECATION")
  private fun drainResolveQueue() {
    val manager = nsdManager ?: return
    if (!isResolving.compareAndSet(false, true)) return
    val next = resolveQueue.poll()
    if (next == null) {
      isResolving.set(false)
      return
    }
    runCatching {
      manager.resolveService(
        next,
        object : NsdManager.ResolveListener {
          override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            isResolving.set(false)
            drainResolveQueue()
          }

          override fun onServiceResolved(resolved: NsdServiceInfo) {
            val hostAddr = resolved.host?.hostAddress
            if (!hostAddr.isNullOrBlank() && resolved.port > 0) {
              val attrs = resolved.attributes
              val id = attrs["id"]?.let { String(it, StandardCharsets.UTF_8) } ?: "$hostAddr:${resolved.port}"
              val model = attrs["model"]?.let { String(it, StandardCharsets.UTF_8) } ?: resolved.serviceName
              val ver = attrs["ver"]?.let { String(it, StandardCharsets.UTF_8) } ?: "?"
              val abi = attrs["abi"]?.let { String(it, StandardCharsets.UTF_8) } ?: "?"
              val cleanName = resolved.serviceName.removePrefix("GameStation-")
              upsertHost(
                DiscoveredHost(
                  id = id,
                  name = cleanName.ifBlank { model },
                  model = model,
                  hostAddress = hostAddr,
                  port = resolved.port,
                  androidVersion = ver,
                  abi = abi,
                  discoverySource = DiscoverySource.NSD_MDNS,
                  lastSeenMs = System.currentTimeMillis(),
                ),
              )
            }
            isResolving.set(false)
            drainResolveQueue()
          }
        },
      )
    }.onFailure {
      isResolving.set(false)
      drainResolveQueue()
    }
  }

  private fun startUdpDiscovery(scope: CoroutineScope) {
    scope.launch {
      val socket = runCatching {
        DatagramSocket(null).apply {
          reuseAddress = true
          broadcast = true
          bind(InetSocketAddress(GameStationProtocol.DISCOVERY_UDP_PORT))
          soTimeout = 1500
        }
      }.getOrElse {
        runCatching { DatagramSocket().apply { broadcast = true; soTimeout = 1500 } }.getOrNull()
      }
      scanUdpSocket = socket
      if (socket == null) return@launch

      launch {
        repeat(3) {
          sendProbePackets()
          delay(1200L)
        }
      }

      val buffer = ByteArray(2048)
      while (isActive && !socket.isClosed) {
        val packet = DatagramPacket(buffer, buffer.size)
        val ok = runCatching { socket.receive(packet) }.isSuccess
        if (!ok) continue
        val text = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
        val parsed = runCatching { beaconAdapter.fromJson(text) }.getOrNull() ?: continue
        if (parsed.magic == "GAMESTATION_DISCOVERY_V1" && parsed.kind == "HOST_ANNOUNCE") {
          val hostAddr = packet.address?.hostAddress ?: continue
          upsertHost(
            DiscoveredHost(
              id = parsed.id.ifBlank { "$hostAddr:${parsed.port}" },
              name = parsed.name.ifBlank { "GameStation Host" },
              model = parsed.model.ifBlank { parsed.name },
              hostAddress = hostAddr,
              port = parsed.port,
              androidVersion = parsed.androidVersion.ifBlank { "?" },
              abi = parsed.abi.ifBlank { "?" },
              discoverySource = DiscoverySource.UDP_BEACON,
              lastSeenMs = System.currentTimeMillis(),
            ),
          )
        }
      }
    }
  }

  private fun sendProbePackets() {
    val socket = scanUdpSocket ?: return
    val probe = DiscoveryBeaconPacket(kind = "CLIENT_PROBE")
    val bytes = beaconAdapter.toJson(probe).toByteArray(StandardCharsets.UTF_8)
    DeviceProfileProvider.findBroadcastAddresses().forEach { target ->
      runCatching {
        socket.send(DatagramPacket(bytes, bytes.size, target, GameStationProtocol.DISCOVERY_UDP_PORT))
      }
    }
  }

  private fun upsertHost(host: DiscoveredHost) {
    val key = "${host.hostAddress}:${host.port}"
    hostCache[key] = host
    publishHosts()
  }

  private fun publishHosts() {
    _discoveredHosts.value = hostCache.values
      .sortedByDescending { it.lastSeenMs }
      .toList()
  }

  private fun acquireHostMulticastLock() {
    runCatching {
      multicastLockHost = wifiManager?.createMulticastLock("GameStationHostLock")?.apply {
        setReferenceCounted(false)
        acquire()
      }
    }
  }

  private fun acquireClientMulticastLock() {
    runCatching {
      multicastLockClient = wifiManager?.createMulticastLock("GameStationClientLock")?.apply {
        setReferenceCounted(false)
        acquire()
      }
    }
  }
}
