package com.mizz.player.dsp.repository

import com.mizz.player.dsp.math.BiquadResponseMath
import com.mizz.player.dsp.model.AudioModPreset
import com.mizz.player.dsp.model.DitherMode
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.IemProfile
import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import com.mizz.player.dsp.model.ReplayGainMode
import com.mizz.player.dsp.model.ResamplerPhase
import com.mizz.player.dsp.model.ReverbRoomPreset
import com.mizz.player.dsp.model.builtInIemProfileIds
import com.mizz.player.dsp.model.defaultIemProfiles
import com.mizz.player.dsp.model.defaultTenBandPeq
import com.mizz.player.dsp.parser.AutoEqParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.round

@Singleton
class DspRepository @Inject constructor(
    private val profileStore: DspProfileStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(recalculateHeadroom(DspChainState()))
    val state: StateFlow<DspChainState> = _state.asStateFlow()

    init {
        scope.launch {
            val saved = profileStore.load()
            _state.update { current ->
                val merged = defaultIemProfiles() + saved.customProfiles
                val validActiveId = if (merged.any { it.id == saved.activeProfileId }) {
                    saved.activeProfileId
                } else {
                    "flat_reference"
                }
                recalculateHeadroom(
                    current.copy(
                        iemProfiles = merged,
                        activeIemProfileId = validActiveId,
                        equalizerEnabled = saved.equalizerEnabled,
                        bitPerfectMode = saved.bitPerfectMode,
                        audioModReverbRoom = saved.reverbRoom
                    )
                )
            }
        }
    }

    private fun persistAsync() {
        val snap = _state.value
        val customOnly = snap.iemProfiles.filter { !it.isBuiltIn && it.id !in builtInIemProfileIds }
        scope.launch {
            profileStore.save(
                customProfiles = customOnly,
                activeProfileId = snap.activeIemProfileId,
                equalizerEnabled = snap.equalizerEnabled,
                bitPerfectMode = snap.bitPerfectMode,
                reverbRoom = snap.audioModReverbRoom
            )
        }
    }

    fun setBitPerfectMode(enabled: Boolean) {
        _state.update { current ->
            recalculateHeadroom(current.copy(bitPerfectMode = enabled))
        }
        persistAsync()
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        _state.update { current ->
            recalculateHeadroom(
                current.copy(
                    equalizerEnabled = enabled,
                    bitPerfectMode = if (enabled) false else current.bitPerfectMode
                )
            )
        }
        persistAsync()
    }

    fun selectIemProfile(profileId: String) {
        _state.update { current ->
            if (current.iemProfiles.none { it.id == profileId }) current
            else recalculateHeadroom(current.copy(activeIemProfileId = profileId))
        }
        persistAsync()
    }

    /**
     * Creates and permanently persists a new user Custom Equalizer Profile.
     * Can either start flat (0.0 dB) or duplicate the currently active curve.
     */
    fun createCustomProfile(name: String, copyFromActive: Boolean = false): IemProfile {
        val cleanName = name.trim().ifBlank { "Custom EQ" }
        val active = _state.value.activeIemProfile
        val initialBands = if (copyFromActive) {
            active.bands.mapIndexed { idx, b -> b.copy(id = idx + 1) }
        } else {
            defaultTenBandPeq()
        }
        val profile = IemProfile(
            id = "custom_${System.currentTimeMillis()}",
            name = cleanName,
            notes = if (copyFromActive) "Copied from ${active.name}" else "User custom PEQ curve",
            bands = initialBands,
            manualPreampDb = if (copyFromActive) active.manualPreampDb else 0.0,
            autoPreampEnabled = true,
            balanceDb = if (copyFromActive) active.balanceDb else 0.0,
            gainOffsetDb = 0.0,
            isBuiltIn = false
        )
        _state.update { current ->
            recalculateHeadroom(
                current.copy(
                    iemProfiles = current.iemProfiles + profile,
                    activeIemProfileId = profile.id,
                    equalizerEnabled = true,
                    bitPerfectMode = false
                )
            )
        }
        persistAsync()
        return profile
    }

    /**
     * Deletes a user-created custom profile permanently.
     * Strictly refuses to delete built-in reference presets.
     */
    fun deleteCustomProfile(profileId: String) {
        if (profileId in builtInIemProfileIds) return
        _state.update { current ->
            val target = current.iemProfiles.firstOrNull { it.id == profileId } ?: return@update current
            if (target.isBuiltIn) return@update current
            val remaining = current.iemProfiles.filterNot { it.id == profileId }
            val nextActiveId = if (current.activeIemProfileId == profileId) {
                "flat_reference"
            } else {
                current.activeIemProfileId
            }
            recalculateHeadroom(
                current.copy(
                    iemProfiles = remaining,
                    activeIemProfileId = nextActiveId
                )
            )
        }
        persistAsync()
    }

    fun updateBand(bandId: Int, transform: (PeqBand) -> PeqBand) {
        val active = _state.value.activeIemProfile
        if (!active.isEditable) return
        _state.update { current ->
            val updatedProfiles = current.iemProfiles.map { profile ->
                if (profile.id != current.activeIemProfileId) profile
                else profile.copy(bands = profile.bands.map { if (it.id == bandId) transform(it) else it })
            }
            recalculateHeadroom(current.copy(iemProfiles = updatedProfiles))
        }
        // Only persist custom profiles; Flat profile edits are temporary for the current session only
        if (!active.isBuiltIn) persistAsync()
    }

    fun addBand() {
        val activeNow = _state.value.activeIemProfile
        if (!activeNow.isEditable) return
        _state.update { current ->
            val active = current.activeIemProfile
            if (active.bands.size >= 20) return@update current
            val nextId = (active.bands.maxOfOrNull { it.id } ?: 0) + 1
            val newBand = PeqBand(
                id = nextId,
                enabled = true,
                type = PeqFilterType.PEAKING,
                frequencyHz = 1000.0,
                gainDb = 0.0,
                qFactor = 1.41
            )
            val updatedProfiles = current.iemProfiles.map {
                if (it.id == active.id) it.copy(bands = it.bands + newBand) else it
            }
            recalculateHeadroom(current.copy(iemProfiles = updatedProfiles))
        }
        if (!activeNow.isBuiltIn) persistAsync()
    }

    fun removeBand(bandId: Int) {
        val activeNow = _state.value.activeIemProfile
        if (!activeNow.isEditable) return
        _state.update { current ->
            val active = current.activeIemProfile
            if (active.bands.size <= 1) return@update current
            val remaining = active.bands.filterNot { it.id == bandId }
            if (remaining.size == active.bands.size) return@update current
            val updatedProfiles = current.iemProfiles.map {
                if (it.id == active.id) it.copy(bands = remaining) else it
            }
            recalculateHeadroom(current.copy(iemProfiles = updatedProfiles))
        }
        if (!activeNow.isBuiltIn) persistAsync()
    }

    /**
     * Resets the active Flat or Custom profile back to clean 10-band 0.0 dB flat defaults.
     * Built-in tuned presets (Harman IE, IEF Neutral) remain strictly protected.
     */
    fun resetActiveEqualizerToFlat() {
        val active = _state.value.activeIemProfile
        if (!active.isResettable) {
            return
        }
        _state.update { current ->
            val updatedProfiles = current.iemProfiles.map { profile ->
                if (profile.id == current.activeIemProfileId && profile.isResettable) {
                    profile.copy(
                        bands = defaultTenBandPeq(),
                        manualPreampDb = 0.0,
                        autoPreampEnabled = true,
                        balanceDb = 0.0,
                        gainOffsetDb = 0.0
                    )
                } else profile
            }
            recalculateHeadroom(current.copy(iemProfiles = updatedProfiles))
        }
        if (!active.isBuiltIn) persistAsync()
    }

    /**
     * Resets global DSP settings (Crossfeed, ReplayGain, Dither, AudioMod) while preserving user custom profiles
     * and restoring pristine built-in reference presets.
     */
    fun resetAllDspToDefaults() {
        val customOnly = _state.value.iemProfiles.filter { !it.isBuiltIn && it.id !in builtInIemProfileIds }
        _state.value = recalculateHeadroom(
            DspChainState(
                iemProfiles = defaultIemProfiles() + customOnly,
                activeIemProfileId = "flat_reference"
            )
        )
        persistAsync()
    }

    fun setBalanceDb(balanceDb: Double) {
        val snapped = round(balanceDb.coerceIn(-6.0, 6.0) * 10.0) / 10.0
        _state.update { current ->
            val updatedProfiles = current.iemProfiles.map {
                if (it.id == current.activeIemProfileId) it.copy(balanceDb = snapped) else it
            }
            current.copy(iemProfiles = updatedProfiles)
        }
        if (!_state.value.activeIemProfile.isBuiltIn) persistAsync()
    }

    fun importAutoEq(name: String, rawText: String): Boolean {
        val parsed = AutoEqParser.parse(rawText)
        if (parsed.bands.isEmpty()) return false
        val id = "custom_autoeq_${System.currentTimeMillis()}"
        val profile = IemProfile(
            id = id,
            name = name.ifBlank { "Imported AutoEQ" },
            notes = "Imported AutoEQ / Squiglink profile",
            bands = parsed.bands,
            manualPreampDb = parsed.preampDb,
            autoPreampEnabled = true,
            isBuiltIn = false
        )
        _state.update { current ->
            recalculateHeadroom(
                current.copy(
                    iemProfiles = current.iemProfiles + profile,
                    activeIemProfileId = id,
                    equalizerEnabled = true,
                    bitPerfectMode = false
                )
            )
        }
        persistAsync()
        return true
    }

    fun setLookaheadLimiter(enabled: Boolean) {
        _state.update { it.copy(lookaheadLimiterEnabled = enabled) }
    }

    fun setCrossfeed(enabled: Boolean, cutoffHz: Int = _state.value.crossfeedCutoffHz, feedDb: Double = _state.value.crossfeedFeedDb) {
        _state.update {
            it.copy(
                crossfeedEnabled = enabled,
                crossfeedCutoffHz = cutoffHz.coerceIn(300, 2000),
                crossfeedFeedDb = feedDb.coerceIn(1.0, 15.0),
                bitPerfectMode = if (enabled) false else it.bitPerfectMode
            )
        }
    }

    fun setReplayGainMode(mode: ReplayGainMode) {
        _state.update {
            it.copy(
                replayGainMode = mode,
                bitPerfectMode = if (mode != ReplayGainMode.OFF) false else it.bitPerfectMode
            )
        }
    }

    fun setDitherMode(mode: DitherMode) {
        _state.update { it.copy(ditherMode = mode) }
    }

    fun setOversampling(enabled: Boolean, phase: ResamplerPhase = _state.value.resamplerPhase) {
        _state.update { it.copy(oversamplingEnabled = enabled, resamplerPhase = phase) }
    }

    fun applyAudioModPreset(preset: AudioModPreset) {
        _state.update {
            it.copy(
                audioModPreset = preset,
                audioModSpeed = preset.speed,
                audioModPitchSemitones = preset.pitchSemitones,
                audioModReverbPercent = preset.reverbMixPercent,
                audioMod8dIntensity = preset.orbit8dIntensity,
                bitPerfectMode = if (preset != AudioModPreset.ORIGINAL) false else it.bitPerfectMode
            )
        }
    }

    fun updateAudioModParameters(speed: Float, pitch: Float, reverb: Int, orbit8d: Int) {
        _state.update {
            val active = speed != 1.0f || reverb > 0 || orbit8d > 0 || kotlin.math.abs(pitch) >= 0.25f
            it.copy(
                audioModSpeed = speed.coerceIn(0.55f, 1.55f),
                audioModPitchSemitones = pitch.coerceIn(-6.0f, 6.0f),
                audioModReverbPercent = reverb.coerceIn(0, 85),
                audioMod8dIntensity = orbit8d.coerceIn(0, 100),
                bitPerfectMode = if (active) false else it.bitPerfectMode
            )
        }
    }

    fun setAudioModReverbRoom(room: ReverbRoomPreset) {
        _state.update { current ->
            val ensuredMix = if (current.audioModReverbPercent <= 0) 34 else current.audioModReverbPercent
            current.copy(
                audioModReverbRoom = room,
                audioModReverbPercent = ensuredMix,
                bitPerfectMode = false
            )
        }
        persistAsync()
    }

    private fun recalculateHeadroom(state: DspChainState): DspChainState {
        if (state.bitPerfectMode || !state.equalizerEnabled) {
            return state.copy(autoPreampDb = 0.0)
        }
        val profile = state.activeIemProfile
        val autoPreamp = if (profile.autoPreampEnabled) {
            BiquadResponseMath.computeAutoNegativePreampDb(profile.bands)
        } else {
            profile.manualPreampDb
        }
        return state.copy(autoPreampDb = round(autoPreamp * 10.0) / 10.0)
    }
}
