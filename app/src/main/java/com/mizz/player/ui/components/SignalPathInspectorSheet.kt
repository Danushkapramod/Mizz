package com.mizz.player.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.SignalPathQuality
import com.mizz.player.audio.model.SignalPathState
import com.mizz.player.audio.model.SignalStage
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathInspectorSheet(
    signalPath: SignalPathState,
    bitPerfectEnabled: Boolean,
    onToggleBitPerfect: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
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
                        text = "Audio Signal Path",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when (signalPath.quality) {
                            SignalPathQuality.BIT_PERFECT -> "Bit-Perfect Lossless Chain"
                            SignalPathQuality.ENHANCED_64BIT -> "64-Bit Double-Precision DSP Active"
                            SignalPathQuality.STANDARD -> "Standard Audio Pipeline"
                            SignalPathQuality.IDLE -> "Real-Time Hardware Telemetry"
                        },
                        style = MizzTextStyles.TabularSmall
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Bit-Perfect",
                        style = MaterialTheme.typography.labelMedium,
                        color = OledColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.width(MizzSpacing.sm))
                    Switch(
                        checked = bitPerfectEnabled,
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

            Spacer(modifier = Modifier.height(MizzSpacing.lg))

            OledSurfaceCard(color = OledColors.Surface2) {
                Column(modifier = Modifier.padding(MizzSpacing.lg)) {
                    SignalStageRow(stage = signalPath.sourceStage, isLast = false)
                    SignalStageRow(stage = signalPath.dspStage, isLast = false)
                    SignalStageRow(stage = signalPath.driverStage, isLast = false)
                    SignalStageRow(stage = signalPath.hardwareStage, isLast = true)
                }
            }

            signalPath.diagnosticMessage?.let { note ->
                Spacer(modifier = Modifier.height(MizzSpacing.md))
                OledSurfaceCard(color = OledColors.Surface2) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = OledColors.SafetyWarning,
                        modifier = Modifier.padding(MizzSpacing.md)
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalStageRow(
    stage: SignalStage,
    isLast: Boolean
) {
    val nodeColor = if (stage.isLossless) OledColors.SignalBitPerfect else MaterialTheme.colorScheme.primary
    Row(modifier = Modifier.fillMaxWidth()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(20.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(nodeColor)
            )
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(44.dp)
                        .background(OledColors.HairlineStrong)
                )
            }
        }
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Column(modifier = Modifier.padding(bottom = if (isLast) 0.dp else MizzSpacing.md)) {
            Text(
                text = stage.title.uppercase(),
                style = MizzTextStyles.SectionOverline
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stage.headline,
                style = MizzTextStyles.TabularMedium
            )
            Text(
                text = stage.detail,
                style = MaterialTheme.typography.bodySmall,
                color = OledColors.TextSecondary
            )
        }
    }
}
