package com.example.core.network

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import com.example.core.model.DeviceProfile
import java.net.Inet4Address
import java.net.NetworkInterface

object DeviceProfileProvider {

  fun getDeviceProfile(context: Context): DeviceProfile {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
      context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
    val model = Build.MODEL.orEmpty()
    val displayName = if (model.startsWith(manufacturer, ignoreCase = true)) {
      model
    } else {
      "$manufacturer $model".trim()
    }.ifBlank { "Android Device" }

    val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
    val primaryAbi = abis.firstOrNull() ?: "unknown"

    return DeviceProfile(
      deviceName = displayName,
      manufacturer = manufacturer,
      model = model,
      androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
      sdkInt = Build.VERSION.SDK_INT,
      primaryAbi = primaryAbi,
      supportedAbis = abis,
      isTv = isTvMode,
      localIpAddresses = findLocalIpv4Addresses(),
    )
  }

  fun findLocalIpv4Addresses(): List<String> {
    val results = mutableListOf<String>()
    runCatching {
      val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
      while (interfaces.hasMoreElements()) {
        val networkInterface = interfaces.nextElement()
        if (!networkInterface.isUp || networkInterface.isLoopback || networkInterface.isVirtual) {
          continue
        }
        val addresses = networkInterface.inetAddresses
        while (addresses.hasMoreElements()) {
          val address = addresses.nextElement()
          if (address is Inet4Address && !address.isLoopbackAddress && address.isSiteLocalAddress) {
            address.hostAddress?.let { results.add(it) }
          }
        }
      }
    }
    return results.distinct()
  }

  fun findBroadcastAddresses(): List<java.net.InetAddress> {
    val results = mutableListOf<java.net.InetAddress>()
    runCatching {
      val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
      while (interfaces.hasMoreElements()) {
        val networkInterface = interfaces.nextElement()
        if (!networkInterface.isUp || networkInterface.isLoopback) continue
        networkInterface.interfaceAddresses.forEach { interfaceAddr ->
          interfaceAddr.broadcast?.let { results.add(it) }
        }
      }
    }
    runCatching {
      results.add(java.net.InetAddress.getByName("255.255.255.255"))
    }
    return results.distinct()
  }
}
