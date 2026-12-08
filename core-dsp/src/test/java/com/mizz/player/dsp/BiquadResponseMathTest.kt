package com.mizz.player.dsp

import com.mizz.player.dsp.math.BiquadResponseMath
import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BiquadResponseMathTest {

    @Test
    fun flatBandsProduceZeroDbResponseAndZeroPreamp() {
        val bands = listOf(
            PeqBand(1, true, PeqFilterType.PEAKING, 1000.0, 0.0, 1.41),
            PeqBand(2, true, PeqFilterType.LOW_SHELF, 100.0, 0.0, 0.71)
        )
        val curve = BiquadResponseMath.evaluateCompositeCurve(bands, 48000.0, 64)
        assertTrue(curve.all { kotlin.math.abs(it.second) < 1e-6 })
        assertEquals(0.0, BiquadResponseMath.computeAutoNegativePreampDb(bands, 48000.0), 1e-6)
    }

    @Test
    fun peakingFilterMatchesTargetGainAtCenterFrequency() {
        val band = PeqBand(1, true, PeqFilterType.PEAKING, 1000.0, 6.0, 2.0)
        val coeffs = BiquadResponseMath.computeCoefficients(band, 48000.0)
        val magAtCenter = BiquadResponseMath.magnitudeDbAt(coeffs, 1000.0, 48000.0)
        assertEquals(6.0, magAtCenter, 0.05)

        val autoPreamp = BiquadResponseMath.computeAutoNegativePreampDb(listOf(band), 48000.0)
        assertTrue("Auto preamp should fully cover +6 dB peak (got $autoPreamp)", autoPreamp <= -6.0)
    }
}
