package com.example

import android.content.Context
import com.example.client.ClientSessionController
import com.example.client.ClientStreamingManager
import com.example.client.RecentHostsStore
import com.example.client.input.ClientInputManager
import com.example.core.discovery.LanDeviceDiscovery
import com.example.core.input.AndroidInputCapabilityInspector
import com.example.core.input.TouchMappingStore
import com.example.core.streaming.AndroidStreamingCapabilityInspector
import com.example.core.streaming.WebRtcFactoryHolder
import com.example.host.HostAppCatalog
import com.example.host.HostServerController
import com.example.host.HostStreamingManager

class AppContainer private constructor(context: Context) {
  val appContext: Context = context.applicationContext
  val discovery = LanDeviceDiscovery(appContext)
  val webRtcFactory = WebRtcFactoryHolder(appContext)
  val hostAppCatalog = HostAppCatalog(appContext)
  val hostStreamingManager = HostStreamingManager(appContext, webRtcFactory)
  val hostController = HostServerController(appContext, hostAppCatalog, discovery, hostStreamingManager)
  val recentHostsStore = RecentHostsStore(appContext)
  val touchMappingStore = TouchMappingStore(appContext)
  val clientStreamingManager = ClientStreamingManager(webRtcFactory)
  val clientInputManager = ClientInputManager(appContext).apply {
    touchMappingProvider = { touchMappingStore.library.value }
  }
  val clientController = ClientSessionController(appContext, clientStreamingManager, clientInputManager)
  val streamingInspector = AndroidStreamingCapabilityInspector()
  val inputInspector = AndroidInputCapabilityInspector()

  companion object {
    @Volatile
    private var instance: AppContainer? = null

    fun get(context: Context): AppContainer {
      return instance ?: synchronized(this) {
        instance ?: AppContainer(context.applicationContext).also { instance = it }
      }
    }
  }
}
