package com.mizz.player.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Pure OLED black audiophile color system.
 * Zero neon gradients, zero glassmorphism overlays, disciplined neutral elevation layers.
 */
object OledColors {
    val CanvasBlack = Color(0xFF000000)
    val Surface1 = Color(0xFF0C0C0E)
    val Surface2 = Color(0xFF141417)
    val Surface3 = Color(0xFF1C1C21)

    val Hairline = Color(0x12FFFFFF)       // rgba(255, 255, 255, 0.07)
    val HairlineStrong = Color(0x24FFFFFF) // rgba(255, 255, 255, 0.14)

    val TextPrimary = Color(0xFFF2F2F5)
    val TextSecondary = Color(0xFF8E8E98)
    val TextMuted = Color(0xFF5A5A64)

    val AccentAmber = Color(0xFFE5A93C)
    val AccentWhite = Color(0xFFF2F2F5)

    val SignalBitPerfect = Color(0xFF34D399)
    val SignalEnhanced = Color(0xFFE5A93C)
    val SignalStandard = Color(0xFF8E8E98)
    val SafetyWarning = Color(0xFFE5A93C)
    val Danger = Color(0xFFE55353)
}
