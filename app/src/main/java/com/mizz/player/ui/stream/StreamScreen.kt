package com.mizz.player.ui.stream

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mizz.player.audio.model.StreamLogEntry
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.LoadedYouTubePlaylist
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.isYouTubeTrackSavedLocally
import com.mizz.player.library.model.resolveYouTubeReferenceTracks
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.components.SubScreenTopBar
import com.mizz.player.ui.components.TrackDownloadButton
import com.mizz.player.ui.components.formatDurationTabular
import com.mizz.player.ui.components.playlistDragHandleReorder
import com.mizz.player.ui.components.rememberPlaylistDragReorderState
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Vertically scrollable Stream screen with a rock-solid fixed-height (210.dp) Stream Console
 * that never collapses or squishes when a YouTube playlist is loaded or the keyboard opens.
 */
@Composable
fun StreamScreen(
    logs: List<StreamLogEntry>,
    loadedPlaylist: LoadedYouTubePlaylist?,
    allLocalTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String> = emptyMap(),
    downloadQueueState: DownloadQueueUiState,
    currentTrackId: String?,
    isLoading: Boolean,
    onStartStream: (String) -> Unit,
    onClearLogs: () -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onReorderLoadedPlaylist: (Int, Int) -> Unit,
    onSaveReferencePlaylist: (String) -> Unit,
    onDismissLoadedPlaylist: () -> Unit,
    onDownloadTrack: (AudioTrack) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownloadAllPlaylistTracks: (String, List<AudioTrack>) -> Unit,
    onCancelPlaylistDownloads: (String, List<AudioTrack>) -> Unit,
    onBack: (() -> Unit)? = null
) {
    var urlInput by remember { mutableStateOf("") }
    var showSaveRefDialog by remember { mutableStateOf(false) }
    val logListState = rememberLazyListState()
    val pageScrollState = rememberScrollState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            logListState.animateScrollToItem(logs.lastIndex)
        }
    }

    val savedLocallyCount = remember(loadedPlaylist, allLocalTracks, spotifyToYtmMap) {
        if (loadedPlaylist == null) 0
        else loadedPlaylist.tracks.count { tr ->
            isYouTubeTrackSavedLocally(tr, allLocalTracks, spotifyToYtmMap)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .verticalScroll(pageScrollState)
            .padding(horizontal = MizzSpacing.lg)
            .padding(bottom = 132.dp)
    ) {
        if (onBack != null) {
            SubScreenTopBar(
                title = "Stream",
                subtitle = "YouTube, Spotify, and direct HTTP audio links",
                onBack = onBack
            )
            Spacer(modifier = Modifier.height(MizzSpacing.xs))
        } else {
            Column(modifier = Modifier.padding(top = MizzSpacing.md, bottom = MizzSpacing.md)) {
                Text("Stream", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "YouTube, Spotify, and direct HTTP audio (.flac, .mp3, .webm) links",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        // URL Input Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OledColors.Surface2)
                    .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
                    .padding(horizontal = MizzSpacing.md, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = null,
                    tint = OledColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(MizzSpacing.sm))
                BasicTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = OledColors.TextPrimary),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onStartStream(urlInput) }),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (urlInput.isEmpty()) {
                            Text(
                                text = "Paste YouTube, Spotify, or direct audio URL...",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                )
                if (urlInput.isNotEmpty()) {
                    IconButton(onClick = { urlInput = "" }, modifier = Modifier.size(20.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear",
                            tint = OledColors.TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Button(
                onClick = { onStartStream(urlInput) },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = OledColors.CanvasBlack
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Text(if (isLoading) "..." else "Stream", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
            }
        }

        if (isLoading) {
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = OledColors.Surface2
            )
        }

        // Loaded Public YouTube Playlist Browser (with Dismiss "×", Play All, Save Reference, Drag Reorder & Download)
        if (loadedPlaylist != null) {
            Spacer(modifier = Modifier.height(MizzSpacing.md))
            val streamBatchOwnerId = "stream_${loadedPlaylist.listId}"
            val resolvedStreamTracks = remember(loadedPlaylist.tracks, allLocalTracks, spotifyToYtmMap) {
                resolveYouTubeReferenceTracks(loadedPlaylist.tracks, allLocalTracks, spotifyToYtmMap)
            }
            LoadedYouTubePlaylistPanel(
                playlist = loadedPlaylist,
                allLocalTracks = allLocalTracks,
                spotifyToYtmMap = spotifyToYtmMap,
                downloadQueueState = downloadQueueState,
                savedLocallyCount = savedLocallyCount,
                currentTrackId = currentTrackId,
                onPlayAll = { if (resolvedStreamTracks.isNotEmpty()) onPlayQueue(resolvedStreamTracks, 0) },
                onPlayAt = { idx -> onPlayQueue(resolvedStreamTracks, idx) },
                onReorder = onReorderLoadedPlaylist,
                onSaveReferenceClick = { showSaveRefDialog = true },
                onDismiss = onDismissLoadedPlaylist,
                onDownloadTrack = onDownloadTrack,
                onCancelDownload = onCancelDownload,
                onDownloadAll = { unsavedInOrder ->
                    if (unsavedInOrder.isNotEmpty()) {
                        onDownloadAllPlaylistTracks(streamBatchOwnerId, unsavedInOrder)
                    }
                },
                onCancelDownloadAll = {
                    onCancelPlaylistDownloads(streamBatchOwnerId, loadedPlaylist.tracks)
                }
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        OledSectionHeader(
            title = "Stream Console",
            trailing = {
                Text(
                    text = "Clear",
                    style = MizzTextStyles.TabularSmall,
                    color = OledColors.TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onClearLogs)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        )

        // Fixed-height (210.dp), full-width Stream Console with independent vertical scroll
        OledSurfaceCard(
            color = OledColors.Surface1,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OledColors.Surface2)
                    .padding(horizontal = MizzSpacing.md, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("mizz-stream · cache-log", style = MizzTextStyles.TabularSmall)
                Text("${logs.size} lines", style = MizzTextStyles.TabularSmall)
            }
            OledHairlineDivider()
            LazyColumn(
                state = logListState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(MizzSpacing.md),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(logs) { entry ->
                    val levelColor = when (entry.level.uppercase()) {
                        "ERROR" -> OledColors.Danger
                        "WARN" -> OledColors.SafetyWarning
                        "OK", "CACHE", "SPOTIFY" -> OledColors.SignalBitPerfect
                        "CMD", "MATCH" -> MaterialTheme.colorScheme.primary
                        else -> OledColors.TextSecondary
                    }
                    Text(
                        text = "[${entry.timestamp}] [${entry.level}] ${entry.message}",
                        style = MizzTextStyles.TabularSmall.copy(color = levelColor)
                    )
                }
            }
        }
    }

    if (showSaveRefDialog && loadedPlaylist != null) {
        var name by remember(loadedPlaylist.listId) { mutableStateOf(loadedPlaylist.title) }
        AlertDialog(
            onDismissRequest = { showSaveRefDialog = false },
            containerColor = OledColors.Surface2,
            title = {
                Text(if (loadedPlaylist.isSpotify) "Save Spotify Reference" else "Save YouTube Playlist Reference")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)) {
                    Text(
                        "Saves ${loadedPlaylist.tracks.size} tracks by reference without downloading files locally.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Playlist Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveReferencePlaylist(name)
                    showSaveRefDialog = false
                }) { Text("Save Reference", color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveRefDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun LoadedYouTubePlaylistPanel(
    playlist: LoadedYouTubePlaylist,
    allLocalTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String>,
    downloadQueueState: DownloadQueueUiState,
    savedLocallyCount: Int,
    currentTrackId: String?,
    onPlayAll: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onReorder: (Int, Int) -> Unit,
    onSaveReferenceClick: () -> Unit,
    onDismiss: () -> Unit,
    onDownloadTrack: (AudioTrack) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownloadAll: (List<AudioTrack>) -> Unit,
    onCancelDownloadAll: () -> Unit
) {
    val savedLocalTracks = remember(allLocalTracks) { allLocalTracks.filter { it.isSavedLocally } }
    val unsavedTracks = remember(playlist.tracks, savedLocalTracks, spotifyToYtmMap) {
        playlist.tracks.filter { yt -> !isYouTubeTrackSavedLocally(yt, savedLocalTracks, spotifyToYtmMap) }
    }
    val unsavedKeys = remember(unsavedTracks) { unsavedTracks.map { canonicalDownloadKey(it) } }
    val batchOwnerId = "stream_${playlist.listId}"
    val isBatchDownloading = downloadQueueState.isBatchActiveForOwner(batchOwnerId, unsavedKeys)
    val batchProgress = if (isBatchDownloading) {
        downloadQueueState.progressForOwnerBatch(batchOwnerId, unsavedKeys)
    } else -1f

    OledSurfaceCard(color = OledColors.Surface1) {
        Column(modifier = Modifier.padding(MizzSpacing.md)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(playlist.sourceLabel, style = MizzTextStyles.SectionOverline)
                    Text(
                        text = playlist.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${playlist.tracks.size} tracks · $savedLocallyCount saved locally",
                        style = MizzTextStyles.TabularSmall
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss Playlist Preview",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
            Row(
                horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPlayAll,
                    modifier = Modifier.height(36.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = OledColors.CanvasBlack
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Play All", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
                }
                OutlinedButton(
                    onClick = onSaveReferenceClick,
                    modifier = Modifier.height(36.dp),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save Reference", style = MaterialTheme.typography.labelMedium)
                }
                if (unsavedTracks.isNotEmpty()) {
                    TrackDownloadButton(
                        isDownloaded = false,
                        isDownloadingOrQueued = isBatchDownloading,
                        progress = batchProgress,
                        onStartDownload = { onDownloadAll(unsavedTracks) },
                        onCancelDownload = onCancelDownloadAll,
                        buttonSize = 36.dp,
                        iconSize = 18.dp,
                        cornerRadius = 8.dp,
                        surfaceColor = OledColors.Surface2
                    )
                }
            }
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
            val playlistTrackListState = rememberLazyListState()
            val reorderState = rememberPlaylistDragReorderState(
                listKey = playlist.listId,
                tracks = playlist.tracks,
                listState = playlistTrackListState,
                fallbackRowHeight = 58.dp
            )
            LaunchedEffect(playlist.listId) {
                playlistTrackListState.scrollToItem(0, 0)
            }
            LazyColumn(
                state = playlistTrackListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .playlistDragHandleReorder(
                        listKey = playlist.listId,
                        state = reorderState,
                        latestTracks = playlist.tracks,
                        onReorderCommit = onReorder,
                        handleHitWidth = 42.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 0.dp)
            ) {
                itemsIndexed(reorderState.entries, key = { _, entry -> entry.stableKey }) { idx, entry ->
                    val tr = entry.track
                    val isDragging = reorderState.isRowDragging(entry.stableKey)
                    val isCurrent = tr.id == currentTrackId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 10f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) reorderState.dragOffsetY else 0f
                                scaleX = if (isDragging) 1.02f else 1f
                                scaleY = if (isDragging) 1.02f else 1f
                            }
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isDragging) OledColors.Surface3 else OledColors.Surface2)
                            .border(
                                1.dp,
                                if (isDragging) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(enabled = !reorderState.isDragging) { onPlayAt(idx) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(30.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragHandle,
                                contentDescription = "Reorder",
                                tint = if (isDragging) MaterialTheme.colorScheme.primary else OledColors.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        ArtworkImage(
                            artworkUri = tr.artworkUri,
                            contentDescription = tr.title,
                            modifier = Modifier.size(36.dp),
                            cornerRadius = 6.dp
                        )
                        Spacer(modifier = Modifier.width(MizzSpacing.sm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${tr.artist} · ${formatDurationTabular(tr.durationMs)}",
                                style = MizzTextStyles.TabularSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val dlKey = canonicalDownloadKey(tr)
                        val alreadySaved = isYouTubeTrackSavedLocally(tr, savedLocalTracks, spotifyToYtmMap)
                        if (!alreadySaved) {
                            Spacer(modifier = Modifier.width(6.dp))
                            TrackDownloadButton(
                                isDownloaded = false,
                                isDownloadingOrQueued = downloadQueueState.isTrackActiveOrQueued(dlKey),
                                progress = downloadQueueState.progressForTrack(dlKey),
                                onStartDownload = { onDownloadTrack(tr) },
                                onCancelDownload = { onCancelDownload(dlKey) },
                                buttonSize = 32.dp,
                                iconSize = 16.dp,
                                cornerRadius = 8.dp,
                                surfaceColor = OledColors.Surface3
                            )
                        }
                    }
                }
            }
        }
    }
}
