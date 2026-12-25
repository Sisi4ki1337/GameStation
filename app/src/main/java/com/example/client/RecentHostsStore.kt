package com.example.client

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.DiscoveredHost
import com.example.core.model.DiscoverySource
import com.example.core.network.GameStationProtocol
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Types
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.recentHostsDataStore by preferencesDataStore(name = "gamestation_recent_hosts")

@JsonClass(generateAdapter = true)
data class SavedHostEntry(
  val hostAddress: String,
  val port: Int,
  val label: String,
  val lastConnectedMs: Long,
)

class RecentHostsStore(private val context: Context) {

  private val key = stringPreferencesKey("recent_hosts_json")
  private val listType = Types.newParameterizedType(List::class.java, SavedHostEntry::class.java)
  private val adapter = GameStationProtocol.moshi.adapter<List<SavedHostEntry>>(listType)

  val recentHosts: Flow<List<DiscoveredHost>> = context.recentHostsDataStore.data.map { prefs ->
    val raw = prefs[key] ?: return@map emptyList()
    val entries = runCatching { adapter.fromJson(raw) }.getOrNull().orEmpty()
    entries.map { entry ->
      DiscoveredHost(
        id = "saved-${entry.hostAddress}:${entry.port}",
        name = entry.label.ifBlank { entry.hostAddress },
        model = "Ручной IP",
        hostAddress = entry.hostAddress,
        port = entry.port,
        androidVersion = "?",
        abi = "?",
        discoverySource = DiscoverySource.MANUAL_IP,
        lastSeenMs = entry.lastConnectedMs,
      )
    }
  }

  suspend fun saveHost(hostAddress: String, port: Int, label: String) {
    context.recentHostsDataStore.edit { prefs ->
      val current = prefs[key]?.let { runCatching { adapter.fromJson(it) }.getOrNull() }.orEmpty()
      val updated = (listOf(
        SavedHostEntry(
          hostAddress = hostAddress.trim(),
          port = port,
          label = label.trim().ifBlank { hostAddress.trim() },
          lastConnectedMs = System.currentTimeMillis(),
        ),
      ) + current.filterNot { it.hostAddress == hostAddress.trim() && it.port == port })
        .take(6)
      prefs[key] = adapter.toJson(updated)
    }
  }
}
