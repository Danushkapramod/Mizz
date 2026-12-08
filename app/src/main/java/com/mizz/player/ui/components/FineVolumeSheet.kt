package com.mizz.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.IemVolumeState
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FineVolumeSheet(
    volume: IemVolumeState,
    balanceDb: Double,
    hapticsEnabled: Boolean,
    onVolumeStepChange: (Int) -> Unit,
    onBalanceChange: (Double) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .padding(horizontal = MizzSpacing.lg)
                .padding(bottom = MizzSpacing.xl)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "IEM Precision Volume",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = volume.connectedDeviceName,
                        style = MaterialTheme.typography.bodySmall,
                        color = OledColors.TextSecondary
                    )
                }

                Text(
                    text = volume.formattedReadout(),
                    style = MizzTextStyles.TabularLarge,
                    color = if (volume.isAtSafeCap) OledColors.SafetyWarning else MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(MizzSpacing.md))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
            ) {
                MetaTag(text = "SAFE CAP ${volume.maxVolumeCapStep}%")
                MetaTag(text = "STARTUP ${volume.startupSafeVolumeStep}%")
                MetaTag(
                    text = if (volume.hardwareVolumeActive) "UAC2 HW SYNC" else "100-STEP / 0.5 dB"
                )
            }

            Spacer(modifier = Modifier.height(MizzSpacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrecisionStepButton(
                    icon = Icons.Rounded.Remove,
                    contentDescription = "Decrease 0.5 dB",
                    onClick = {
                        if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onVolumeStepChange((volume.stepIndex - 1).coerceAtLeast(0))
                    }
                )
                Spacer(modifier = Modifier.width(MizzSpacing.md))
                Slider(
                    value = volume.stepIndex.toFloat(),
                    onValueChange = { raw ->
                        val next = raw.roundToInt().coerceIn(0, volume.maxVolumeCapStep)
                        if (next != volume.stepIndex) {
                            if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onVolumeStepChange(next)
                        }
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = OledColors.Surface3
                    )
                )
                Spacer(modifier = Modifier.width(MizzSpacing.md))
                PrecisionStepButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "Increase 0.5 dB",
                    onClick = {
                        if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onVolumeStepChange((volume.stepIndex + 1).coerceAtMost(volume.maxVolumeCapStep))
                    }
                )
            }

            // Cap guide indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("0%", style = MizzTextStyles.TabularSmall)
                Text(
                    text = "Safe Limit ${volume.maxVolumeCapStep}%",
                    style = MizzTextStyles.TabularSmall,
                    color = OledColors.SafetyWarning
                )
                Text("100%", style = MizzTextStyles.TabularSmall)
            }

            Spacer(modifier = Modifier.height(MizzSpacing.lg))
            OledHairlineDivider()
            Spacer(modifier = Modifier.height(MizzSpacing.lg))

            // 0.1 dB L/R Channel Balance
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "L / R Channel Balance (0.1 dB)",
                    style = MaterialTheme.typography.titleSmall
                )
                val balText = when {
                    balanceDb < -0.05 -> String.format(Locale.US, "L %.1f dB", -balanceDb)
                    balanceDb > 0.05 -> String.format(Locale.US, "R %.1f dB", balanceDb)
                    else -> "Center 0.0 dB"
                }
                Text(
                    text = balText,
                    style = MizzTextStyles.TabularMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onBalanceChange(0.0) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            Slider(
                value = balanceDb.toFloat(),
                onValueChange = { raw ->
                    val snapped = (raw * 10f).roundToInt() / 10.0
                    if (snapped != balanceDb) {
                        if (hapticsEnabled && snapped == 0.0) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        onBalanceChange(snapped)
                    }
                },
                valueRange = -6f..6f,
                colors = SliderDefaults.colors(
                    thumbColor = OledColors.TextPrimary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = OledColors.Surface3
                )
            )
        }
    }
}

@Composable
private fun PrecisionStepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = OledColors.TextPrimary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun MetaTag(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.Hairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text = text, style = MizzTextStyles.TabularSmall)
    }
}
