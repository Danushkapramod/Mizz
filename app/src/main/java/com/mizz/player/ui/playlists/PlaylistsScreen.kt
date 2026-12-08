package com.mizz.player.ui.playlists

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.Playlist
import com.mizz.player.library.model.PlaylistSortOption
import com.mizz.player.library.model.PlaylistSourceFilter
import com.mizz.player.library.model.sortPlaylists
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.components.SubScreenTopBar
import com.mizz.player.ui.components.TrackDownloadButton
import com.mizz.player.ui.components.playlistDragHandleReorder
import com.mizz.player.ui.components.rememberPlaylistDragReorderState
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Standard database-backed virtual Playlists & YouTube Reference Playlists screen:
 * - Visible Back arrow top bar + proper Android System Back navigation
 * - Custom Cover Photo (Add / Change & Remove)
 * - Reactive YouTube Playlist local-download count indicator (`YouTube Reference · 24 tracks · 8 saved locally`)
 * - Strictly NO Shuffle button here (Player-only Shuffle) + manual drag-and-drop track reordering
 * - Purely virtual database mappings: never creates storage folders or moves/deletes user audio files
 */
@Composable
fun PlaylistsScreen(
    playlists: List<Playlist>,
    allTracks: List<AudioTrack>,
    downloadQueueState: DownloadQueueUiState,
    refreshingPlaylistIds: Set<String>,
    currentTrackId: String?,
    activePlaylistId: String?,
    searchQuery: String,
    sourceFilter: PlaylistSourceFilter,
    sortOption: PlaylistSortOption,
    sortHighFirst: Boolean,
    onSearchChange: (String) -> Unit,
    onSourceFilterChange: (PlaylistSourceFilter) -> Unit,
    onSortOptionChange: (PlaylistSortOption) -> Unit,
    onFlipSortOrder: () -> Unit,
    onSelectPlaylist: (String?) -> Unit,
    resolveTracks: (Playlist, List<AudioTrack>) -> List<AudioTrack>,
    countSavedYouTubeTracks: (Playlist, List<AudioTrack>) -> Int,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (Playlist, String) -> Unit,
    onDeletePlaylist: (Playlist) -> Unit,
    onRefreshYouTubePlaylist: (Playlist) -> Unit,
    onPickCoverForPlaylist: (Playlist) -> Unit,
    onRemoveCoverForPlaylist: (Playlist) -> Unit,
    onReorderTrack: (Playlist, Int, Int) -> Unit,
    onRemoveTrack: (Playlist, Int) -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onDownloadTrack: (AudioTrack) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownloadAllPlaylistTracks: (String, List<AudioTrack>) -> Unit,
    onCancelPlaylistDownloads: (String, List<AudioTrack>) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showCoverDialog by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    val activePlaylist = playlists.firstOrNull { it.id == activePlaylistId }

    val localSavedCountByPlaylistId = remember(playlists, allTracks) {
        playlists.associate { pl ->
            pl.id to if (pl.isYouTubeReference) countSavedYouTubeTracks(pl, allTracks) else pl.trackCount
        }
    }

    val filteredSortedPlaylists = remember(
        playlists,
        searchQuery,
        sourceFilter,
        sortOption,
        sortHighFirst,
        localSavedCountByPlaylistId
    ) {
        val q = searchQuery.trim().lowercase()
        val filtered = playlists.filter { pl ->
            val queryOk = q.isEmpty() || pl.name.lowercase().contains(q)
            val sourceOk = sourceFilter == PlaylistSourceFilter.ALL || pl.sourceFilterCategory == sourceFilter
            queryOk && sourceOk
        }
        sortPlaylists(filtered, sortOption, sortHighFirst) { pl ->
            localSavedCountByPlaylistId[pl.id] ?: 0
        }
    }

    BackHandler(enabled = activePlaylist != null) {
        onSelectPlaylist(null)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg)
    ) {
        if (activePlaylist == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MizzSpacing.md, bottom = MizzSpacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Playlists", style = MaterialTheme.typography.headlineSmall)
                    Text("${filteredSortedPlaylists.size} collections", style = MizzTextStyles.TabularSmall)
                }

                Button(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.height(34.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = OledColors.CanvasBlack
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("New", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
                }
            }

            // Search Bar + Sort Dropdown + Flip Direction Toggle (strictly aligned 42.dp horizontal row)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(OledColors.Surface2)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = MizzSpacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = OledColors.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(MizzSpacing.sm))
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = OledColors.TextPrimary),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = OledColors.TextMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    )
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchChange("") },
                            modifier = Modifier.size(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = "Clear Search",
                                tint = OledColors.TextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                Box {
                    Row(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(OledColors.Surface2)
                            .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                            .clickable { showSortMenu = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Sort Playlists",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = sortOption.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = OledColors.TextPrimary,
                            maxLines = 1
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        containerColor = OledColors.Surface2
                    ) {
                        PlaylistSortOption.entries.forEach { option ->
                            val selected = option == sortOption
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = option.label,
                                            color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextPrimary
                                        )
                                        if (selected) {
                                            Text(
                                                text = option.directionLabel(sortHighFirst),
                                                style = MizzTextStyles.TabularSmall,
                                                color = OledColors.TextMuted
                                            )
                                        }
                                    }
                                },
                                trailingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null,
                                onClick = {
                                    onSortOptionChange(option)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(OledColors.Surface2)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                        .clickable(onClick = onFlipSortOrder),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (sortHighFirst) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                        contentDescription = "${sortOption.directionLabel(sortHighFirst)} (Tap to Flip)",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(MizzSpacing.sm))

            // Source Filter Chips: All | Local | YouTube | Spotify
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PlaylistSourceFilter.entries.forEach { filter ->
                    val active = filter == sourceFilter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) OledColors.Surface2 else OledColors.CanvasBlack)
                            .border(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable { onSourceFilterChange(filter) }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = filter.label,
                            style = MizzTextStyles.TabularSmall,
                            color = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(MizzSpacing.md))

            if (playlists.isEmpty()) {
                OledSurfaceCard {
                    Text(
                        text = "No playlists yet. Create a playlist or save a YouTube or Spotify playlist by reference from Explore or Stream.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(MizzSpacing.xl)
                    )
                }
            } else if (filteredSortedPlaylists.isEmpty()) {
                OledSurfaceCard {
                    Text(
                        text = "No playlists match your current search or filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OledColors.TextSecondary,
                        modifier = Modifier.padding(MizzSpacing.xl)
                    )
                }
            } else {
                key(sourceFilter, sortOption, sortHighFirst) {
                    val playlistsListState = rememberLazyListState()
                    LaunchedEffect(searchQuery) {
                        playlistsListState.scrollToItem(0, 0)
                        withFrameNanos { }
                        if (playlistsListState.firstVisibleItemIndex != 0 ||
                            playlistsListState.firstVisibleItemScrollOffset != 0
                        ) {
                            playlistsListState.scrollToItem(0, 0)
                        }
                    }

                    LazyColumn(
                        state = playlistsListState,
                        verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                        contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                    ) {
                        items(filteredSortedPlaylists, key = { it.id }) { pl ->
                            val resolved = resolveTracks(pl, allTracks)
                            val cover = pl.customCoverUri.ifBlank {
                                resolved.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri ?: pl.artworkUri
                            }
                            val savedLocalCount = localSavedCountByPlaylistId[pl.id] ?: 0

                            OledSurfaceCard(modifier = Modifier.clickable { onSelectPlaylist(pl.id) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(MizzSpacing.md),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtworkImage(
                                        artworkUri = cover,
                                        contentDescription = pl.name,
                                        modifier = Modifier.size(54.dp),
                                        cornerRadius = 10.dp
                                    )
                                    Spacer(modifier = Modifier.width(MizzSpacing.md))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pl.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        val subtitle = when {
                                            pl.isSpotifyReference ->
                                                "Spotify Reference · ${pl.trackCount} tracks · $savedLocalCount saved locally"
                                            pl.isYouTubeReference ->
                                                "YouTube Reference · ${pl.trackCount} tracks · $savedLocalCount saved locally"
                                            else ->
                                                "Local Playlist · ${pl.trackCount} tracks"
                                        }
                                        Text(
                                            text = subtitle,
                                            style = MizzTextStyles.TabularSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val resolvedTracks = remember(activePlaylist, allTracks) {
                resolveTracks(activePlaylist, allTracks)
            }
            val savedYtCount = remember(activePlaylist, allTracks) {
                if (activePlaylist.isYouTubeReference) countSavedYouTubeTracks(activePlaylist, allTracks) else 0
            }

            val batchOwnerId = "pl_${activePlaylist.id}"
            PlaylistDetailView(
                playlist = activePlaylist,
                tracks = resolvedTracks,
                downloadQueueState = downloadQueueState,
                isRefreshingYouTube = activePlaylist.id in refreshingPlaylistIds,
                savedYouTubeLocalCount = savedYtCount,
                currentTrackId = currentTrackId,
                onBack = { onSelectPlaylist(null) },
                onPlayAll = { if (resolvedTracks.isNotEmpty()) onPlayQueue(resolvedTracks, 0) },
                onPlayAt = { idx -> onPlayQueue(resolvedTracks, idx) },
                onEditCoverClick = { showCoverDialog = true },
                onRenameClick = { showRenameDialog = true },
                onDeleteClick = { showDeleteDialog = true },
                onRefreshYouTube = { onRefreshYouTubePlaylist(activePlaylist) },
                onReorder = { from, to -> onReorderTrack(activePlaylist, from, to) },
                onRemove = { idx -> onRemoveTrack(activePlaylist, idx) },
                onDownloadTrack = onDownloadTrack,
                onCancelDownload = onCancelDownload,
                onDownloadAll = {
                    val unsavedInAscendingOrder = resolvedTracks.filter { !it.isSavedLocally }
                    if (unsavedInAscendingOrder.isNotEmpty()) {
                        onDownloadAllPlaylistTracks(batchOwnerId, unsavedInAscendingOrder)
                    }
                },
                onCancelDownloadAll = {
                    onCancelPlaylistDownloads(batchOwnerId, resolvedTracks)
                }
            )
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("New Playlist") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) onCreatePlaylist(name)
                    showCreateDialog = false
                }) { Text("Create", color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showRenameDialog && activePlaylist != null) {
        var name by remember(activePlaylist.id) { mutableStateOf(activePlaylist.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("Rename Playlist") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenamePlaylist(activePlaylist, name)
                    showRenameDialog = false
                }) { Text("Save", color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showCoverDialog && activePlaylist != null) {
        AlertDialog(
            onDismissRequest = { showCoverDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("Playlist Cover Photo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)) {
                    Text(
                        "Choose a custom cover image from your gallery or revert to the default playlist artwork.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            showCoverDialog = false
                            onPickCoverForPlaylist(activePlaylist)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = OledColors.CanvasBlack
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (activePlaylist.customCoverUri.isBlank()) "Choose Cover Photo" else "Change Cover Photo",
                            color = OledColors.CanvasBlack
                        )
                    }
                    if (activePlaylist.customCoverUri.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                showCoverDialog = false
                                onRemoveCoverForPlaylist(activePlaylist)
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Remove Cover Photo", color = OledColors.Danger)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCoverDialog = false }) { Text("Close") }
            }
        )
    }

    if (showDeleteDialog && activePlaylist != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = OledColors.Surface2,
            title = { Text("Delete \"${activePlaylist.name}\"?") },
            text = {
                Text(
                    "Removes this playlist from Mizz. Your audio files on device storage will not be affected.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeletePlaylist(activePlaylist)
                    onSelectPlaylist(null)
                    showDeleteDialog = false
                }) { Text("Delete", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PlaylistDetailView(
    playlist: Playlist,
    tracks: List<AudioTrack>,
    downloadQueueState: DownloadQueueUiState,
    isRefreshingYouTube: Boolean,
    savedYouTubeLocalCount: Int,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onEditCoverClick: () -> Unit,
    onRenameClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onRefreshYouTube: () -> Unit,
    onReorder: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDownloadTrack: (AudioTrack) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownloadAll: () -> Unit,
    onCancelDownloadAll: () -> Unit
) {
    val heroCover = playlist.customCoverUri.ifBlank {
        tracks.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri ?: playlist.artworkUri
    }
    val batchOwnerId = "pl_${playlist.id}"
    val unsavedTracks = remember(tracks) { tracks.filter { !it.isSavedLocally } }
    val unsavedKeys = remember(unsavedTracks) { unsavedTracks.map { canonicalDownloadKey(it) } }
    val isBatchDownloading = playlist.isYouTubeReference &&
        downloadQueueState.isBatchActiveForOwner(batchOwnerId, unsavedKeys)
    val batchProgress = if (isBatchDownloading) {
        downloadQueueState.progressForOwnerBatch(batchOwnerId, unsavedKeys)
    } else -1f

    val refreshSpinAngle = if (isRefreshingYouTube) {
        val transition = rememberInfiniteTransition(label = "yt_pl_refresh_spin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "yt_pl_refresh_angle"
        )
        angle
    } else 0f

    Column(modifier = Modifier.fillMaxSize()) {
        // Consistent visible Back arrow top bar (clean title-only header; counts appear beside cover art below)
        SubScreenTopBar(
            title = playlist.name,
            subtitle = null,
            onBack = onBack,
            actions = {
                if (playlist.isYouTubeReference) {
                    // Boxless icon-only Reload / Recheck button matching Edit & Delete icon style
                    IconButton(
                        onClick = { if (!isRefreshingYouTube) onRefreshYouTube() },
                        enabled = !isRefreshingYouTube,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Recheck YouTube Playlist",
                            tint = if (isRefreshingYouTube) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
                            modifier = Modifier
                                .size(19.dp)
                                .graphicsLayer { rotationZ = refreshSpinAngle }
                        )
                    }
                }
                IconButton(onClick = onRenameClick, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Rename Playlist",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDeleteClick, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete Playlist",
                        tint = OledColors.Danger,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        )

        if (isRefreshingYouTube) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = OledColors.Surface2
            )
            Spacer(modifier = Modifier.height(MizzSpacing.xs))
        }

        // Playlist Hero Header (Tappable Cover to Add/Change/Remove Cover Photo + Play All, NO Shuffle!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MizzSpacing.xs, bottom = MizzSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clickable(onClick = onEditCoverClick)
            ) {
                ArtworkImage(
                    artworkUri = heroCover,
                    contentDescription = playlist.name,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(OledColors.CanvasBlack.copy(alpha = 0.78f))
                        .border(1.dp, OledColors.HairlineStrong, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoCamera,
                        contentDescription = "Edit Playlist Cover",
                        tint = OledColors.TextPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(MizzSpacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        playlist.isSpotifyReference -> "Spotify Reference · ${tracks.size} tracks"
                        playlist.isYouTubeReference -> "YouTube Reference · ${tracks.size} tracks"
                        else -> "${tracks.size} tracks · Drag handles to reorder"
                    },
                    style = MizzTextStyles.TabularSmall
                )
                if (playlist.isYouTubeReference) {
                    Text(
                        text = "$savedYouTubeLocalCount saved locally",
                        style = MizzTextStyles.TabularSmall,
                        color = if (savedYouTubeLocalCount > 0) MaterialTheme.colorScheme.primary else OledColors.TextMuted
                    )
                }
                Spacer(modifier = Modifier.height(MizzSpacing.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onPlayAll,
                        enabled = tracks.isNotEmpty(),
                        modifier = Modifier.height(36.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = OledColors.CanvasBlack
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Play All", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
                    }
                    // Download All button: shown ONLY inside the currently opened YouTube Reference playlist
                    // when not all tracks are saved locally yet; queues all unsaved tracks in ascending order.
                    if (playlist.isYouTubeReference && unsavedTracks.isNotEmpty()) {
                        TrackDownloadButton(
                            isDownloaded = false,
                            isDownloadingOrQueued = isBatchDownloading,
                            progress = batchProgress,
                            onStartDownload = onDownloadAll,
                            onCancelDownload = onCancelDownloadAll,
                            buttonSize = 36.dp,
                            iconSize = 18.dp,
                            cornerRadius = 8.dp,
                            surfaceColor = OledColors.Surface2
                        )
                    }
                }
            }
        }

        if (tracks.isEmpty()) {
            OledSurfaceCard {
                Text(
                    text = "No tracks in this playlist yet. Add tracks from the Library tab without moving any files.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(MizzSpacing.xl)
                )
            }
        } else {
            val detailListState = rememberLazyListState()
            val reorderState = rememberPlaylistDragReorderState(
                listKey = playlist.id,
                tracks = tracks,
                listState = detailListState,
                fallbackRowHeight = 64.dp
            )
            LaunchedEffect(playlist.id) {
                detailListState.scrollToItem(0, 0)
            }
            LazyColumn(
                state = detailListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .playlistDragHandleReorder(
                        listKey = playlist.id,
                        state = reorderState,
                        latestTracks = tracks,
                        onReorderCommit = onReorder,
                        handleHitWidth = 48.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
            ) {
                itemsIndexed(reorderState.entries, key = { _, entry -> entry.stableKey }) { index, entry ->
                    val track = entry.track
                    val isDragging = reorderState.isRowDragging(entry.stableKey)
                    val isCurrent = track.id == currentTrackId

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 10f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) reorderState.dragOffsetY else 0f
                                scaleX = if (isDragging) 1.02f else 1f
                                scaleY = if (isDragging) 1.02f else 1f
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isDragging) OledColors.Surface3 else OledColors.Surface1)
                            .border(
                                1.dp,
                                if (isDragging) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable(enabled = !reorderState.isDragging) { onPlayAt(index) }
                            .padding(horizontal = MizzSpacing.sm, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(34.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragHandle,
                                contentDescription = "Drag to reorder",
                                tint = if (isDragging) MaterialTheme.colorScheme.primary else OledColors.TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        ArtworkImage(
                            artworkUri = track.artworkUri,
                            contentDescription = track.title,
                            modifier = Modifier.size(40.dp),
                            cornerRadius = 8.dp
                        )
                        Spacer(modifier = Modifier.width(MizzSpacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val badge = if (playlist.isYouTubeReference && track.isSavedLocally) {
                                "${track.artist} · ${track.codec} · Local"
                            } else {
                                "${track.artist} · ${track.codec}"
                            }
                            Text(
                                text = badge,
                                style = MizzTextStyles.TabularSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (playlist.isYouTubeReference && !track.isSavedLocally) {
                            val dlKey = canonicalDownloadKey(track)
                            Spacer(modifier = Modifier.width(6.dp))
                            TrackDownloadButton(
                                isDownloaded = false,
                                isDownloadingOrQueued = downloadQueueState.isTrackActiveOrQueued(dlKey),
                                progress = downloadQueueState.progressForTrack(dlKey),
                                onStartDownload = { onDownloadTrack(track) },
                                onCancelDownload = { onCancelDownload(dlKey) },
                                buttonSize = 32.dp,
                                iconSize = 16.dp,
                                cornerRadius = 8.dp,
                                surfaceColor = OledColors.Surface2
                            )
                        }
                        IconButton(
                            onClick = { onRemove(index) },
                            enabled = !reorderState.isDragging,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove from playlist",
                                tint = OledColors.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
