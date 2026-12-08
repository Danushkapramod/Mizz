package com.mizz.player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.mizz.player.dsp.math.BiquadResponseMath
import com.mizz.player.dsp.model.AudioModPreset
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.IemProfile
import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.PeqFilterType
import com.mizz.player.dsp.model.ReverbRoomPreset
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import java.util.Locale
import kotlin.math.ln
import kotlin.math.round

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeqAndProfileSheet(
    dspState: DspChainState,
    onToggleBitPerfect: (Boolean) -> Unit,
    onToggleEqualizer: (Boolean) -> Unit,
    onSelectIemProfile: (String) -> Unit,
    onCreateCustomProfile: (String, Boolean) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onUpdateBand: (Int, (PeqBand) -> PeqBand) -> Unit,
    onAddBand: () -> Unit,
    onRemoveBand: (Int) -> Unit,
    onResetEqualizer: () -> Unit,
    onImportAutoEq: (String, String) -> Boolean,
    onApplyAudioModPreset: (AudioModPreset) -> Unit,
    onUpdateAudioModParams: (Float, Float, Int, Int) -> Unit,
    onSelectReverbRoom: (ReverbRoomPreset) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeSubTab by remember { mutableIntStateOf(0) }
    var showAutoEqDialog by remember { mutableStateOf(false) }
    var showNewProfileDialog by remember { mutableStateOf(false) }
    var deleteProfileTarget by remember { mutableStateOf<IemProfile?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val activeProfile = dspState.activeIemProfile
    val isEditableProfile = activeProfile.isEditable
    val canResetActiveProfile = activeProfile.isResettable && activeSubTab == 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = OledColors.Surface1,
        contentColor = OledColors.TextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(OledColors.HairlineStrong)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MizzSpacing.lg)
                .padding(bottom = MizzSpacing.xl)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Equalizer", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "64-Bit Double-Precision Parametric DSP",
                        style = MizzTextStyles.TabularSmall
                    )
                }

                Spacer(modifier = Modifier.width(MizzSpacing.sm))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Refined, height-matched Reset control (enabled on Flat & Custom profiles; disabled on tuned built-in presets)
                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OledColors.Surface2)
                            .border(
                                1.dp,
                                if (canResetActiveProfile) OledColors.HairlineStrong else OledColors.Hairline,
                                RoundedCornerShape(8.dp)
                            )
                            .alpha(if (canResetActiveProfile) 1f else 0.34f)
                            .then(
                                if (canResetActiveProfile) Modifier.clickable { showResetConfirm = true }
                                else Modifier
                            )
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Reset Equalizer to Flat",
                            tint = if (canResetActiveProfile) OledColors.TextPrimary else OledColors.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OledColors.Surface2)
                            .border(1.dp, OledColors.Hairline, RoundedCornerShape(8.dp))
                            .padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SubTabPill("PEQ", activeSubTab == 0) { activeSubTab = 0 }
                        SubTabPill("AudioMod", activeSubTab == 1) { activeSubTab = 1 }
                    }
                }
            }

            Spacer(modifier = Modifier.height(MizzSpacing.md))

            OledSurfaceCard(color = OledColors.Surface2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Pure Bit-Perfect Mode", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Bypass PEQ, Crossfeed, ReplayGain & AudioMod",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = dspState.bitPerfectMode,
                        onCheckedChange = onToggleBitPerfect,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OledColors.CanvasBlack,
                            checkedTrackColor = OledColors.SignalBitPerfect,
                            uncheckedThumbColor = OledColors.TextSecondary,
                            uncheckedTrackColor = OledColors.Surface3
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(MizzSpacing.md))

            if (activeSubTab == 0) {
                OledSurfaceCard(color = OledColors.Surface2) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Equalizer", style = MaterialTheme.typography.titleSmall)
                            Spacer(modifier = Modifier.width(MizzSpacing.sm))
                            val eqActive = dspState.equalizerEnabled && !dspState.bitPerfectMode
                            Text(
                                text = if (eqActive) "ON" else "OFF",
                                style = MizzTextStyles.TabularSmall,
                                color = if (eqActive) MaterialTheme.colorScheme.primary else OledColors.TextMuted
                            )
                        }
                        Switch(
                            checked = dspState.equalizerEnabled && !dspState.bitPerfectMode,
                            onCheckedChange = onToggleEqualizer,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = OledColors.CanvasBlack,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = OledColors.TextSecondary,
                                uncheckedTrackColor = OledColors.Surface3
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(MizzSpacing.md))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    dspState.iemProfiles.forEach { profile ->
                        val selected = profile.id == dspState.activeIemProfileId
                        ProfileChipPill(
                            label = profile.name,
                            selected = selected,
                            canDelete = profile.isDeletable,
                            onClick = { onSelectIemProfile(profile.id) },
                            onDelete = { deleteProfileTarget = profile }
                        )
                    }
                    ChipPill(
                        label = "+ New Profile",
                        selected = false,
                        onClick = { showNewProfileDialog = true }
                    )
                    ChipPill(
                        label = "+ AutoEQ .txt",
                        selected = false,
                        onClick = { showAutoEqDialog = true }
                    )
                }

                Spacer(modifier = Modifier.height(MizzSpacing.md))

                val interactiveAlpha = if (dspState.equalizerEnabled && !dspState.bitPerfectMode) 1f else 0.42f
                val bands = activeProfile.bands
                Column(modifier = Modifier.alpha(interactiveAlpha)) {
                    OledSurfaceCard(color = OledColors.CanvasBlack) {
                        Column(modifier = Modifier.padding(MizzSpacing.md)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("20 Hz – 20 kHz Response", style = MizzTextStyles.TabularSmall)
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Auto Preamp %+.1f dB",
                                        dspState.autoPreampDb
                                    ),
                                    style = MizzTextStyles.TabularSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(MizzSpacing.sm))
                            PeqFrequencyGraph(
                                bands = bands,
                                enabled = dspState.equalizerEnabled && !dspState.bitPerfectMode,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(124.dp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                listOf("20", "100", "500", "1k", "4k", "10k", "20k").forEach {
                                    Text(it, style = MizzTextStyles.TabularSmall)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(MizzSpacing.md))

                    // Parametric Bands List (editable on Flat & Custom profiles; read-only on tuned built-in presets)
                    bands.forEachIndexed { index, band ->
                        PeqBandRow(
                            bandIndex = index,
                            band = band,
                            readOnly = !isEditableProfile,
                            canRemove = isEditableProfile && bands.size > 1,
                            isExtraBand = index >= 10,
                            onUpdate = { transform -> onUpdateBand(band.id, transform) },
                            onRemove = { onRemoveBand(band.id) }
                        )
                        Spacer(modifier = Modifier.height(MizzSpacing.sm))
                    }

                    if (isEditableProfile && bands.size < 20) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(OledColors.Surface2)
                                .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
                                .clickable(onClick = onAddBand)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Add Parametric Band (${bands.size} / 20)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            } else {
                val modAlpha = if (dspState.bitPerfectMode) 0.42f else 1f
                Column(modifier = Modifier.alpha(modAlpha)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                    ) {
                        AudioModPreset.entries.forEach { preset ->
                            ChipPill(
                                label = preset.displayName,
                                selected = dspState.audioModPreset == preset && !dspState.bitPerfectMode,
                                onClick = { onApplyAudioModPreset(preset) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(MizzSpacing.md))

                    OledSurfaceCard(color = OledColors.Surface2) {
                        Column(
                            modifier = Modifier.padding(MizzSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                        ) {
                            ParamSliderRow(
                                label = "Playback Speed",
                                valueText = String.format(Locale.US, "%.2fx", dspState.audioModSpeed),
                                value = dspState.audioModSpeed,
                                range = 0.55f..1.55f,
                                onValueChange = {
                                    onUpdateAudioModParams(
                                        it,
                                        dspState.audioModPitchSemitones,
                                        dspState.audioModReverbPercent,
                                        dspState.audioMod8dIntensity
                                    )
                                }
                            )
                            ParamSliderRow(
                                label = "Pitch Shift",
                                valueText = String.format(Locale.US, "%+.1f st", dspState.audioModPitchSemitones),
                                value = dspState.audioModPitchSemitones,
                                range = -6f..6f,
                                onValueChange = {
                                    onUpdateAudioModParams(
                                        dspState.audioModSpeed,
                                        (round(it * 2f) / 2f),
                                        dspState.audioModReverbPercent,
                                        dspState.audioMod8dIntensity
                                    )
                                }
                            )
                            ParamSliderRow(
                                label = "Acoustic Reverb Mix",
                                valueText = "${dspState.audioModReverbPercent}%",
                                value = dspState.audioModReverbPercent.toFloat(),
                                range = 0f..85f,
                                onValueChange = {
                                    onUpdateAudioModParams(
                                        dspState.audioModSpeed,
                                        dspState.audioModPitchSemitones,
                                        it.toInt(),
                                        dspState.audioMod8dIntensity
                                    )
                                }
                            )

                            // Selectable Acoustic Reverb Room Presets
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Reverb Room",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OledColors.TextPrimary
                                    )
                                    Text(
                                        text = dspState.audioModReverbRoom.displayName,
                                        style = MizzTextStyles.TabularSmall,
                                        color = if (dspState.audioModReverbPercent > 0 && !dspState.bitPerfectMode) {
                                            MaterialTheme.colorScheme.primary
                                        } else OledColors.TextMuted
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ReverbRoomPreset.entries.forEach { room ->
                                        ChipPill(
                                            label = room.displayName,
                                            selected = dspState.audioModReverbRoom == room && !dspState.bitPerfectMode,
                                            onClick = { onSelectReverbRoom(room) }
                                        )
                                    }
                                }
                                Text(
                                    text = dspState.audioModReverbRoom.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = OledColors.TextMuted
                                )
                            }

                            Spacer(modifier = Modifier.height(2.dp))

                            ParamSliderRow(
                                label = "8D Spatial Orbit",
                                valueText = if (dspState.audioMod8dIntensity > 0) "${dspState.audioMod8dIntensity}%" else "Off",
                                value = dspState.audioMod8dIntensity.toFloat(),
                                range = 0f..100f,
                                onValueChange = {
                                    onUpdateAudioModParams(
                                        dspState.audioModSpeed,
                                        dspState.audioModPitchSemitones,
                                        dspState.audioModReverbPercent,
                                        it.toInt()
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showResetConfirm && activeProfile.isResettable) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = OledColors.Surface2,
            title = { Text("Reset \"${activeProfile.name}\"") },
            text = { Text("Reset all bands, balance, and preamp in \"${activeProfile.name}\" back to flat 0.0 dB defaults?") },
            confirmButton = {
                TextButton(onClick = {
                    onResetEqualizer()
                    showResetConfirm = false
                }) { Text("Reset to Flat", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showNewProfileDialog) {
        var name by remember { mutableStateOf("") }
        var copyCurrent by remember { mutableStateOf(!activeProfile.bands.all { it.gainDb == 0.0 }) }
        AlertDialog(
            onDismissRequest = { showNewProfileDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("New Custom Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Profile Name") },
                        placeholder = { Text("e.g., My IEM Warm, Late Night") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)) {
                        ChipPill(
                            label = "Start Flat (0 dB)",
                            selected = !copyCurrent,
                            onClick = { copyCurrent = false }
                        )
                        ChipPill(
                            label = "Copy Current",
                            selected = copyCurrent,
                            onClick = { copyCurrent = true }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreateCustomProfile(name.trim().ifBlank { "Custom EQ" }, copyCurrent)
                        showNewProfileDialog = false
                    }
                ) { Text("Create", color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                TextButton(onClick = { showNewProfileDialog = false }) { Text("Cancel") }
            }
        )
    }

    deleteProfileTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteProfileTarget = null },
            containerColor = OledColors.Surface2,
            title = { Text("Delete \"${target.name}\"?") },
            text = { Text("Permanently remove this custom equalizer profile?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteCustomProfile(target.id)
                    deleteProfileTarget = null
                }) { Text("Delete", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteProfileTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (showAutoEqDialog) {
        AutoEqImportDialog(
            onImport = { name, text ->
                val ok = onImportAutoEq(name, text)
                if (ok) showAutoEqDialog = false
                ok
            },
            onDismiss = { showAutoEqDialog = false }
        )
    }
}

@Composable
private fun PeqFrequencyGraph(
    bands: List<PeqBand>,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val curveColor = if (enabled) MaterialTheme.colorScheme.primary else OledColors.TextMuted
    val curve = remember(bands) { BiquadResponseMath.evaluateCompositeCurve(bands, 48000.0, 128) }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val midY = h / 2f

        listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
            drawLine(
                color = if (frac == 0.5f) OledColors.HairlineStrong else OledColors.Hairline,
                start = Offset(0f, h * frac),
                end = Offset(w, h * frac),
                strokeWidth = 1f
            )
        }

        val minLog = ln(20.0)
        val maxLog = ln(20000.0)
        listOf(100.0, 500.0, 1000.0, 4000.0, 10000.0).forEach { hz ->
            val x = (((ln(hz) - minLog) / (maxLog - minLog)) * w).toFloat()
            drawLine(
                color = OledColors.Hairline,
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = 1f
            )
        }

        val path = Path()
        curve.forEachIndexed { idx, (freq, db) ->
            val x = (((ln(freq) - minLog) / (maxLog - minLog)) * w).toFloat()
            val clampedDb = db.coerceIn(-12.0, 12.0)
            val y = (midY - (clampedDb / 12.0) * (h * 0.44)).toFloat()
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = curveColor,
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun PeqBandRow(
    bandIndex: Int,
    band: PeqBand,
    readOnly: Boolean,
    canRemove: Boolean,
    isExtraBand: Boolean,
    onUpdate: ((PeqBand) -> PeqBand) -> Unit,
    onRemove: () -> Unit
) {
    OledSurfaceCard(color = OledColors.Surface2, cornerRadius = 10.dp) {
        Column(modifier = Modifier.padding(horizontal = MizzSpacing.md, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "#${bandIndex + 1}",
                        style = MizzTextStyles.TabularSmall,
                        color = if (isExtraBand) MaterialTheme.colorScheme.primary else OledColors.TextMuted
                    )
                    Text(
                        text = band.type.shortCode,
                        style = MizzTextStyles.TabularSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(OledColors.Surface3)
                            .then(
                                if (!readOnly) Modifier.clickable {
                                    val nextType = PeqFilterType.entries[(band.type.ordinal + 1) % PeqFilterType.entries.size]
                                    onUpdate { it.copy(type = nextType) }
                                } else Modifier
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = if (band.frequencyHz >= 1000.0) {
                            String.format(Locale.US, "%.1f kHz", band.frequencyHz / 1000.0)
                        } else {
                            String.format(Locale.US, "%.0f Hz", band.frequencyHz)
                        },
                        style = MizzTextStyles.TabularMedium
                    )
                    Text(
                        text = String.format(Locale.US, "Q %.2f", band.qFactor),
                        style = MizzTextStyles.TabularSmall
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = String.format(Locale.US, "%+.1f dB", band.gainDb),
                        style = MizzTextStyles.TabularMedium,
                        color = if (band.gainDb != 0.0 && band.enabled) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                    )
                    if (canRemove) {
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Remove Band",
                                tint = if (isExtraBand) OledColors.Danger else OledColors.TextMuted,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            Slider(
                value = band.gainDb.toFloat(),
                enabled = !readOnly,
                onValueChange = { raw ->
                    val snapped = round(raw * 2.0) / 2.0
                    onUpdate { it.copy(enabled = true, gainDb = snapped) }
                },
                valueRange = -12f..12f,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = OledColors.Surface3,
                    disabledThumbColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    disabledActiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    disabledInactiveTrackColor = OledColors.Surface3
                )
            )
        }
    }
}

@Composable
private fun ParamSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = OledColors.TextPrimary)
            Text(valueText, style = MizzTextStyles.TabularMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value,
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

@Composable
private fun SubTabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) OledColors.TextPrimary else OledColors.TextSecondary
        )
    }
}

@Composable
private fun ProfileChipPill(
    label: String,
    selected: Boolean,
    canDelete: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(
                start = 12.dp,
                end = if (canDelete) 6.dp else 12.dp,
                top = 7.dp,
                bottom = 7.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
        )
        if (canDelete) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(OledColors.Surface2)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Delete Custom Profile",
                    tint = OledColors.TextMuted,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

@Composable
private fun ChipPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
        )
    }
}

@Composable
private fun AutoEqImportDialog(
    onImport: (String, String) -> Boolean,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var rawText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OledColors.Surface2,
        title = { Text("Import AutoEQ / Squiglink (.txt)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("IEM Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = {
                        rawText = it
                        errorMsg = null
                    },
                    label = { Text("Paste AutoEQ / Squiglink filters") },
                    placeholder = { Text("Preamp: -4.2 dB\nFilter 1: ON PK Fc 105 Hz Gain 3.8 dB Q 0.71") },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = OledColors.Danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ok = onImport(name, rawText)
                if (!ok) errorMsg = "No valid AutoEQ Filter lines detected."
            }) {
                Text("Import", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
