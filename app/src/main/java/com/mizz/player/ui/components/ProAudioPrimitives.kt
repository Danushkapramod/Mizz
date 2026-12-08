package com.mizz.player.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mizz.player.R
import com.mizz.player.audio.model.SignalPathQuality
import com.mizz.player.audio.model.SignalPathState
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import java.util.Locale

/**
 * Consistent visible top bar with borderless standalone Back arrow (`Icons.AutoMirrored.Filled.ArrowBack`)
 * used across every sub-screen (Playlist Detail, Library Folder/Album/Artist Drill-down,
 * UI Customization, etc.).
 */
@Composable
fun SubScreenTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = MizzSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Navigate Back",
                tint = OledColors.TextPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.width(MizzSpacing.xs))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MizzTextStyles.TabularSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.xs),
            content = actions
        )
    }
}

@Composable
fun OledSurfaceCard(
    modifier: Modifier = Modifier,
    color: Color = OledColors.Surface1,
    cornerRadius: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = color,
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(1.dp, OledColors.Hairline)
    ) {
        Column(content = content)
    }
}

@Composable
fun OledHairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = OledColors.Hairline
    )
}

@Composable
fun OledSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MizzSpacing.xs, vertical = MizzSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title.uppercase(Locale.US),
            style = MizzTextStyles.SectionOverline
        )
        trailing?.invoke()
    }
}

@Composable
fun ArtworkImage(
    artworkUri: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp
) {
    val context = LocalContext.current
    val model = if (artworkUri.isNullOrBlank()) {
        R.drawable.default_cover
    } else {
        ImageRequest.Builder(context)
            .data(artworkUri)
            .crossfade(true)
            .error(R.drawable.default_cover)
            .fallback(R.drawable.default_cover)
            .placeholder(R.drawable.default_cover)
            .build()
    }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(OledColors.Surface2)
    )
}

@Composable
fun SignalPathPill(
    signalPath: SignalPathState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = when (signalPath.quality) {
        SignalPathQuality.BIT_PERFECT -> OledColors.SignalBitPerfect
        SignalPathQuality.ENHANCED_64BIT -> MaterialTheme.colorScheme.primary
        SignalPathQuality.STANDARD -> OledColors.TextSecondary
        SignalPathQuality.IDLE -> OledColors.TextMuted
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(MizzSpacing.sm))
        Text(
            text = signalPath.compactLabel,
            style = MizzTextStyles.TabularSmall.copy(color = OledColors.TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(MizzSpacing.xs))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Inspect Signal Path",
            tint = OledColors.TextSecondary,
            modifier = Modifier.size(15.dp)
        )
    }
}

fun formatDurationTabular(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSec = durationMs / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}
