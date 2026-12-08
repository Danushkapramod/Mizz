package com.mizz.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.ListDensityStyle
import com.mizz.player.audio.model.NowPlayingLayoutStyle
import com.mizz.player.audio.model.UiAccentPreset
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.components.SubScreenTopBar
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import kotlin.math.roundToInt

/**
 * Dedicated UI Customization sub-screen accessible from Settings.
 * All selections persist immediately via DataStore Preferences and include a Reset to Defaults action.
 */
@Composable
fun UiCustomizationScreen(
    preferences: AppPreferencesState,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onResetToDefaults: () -> Unit,
    onBack: () -> Unit
) {
    var showResetDialog by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg),
        contentPadding = PaddingValues(bottom = 128.dp)
    ) {
        item {
            SubScreenTopBar(
                title = "UI Customization",
                subtitle = "Theme, accent, player layout & density",
                onBack = onBack,
                actions = {
                    TextButton(onClick = { showResetDialog = true }) {
                        Text("Reset", color = MaterialTheme.colorScheme.primary)
                    }
                }
            )
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
        }

        // Accent Color Presets
        item {
            OledSectionHeader("Accent Finish")
            OledSurfaceCard {
                Column(
                    modifier = Modifier.padding(MizzSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                ) {
                    UiAccentPreset.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                        ) {
                            pair.forEach { preset ->
                                val selected = preferences.accentPreset == preset
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
                                        .border(
                                            1.dp,
                                            if (selected) Color(preset.colorArgb) else OledColors.Hairline,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable { onUpdatePreferences { it.copy(accentPreset = preset) } }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.colorArgb))
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) OledColors.TextPrimary else OledColors.TextSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // OLED Theme & Now Playing Layout
        item {
            OledSectionHeader("Canvas & Now Playing")
            OledSurfaceCard {
                CustSwitchRow(
                    title = "Pure OLED Black Canvas",
                    subtitle = "True #000000 black background for zero pixel glow on AMOLED displays",
                    checked = preferences.pureOledBlack,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(pureOledBlack = v) } }
                )
                OledHairlineDivider()
                Column(modifier = Modifier.padding(MizzSpacing.md)) {
                    Text("Now Playing Layout Style", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(MizzSpacing.sm))
                    NowPlayingLayoutStyle.entries.forEach { layout ->
                        val selected = preferences.nowPlayingLayout == layout
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
                                .border(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { onUpdatePreferences { it.copy(nowPlayingLayout = layout) } }
                                .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = layout.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextPrimary
                                )
                                Text(layout.subtitle, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                OledHairlineDivider()
                Column(modifier = Modifier.padding(horizontal = MizzSpacing.md, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Album Art Corner Radius", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${preferences.albumArtCornerDp} dp",
                            style = MizzTextStyles.TabularMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = preferences.albumArtCornerDp.toFloat(),
                        onValueChange = { dp ->
                            onUpdatePreferences { it.copy(albumArtCornerDp = (dp / 4f).roundToInt() * 4) }
                        },
                        valueRange = 4f..28f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = OledColors.Surface3
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // List Density & Mini-Player Options
        item {
            OledSectionHeader("Library & Mini-Player")
            OledSurfaceCard {
                Column(modifier = Modifier.padding(MizzSpacing.md)) {
                    Text("Track List Density", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(MizzSpacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                    ) {
                        ListDensityStyle.entries.forEach { d ->
                            val selected = preferences.listDensity == d
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
                                    .border(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onUpdatePreferences { it.copy(listDensity = d) } }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = d.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                                )
                            }
                        }
                    }
                }
                OledHairlineDivider()
                CustSwitchRow(
                    title = "Signal Path on Mini-Player",
                    subtitle = "Display live codec and sample rate beside artist metadata",
                    checked = preferences.miniPlayerShowSignalPath,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(miniPlayerShowSignalPath = v) } }
                )
                OledHairlineDivider()
                CustSwitchRow(
                    title = "Mini-Player Progress Bar",
                    subtitle = "Show crisp hairline playback & stream cache progress strip",
                    checked = preferences.miniPlayerShowProgress,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(miniPlayerShowProgress = v) } }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // Reset Appearance Card
        item {
            OledSurfaceCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showResetDialog = true }
                        .padding(MizzSpacing.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Reset UI Customization", style = MaterialTheme.typography.titleSmall, color = OledColors.Danger)
                        Text("Restore Pure OLED black theme, Warm Studio Amber accent, and default layout", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("Reset UI to Defaults") },
            text = { Text("Restore all appearance, layout, accent, and mini-player settings to factory defaults?") },
            confirmButton = {
                TextButton(onClick = {
                    onResetToDefaults()
                    showResetDialog = false
                }) { Text("Reset", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CustSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = MizzSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OledColors.CanvasBlack,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = OledColors.TextSecondary,
                uncheckedTrackColor = OledColors.Surface3
            )
        )
    }
}
