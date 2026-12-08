package com.mizz.player.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Clean 3-state Download control for any remote/YouTube track:
 * 1. Downloaded (`isDownloaded == true`): completely hidden/removed.
 * 2. Idle (`!isDownloadingOrQueued`): crisp tappable Download icon button.
 * 3. Downloading / Queued (`isDownloadingOrQueued == true`):
 *    - Main button disabled (prevents duplicate concurrent jobs).
 *    - Smooth 4-corner curved rounded-rectangle border progress bar (`0% -> 100%` clockwise from top-center,
 *      or subtle traveling border arc while queued/probing when `progress < 0f`).
 *    - Centered animated downward arrow inside the button.
 *    - Compact circular `"×"` cancel badge at the top-right corner overlaid cleanly above the border stroke.
 */
@Composable
fun TrackDownloadButton(
    isDownloaded: Boolean,
    isDownloadingOrQueued: Boolean,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float = -1f,
    buttonSize: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    cornerRadius: Dp = 10.dp,
    surfaceColor: Color = OledColors.Surface1,
    showBorder: Boolean = true
) {
    if (isDownloaded) return

    Box(
        modifier = modifier.size(buttonSize),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(cornerRadius)
        val containerMod = Modifier
            .size(buttonSize)
            .clip(shape)
            .background(if (isDownloadingOrQueued) OledColors.Surface2 else surfaceColor)
            .then(
                if (showBorder && !isDownloadingOrQueued) {
                    Modifier.border(1.dp, OledColors.Hairline, shape)
                } else Modifier
            )
            .then(
                if (!isDownloadingOrQueued) Modifier.clickable(onClick = onStartDownload)
                else Modifier // Strictly disabled while downloading/queued
            )

        Box(
            modifier = containerMod,
            contentAlignment = Alignment.Center
        ) {
            if (isDownloadingOrQueued) {
                AnimatedDownwardArrowIcon(
                    tint = MaterialTheme.colorScheme.primary,
                    arrowSize = (iconSize.value * 0.78f).dp
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = "Download MP3",
                    tint = OledColors.TextSecondary,
                    modifier = Modifier.size(iconSize)
                )
            }
        }

        // Smooth 4-corner curved border progress indicator tracing clockwise around the button perimeter
        if (isDownloadingOrQueued) {
            RoundedBorderProgressOverlay(
                progress = progress,
                cornerRadius = cornerRadius,
                accentColor = MaterialTheme.colorScheme.primary,
                trackColor = OledColors.HairlineStrong.copy(alpha = 0.75f),
                modifier = Modifier.fillMaxSize()
            )
        }

        // Compact circular "×" cancel badge overlaid cleanly on top of the border stroke at top-right
        if (isDownloadingOrQueued) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(OledColors.Surface3)
                    .border(1.dp, OledColors.HairlineStrong, CircleShape)
                    .clickable(onClick = onCancelDownload),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cancel Download",
                    tint = OledColors.TextPrimary,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

@Composable
private fun RoundedBorderProgressOverlay(
    progress: Float,
    cornerRadius: Dp,
    accentColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val isDeterminate = progress >= 0f
    val animatedProgress by animateFloatAsState(
        targetValue = if (isDeterminate) progress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "dl_border_progress"
    )
    val indeterminatePhase = if (!isDeterminate) {
        val transition = rememberInfiniteTransition(label = "dl_border_indet")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "dl_border_indet_phase"
        )
        phase
    } else 0f

    val perimeterPath = remember { Path() }
    val segmentPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    Canvas(modifier = modifier) {
        val strokePx = 2.25.dp.toPx()
        val trackStrokePx = 1.65.dp.toPx()
        val inset = strokePx / 2f
        val left = inset
        val top = inset
        val right = size.width - inset
        val bottom = size.height - inset
        if (right <= left || bottom <= top) return@Canvas

        val maxR = minOf(right - left, bottom - top) / 2f
        val r = (cornerRadius.toPx() - inset * 0.5f).coerceIn(0f, maxR)
        val cx = (left + right) / 2f

        // Build clockwise 4-corner rounded-rectangle path starting from top-center (12 o'clock)
        perimeterPath.reset()
        perimeterPath.moveTo(cx, top)
        perimeterPath.lineTo(right - r, top)
        if (r > 0f) {
            perimeterPath.arcTo(
                rect = Rect(right - 2f * r, top, right, top + 2f * r),
                startAngleDegrees = -90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
        }
        perimeterPath.lineTo(right, bottom - r)
        if (r > 0f) {
            perimeterPath.arcTo(
                rect = Rect(right - 2f * r, bottom - 2f * r, right, bottom),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
        }
        perimeterPath.lineTo(left + r, bottom)
        if (r > 0f) {
            perimeterPath.arcTo(
                rect = Rect(left, bottom - 2f * r, left + 2f * r, bottom),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
        }
        perimeterPath.lineTo(left, top + r)
        if (r > 0f) {
            perimeterPath.arcTo(
                rect = Rect(left, top, left + 2f * r, top + 2f * r),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
        }
        perimeterPath.close()

        // 1. Subtle dim full rounded-rect track underneath
        drawPath(
            path = perimeterPath,
            color = trackColor,
            style = Stroke(width = trackStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // 2. Active accent progress segment along the exact 4-corner curved perimeter
        pathMeasure.setPath(perimeterPath, forceClosed = true)
        val totalLen = pathMeasure.length
        if (totalLen <= 0f) return@Canvas

        segmentPath.reset()
        if (isDeterminate) {
            val frac = animatedProgress.coerceIn(0.02f, 1f)
            if (frac >= 0.995f) {
                drawPath(
                    path = perimeterPath,
                    color = accentColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            } else {
                pathMeasure.getSegment(
                    startDistance = 0f,
                    stopDistance = totalLen * frac,
                    destination = segmentPath,
                    startWithMoveTo = true
                )
                drawPath(
                    path = segmentPath,
                    color = accentColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        } else {
            val startDist = indeterminatePhase * totalLen
            val arcLen = totalLen * 0.28f
            val endDist = startDist + arcLen
            if (endDist <= totalLen) {
                pathMeasure.getSegment(startDist, endDist, segmentPath, true)
            } else {
                pathMeasure.getSegment(startDist, totalLen, segmentPath, true)
                pathMeasure.getSegment(0f, endDist - totalLen, segmentPath, true)
            }
            drawPath(
                path = segmentPath,
                color = accentColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun AnimatedDownwardArrowIcon(
    tint: Color,
    arrowSize: Dp = 14.dp
) {
    val transition = rememberInfiniteTransition(label = "dl_arrow_anim")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dl_arrow_phase"
    )
    // Smooth subtle downward glide (-2.5dp -> +2.5dp) with gentle fade in/out at cycle bounds
    val yOffset = (-2.5f + phase * 5.0f).dp
    val alpha = when {
        phase < 0.2f -> (phase / 0.2f).coerceIn(0.25f, 1f)
        phase > 0.8f -> ((1f - phase) / 0.2f).coerceIn(0.25f, 1f)
        else -> 1f
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowDownward,
            contentDescription = "Downloading",
            tint = tint,
            modifier = Modifier
                .size(arrowSize)
                .offset(y = yOffset)
                .alpha(alpha)
        )
        Spacer(modifier = Modifier.height(1.dp))
        Box(
            modifier = Modifier
                .width((arrowSize.value * 0.72f).dp)
                .height(1.8.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(tint.copy(alpha = 0.75f))
        )
    }
}

/**
 * Compact OLED multi-download queue & completion status pill.
 * Appears smoothly above the mini-player when downloads are queued/active (displaying
 * finished count + queued count) and automatically disappears once all downloads complete.
 */
@Composable
fun DownloadQueueStatusBar(
    state: DownloadQueueUiState,
    onCancelAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = state.isBannerVisible,
        enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MizzSpacing.md, vertical = 2.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(OledColors.Surface2)
                .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = MizzSpacing.md, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.isBatchCompletedNoticeVisible && state.remainingCount == 0) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = OledColors.SignalBitPerfect,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    AnimatedDownwardArrowIcon(
                        tint = MaterialTheme.colorScheme.primary,
                        arrowSize = 14.dp
                    )
                }
                Spacer(modifier = Modifier.width(MizzSpacing.sm))
                val pctText = if (state.activeTrackProgress >= 0f) {
                    " · ${(state.activeTrackProgress.coerceIn(0f, 1f) * 100f).toInt()}%"
                } else ""
                val label = when {
                    state.isBatchCompletedNoticeVisible && state.remainingCount == 0 ->
                        "Downloaded ${state.completedCount} / ${state.totalBatchCount} tracks"
                    state.totalBatchCount > 1 ->
                        "Downloading$pctText · ${state.completedCount}/${state.totalBatchCount} done · ${state.remainingCount} left"
                    state.activeTrackTitle.isNotBlank() ->
                        "Downloading$pctText · ${state.activeTrackTitle}"
                    else ->
                        "Downloading · ${state.remainingCount} queued"
                }
                Text(
                    text = label,
                    style = MizzTextStyles.TabularSmall.copy(color = OledColors.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (state.remainingCount > 0) {
                Spacer(modifier = Modifier.width(MizzSpacing.sm))
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(OledColors.Surface3)
                        .border(1.dp, OledColors.Hairline, CircleShape)
                        .clickable(onClick = onCancelAll),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel All Downloads",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}
