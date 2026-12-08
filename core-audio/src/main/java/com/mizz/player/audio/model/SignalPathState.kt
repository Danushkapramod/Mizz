package com.mizz.player.audio.model

import com.mizz.player.library.model.AudioTrack
import org.json.JSONObject
import java.util.Locale

enum class OutputDriverPreference(val label: String, val subtitle: String) {
    AUTO("Auto (Recommended)", "USB Exclusive -> Android 14+ Bit-Perfect -> AAudio"),
    USB_EXCLUSIVE("USB Host Exclusive (UAC1/UAC2)", "Direct isochronous transfer bypassing AudioFlinger"),
    ANDROID_BIT_PERFECT("Android 14+ Bit-Perfect API", "AudioMixerAttributes MIXER_BEHAVIOR_BIT_PERFECT"),
    AAUDIO_DIRECT("AAudio Direct Hi-Res", "Low-latency internal DAC / DAP direct path")
}

enum class DsdOutputMode(val label: String) {
    NATIVE("Native DSD"),
    DOP("DoP (DSD over PCM)"),
    PCM_FALLBACK("64-Bit DSD-to-PCM")
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class SignalPathQuality {
    BIT_PERFECT,
    ENHANCED_64BIT,
    STANDARD,
    IDLE
}

enum class UiAccentPreset(val id: String, val label: String, val colorArgb: Long) {
    STUDIO_AMBER("amber", "Warm Studio Amber", 0xFFE5A93C),
    PURE_WHITE("white", "Monochrome White", 0xFFF2F2F5),
    TIDAL_ICE("ice", "Studio Ice Blue", 0xFF38BDF8),
    EMERALD_REF("emerald", "Reference Emerald", 0xFF34D399),
    CRIMSON("crimson", "Master Crimson", 0xFFF43F5E),
    COPPER("copper", "Titanium Copper", 0xFFE07A38);

    companion object {
        fun fromId(id: String): UiAccentPreset = entries.firstOrNull { it.id == id } ?: STUDIO_AMBER
    }
}

enum class NowPlayingLayoutStyle(val id: String, val label: String, val subtitle: String) {
    STANDARD("standard", "Precision Console", "Balanced artwork, signal path & transport"),
    EDITORIAL("editorial", "Editorial Artwork", "Expanded album cover priority"),
    COMPACT("compact", "Compact Minimal", "Tighter spacing for one-hand reach");

    companion object {
        fun fromId(id: String): NowPlayingLayoutStyle = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

enum class ListDensityStyle(val id: String, val label: String) {
    COMPACT("compact", "Compact"),
    STANDARD("standard", "Standard"),
    COMFORTABLE("comfortable", "Comfortable");

    companion object {
        fun fromId(id: String): ListDensityStyle = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

data class NativeEngineSummary(
    val version: String = "2.1.0",
    val doublePrecisionDsp: Boolean = true,
    val aaudioReady: Boolean = true,
    val dsdReady: Boolean = true,
    val usbUac2Ready: Boolean = true,
    val ringBufferVerified: Boolean = true,
    val ffmpegLinked: Boolean = false,
    val soxrLinked: Boolean = false
) {
    companion object {
        fun parse(rawJson: String): NativeEngineSummary {
            return try {
                val obj = JSONObject(rawJson)
                NativeEngineSummary(
                    version = obj.optString("version", "2.1.0").replace("-cpp20-rt", "").replace("-cpp20", ""),
                    doublePrecisionDsp = obj.optBoolean("doublePrecisionDsp", true),
                    aaudioReady = obj.optBoolean("aaudioCompiled", true),
                    dsdReady = obj.optBoolean("dsdDecoder", true),
                    usbUac2Ready = obj.optBoolean("usbUac2Control", true),
                    ringBufferVerified = obj.optBoolean("ringBufferVerified", true),
                    ffmpegLinked = obj.optBoolean("ffmpegLinked", false),
                    soxrLinked = obj.optBoolean("soxrLinked", false)
                )
            } catch (_: Exception) {
                NativeEngineSummary()
            }
        }
    }
}

data class SignalStage(
    val title: String,
    val headline: String,
    val detail: String,
    val isLossless: Boolean
)

data class SignalPathState(
    val quality: SignalPathQuality = SignalPathQuality.IDLE,
    val compactLabel: String = "Standby · Ready",
    val sourceStage: SignalStage = SignalStage("Source", "No Track Loaded", "Select a local file or stream", false),
    val dspStage: SignalStage = SignalStage("DSP Pipeline", "Bypassed", "Bit-exact path standby", true),
    val driverStage: SignalStage = SignalStage("Output Driver", "AAudio Direct", "Waiting for audio focus", true),
    val hardwareStage: SignalStage = SignalStage("DAC Output", "Device Audio Output", "Native rate query active", true),
    val diagnosticMessage: String? = null
)

data class IemVolumeState(
    val stepIndex: Int = 100,
    val maxStepCount: Int = 100,
    val useDbReadout: Boolean = true,
    val currentDb: Float = 0.0f,
    val startupSafeVolumeStep: Int = 30,
    val maxVolumeCapStep: Int = 100,
    val clickPopRampMs: Int = 80,
    val hardwareVolumeSyncEnabled: Boolean = true,
    val hardwareVolumeActive: Boolean = false,
    val connectedDeviceName: String = "Internal Audio Output",
    val connectedUsbVidPid: String? = null,
    val isUsbDacAttached: Boolean = false
) {
    val isAtSafeCap: Boolean
        get() = stepIndex >= maxVolumeCapStep

    fun formattedReadout(): String {
        return if (useDbReadout) {
            String.format(Locale.US, "%+.1f dB", currentDb)
        } else {
            "$stepIndex / $maxStepCount"
        }
    }
}

data class ABLoopState(
    val pointAMs: Long? = null,
    val pointBMs: Long? = null
) {
    val isActive: Boolean
        get() = pointAMs != null && pointBMs != null && pointBMs > pointAMs
}

data class SleepTimerState(
    val remainingSeconds: Int = 0
) {
    val isActive: Boolean get() = remainingSeconds > 0
}

data class StreamLogEntry(
    val timestamp: String,
    val level: String,
    val message: String
)

data class AppPreferencesState(
    // Audio Output & Streamer
    val outputDriverPreference: OutputDriverPreference = OutputDriverPreference.AUTO,
    val dsdOutputMode: DsdOutputMode = DsdOutputMode.DOP,
    val usbBufferMs: Int = 20,
    val usbIdleReleaseSeconds: Int = 30,
    val appleDongleGainUnlock: Boolean = false,
    val zeroNetworkOfflineMode: Boolean = false,
    val cueAutoSplitEnabled: Boolean = true,
    val preferExternalFolderArt: Boolean = true,
    val volumeKeyLongPressSkip: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val streamPrebufferKb: Int = 256,
    val autoOpenPlayerOnStream: Boolean = true,

    // UI Customization (DataStore persisted)
    val accentPreset: UiAccentPreset = UiAccentPreset.STUDIO_AMBER,
    val pureOledBlack: Boolean = true,
    val useArtworkAccentOnNowPlaying: Boolean = false,
    val nowPlayingLayout: NowPlayingLayoutStyle = NowPlayingLayoutStyle.STANDARD,
    val albumArtCornerDp: Int = 16,
    val listDensity: ListDensityStyle = ListDensityStyle.STANDARD,
    val miniPlayerShowSignalPath: Boolean = true,
    val miniPlayerShowProgress: Boolean = true,

    // Library Sort State (DataStore persisted so icon & order stay strictly synchronized across restarts)
    val librarySortOption: String = "TITLE",
    val librarySortHighFirst: Boolean = false,

    // Playlists Sort State (DataStore persisted)
    val playlistSortOption: String = "LATEST",
    val playlistSortHighFirst: Boolean = true
) {
    val useMonochromeAccent: Boolean
        get() = accentPreset == UiAccentPreset.PURE_WHITE
}

data class PlaybackUiState(
    val currentTrack: AudioTrack? = null,
    val queue: List<AudioTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isSavingStreamLocally: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val streamCacheFraction: Float = 1f,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val abLoop: ABLoopState = ABLoopState(),
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val volume: IemVolumeState = IemVolumeState(),
    val signalPath: SignalPathState = SignalPathState(),
    val nativeEngineInfo: NativeEngineSummary = NativeEngineSummary(),
    val statusNotice: String? = null
)
