package com.mizz.player.ui.explore

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.explore.ExploreArtistSummary
import com.mizz.player.audio.explore.ExploreCollection
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.audio.explore.ExploreTrack
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.components.TrackDownloadButton
import com.mizz.player.ui.components.formatDurationTabular
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Clean OLED segmented source switcher (`YouTube Music | Spotify`).
 */
@Composable
fun ExploreSourceSwitcher(
    selected: ExploreSource,
    onSelect: (ExploreSource) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ExploreSource.entries.forEach { source ->
            val active = source == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) OledColors.Surface3 else Color.Transparent)
                    .then(
                        if (active) Modifier.border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                            RoundedCornerShape(7.dp)
                        ) else Modifier
                    )
                    .clickable { onSelect(source) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = source.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Compact OLED song row used across Explore Home (Top Trending), Search, and Detail screens.
 * Uses Mizz's canonical 3-state `TrackDownloadButton` and auto-hides it once saved locally.
 */
@Composable
fun ExploreTrackRow(
    track: ExploreTrack,
    resolvedAudioTrack: AudioTrack,
    downloadQueueState: DownloadQueueUiState,
    isCurrentPlaying: Boolean,
    showRank: Boolean,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: (String) -> Unit,
    onAddToPlaylistClick: (() -> Unit)? = null
) {
    var showMenu by remember { mutableStateOf(false) }
    val isSavedLocally = resolvedAudioTrack.isSavedLocally
    val dlKey = canonicalDownloadKey(resolvedAudioTrack)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrentPlaying) OledColors.Surface2 else OledColors.Surface1)
            .border(
                1.dp,
                if (isCurrentPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else OledColors.Hairline,
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onPlayClick)
            .padding(horizontal = MizzSpacing.sm, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val rankNum = track.rank
        if (showRank && rankNum != null) {
            Text(
                text = String.format("%02d", rankNum),
                style = MizzTextStyles.TabularSmall,
                color = if (rankNum <= 3) MaterialTheme.colorScheme.primary else OledColors.TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(24.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }

        ArtworkImage(
            artworkUri = resolvedAudioTrack.artworkUri.ifBlank { track.artworkUrl },
            contentDescription = track.title,
            modifier = Modifier.size(46.dp),
            cornerRadius = 8.dp
        )

        Spacer(modifier = Modifier.width(MizzSpacing.md))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isCurrentPlaying) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            val metaLine = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (track.durationMs > 0L) add(formatDurationTabular(track.durationMs))
                if (isSavedLocally) add("Local")
            }.joinToString(" · ")
            Text(
                text = metaLine,
                style = MizzTextStyles.TabularSmall,
                color = if (isSavedLocally) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else OledColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (!isSavedLocally) {
            Spacer(modifier = Modifier.width(6.dp))
            TrackDownloadButton(
                isDownloaded = false,
                isDownloadingOrQueued = downloadQueueState.isTrackActiveOrQueued(dlKey),
                progress = downloadQueueState.progressForTrack(dlKey),
                onStartDownload = onDownloadClick,
                onCancelDownload = { onCancelDownloadClick(dlKey) },
                buttonSize = 32.dp,
                iconSize = 16.dp,
                cornerRadius = 8.dp,
                surfaceColor = OledColors.Surface2
            )
        }

        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Track Options",
                    tint = OledColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
                containerColor = OledColors.Surface2
            ) {
                DropdownMenuItem(
                    text = { Text(if (isSavedLocally) "Play Local Copy" else "Stream Now") },
                    onClick = {
                        showMenu = false
                        onPlayClick()
                    }
                )
                if (!isSavedLocally) {
                    DropdownMenuItem(
                        text = { Text("Add to Local (Mizz/Downloads)") },
                        onClick = {
                            showMenu = false
                            onDownloadClick()
                        }
                    )
                }
                if (isSavedLocally && onAddToPlaylistClick != null) {
                    DropdownMenuItem(
                        text = { Text("Add to Playlist") },
                        onClick = {
                            showMenu = false
                            onAddToPlaylistClick()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Shared compact square card used identically for both Albums and Playlists:
 * - In horizontal carousels: fixed [cardWidth] (`144.dp`).
 * - In vertical 2-column search grids: pass `cardWidth = Dp.Unspecified` with `modifier = Modifier.fillMaxWidth()`
 *   so 4–6 compact cards fit comfortably on screen with uniform `1:1` rounded cover art.
 */
@Composable
fun ExploreCollectionCard(
    collection: ExploreCollection,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp = 144.dp,
    titleMaxLines: Int = 2
) {
    val widthMod = if (cardWidth != Dp.Unspecified) modifier.width(cardWidth) else modifier
    Column(
        modifier = widthMod
            .clip(RoundedCornerShape(10.dp))
            .background(OledColors.Surface1)
            .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        ArtworkImage(
            artworkUri = collection.artworkUrl,
            contentDescription = collection.title,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            cornerRadius = 8.dp
        )
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = collection.title,
            style = MaterialTheme.typography.titleSmall,
            color = OledColors.TextPrimary,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        val secondary = buildList {
            if (collection.subtitle.isNotBlank()) add(collection.subtitle)
            if (collection.year.isNotBlank() && !collection.subtitle.contains(collection.year)) add(collection.year)
            if (collection.trackCountLabel.isNotBlank() && !collection.subtitle.contains(collection.trackCountLabel, true)) {
                add(collection.trackCountLabel)
            }
        }.joinToString(" · ")
        Text(
            text = secondary.ifBlank { collection.type.label },
            style = MizzTextStyles.TabularSmall,
            color = OledColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ExploreArtistRow(
    artist: ExploreArtistSummary,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(OledColors.Surface1)
            .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtworkImage(
            artworkUri = artist.artworkUrl,
            contentDescription = artist.name,
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape),
            cornerRadius = 23.dp
        )
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleSmall,
                color = OledColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (artist.subtitle.isNotBlank()) {
                Text(
                    text = artist.subtitle,
                    style = MizzTextStyles.TabularSmall,
                    color = OledColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = OledColors.TextMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * Dark neutral OLED shimmer skeleton shown while Explore feeds or detail pages load.
 */
@Composable
fun ExploreHomeSkeleton() {
    val transition = rememberInfiniteTransition(label = "explore_shimmer")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "explore_shimmer_alpha"
    )
    val shimmerColor = OledColors.Surface2.copy(alpha = pulse)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .width(140.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(shimmerColor)
        )
        repeat(5) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(OledColors.Surface1)
                    .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(shimmerColor)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(13.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.42f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerColor)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) {
                Column(
                    modifier = Modifier
                        .width(148.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(OledColors.Surface1)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(132.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(shimmerColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerColor)
                    )
                }
            }
        }
    }
}

@Composable
fun ExploreOfflineStateCard(
    message: String,
    onRetry: () -> Unit
) {
    OledSurfaceCard(color = OledColors.Surface1) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MizzSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = OledColors.TextMuted,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = OledColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = OledColors.CanvasBlack
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text("Retry", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
            }
        }
    }
}
