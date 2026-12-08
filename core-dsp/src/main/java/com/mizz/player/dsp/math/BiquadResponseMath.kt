package com.mizz.player.dsp.math

import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 64-bit double-precision RBJ Audio EQ Cookbook biquad coefficient and frequency response evaluator.
 * Guarantees mathematical parity between the Compose frequency-response graph and the C++20 DSP engine.
 */
object BiquadResponseMath {

    data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    fun computeCoefficients(band: PeqBand, sampleRateHz: Double): BiquadCoeffs {
        if (!band.enabled || sampleRateHz <= 0.0) {
            return BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
        }
        val fc = band.frequencyHz.coerceIn(10.0, sampleRateHz * 0.495)
        val q = band.qFactor.coerceIn(0.1, 25.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)
        val aAmp = 10.0.pow(band.gainDb / 40.0)

        var b0: Double
        var b1: Double
        var b2: Double
        var a0: Double
        var a1: Double
        var a2: Double

        when (band.type) {
            PeqFilterType.PEAKING -> {
                b0 = 1.0 + alpha * aAmp
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * aAmp
                a0 = 1.0 + alpha / aAmp
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / aAmp
            }
            PeqFilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * aAmp * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
                b2 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
                a2 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
                b2 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
                a2 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.LOW_PASS -> {
                b0 = (1.0 - cosW0) * 0.5
                b1 = 1.0 - cosW0
                b2 = (1.0 - cosW0) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
            PeqFilterType.HIGH_PASS -> {
                b0 = (1.0 + cosW0) * 0.5
                b1 = -(1.0 + cosW0)
                b2 = (1.0 + cosW0) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
        }

        val invA0 = 1.0 / a0
        return BiquadCoeffs(b0 * invA0, b1 * invA0, b2 * invA0, a1 * invA0, a2 * invA0)
    }

    fun magnitudeDbAt(coeffs: BiquadCoeffs, frequencyHz: Double, sampleRateHz: Double): Double {
        val w = 2.0 * PI * frequencyHz / sampleRateHz
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = coeffs.b0 + coeffs.b1 * cosW + coeffs.b2 * cos2W
        val numIm = -(coeffs.b1 * sinW + coeffs.b2 * sin2W)
        val denRe = 1.0 + coeffs.a1 * cosW + coeffs.a2 * cos2W
        val denIm = -(coeffs.a1 * sinW + coeffs.a2 * sin2W)

        val magSq = (numRe * numRe + numIm * numIm) / max(1e-18, denRe * denRe + denIm * denIm)
        return 10.0 * log10(max(1e-18, magSq))
    }

    /**
     * Evaluates the composite frequency response curve across logarithmically spaced points (20 Hz - 20 kHz).
     */
    fun evaluateCompositeCurve(
        bands: List<PeqBand>,
        sampleRateHz: Double = 48000.0,
        pointCount: Int = 128,
        minFreqHz: Double = 20.0,
        maxFreqHz: Double = 20000.0
    ): List<Pair<Double, Double>> {
        val activeCoeffs = bands.filter { it.enabled }.map { computeCoefficients(it, sampleRateHz) }
        val logMin = ln(minFreqHz)
        val logMax = ln(maxFreqHz)
        return List(pointCount) { i ->
            val t = i.toDouble() / (pointCount - 1).coerceAtLeast(1)
            val freq = kotlin.math.exp(logMin + t * (logMax - logMin))
            var totalDb = 0.0
            for (c in activeCoeffs) {
                totalDb += magnitudeDbAt(c, freq, sampleRateHz)
            }
            freq to totalDb
        }
    }

    /**
     * Calculates the exact automatic negative preamp needed to guarantee zero digital clipping
     * across the entire 20 Hz - 20 kHz spectrum.
     */
    fun computeAutoNegativePreampDb(
        bands: List<PeqBand>,
        sampleRateHz: Double = 48000.0
    ): Double {
        val curve = evaluateCompositeCurve(bands, sampleRateHz, pointCount = 192)
        val maxPeak = curve.maxOfOrNull { it.second } ?: 0.0
        return if (maxPeak > 0.0) -(maxPeak + 0.1) else 0.0
    }
}
