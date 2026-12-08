package com.mizz.player.dsp.model

import kotlinx.serialization.Serializable

@Serializable
enum class PeqFilterType(val shortCode: String, val label: String) {
    PEAKING("PK", "Peaking"),
    LOW_SHELF("LS", "Low Shelf"),
    HIGH_SHELF("HS", "High Shelf"),
    LOW_PASS("LP", "Low Pass"),
    HIGH_PASS("HP", "High Pass")
}

@Serializable
enum class DitherMode(val label: String) {
    OFF("Off"),
    TPDF("TPDF"),
    NOISE_SHAPED("Noise-Shaped")
}

@Serializable
enum class ReplayGainMode(val label: String) {
    OFF("Off"),
    TRACK("Track"),
    ALBUM("Album")
}

@Serializable
enum class ResamplerPhase(val label: String) {
    LINEAR("Linear Phase"),
    MINIMUM("Minimum Phase"),
    INTERMEDIATE("Intermediate")
}

@Serializable
enum class ReverbRoomPreset(
    val displayName: String,
    val description: String,
    val d1Sec: Double,
    val d2Sec: Double,
    val d3Sec: Double,
    val feedback: Double,
    val lpCutoffHz: Double,
    val hpCutoffHz: Double,
    val wetScale: Double
) {
    STUDIO_BOOTH("Studio Booth", "Tight intimate vocal ambience", 0.013, 0.023, 0.037, 0.24, 5200.0, 180.0, 0.55),
    SMALL_ROOM("Small Room", "Warm compact listening room", 0.021, 0.039, 0.061, 0.34, 4000.0, 150.0, 0.60),
    MEDIUM_ROOM("Medium Room", "Balanced natural lounge acoustics", 0.031, 0.055, 0.089, 0.42, 3200.0, 135.0, 0.65),
    ACOUSTIC_HALL("Acoustic Hall", "Smooth studio concert hall", 0.043, 0.079, 0.131, 0.50, 2600.0, 120.0, 0.72),
    CONCERT_HALL("Concert Hall", "Wide orchestral stage depth", 0.059, 0.107, 0.179, 0.58, 2300.0, 110.0, 0.78),
    CATHEDRAL("Cathedral", "Deep expansive stone decay tail", 0.079, 0.149, 0.241, 0.66, 1900.0, 100.0, 0.84),
    STUDIO_PLATE("Studio Plate", "Bright dense vintage plate shimmer", 0.019, 0.047, 0.083, 0.54, 6800.0, 220.0, 0.70)
}

@Serializable
enum class AudioModPreset(
    val displayName: String,
    val speed: Float,
    val pitchSemitones: Float,
    val reverbMixPercent: Int,
    val orbit8dIntensity: Int
) {
    ORIGINAL("Original", 1.00f, 0.0f, 0, 0),
    SLOWED("Slowed", 0.86f, -2.6f, 12, 0),
    REVERB("Reverb", 1.00f, 0.0f, 48, 0),
    SLOW_REVERB("Slow + Reverb", 0.84f, -3.0f, 55, 0),
    FAST("Fast", 1.18f, 0.0f, 0, 0),
    NIGHTCORE("Nightcore", 1.26f, 4.0f, 8, 0),
    AUDIO_8D("8D Audio", 1.00f, 0.0f, 34, 85),
    WARM_TAPE("Warm Tape", 0.90f, -1.8f, 24, 0)
}

@Serializable
data class PeqBand(
    val id: Int,
    val enabled: Boolean = true,
    val type: PeqFilterType = PeqFilterType.PEAKING,
    val frequencyHz: Double = 1000.0,
    val gainDb: Double = 0.0,
    val qFactor: Double = 1.41
)

const val FLAT_PROFILE_ID = "flat_reference"

@Serializable
data class IemProfile(
    val id: String,
    val name: String,
    val notes: String = "",
    val bands: List<PeqBand> = defaultTenBandPeq(),
    val manualPreampDb: Double = 0.0,
    val autoPreampEnabled: Boolean = true,
    val balanceDb: Double = 0.0, // negative = left, positive = right, 0.1 dB increments
    val gainOffsetDb: Double = 0.0,
    val isBuiltIn: Boolean = false
) {
    /** Flat profile is editable & resettable (temporary per session); tuned built-in presets remain locked. */
    val isEditable: Boolean
        get() = !isBuiltIn || id == FLAT_PROFILE_ID

    val isResettable: Boolean
        get() = !isBuiltIn || id == FLAT_PROFILE_ID

    val isDeletable: Boolean
        get() = !isBuiltIn && id !in builtInIemProfileIds
}

@Serializable
data class DacProfile(
    val id: String,
    val vendorId: Int,
    val productId: Int,
    val deviceName: String,
    val startupSafeVolumePercent: Int = 25,
    val maxVolumeCapPercent: Int = 85,
    val usbBufferMs: Int = 20,
    val appleDongleGainUnlock: Boolean = false,
    val hardwareVolumeSyncEnabled: Boolean = true
)

@Serializable
data class DspChainState(
    val bitPerfectMode: Boolean = false,
    val equalizerEnabled: Boolean = false,
    val activeIemProfileId: String = "flat_reference",
    val iemProfiles: List<IemProfile> = defaultIemProfiles(),
    val dacProfiles: List<DacProfile> = emptyList(),
    val lookaheadLimiterEnabled: Boolean = true,
    val autoPreampDb: Double = 0.0,
    val crossfeedEnabled: Boolean = false,
    val crossfeedCutoffHz: Int = 700,
    val crossfeedFeedDb: Double = 4.5,
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
    val replayGainTaggedPreampDb: Double = 0.0,
    val replayGainUntaggedPreampDb: Double = -4.0,
    val ditherMode: DitherMode = DitherMode.TPDF,
    val oversamplingEnabled: Boolean = false,
    val resamplerPhase: ResamplerPhase = ResamplerPhase.LINEAR,
    val audioModPreset: AudioModPreset = AudioModPreset.ORIGINAL,
    val audioModSpeed: Float = 1.0f,
    val audioModPitchSemitones: Float = 0.0f,
    val audioModReverbPercent: Int = 0,
    val audioModReverbRoom: ReverbRoomPreset = ReverbRoomPreset.ACOUSTIC_HALL,
    val audioMod8dIntensity: Int = 0
) {
    val activeIemProfile: IemProfile
        get() = iemProfiles.firstOrNull { it.id == activeIemProfileId } ?: iemProfiles.first()

    val isAnyDspActive: Boolean
        get() = !bitPerfectMode && (
            equalizerEnabled ||
                crossfeedEnabled ||
                replayGainMode != ReplayGainMode.OFF ||
                audioModPreset != AudioModPreset.ORIGINAL ||
                audioModReverbPercent > 0 ||
                audioMod8dIntensity > 0 ||
                kotlin.math.abs(activeIemProfile.balanceDb) >= 0.05
            )
}

fun defaultTenBandPeq(): List<PeqBand> {
    val freqs = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    return freqs.mapIndexed { idx, hz ->
        PeqBand(
            id = idx + 1,
            enabled = true,
            type = when (idx) {
                0 -> PeqFilterType.LOW_SHELF
                9 -> PeqFilterType.HIGH_SHELF
                else -> PeqFilterType.PEAKING
            },
            frequencyHz = hz,
            gainDb = 0.0,
            qFactor = if (idx == 0 || idx == 9) 0.71 else 1.41
        )
    }
}

val builtInIemProfileIds: Set<String> = setOf(FLAT_PROFILE_ID, "harman_ie_2019", "ief_neutral_sub")

fun defaultIemProfiles(): List<IemProfile> = listOf(
    IemProfile(
        id = FLAT_PROFILE_ID,
        name = "Flat",
        notes = "Neutral 0.0 dB target",
        bands = defaultTenBandPeq(),
        isBuiltIn = true
    ),
    IemProfile(
        id = "harman_ie_2019",
        name = "Harman IE 2019v2",
        notes = "Balanced sub-bass shelf with smooth upper-mid pinna gain",
        bands = listOf(
            PeqBand(1, true, PeqFilterType.LOW_SHELF, 105.0, 3.2, 0.71),
            PeqBand(2, true, PeqFilterType.PEAKING, 220.0, -1.2, 1.10),
            PeqBand(3, true, PeqFilterType.PEAKING, 1400.0, 0.6, 1.40),
            PeqBand(4, true, PeqFilterType.PEAKING, 3100.0, 1.8, 2.00),
            PeqBand(5, true, PeqFilterType.PEAKING, 5800.0, -1.5, 3.20),
            PeqBand(6, true, PeqFilterType.HIGH_SHELF, 10000.0, 1.2, 0.71),
            PeqBand(7, false, PeqFilterType.PEAKING, 62.0, 0.0, 1.41),
            PeqBand(8, false, PeqFilterType.PEAKING, 500.0, 0.0, 1.41),
            PeqBand(9, false, PeqFilterType.PEAKING, 4000.0, 0.0, 1.41),
            PeqBand(10, false, PeqFilterType.PEAKING, 16000.0, 0.0, 1.41)
        ),
        isBuiltIn = true
    ),
    IemProfile(
        id = "ief_neutral_sub",
        name = "IEF Neutral + Sub-Bass",
        notes = "Reference midrange clarity with subtle 80 Hz sub-bass lift",
        bands = listOf(
            PeqBand(1, true, PeqFilterType.LOW_SHELF, 80.0, 2.5, 0.71),
            PeqBand(2, true, PeqFilterType.PEAKING, 250.0, -0.8, 1.20),
            PeqBand(3, true, PeqFilterType.PEAKING, 3000.0, 1.0, 1.80),
            PeqBand(4, true, PeqFilterType.PEAKING, 6500.0, -1.0, 2.80),
            PeqBand(5, true, PeqFilterType.HIGH_SHELF, 12000.0, 0.8, 0.71),
            PeqBand(6, false, PeqFilterType.PEAKING, 125.0, 0.0, 1.41),
            PeqBand(7, false, PeqFilterType.PEAKING, 500.0, 0.0, 1.41),
            PeqBand(8, false, PeqFilterType.PEAKING, 1000.0, 0.0, 1.41),
            PeqBand(9, false, PeqFilterType.PEAKING, 2000.0, 0.0, 1.41),
            PeqBand(10, false, PeqFilterType.PEAKING, 8000.0, 0.0, 1.41)
        ),
        isBuiltIn = true
    )
)
