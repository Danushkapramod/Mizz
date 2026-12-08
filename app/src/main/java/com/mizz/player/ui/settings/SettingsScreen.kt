package com.mizz.player.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mizz.player.BuildConfig
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.DsdOutputMode
import com.mizz.player.audio.model.IemVolumeState
import com.mizz.player.audio.model.NativeEngineSummary
import com.mizz.player.audio.model.OutputDriverPreference
import com.mizz.player.dsp.model.DitherMode
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.ReplayGainMode
import com.mizz.player.library.db.MusicFolderEntity
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Organized 6-Group Pro-Audio Settings screen.
 * - Clean human-readable audio engine info (ZERO raw JSON / debug dumps)
 * - Dedicated UI Customization sub-screen navigation
 * - Reset to Defaults dialogs across Audio/Safety and DSP sections
 * - Standard universal Android runtime permissions (ZERO Xiaomi/OEM strings)
 */
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    volumeState: IemVolumeState,
    dspState: DspChainState,
    musicFolders: List<MusicFolderEntity>,
    nativeEngineInfo: NativeEngineSummary,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onUpdateVolumeSafety: (Int?, Int?, Int?, Boolean?, Boolean?) -> Unit,
    onToggleBitPerfect: (Boolean) -> Unit,
    onSetDitherMode: (DitherMode) -> Unit,
    onSetReplayGainMode: (ReplayGainMode) -> Unit,
    onSetCrossfeed: (Boolean) -> Unit,
    onSetLookaheadLimiter: (Boolean) -> Unit,
    onOpenPeqSheet: () -> Unit,
    onOpenUiCustomization: () -> Unit,
    onResetAudioEngineDefaults: () -> Unit,
    onResetAllDspDefaults: () -> Unit,
    onRequestStandardPermissions: () -> Unit,
    onAddSafFolder: () -> Unit,
    onRemoveSafFolder: (String) -> Unit,
    onRescanLibrary: () -> Unit
) {
    val context = LocalContext.current
    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val hasAudioAccess = ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
    val hasNotifAccess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true

    var confirmResetAudio by remember { mutableStateOf(false) }
    var confirmResetDsp by remember { mutableStateOf(false) }
    var showDonateDialog by remember { mutableStateOf(false) }
    var repoConfigNotice by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg),
        contentPadding = PaddingValues(top = MizzSpacing.md, bottom = 128.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Settings", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "Audio engine, IEM protection, DSP, appearance & library",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(modifier = Modifier.width(MizzSpacing.md))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(OledColors.Surface2)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { showDonateDialog = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FavoriteBorder,
                        contentDescription = "Donate",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Donate",
                        style = MizzTextStyles.TabularSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 1. AUDIO OUTPUT & USB DAC
        item {
            OledSectionHeader(
                title = "Audio Output & USB DAC",
                trailing = {
                    Text(
                        text = "Reset",
                        style = MizzTextStyles.TabularSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { confirmResetAudio = true }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            )
            OledSurfaceCard {
                SettingSwitchRow(
                    title = "Pure Bit-Perfect Mode",
                    subtitle = "Bypass all DSP, PEQ, crossfeed, fades and software gain",
                    checked = dspState.bitPerfectMode,
                    onCheckedChange = onToggleBitPerfect
                )
                OledHairlineDivider()
                SettingCycleRow(
                    title = "Output Driver Priority",
                    value = preferences.outputDriverPreference.label,
                    subtitle = preferences.outputDriverPreference.subtitle,
                    onClick = {
                        val all = OutputDriverPreference.entries
                        val next = all[(preferences.outputDriverPreference.ordinal + 1) % all.size]
                        onUpdatePreferences { it.copy(outputDriverPreference = next) }
                    }
                )
                OledHairlineDivider()
                SettingCycleRow(
                    title = "DSD Playback Mode",
                    value = preferences.dsdOutputMode.label,
                    subtitle = "Handling for .dsf and .dff high-resolution streams",
                    onClick = {
                        val all = DsdOutputMode.entries
                        val next = all[(preferences.dsdOutputMode.ordinal + 1) % all.size]
                        onUpdatePreferences { it.copy(dsdOutputMode = next) }
                    }
                )
                OledHairlineDivider()
                SettingSliderRow(
                    title = "USB Isochronous Buffer",
                    valueText = "${preferences.usbBufferMs} ms",
                    value = preferences.usbBufferMs.toFloat(),
                    range = 10f..80f,
                    onValueChange = { ms ->
                        onUpdatePreferences { it.copy(usbBufferMs = (ms / 5f).roundToInt() * 5) }
                    }
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "Apple USB-C Dongle Gain Unlock",
                    subtitle = "Request full UAC2 hardware gain range on attach",
                    checked = preferences.appleDongleGainUnlock,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(appleDongleGainUnlock = v) } }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 2. IEM SAFETY & VOLUME
        item {
            OledSectionHeader("IEM Safety & Volume")
            OledSurfaceCard {
                SettingSwitchRow(
                    title = "Two-Way USB DAC Hardware Volume Sync",
                    subtitle = "Sync UI & volume keys directly with UAC2 Feature Unit",
                    checked = volumeState.hardwareVolumeSyncEnabled,
                    onCheckedChange = { v -> onUpdateVolumeSafety(null, null, null, null, v) }
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "dB Attenuation Readout",
                    subtitle = "Display 0.5 dB steps instead of 0–100 scale",
                    checked = volumeState.useDbReadout,
                    onCheckedChange = { v -> onUpdateVolumeSafety(null, null, null, v, null) }
                )
                OledHairlineDivider()
                SettingSliderRow(
                    title = "Startup Safe Volume (On USB Attach)",
                    valueText = "${volumeState.startupSafeVolumeStep}%",
                    value = volumeState.startupSafeVolumeStep.toFloat(),
                    range = 5f..volumeState.maxVolumeCapStep.toFloat(),
                    onValueChange = { step -> onUpdateVolumeSafety(step.roundToInt(), null, null, null, null) }
                )
                OledHairlineDivider()
                SettingSliderRow(
                    title = "Hard Max Volume Cap",
                    valueText = "${volumeState.maxVolumeCapStep}%",
                    value = volumeState.maxVolumeCapStep.toFloat(),
                    range = 30f..100f,
                    onValueChange = { cap -> onUpdateVolumeSafety(null, cap.roundToInt(), null, null, null) }
                )
                OledHairlineDivider()
                SettingSliderRow(
                    title = "Click / Pop Mute Ramp",
                    valueText = "${volumeState.clickPopRampMs} ms",
                    value = volumeState.clickPopRampMs.toFloat(),
                    range = 50f..150f,
                    onValueChange = { ms -> onUpdateVolumeSafety(null, null, ms.roundToInt(), null, null) }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 3. DSP & EQUALIZER
        item {
            OledSectionHeader(
                title = "DSP & Equalizer",
                trailing = {
                    Text(
                        text = "Reset",
                        style = MizzTextStyles.TabularSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { confirmResetDsp = true }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            )
            OledSurfaceCard {
                SettingActionRow(
                    title = "Parametric EQ & IEM Profiles",
                    subtitle = "${dspState.activeIemProfile.name} · Auto Preamp ${String.format(Locale.US, "%+.1f dB", dspState.autoPreampDb)}",
                    actionLabel = "Open",
                    onClick = onOpenPeqSheet
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "Lookahead Peak Limiter",
                    subtitle = "Prevent inter-sample digital clipping after 64-bit EQ",
                    checked = dspState.lookaheadLimiterEnabled,
                    onCheckedChange = onSetLookaheadLimiter
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "BS2B Crossfeed",
                    subtitle = "Reduce hard-panned stereo fatigue on IEMs (${dspState.crossfeedCutoffHz} Hz)",
                    checked = dspState.crossfeedEnabled && !dspState.bitPerfectMode,
                    onCheckedChange = onSetCrossfeed
                )
                OledHairlineDivider()
                SettingCycleRow(
                    title = "ReplayGain",
                    value = dspState.replayGainMode.label,
                    subtitle = "Normalize playback loudness using Track or Album tags",
                    onClick = {
                        val all = ReplayGainMode.entries
                        onSetReplayGainMode(all[(dspState.replayGainMode.ordinal + 1) % all.size])
                    }
                )
                OledHairlineDivider()
                SettingCycleRow(
                    title = "Dithering (Post 64-Bit DSP)",
                    value = dspState.ditherMode.label,
                    subtitle = "Applied only when reducing bit depth to target DAC",
                    onClick = {
                        val all = DitherMode.entries
                        onSetDitherMode(all[(dspState.ditherMode.ordinal + 1) % all.size])
                    }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 4. LIBRARY
        item {
            OledSectionHeader("Library")
            OledSurfaceCard {
                SettingActionRow(
                    title = "Scan Local Audio Library",
                    subtitle = "Index FLAC, WAV, ALAC, DSD, MP3, AAC, Opus & embedded cover art",
                    actionLabel = "Scan",
                    onClick = onRescanLibrary
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "CUE Sheet Auto-Splitting",
                    subtitle = "Parse .cue files into individual tracks for lossless rips",
                    checked = preferences.cueAutoSplitEnabled,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(cueAutoSplitEnabled = v) } }
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "Strict Offline Mode (Zero Network)",
                    subtitle = "Hide Stream tab and disable all outbound network requests",
                    checked = preferences.zeroNetworkOfflineMode,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(zeroNetworkOfflineMode = v) } }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 5. APPEARANCE & CONTROLS
        item {
            OledSectionHeader("Appearance & Controls")
            OledSurfaceCard {
                SettingActionRow(
                    title = "UI Customization",
                    subtitle = "${preferences.accentPreset.label} · ${preferences.nowPlayingLayout.label} · ${preferences.listDensity.label}",
                    actionLabel = "Customize",
                    onClick = onOpenUiCustomization
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "Screen-Off Volume Key Track Skip",
                    subtitle = "Long-press volume up/down to skip next/previous track",
                    checked = preferences.volumeKeyLongPressSkip,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(volumeKeyLongPressSkip = v) } }
                )
                OledHairlineDivider()
                SettingSwitchRow(
                    title = "Tactile Haptic Feedback",
                    subtitle = "Subtle detents on 0.5 dB volume steps and PEQ controls",
                    checked = preferences.hapticsEnabled,
                    onCheckedChange = { v -> onUpdatePreferences { it.copy(hapticsEnabled = v) } }
                )
            }
            Spacer(modifier = Modifier.height(MizzSpacing.lg))
        }

        // 6. PERMISSIONS & ABOUT (Clean Human-Readable Status — ZERO Raw JSON!)
        item {
            OledSectionHeader("Permissions & About")
            OledSurfaceCard {
                SettingActionRow(
                    title = "Music & Audio Permission",
                    subtitle = if (hasAudioAccess) "Granted · Standard Android media access active"
                    else "Required to scan local audio files on this device",
                    actionLabel = if (hasAudioAccess) "Granted" else "Grant",
                    onClick = onRequestStandardPermissions
                )
                OledHairlineDivider()
                SettingActionRow(
                    title = "Playback Notifications",
                    subtitle = if (hasNotifAccess) "Granted · Lock screen media controls enabled"
                    else "Allow media playback notification and lock screen controls",
                    actionLabel = if (hasNotifAccess) "Granted" else "Grant",
                    onClick = onRequestStandardPermissions
                )
                OledHairlineDivider()
                SettingActionRow(
                    title = "Android App Permissions",
                    subtitle = "Open standard system permission settings for Mizz",
                    actionLabel = "Open",
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }
                )
                OledHairlineDivider()
                Column(
                    modifier = Modifier.padding(MizzSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Mizz · feel free · v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    EngineInfoRow("Audio Engine", "Mizz Native C++20 (${nativeEngineInfo.version})")
                    EngineInfoRow(
                        "DSP Pipeline",
                        if (nativeEngineInfo.doublePrecisionDsp) "64-Bit Double-Precision Float" else "Standard Float"
                    )
                    EngineInfoRow(
                        "Output Backends",
                        buildList {
                            if (nativeEngineInfo.aaudioReady) add("AAudio Direct")
                            if (nativeEngineInfo.usbUac2Ready) add("USB UAC2")
                            if (nativeEngineInfo.dsdReady) add("Native DSD")
                        }.joinToString(" · ").ifBlank { "AAudio" }
                    )
                    EngineInfoRow("License", "GNU GPL-3.0 (FOSS · 0 Trackers)")
                }
                OledHairlineDivider()
                SettingActionRow(
                    title = "Open-Source Repository",
                    subtitle = if (repoConfigNotice) {
                        "Unable to open GitHub repository link"
                    } else {
                        "Inspect source code, report issues, and verify SHA-256 releases"
                    },
                    actionLabel = "GitHub",
                    onClick = {
                        val opened = openExternalUrlSafely(context, MizzSupportConfig.GITHUB_REPO_URL)
                        repoConfigNotice = !opened
                    }
                )
            }
        }
    }

    if (showDonateDialog) {
        DonateSupportDialog(
            zeroNetworkOfflineMode = preferences.zeroNetworkOfflineMode,
            onDismiss = { showDonateDialog = false }
        )
    }

    if (confirmResetAudio) {
        AlertDialog(
            onDismissRequest = { confirmResetAudio = false },
            containerColor = OledColors.Surface2,
            title = { Text("Reset Audio & Safety Defaults") },
            text = { Text("Restore output driver priority, DSD mode, USB buffer size, startup safe volume, and click/pop ramp to defaults?") },
            confirmButton = {
                TextButton(onClick = {
                    onResetAudioEngineDefaults()
                    confirmResetAudio = false
                }) { Text("Reset", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetAudio = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmResetDsp) {
        AlertDialog(
            onDismissRequest = { confirmResetDsp = false },
            containerColor = OledColors.Surface2,
            title = { Text("Reset All DSP Settings") },
            text = { Text("Restore Parametric EQ, BS2B Crossfeed, ReplayGain, Dithering, and AudioMod effects to factory defaults?") },
            confirmButton = {
                TextButton(onClick = {
                    onResetAllDspDefaults()
                    confirmResetDsp = false
                }) { Text("Reset", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetDsp = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EngineInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = OledColors.TextMuted)
        Text(value, style = MizzTextStyles.TabularSmall, color = OledColors.TextSecondary)
    }
}

@Composable
private fun SettingSwitchRow(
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

@Composable
private fun SettingCycleRow(
    title: String,
    value: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Text(
            text = value,
            style = MizzTextStyles.TabularSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(OledColors.Surface2)
                .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = actionLabel,
                style = MizzTextStyles.TabularSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun SettingSliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(horizontal = MizzSpacing.md, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(valueText, style = MizzTextStyles.TabularMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = OledColors.Surface3
            )
        )
    }
}
