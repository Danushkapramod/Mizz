package com.mizz.player.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.UiAccentPreset

object MizzSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
}

private val MizzShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun MizzTheme(
    accentPreset: UiAccentPreset = UiAccentPreset.STUDIO_AMBER,
    pureOledBlack: Boolean = true,
    content: @Composable () -> Unit
) {
    val accent = Color(accentPreset.colorArgb)
    val onAccent = Color(0xFF09090B)
    val canvasBg = if (pureOledBlack) OledColors.CanvasBlack else Color(0xFF09090C)

    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = OledColors.Surface3,
        onPrimaryContainer = accent,
        secondary = OledColors.TextSecondary,
        onSecondary = canvasBg,
        background = canvasBg,
        onBackground = OledColors.TextPrimary,
        surface = OledColors.Surface1,
        onSurface = OledColors.TextPrimary,
        surfaceVariant = OledColors.Surface2,
        onSurfaceVariant = OledColors.TextSecondary,
        surfaceContainerLowest = canvasBg,
        surfaceContainerLow = OledColors.Surface1,
        surfaceContainer = OledColors.Surface2,
        surfaceContainerHigh = OledColors.Surface3,
        outline = OledColors.Hairline,
        outlineVariant = OledColors.HairlineStrong,
        error = OledColors.Danger,
        onError = OledColors.TextPrimary
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = MizzTypography,
        shapes = MizzShapes,
        content = content
    )
}
