package com.mizz.player.audio.stream

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import com.mizz.player.dsp.model.ReverbRoomPreset
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Lock-free 64-bit double-precision Media3 AudioProcessor for progressive network/YouTube streams.
 * Runs the exact same RBJ biquad PEQ, AutoEQ preamp, L/R balance, fine 0.5 dB volume,
 * and soft-clip lookahead protection as the C++20 native engine so EQ & IEM profiles work live on streams.
 */
@OptIn(UnstableApi::class)
class MizzExoDspAudioProcessor : BaseAudioProcessor() {

    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private data class DspRuntimeSnapshot(
        val bitPerfectBypass: Boolean = false,
        val eqEnabled: Boolean = false,
        val bands: List<PeqBand> = emptyList(),
        val preampLinear: Double = 1.0,
        val balanceLeftGain: Double = 1.0,
        val balanceRightGain: Double = 1.0,
        val volumeLinear: Double = 1.0,
        val bypassSoftVolume: Boolean = false,
        val limiterEnabled: Boolean = true,
        val reverbMix: Double = 0.0,
        val reverbRoom: ReverbRoomPreset = ReverbRoomPreset.ACOUSTIC_HALL,
        val orbit8dDepth: Double = 0.0
    )

    @Volatile
    private var snapshot = DspRuntimeSnapshot()

    @Volatile
    private var versionCounter: Long = 0L

    private var appliedVersion: Long = -1L
    private var appliedSampleRate: Int = 0
    private var activeCoeffs: List<BiquadCoeffs> = emptyList()
    private var z1L = DoubleArray(0)
    private var z2L = DoubleArray(0)
    private var z1R = DoubleArray(0)
    private var z2R = DoubleArray(0)

    // Pre-allocated stereo reverb delay lines & 8D spatial LFO (matching C++20 DspPipeline64 room acoustics)
    private val revBuf1L = DoubleArray(16384)
    private val revBuf1R = DoubleArray(16384)
    private val revBuf2L = DoubleArray(32768)
    private val revBuf2R = DoubleArray(32768)
    private val revBuf3L = DoubleArray(49152)
    private val revBuf3R = DoubleArray(49152)
    private var revIdx1 = 0
    private var revIdx2 = 0
    private var revIdx3 = 0
    private var revLpL = 0.0
    private var revLpR = 0.0
    private var revHpPrevInL = 0.0
    private var revHpPrevOutL = 0.0
    private var revHpPrevInR = 0.0
    private var revHpPrevOutR = 0.0
    private var lfoPhase = 0.0

    fun updateParameters(
        dsp: DspChainState,
        volumeLinear: Double,
        bypassSoftVolume: Boolean
    ) {
        val profile = dsp.activeIemProfile
        val preampDb = dsp.autoPreampDb + profile.gainOffsetDb
        val preampLin = 10.0.pow(preampDb / 20.0)
        val balDb = profile.balanceDb.coerceIn(-6.0, 6.0)
        val leftBal = if (balDb > 0.0) 10.0.pow(-balDb / 20.0) else 1.0
        val rightBal = if (balDb < 0.0) 10.0.pow(balDb / 20.0) else 1.0

        snapshot = DspRuntimeSnapshot(
            bitPerfectBypass = dsp.bitPerfectMode,
            eqEnabled = dsp.equalizerEnabled && !dsp.bitPerfectMode,
            bands = profile.bands.filter { it.enabled && kotlin.math.abs(it.gainDb) > 0.01 }.take(20),
            preampLinear = preampLin,
            balanceLeftGain = leftBal,
            balanceRightGain = rightBal,
            volumeLinear = volumeLinear.coerceIn(0.0, 1.0),
            bypassSoftVolume = bypassSoftVolume || dsp.bitPerfectMode,
            limiterEnabled = dsp.lookaheadLimiterEnabled,
            reverbMix = if (dsp.bitPerfectMode) 0.0 else (dsp.audioModReverbPercent / 100.0).coerceIn(0.0, 0.85),
            reverbRoom = dsp.audioModReverbRoom,
            orbit8dDepth = if (dsp.bitPerfectMode) 0.0 else (dsp.audioMod8dIntensity / 100.0).coerceIn(0.0, 0.90)
        )
        versionCounter++
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        z1L.fill(0.0)
        z2L.fill(0.0)
        z1R.fill(0.0)
        z2R.fill(0.0)
        resetReverbState()
    }

    override fun onReset() {
        activeCoeffs = emptyList()
        z1L = DoubleArray(0)
        z2L = DoubleArray(0)
        z1R = DoubleArray(0)
        z2R = DoubleArray(0)
        resetReverbState()
        lfoPhase = 0.0
        appliedVersion = -1L
        appliedSampleRate = 0
    }

    private fun resetReverbState() {
        revBuf1L.fill(0.0); revBuf1R.fill(0.0)
        revBuf2L.fill(0.0); revBuf2R.fill(0.0)
        revBuf3L.fill(0.0); revBuf3R.fill(0.0)
        revIdx1 = 0; revIdx2 = 0; revIdx3 = 0
        revLpL = 0.0; revLpR = 0.0
        revHpPrevInL = 0.0; revHpPrevOutL = 0.0
        revHpPrevInR = 0.0; revHpPrevOutR = 0.0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val snap = snapshot
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val ch = inputAudioFormat.channelCount

        val curVersion = versionCounter
        if (curVersion != appliedVersion || sr != appliedSampleRate) {
            rebuildBiquads(snap, sr)
            appliedVersion = curVersion
            appliedSampleRate = sr
        }

        val outBuf = replaceOutputBuffer(remaining)

        val useReverb = !snap.bitPerfectBypass && snap.reverbMix > 0.005
        val useOrbit = !snap.bitPerfectBypass && snap.orbit8dDepth > 0.005

        // Fast pass-through if bit-perfect or unity gain with no EQ/balance/AudioMod active
        val needsProcessing = !snap.bitPerfectBypass && (
            (snap.eqEnabled && activeCoeffs.isNotEmpty()) ||
                useReverb ||
                useOrbit ||
                (!snap.bypassSoftVolume && kotlin.math.abs(snap.volumeLinear - 1.0) > 1e-4) ||
                kotlin.math.abs(snap.balanceLeftGain - 1.0) > 1e-4 ||
                kotlin.math.abs(snap.balanceRightGain - 1.0) > 1e-4
            )

        if (!needsProcessing) {
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        val coeffs = activeCoeffs
        val eqOn = snap.eqEnabled && coeffs.isNotEmpty()
        val volGain = if (snap.bypassSoftVolume) 1.0 else snap.volumeLinear
        val preamp = if (eqOn) snap.preampLinear else 1.0
        val gainL = snap.balanceLeftGain * volGain
        val gainR = snap.balanceRightGain * volGain
        val limit = snap.limiterEnabled

        val srD = sr.toDouble()
        val room = snap.reverbRoom
        val d1Len = (srD * room.d1Sec).toInt().coerceIn(64, revBuf1L.size - 1)
        val d2Len = (srD * room.d2Sec).toInt().coerceIn(64, revBuf2L.size - 1)
        val d3Len = (srD * room.d3Sec).toInt().coerceIn(64, revBuf3L.size - 1)
        if (revIdx1 >= d1Len) revIdx1 %= d1Len
        if (revIdx2 >= d2Len) revIdx2 %= d2Len
        if (revIdx3 >= d3Len) revIdx3 %= d3Len
        val lpCoeff = 1.0 - exp(-2.0 * PI * minOf(room.lpCutoffHz, srD * 0.42) / srD)
        val hpCoeff = exp(-2.0 * PI * room.hpCutoffHz / srD)
        val revFeedback = room.feedback
        val revWetScale = room.wetScale
        val revMix = snap.reverbMix
        val dryGain = maxOf(0.52, 1.0 - revMix * 0.36)
        val orbitDepth = snap.orbit8dDepth
        val lfoInc = (2.0 * PI * 0.12) / srD

        val frameBytes = ch * 2
        val frames = remaining / frameBytes

        for (f in 0 until frames) {
            var sL = (inputBuffer.short.toDouble() / 32768.0) * preamp
            var sR = if (ch == 2) (inputBuffer.short.toDouble() / 32768.0) * preamp else sL

            if (eqOn) {
                for (b in coeffs.indices) {
                    val c = coeffs[b]
                    val outL = c.b0 * sL + z1L[b]
                    z1L[b] = c.b1 * sL - c.a1 * outL + z2L[b]
                    z2L[b] = c.b2 * sL - c.a2 * outL
                    sL = outL

                    if (ch == 2) {
                        val outR = c.b0 * sR + z1R[b]
                        z1R[b] = c.b1 * sR - c.a1 * outR + z2R[b]
                        z2R[b] = c.b2 * sR - c.a2 * outR
                        sR = outR
                    }
                }
            }

            if (useReverb) {
                val hpL = hpCoeff * (revHpPrevOutL + sL - revHpPrevInL)
                revHpPrevInL = sL; revHpPrevOutL = hpL
                val hpR = hpCoeff * (revHpPrevOutR + sR - revHpPrevInR)
                revHpPrevInR = sR; revHpPrevOutR = hpR

                val tap1L = revBuf1L[revIdx1]; val tap1R = revBuf1R[revIdx1]
                val tap2L = revBuf2L[revIdx2]; val tap2R = revBuf2R[revIdx2]
                val tap3L = revBuf3L[revIdx3]; val tap3R = revBuf3R[revIdx3]

                revLpL += lpCoeff * ((hpL + revFeedback * tap3R) - revLpL)
                revLpR += lpCoeff * ((hpR + revFeedback * tap3L) - revLpR)

                revBuf1L[revIdx1] = revLpL; revBuf1R[revIdx1] = revLpR
                revBuf2L[revIdx2] = tap1L; revBuf2R[revIdx2] = tap1R
                revBuf3L[revIdx3] = tap2L; revBuf3R[revIdx3] = tap2R

                revIdx1 = (revIdx1 + 1) % d1Len
                revIdx2 = (revIdx2 + 1) % d2Len
                revIdx3 = (revIdx3 + 1) % d3Len

                val wetL = 0.42 * tap1L + 0.34 * tap2R + 0.24 * tap3L
                val wetR = 0.42 * tap1R + 0.34 * tap2L + 0.24 * tap3R
                sL = sL * dryGain + wetL * revMix * revWetScale
                sR = sR * dryGain + wetR * revMix * revWetScale
            }

            if (useOrbit && ch == 2) {
                val pan = sin(lfoPhase) * orbitDepth
                lfoPhase += lfoInc
                if (lfoPhase >= 2.0 * PI) lfoPhase -= 2.0 * PI
                val angle = (pan + 1.0) * (PI * 0.25)
                sL *= cos(angle) * 1.15
                sR *= sin(angle) * 1.15
            }

            sL *= gainL
            sR *= gainR

            if (limit) {
                if (kotlin.math.abs(sL) > 0.92) sL = 0.92 + 0.079 * tanh((sL - kotlin.math.sign(sL) * 0.92) / 0.08) * kotlin.math.sign(sL)
                if (ch == 2 && kotlin.math.abs(sR) > 0.92) sR = 0.92 + 0.079 * tanh((sR - kotlin.math.sign(sR) * 0.92) / 0.08) * kotlin.math.sign(sR)
            }

            val iL = (sL.coerceIn(-1.0, 1.0) * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            outBuf.putShort(iL)
            if (ch == 2) {
                val iR = (sR.coerceIn(-1.0, 1.0) * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                outBuf.putShort(iR)
            }
        }

        // Copy any odd trailing byte if present
        while (inputBuffer.hasRemaining()) {
            outBuf.put(inputBuffer.get())
        }
        outBuf.flip()
    }

    private fun rebuildBiquads(snap: DspRuntimeSnapshot, sampleRate: Int) {
        if (!snap.eqEnabled || snap.bands.isEmpty()) {
            activeCoeffs = emptyList()
            return
        }
        val list = snap.bands.mapNotNull { band -> computeRbj(band, sampleRate.toDouble()) }
        activeCoeffs = list
        if (z1L.size != list.size) {
            z1L = DoubleArray(list.size)
            z2L = DoubleArray(list.size)
            z1R = DoubleArray(list.size)
            z2R = DoubleArray(list.size)
        }
    }

    private fun computeRbj(band: PeqBand, fs: Double): BiquadCoeffs? {
        val fc = band.frequencyHz.coerceIn(18.0, fs * 0.46)
        val q = band.qFactor.coerceIn(0.1, 18.0)
        val gainDb = band.gainDb.coerceIn(-24.0, 24.0)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / fs
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)

        var b0: Double
        var b1: Double
        var b2: Double
        var a0: Double
        var a1: Double
        var a2: Double

        when (band.type) {
            PeqFilterType.PEAKING -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
            PeqFilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.LOW_PASS -> {
                b0 = (1.0 - cosW0) / 2.0
                b1 = 1.0 - cosW0
                b2 = (1.0 - cosW0) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
            PeqFilterType.HIGH_PASS -> {
                b0 = (1.0 + cosW0) / 2.0
                b1 = -(1.0 + cosW0)
                b2 = (1.0 + cosW0) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
        }
        if (kotlin.math.abs(a0) < 1e-12) return null
        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }
}
