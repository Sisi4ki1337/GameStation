package com.example.core.input

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.network.GameStationProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

private val Context.touchMappingDataStore by preferencesDataStore(name = "gamestation_touch_profiles")

/**
 * Persists user-edited Touch Mapping game profiles locally in DataStore (JSON via Moshi).
 */
class TouchMappingStore(private val context: Context) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val keyLibraryJson = stringPreferencesKey("touch_mapping_library_v1")
  private val libraryAdapter = GameStationProtocol.moshi.adapter(TouchMappingLibrary::class.java)

  private val _library = MutableStateFlow(TouchMappingLibrary())
  val library: StateFlow<TouchMappingLibrary> = _library.asStateFlow()

  init {
    scope.launch {
      val prefs = runCatching { context.touchMappingDataStore.data.first() }.getOrNull()
      val raw = prefs?.get(keyLibraryJson)
      if (!raw.isNullOrBlank()) {
        val decoded = runCatching { libraryAdapter.fromJson(raw) }.getOrNull()
        if (decoded != null && decoded.profiles.isNotEmpty()) {
          _library.value = decoded
        }
      }
    }
  }

  fun setEnabled(enabled: Boolean) {
    updateLibrary(_library.value.copy(enabled = enabled))
  }

  fun selectProfile(profileId: String) {
    val cur = _library.value
    if (cur.profiles.any { it.id == profileId }) {
      updateLibrary(cur.copy(activeProfileId = profileId))
    }
  }

  fun saveProfile(profile: TouchMappingProfile) {
    val cur = _library.value
    val stamped = profile.copy(updatedAtMs = System.currentTimeMillis())
    val updatedList = if (cur.profiles.any { it.id == stamped.id }) {
      cur.profiles.map { if (it.id == stamped.id) stamped else it }
    } else {
      cur.profiles + stamped
    }
    updateLibrary(
      cur.copy(
        activeProfileId = stamped.id,
        profiles = updatedList,
      ),
    )
  }

  fun createProfile(name: String, basedOn: TouchMappingProfile? = null): TouchMappingProfile {
    val cleanName = name.trim().ifEmpty { "Профиль ${_library.value.profiles.size + 1}" }
    val template = basedOn ?: TouchMappingDefaults.shooterProfile()
    val created = template.copy(
      id = "custom_${UUID.randomUUID().toString().take(8)}",
      name = cleanName,
      updatedAtMs = System.currentTimeMillis(),
    )
    saveProfile(created)
    return created
  }

  fun deleteProfile(profileId: String) {
    val cur = _library.value
    if (cur.profiles.size <= 1) return
    val remaining = cur.profiles.filterNot { it.id == profileId }
    if (remaining.isEmpty()) return
    val nextActive = if (cur.activeProfileId == profileId) remaining.first().id else cur.activeProfileId
    updateLibrary(
      cur.copy(
        activeProfileId = nextActive,
        profiles = remaining,
      ),
    )
  }

  fun resetBuiltInDefaults() {
    val cur = _library.value
    val custom = cur.profiles.filterNot {
      it.id == TouchMappingDefaults.SHOOTER_PROFILE_ID ||
        it.id == TouchMappingDefaults.ACTION_RPG_PROFILE_ID
    }
    val merged = TouchMappingDefaults.builtInProfiles() + custom
    val active = if (merged.any { it.id == cur.activeProfileId }) {
      cur.activeProfileId
    } else {
      TouchMappingDefaults.SHOOTER_PROFILE_ID
    }
    updateLibrary(cur.copy(activeProfileId = active, profiles = merged))
  }

  private fun updateLibrary(updated: TouchMappingLibrary) {
    _library.value = updated
    scope.launch {
      persistLibrary(updated)
    }
  }

  suspend fun persistLibraryNow() {
    persistLibrary(_library.value)
  }

  private suspend fun persistLibrary(library: TouchMappingLibrary) {
    runCatching {
      val json = libraryAdapter.toJson(library)
      context.touchMappingDataStore.edit { prefs ->
        prefs[keyLibraryJson] = json
      }
    }
  }
}
