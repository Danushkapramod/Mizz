package com.mizz.player.audio.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.DsdOutputMode
import com.mizz.player.audio.model.ListDensityStyle
import com.mizz.player.audio.model.NowPlayingLayoutStyle
import com.mizz.player.audio.model.OutputDriverPreference
import com.mizz.player.audio.model.UiAccentPreset
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mizzPrefsDataStore by preferencesDataStore(name = "mizz_preferences")

@Singleton
class AppPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val OUTPUT_DRIVER = stringPreferencesKey("output_driver")
        val DSD_MODE = stringPreferencesKey("dsd_mode")
        val USB_BUFFER_MS = intPreferencesKey("usb_buffer_ms")
        val USB_IDLE_SEC = intPreferencesKey("usb_idle_sec")
        val APPLE_DONGLE = booleanPreferencesKey("apple_dongle_unlock")
        val ZERO_NETWORK = booleanPreferencesKey("zero_network_offline")
        val CUE_SPLIT = booleanPreferencesKey("cue_split")
        val EXT_ART = booleanPreferencesKey("ext_folder_art")
        val VOL_SKIP = booleanPreferencesKey("vol_key_skip")
        val HAPTICS = booleanPreferencesKey("haptics_enabled")
        val STREAM_PREBUF = intPreferencesKey("stream_prebuf_kb")
        val AUTO_OPEN_PLAYER = booleanPreferencesKey("auto_open_player_stream")

        val ACCENT_ID = stringPreferencesKey("ui_accent_id")
        val PURE_OLED = booleanPreferencesKey("ui_pure_oled")
        val ART_TINT = booleanPreferencesKey("ui_artwork_tint")
        val NP_LAYOUT = stringPreferencesKey("ui_np_layout")
        val ART_RADIUS = intPreferencesKey("ui_art_corner_dp")
        val LIST_DENSITY = stringPreferencesKey("ui_list_density")
        val MINI_SIGNAL = booleanPreferencesKey("ui_mini_signal")
        val MINI_PROGRESS = booleanPreferencesKey("ui_mini_progress")

        val LIB_SORT_OPTION = stringPreferencesKey("lib_sort_option")
        val LIB_SORT_HIGH_FIRST = booleanPreferencesKey("lib_sort_high_first")
        val PL_SORT_OPTION = stringPreferencesKey("pl_sort_option")
        val PL_SORT_HIGH_FIRST = booleanPreferencesKey("pl_sort_high_first")
    }

    val preferencesFlow: Flow<AppPreferencesState> = context.mizzPrefsDataStore.data.map { prefs ->
        AppPreferencesState(
            outputDriverPreference = runCatching {
                OutputDriverPreference.valueOf(prefs[Keys.OUTPUT_DRIVER] ?: OutputDriverPreference.AUTO.name)
            }.getOrDefault(OutputDriverPreference.AUTO),
            dsdOutputMode = runCatching {
                DsdOutputMode.valueOf(prefs[Keys.DSD_MODE] ?: DsdOutputMode.DOP.name)
            }.getOrDefault(DsdOutputMode.DOP),
            usbBufferMs = prefs[Keys.USB_BUFFER_MS] ?: 20,
            usbIdleReleaseSeconds = prefs[Keys.USB_IDLE_SEC] ?: 30,
            appleDongleGainUnlock = prefs[Keys.APPLE_DONGLE] ?: false,
            zeroNetworkOfflineMode = prefs[Keys.ZERO_NETWORK] ?: false,
            cueAutoSplitEnabled = prefs[Keys.CUE_SPLIT] ?: true,
            preferExternalFolderArt = prefs[Keys.EXT_ART] ?: true,
            volumeKeyLongPressSkip = prefs[Keys.VOL_SKIP] ?: false,
            hapticsEnabled = prefs[Keys.HAPTICS] ?: true,
            streamPrebufferKb = prefs[Keys.STREAM_PREBUF] ?: 256,
            autoOpenPlayerOnStream = prefs[Keys.AUTO_OPEN_PLAYER] ?: true,
            accentPreset = UiAccentPreset.fromId(prefs[Keys.ACCENT_ID] ?: UiAccentPreset.STUDIO_AMBER.id),
            pureOledBlack = prefs[Keys.PURE_OLED] ?: true,
            useArtworkAccentOnNowPlaying = prefs[Keys.ART_TINT] ?: false,
            nowPlayingLayout = NowPlayingLayoutStyle.fromId(prefs[Keys.NP_LAYOUT] ?: NowPlayingLayoutStyle.STANDARD.id),
            albumArtCornerDp = (prefs[Keys.ART_RADIUS] ?: 16).coerceIn(4, 28),
            listDensity = ListDensityStyle.fromId(prefs[Keys.LIST_DENSITY] ?: ListDensityStyle.STANDARD.id),
            miniPlayerShowSignalPath = prefs[Keys.MINI_SIGNAL] ?: true,
            miniPlayerShowProgress = prefs[Keys.MINI_PROGRESS] ?: true,
            librarySortOption = prefs[Keys.LIB_SORT_OPTION] ?: "TITLE",
            librarySortHighFirst = prefs[Keys.LIB_SORT_HIGH_FIRST] ?: false,
            playlistSortOption = prefs[Keys.PL_SORT_OPTION] ?: "LATEST",
            playlistSortHighFirst = prefs[Keys.PL_SORT_HIGH_FIRST] ?: true
        )
    }

    suspend fun save(state: AppPreferencesState) {
        context.mizzPrefsDataStore.edit { p ->
            p[Keys.OUTPUT_DRIVER] = state.outputDriverPreference.name
            p[Keys.DSD_MODE] = state.dsdOutputMode.name
            p[Keys.USB_BUFFER_MS] = state.usbBufferMs
            p[Keys.USB_IDLE_SEC] = state.usbIdleReleaseSeconds
            p[Keys.APPLE_DONGLE] = state.appleDongleGainUnlock
            p[Keys.ZERO_NETWORK] = state.zeroNetworkOfflineMode
            p[Keys.CUE_SPLIT] = state.cueAutoSplitEnabled
            p[Keys.EXT_ART] = state.preferExternalFolderArt
            p[Keys.VOL_SKIP] = state.volumeKeyLongPressSkip
            p[Keys.HAPTICS] = state.hapticsEnabled
            p[Keys.STREAM_PREBUF] = state.streamPrebufferKb
            p[Keys.AUTO_OPEN_PLAYER] = state.autoOpenPlayerOnStream
            p[Keys.ACCENT_ID] = state.accentPreset.id
            p[Keys.PURE_OLED] = state.pureOledBlack
            p[Keys.ART_TINT] = state.useArtworkAccentOnNowPlaying
            p[Keys.NP_LAYOUT] = state.nowPlayingLayout.id
            p[Keys.ART_RADIUS] = state.albumArtCornerDp
            p[Keys.LIST_DENSITY] = state.listDensity.id
            p[Keys.MINI_SIGNAL] = state.miniPlayerShowSignalPath
            p[Keys.MINI_PROGRESS] = state.miniPlayerShowProgress
            p[Keys.LIB_SORT_OPTION] = state.librarySortOption
            p[Keys.LIB_SORT_HIGH_FIRST] = state.librarySortHighFirst
            p[Keys.PL_SORT_OPTION] = state.playlistSortOption
            p[Keys.PL_SORT_HIGH_FIRST] = state.playlistSortHighFirst
        }
    }
}
