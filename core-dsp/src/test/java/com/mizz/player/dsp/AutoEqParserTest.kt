package com.mizz.player.dsp

import com.mizz.player.dsp.model.PeqFilterType
import com.mizz.player.dsp.parser.AutoEqParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEqParserTest {

    @Test
    fun parsesStandardAutoEqAndSquiglinkTextAccurately() {
        val sample = """
            Preamp: -5.4 dB
            Filter 1: ON LSC Fc 105 Hz Gain 4.2 dB Q 0.71
            Filter 2: ON PK Fc 240 Hz Gain -1.8 dB Q 1.20
            Filter 3: OFF PK Fc 3200 Hz Gain 2.5 dB Q 2.00
            Filter 4: ON HSC Fc 10000 Hz Gain 1.5 dB Q 0.70
        """.trimIndent()

        val parsed = AutoEqParser.parse(sample)
        assertEquals(-5.4, parsed.preampDb, 1e-6)
        assertEquals(4, parsed.bands.size)

        assertEquals(PeqFilterType.LOW_SHELF, parsed.bands[0].type)
        assertEquals(105.0, parsed.bands[0].frequencyHz, 1e-6)
        assertEquals(4.2, parsed.bands[0].gainDb, 1e-6)
        assertTrue(parsed.bands[0].enabled)

        assertEquals(PeqFilterType.PEAKING, parsed.bands[1].type)
        assertEquals(-1.8, parsed.bands[1].gainDb, 1e-6)

        assertFalse(parsed.bands[2].enabled)
        assertEquals(PeqFilterType.HIGH_SHELF, parsed.bands[3].type)
    }

    @Test
    fun exportAndReparseRoundTripPreservesBands() {
        val sample = """
            Preamp: -3.2 dB
            Filter 1: ON PK Fc 1000 Hz Gain 3.0 dB Q 1.41
        """.trimIndent()

        val first = AutoEqParser.parse(sample)
        val exported = AutoEqParser.export(first.preampDb, first.bands)
        val reparsed = AutoEqParser.parse(exported)

        assertEquals(first.preampDb, reparsed.preampDb, 0.1)
        assertEquals(1, reparsed.bands.size)
        assertEquals(1000.0, reparsed.bands[0].frequencyHz, 0.5)
        assertEquals(3.0, reparsed.bands[0].gainDb, 0.1)
    }
}
