package com.mizz.player.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.NowPlayingLayoutStyle
import com.mizz.player.audio.model.PlaybackUiState
import com.mizz.player.audio.model.RepeatMode
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.TrackSourceType
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.SignalPathPill
import com.mizz.player.ui.components.TrackDownloadButton
import com.mizz.player.ui.components.formatDurationTabular
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

private val SeekRailColor = Color(0xFF1F1F26)
private val StreamCacheBarColor = Color(0xFF6B6B7A)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PersistentMiniPlayer(
    playbackState: PlaybackUiState,
    preferences: AppPreferencesState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack
    val progress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MizzSpacing.md, vertical = MizzSpacing.xs)
            .clip(RoundedCornerShape(14.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(14.dp))
            .clickable(onClick = onExpand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(
                artworkUri = track?.artworkUri,
                contentDescription = track?.title ?: "Artwork",
                modifier = Modifier.size(42.dp),
                cornerRadius = 8.dp
            )
            Spacer(modifier = Modifier.width(MizzSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "Mizz · feel free",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 26.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                val isStreamTrack = track != null && (!track.isSavedLocally || track.sourceType != TrackSourceType.LOCAL_FILE)
                val cachePct = (playbackState.streamCacheFraction.coerceIn(0f, 1f) * 100f).toInt()
                val subtitleText = when {
                    playbackState.isBuffering && isStreamTrack -> "Caching stream · $cachePct%"
                    playbackState.isBuffering -> "Loading track..."
                    track == null -> playbackState.signalPath.compactLabel
                    preferences.miniPlayerShowSignalPath -> "${track.artist} · ${playbackState.signalPath.compactLabel}"
                    else -> track.artist
                }
                Text(
                    text = subtitleText,
                    style = MizzTextStyles.TabularSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(38.dp)) {
                if (playbackState.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = OledColors.TextPrimary
                    )
                }
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = OledColors.TextPrimary
                )
            }
        }

        if (preferences.miniPlayerShowProgress) {
            val isStreamTrack = track != null && (!track.isSavedLocally || track.sourceType != TrackSourceType.LOCAL_FILE)
            val animatedCache by animateFloatAsState(
                targetValue = if (isStreamTrack) playbackState.streamCacheFraction.coerceIn(0f, 1f) else 0f,
                animationSpec = tween(durationMillis = 120),
                label = "mini_cache"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(SeekRailColor)
            ) {
                if (isStreamTrack && animatedCache > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedCache)
                            .height(2.5.dp)
                            .background(StreamCacheBarColor)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(2.5.dp)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingScreen(
    playbackState: PlaybackUiState,
    dspState: DspChainState,
    preferences: AppPreferencesState,
    downloadQueueState: DownloadQueueUiState,
    allLocalTracks: List<AudioTrack>,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSetAbPointA: () -> Unit,
    onSetAbPointB: () -> Unit,
    onClearAbLoop: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenPeq: () -> Unit,
    onOpenFineVolume: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onAddCurrentToPlaylist: () -> Unit,
    onDownloadTrack: (AudioTrack) -> Unit,
    onCancelDownload: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = preferences.hapticsEnabled
    val track = playbackState.currentTrack
    var dragAccum by remember { mutableFloatStateOf(0f) }

    val eqIsActive = dspState.equalizerEnabled && !dspState.bitPerfectMode
    val isCurrentAlreadyLocal = track == null || track.isSavedLocally || allLocalTracks.any { local ->
        local.isSavedLocally && (
            (track.youtubeVideoId != null && local.youtubeVideoId == track.youtubeVideoId) ||
                local.title.equals(track.title, ignoreCase = true)
            )
    }
    val currentDlKey = track?.let { canonicalDownloadKey(it) }
    val isCurrentDownloading = currentDlKey != null && downloadQueueState.isTrackActiveOrQueued(currentDlKey)
    val showLocalDownloadButton = track != null && !isCurrentAlreadyLocal

    val maxArtWidth = when (preferences.nowPlayingLayout) {
        NowPlayingLayoutStyle.EDITORIAL -> 368.dp
        NowPlayingLayoutStyle.STANDARD -> 336.dp
        NowPlayingLayoutStyle.COMPACT -> 268.dp
    }
    val artCorner = preferences.albumArtCornerDp.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragAccum > 140f) onCollapse()
                        dragAccum = 0f
                    },
                    onDragCancel = { dragAccum = 0f }
                ) { _, dragAmount ->
                    if (dragAmount > 0) dragAccum += dragAmount
                }
            }
            .padding(horizontal = MizzSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MizzSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onCollapse) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Collapse Player",
                    tint = OledColors.TextPrimary
                )
            }

            val isStreamTrack = track != null && (!track.isSavedLocally || track.sourceType != TrackSourceType.LOCAL_FILE)
            val cachePct = (playbackState.streamCacheFraction.coerceIn(0f, 1f) * 100f).toInt()
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when {
                        playbackState.isBuffering && isStreamTrack -> "CACHING STREAM · $cachePct%"
                        playbackState.isBuffering -> "LOADING TRACK"
                        else -> "NOW PLAYING"
                    },
                    style = MizzTextStyles.SectionOverline,
                    color = if (playbackState.isBuffering) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                )
                if (playbackState.sleepTimer.isActive) {
                    Text(
                        text = "SLEEP ${formatDurationTabular(playbackState.sleepTimer.remainingSeconds * 1000L)}",
                        style = MizzTextStyles.TabularSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            IconButton(onClick = onAddCurrentToPlaylist, enabled = track != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    contentDescription = "Add to Playlist",
                    tint = if (track != null) OledColors.TextPrimary else OledColors.TextMuted
                )
            }
        }

        Spacer(modifier = Modifier.weight(0.5f))

        ArtworkImage(
            artworkUri = track?.artworkUri,
            contentDescription = track?.title ?: "Album Art",
            cornerRadius = artCorner,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = maxArtWidth)
                .aspectRatio(1f)
        )

        Spacer(modifier = Modifier.height(if (preferences.nowPlayingLayout == NowPlayingLayoutStyle.COMPACT) MizzSpacing.lg else MizzSpacing.xl))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = track?.title ?: "No Track Selected",
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .basicMarquee(iterations = Int.MAX_VALUE, velocity = 24.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = track?.let {
                    if (it.album.isNotBlank()) "${it.artist} · ${it.album}" else it.artist
                } ?: "Select a song from Library or Stream",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
            SignalPathPill(
                signalPath = playbackState.signalPath,
                onClick = onOpenSignalPath
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.lg))

        val dur = playbackState.durationMs.coerceAtLeast(1L)
        val sliderFrac = (playbackState.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        val showStreamCacheBar = track != null && (!track.isSavedLocally || track.sourceType != TrackSourceType.LOCAL_FILE)

        MizzBufferedSeekBar(
            playedFraction = sliderFrac,
            cachedFraction = if (showStreamCacheBar) playbackState.streamCacheFraction.coerceIn(0f, 1f) else 0f,
            showCachedBar = showStreamCacheBar,
            enabled = track != null && playbackState.durationMs > 0L,
            onSeekFraction = { frac -> onSeekTo((frac * dur).toLong()) }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatDurationTabular(playbackState.positionMs),
                style = MizzTextStyles.TabularSmall
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AbLoopBadge(
                    label = if (playbackState.abLoop.pointAMs != null) "A*" else "A",
                    active = playbackState.abLoop.pointAMs != null,
                    onClick = onSetAbPointA
                )
                AbLoopBadge(
                    label = if (playbackState.abLoop.pointBMs != null) "B*" else "B",
                    active = playbackState.abLoop.pointBMs != null,
                    onClick = onSetAbPointB
                )
                if (playbackState.abLoop.pointAMs != null) {
                    AbLoopBadge(label = "Clear", active = false, onClick = onClearAbLoop)
                }
            }

            Text(
                text = formatDurationTabular(playbackState.durationMs),
                style = MizzTextStyles.TabularSmall
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.lg))

        // Tactile Transport Deck (Shuffle strictly Player-only)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleShuffle()
            }) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (playbackState.isShuffleEnabled) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(onClick = {
                if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSkipPrevious()
            }, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = OledColors.TextPrimary,
                    modifier = Modifier.size(32.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(OledColors.TextPrimary)
                    .clickable(enabled = track != null) {
                        if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTogglePlayPause()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (playbackState.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.5.dp,
                        color = OledColors.CanvasBlack
                    )
                } else {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = OledColors.CanvasBlack,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            IconButton(onClick = {
                if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSkipNext()
            }, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = OledColors.TextPrimary,
                    modifier = Modifier.size(32.dp)
                )
            }

            IconButton(onClick = {
                if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCycleRepeat()
            }) {
                val repIcon = if (playbackState.repeatMode == RepeatMode.ONE) {
                    Icons.Rounded.RepeatOne
                } else {
                    Icons.Rounded.Repeat
                }
                Icon(
                    imageVector = repIcon,
                    contentDescription = "Repeat",
                    tint = if (playbackState.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Disciplined Bottom Icon-Only Action Dock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = MizzSpacing.lg),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            UtilityDockButton(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = "Queue",
                active = false,
                onClick = onOpenQueue
            )
            UtilityDockButton(
                icon = Icons.Rounded.GraphicEq,
                contentDescription = "Equalizer & IEM Profile",
                active = eqIsActive,
                onClick = onOpenPeq
            )
            UtilityDockButton(
                icon = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = "Fine Volume",
                active = playbackState.volume.isUsbDacAttached,
                onClick = onOpenFineVolume
            )
            UtilityDockButton(
                icon = Icons.Rounded.Bedtime,
                contentDescription = "Sleep Timer",
                active = playbackState.sleepTimer.isActive,
                onClick = onOpenSleepTimer
            )
            if (showLocalDownloadButton && currentDlKey != null) {
                TrackDownloadButton(
                    isDownloaded = false,
                    isDownloadingOrQueued = isCurrentDownloading,
                    progress = downloadQueueState.progressForTrack(currentDlKey),
                    onStartDownload = { onDownloadTrack(track!!) },
                    onCancelDownload = { onCancelDownload(currentDlKey) },
                    buttonSize = 44.dp,
                    iconSize = 20.dp,
                    cornerRadius = 12.dp,
                    surfaceColor = OledColors.Surface1
                )
            }
        }
    }
}

@Composable
private fun MizzBufferedSeekBar(
    playedFraction: Float,
    cachedFraction: Float,
    showCachedBar: Boolean,
    enabled: Boolean,
    onSeekFraction: (Float) -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(playedFraction) }

    val displayPlayed = if (isDragging) dragFraction else playedFraction.coerceIn(0f, 1f)
    val animatedCache by animateFloatAsState(
        targetValue = if (showCachedBar) cachedFraction.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "seek_cache_bar"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 6.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seek_thumb"
    )

    val activeColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val frac = (offset.x / w).coerceIn(0f, 1f)
                    onSeekFraction(frac)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (offset.x / w).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        onSeekFraction(dragFraction)
                        isDragging = false
                    },
                    onDragCancel = {
                        isDragging = false
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (change.position.x / w).coerceIn(0f, 1f)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
        ) {
            val trackHeightPx = 4.dp.toPx()
            val radiusPx = trackHeightPx / 2f
            val centerY = size.height / 2f
            val topY = centerY - radiusPx
            val trackWidth = size.width

            // 1. Base uncached track rail
            drawRoundRect(
                color = SeekRailColor,
                topLeft = Offset(0f, topY),
                size = Size(trackWidth, trackHeightPx),
                cornerRadius = CornerRadius(radiusPx, radiusPx)
            )

            // 2. YouTube-style stream caching / buffered progress fill (same bar, distinct silver-slate color)
            if (showCachedBar && animatedCache > 0f) {
                val cacheW = (trackWidth * animatedCache).coerceIn(0f, trackWidth)
                drawRoundRect(
                    color = StreamCacheBarColor,
                    topLeft = Offset(0f, topY),
                    size = Size(cacheW, trackHeightPx),
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }

            // 3. Active playback progress bar
            val playedW = (trackWidth * displayPlayed).coerceIn(0f, trackWidth)
            if (playedW > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, topY),
                    size = Size(playedW, trackHeightPx),
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }

            // 4. Tactile scrub thumb
            val thumbCenterX = playedW.coerceIn(thumbRadius.toPx(), (trackWidth - thumbRadius.toPx()).coerceAtLeast(thumbRadius.toPx()))
            drawCircle(
                color = OledColors.CanvasBlack,
                radius = thumbRadius.toPx() + 1.5.dp.toPx(),
                center = Offset(thumbCenterX, centerY)
            )
            drawCircle(
                color = activeColor,
                radius = thumbRadius.toPx(),
                center = Offset(thumbCenterX, centerY)
            )
        }
    }
}

@Composable
private fun UtilityDockButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    dimmed: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) OledColors.Surface3 else OledColors.Surface1)
            .border(
                1.dp,
                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else OledColors.Hairline,
                RoundedCornerShape(12.dp)
            )
            .alpha(if (dimmed) 0.45f else 1f)
            .clickable(enabled = !dimmed, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun AbLoopBadge(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) OledColors.Surface3 else OledColors.Surface1)
            .border(
                1.dp,
                if (active) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MizzTextStyles.TabularSmall,
            color = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
        )
    }
}
