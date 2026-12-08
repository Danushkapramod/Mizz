package com.mizz.player.dsp.parser

import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import java.util.Locale

/**
 * Parser and serializer for standard AutoEQ & Squiglink Parametric EQ `.txt` files.
 * Example format:
 *   Preamp: -6.2 dB
 *   Filter 1: ON PK Fc 105 Hz Gain 4.5 dB Q 0.71
 *   Filter 2: ON LSC Fc 85 Hz Gain 3.0 dB Q 0.70
 */
object AutoEqParser {

    data class ParsedAutoEq(
        val preampDb: Double,
        val bands: List<PeqBand>
    )

    private val preampRegex = Regex(
        pattern = """(?i)^\s*Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""",
        option = RegexOption.MULTILINE
    )

    private val filterRegex = Regex(
        pattern = """(?i)^\s*Filter\s+(\d+)\s*:\s*(ON|OFF)\s+(PK|LSC|LSQ|LS|HSC|HSQ|HS|LP|LPQ|HP|HPQ)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB\s+Q\s+(\d+(?:\.\d+)?)""",
        option = RegexOption.MULTILINE
    )

    fun parse(rawText: String): ParsedAutoEq {
        val preamp = preampRegex.find(rawText)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val bands = mutableListOf<PeqBand>()

        filterRegex.findAll(rawText).forEachIndexed { idx, match ->
            if (bands.size >= 20) return@forEachIndexed
            val enabled = match.groupValues[2].equals("ON", ignoreCase = true)
            val rawType = match.groupValues[3].uppercase(Locale.US)
            val freq = match.groupValues[4].toDoubleOrNull() ?: 1000.0
            val gain = match.groupValues[5].toDoubleOrNull() ?: 0.0
            val q = match.groupValues[6].toDoubleOrNull() ?: 1.41

            val filterType = when (rawType) {
                "LSC", "LSQ", "LS" -> PeqFilterType.LOW_SHELF
                "HSC", "HSQ", "HS" -> PeqFilterType.HIGH_SHELF
                "LP", "LPQ" -> PeqFilterType.LOW_PASS
                "HP", "HPQ" -> PeqFilterType.HIGH_PASS
                else -> PeqFilterType.PEAKING
            }

            bands += PeqBand(
                id = idx + 1,
                enabled = enabled,
                type = filterType,
                frequencyHz = freq.coerceIn(15.0, 22000.0),
                gainDb = gain.coerceIn(-24.0, 24.0),
                qFactor = q.coerceIn(0.1, 20.0)
            )
        }

        return ParsedAutoEq(preampDb = preamp, bands = bands)
    }

    fun export(preampDb: Double, bands: List<PeqBand>): String {
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "Preamp: %.1f dB\n", preampDb))
        bands.forEachIndexed { idx, b ->
            val state = if (b.enabled) "ON" else "OFF"
            val code = when (b.type) {
                PeqFilterType.PEAKING -> "PK"
                PeqFilterType.LOW_SHELF -> "LSC"
                PeqFilterType.HIGH_SHELF -> "HSC"
                PeqFilterType.LOW_PASS -> "LP"
                PeqFilterType.HIGH_PASS -> "HP"
            }
            sb.append(
                String.format(
                    Locale.US,
                    "Filter %d: %s %s Fc %.0f Hz Gain %.1f dB Q %.2f\n",
                    idx + 1,
                    state,
                    code,
                    b.frequencyHz,
                    b.gainDb,
                    b.qFactor
                )
            )
        }
        return sb.toString()
    }
}
