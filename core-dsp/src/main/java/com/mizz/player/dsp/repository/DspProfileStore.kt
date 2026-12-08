package com.mizz.player.dsp.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mizz.player.dsp.model.IemProfile
import com.mizz.player.dsp.model.ReverbRoomPreset
import com.mizz.player.dsp.model.builtInIemProfileIds
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dspDataStore: DataStore<Preferences> by preferencesDataStore(name = "mizz_dsp_profiles")

data class PersistedDspProfiles(
    val customProfiles: List<IemProfile> = emptyList(),
    val activeProfileId: String = "flat_reference",
    val equalizerEnabled: Boolean = false,
    val bitPerfectMode: Boolean = false,
    val reverbRoom: ReverbRoomPreset = ReverbRoomPreset.ACOUSTIC_HALL
)

/**
 * Permanently persists user-created custom Equalizer profiles, active profile selection,
 * and EQ on/off state in Jetpack DataStore Preferences across app restarts.
 * Built-in tuned reference curves are never overwritten or deleted.
 */
@Singleton
class DspProfileStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val CUSTOM_PROFILES_JSON = stringPreferencesKey("custom_profiles_json")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val EQUALIZER_ENABLED = booleanPreferencesKey("equalizer_enabled")
        val BIT_PERFECT_MODE = booleanPreferencesKey("bit_perfect_mode")
        val REVERB_ROOM = stringPreferencesKey("reverb_room")
    }

    suspend fun load(): PersistedDspProfiles {
        return try {
            val prefs = context.dspDataStore.data.first()
            val raw = prefs[Keys.CUSTOM_PROFILES_JSON].orEmpty()
            val parsed = if (raw.isNotBlank()) {
                runCatching { json.decodeFromString<List<IemProfile>>(raw) }
                    .getOrDefault(emptyList())
                    .filter { it.id !in builtInIemProfileIds }
                    .map { it.copy(isBuiltIn = false) }
            } else emptyList()

            val room = prefs[Keys.REVERB_ROOM]?.let { name ->
                runCatching { ReverbRoomPreset.valueOf(name) }.getOrNull()
            } ?: ReverbRoomPreset.ACOUSTIC_HALL

            PersistedDspProfiles(
                customProfiles = parsed,
                activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: "flat_reference",
                equalizerEnabled = prefs[Keys.EQUALIZER_ENABLED] ?: false,
                bitPerfectMode = prefs[Keys.BIT_PERFECT_MODE] ?: false,
                reverbRoom = room
            )
        } catch (_: Exception) {
            PersistedDspProfiles()
        }
    }

    suspend fun save(
        customProfiles: List<IemProfile>,
        activeProfileId: String,
        equalizerEnabled: Boolean,
        bitPerfectMode: Boolean,
        reverbRoom: ReverbRoomPreset = ReverbRoomPreset.ACOUSTIC_HALL
    ) {
        try {
            val cleanCustom = customProfiles
                .filter { !it.isBuiltIn && it.id !in builtInIemProfileIds }
                .map { it.copy(isBuiltIn = false) }
            val encoded = json.encodeToString(cleanCustom)
            context.dspDataStore.edit { prefs ->
                prefs[Keys.CUSTOM_PROFILES_JSON] = encoded
                prefs[Keys.ACTIVE_PROFILE_ID] = activeProfileId
                prefs[Keys.EQUALIZER_ENABLED] = equalizerEnabled
                prefs[Keys.BIT_PERFECT_MODE] = bitPerfectMode
                prefs[Keys.REVERB_ROOM] = reverbRoom.name
            }
        } catch (_: Exception) {
        }
    }
}
