package com.mizz.player.ui.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.model.ListDensityStyle
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.FolderNode
import com.mizz.player.library.model.LibrarySection
import com.mizz.player.library.model.LibrarySortOption
import com.mizz.player.library.model.LibraryViewMode
import com.mizz.player.library.model.Playlist
import com.mizz.player.library.model.TrackTagEditRequest
import com.mizz.player.library.model.sortLibraryTracks
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.components.SubScreenTopBar
import com.mizz.player.ui.components.formatDurationTabular
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

private data class LibraryGroupCardModel(
    val key: String,
    val title: String,
    val subtitle: String,
    val countLabel: String,
    val artworkUri: String?,
    val isFolder: Boolean,
    val tracks: List<AudioTrack>
)

@Composable
fun LibraryScreen(
    tracks: List<AudioTrack>,
    folders: List<FolderNode>,
    playlists: List<Playlist>,
    currentTrackId: String?,
    section: LibrarySection,
    viewMode: LibraryViewMode,
    searchQuery: String,
    codecFilter: String,
    sortOption: LibrarySortOption,
    sortHighFirst: Boolean,
    isScanning: Boolean,
    listDensity: ListDensityStyle = ListDensityStyle.STANDARD,
    onSectionChange: (LibrarySection) -> Unit,
    onViewModeChange: (LibraryViewMode) -> Unit,
    onSearchChange: (String) -> Unit,
    onCodecFilterChange: (String) -> Unit,
    onSortOptionChange: (LibrarySortOption) -> Unit,
    onFlipSortOrder: () -> Unit,
    onRescan: () -> Unit,
    onPickSafFolder: () -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onEditTrackTags: (AudioTrack, TrackTagEditRequest) -> Unit,
    onDeleteTrack: (AudioTrack) -> Unit,
    onAddTrackToPlaylist: (Playlist, String) -> Unit
) {
    var selectedGroupTitle by remember { mutableStateOf<String?>(null) }
    var selectedGroupKey by remember { mutableStateOf<String?>(null) }
    var editTagTarget by remember { mutableStateOf<AudioTrack?>(null) }
    var deleteTarget by remember { mutableStateOf<AudioTrack?>(null) }
    var addToPlaylistTarget by remember { mutableStateOf<AudioTrack?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedGroupKey != null) {
        selectedGroupKey = null
        selectedGroupTitle = null
    }

    val baseFilteredTracks = remember(tracks, searchQuery, codecFilter, sortOption, sortHighFirst) {
        val q = searchQuery.trim().lowercase()
        val filtered = tracks.filter { t ->
            val queryOk = q.isEmpty() ||
                t.title.lowercase().contains(q) ||
                t.artist.lowercase().contains(q) ||
                t.albumArtist.lowercase().contains(q) ||
                t.composer.lowercase().contains(q) ||
                t.album.lowercase().contains(q) ||
                t.genre.lowercase().contains(q) ||
                t.folderPath.lowercase().contains(q)
            val codecOk = when (codecFilter) {
                "ALL" -> true
                "DSD" -> t.codec.uppercase().startsWith("DSD") || t.codec.uppercase() in setOf("DSF", "DFF")
                "AAC" -> t.codec.uppercase() in setOf("AAC", "M4A", "ALAC")
                "OPUS" -> t.codec.uppercase() in setOf("OPUS", "WEBM", "OGG")
                else -> t.codec.equals(codecFilter, ignoreCase = true)
            }
            queryOk && codecOk
        }
        sortLibraryTracks(filtered, sortOption, sortHighFirst)
    }

    val groupItems = remember(baseFilteredTracks, folders, section, searchQuery, sortOption, sortHighFirst) {
        val q = searchQuery.trim().lowercase()
        val rawGroups = when (section) {
            LibrarySection.FOLDERS -> {
                baseFilteredTracks.groupBy { it.folderPath.ifBlank { "/Music" } }
                    .entries
                    .map { (path, items) ->
                        LibraryGroupCardModel(
                            key = path,
                            title = path.substringAfterLast('/').ifBlank { path },
                            subtitle = path,
                            countLabel = "${items.size} tracks",
                            artworkUri = items.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri,
                            isFolder = true,
                            tracks = items
                        )
                    }
                    .filter { q.isEmpty() || it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q) }
            }
            LibrarySection.ALBUMS -> {
                baseFilteredTracks.groupBy { it.album.ifBlank { "Unknown Album" } }
                    .entries
                    .map { (album, items) ->
                        LibraryGroupCardModel(
                            key = album,
                            title = album,
                            subtitle = items.firstOrNull()?.albumArtist?.ifBlank { items.first().artist } ?: "Unknown Artist",
                            countLabel = "${items.size} tracks",
                            artworkUri = items.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri,
                            isFolder = false,
                            tracks = items
                        )
                    }
            }
            LibrarySection.ARTISTS -> {
                baseFilteredTracks.groupBy { it.albumArtist.ifBlank { it.artist.ifBlank { "Unknown Artist" } } }
                    .entries
                    .map { (artist, items) ->
                        val albumCount = items.map { it.album }.distinct().size
                        LibraryGroupCardModel(
                            key = artist,
                            title = artist,
                            subtitle = "$albumCount album${if (albumCount == 1) "" else "s"}",
                            countLabel = "${items.size} tracks",
                            artworkUri = items.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri,
                            isFolder = false,
                            tracks = items
                        )
                    }
            }
            LibrarySection.GENRES -> {
                baseFilteredTracks.groupBy { it.genre.ifBlank { "Untagged Genre" } }
                    .entries
                    .map { (genre, items) ->
                        LibraryGroupCardModel(
                            key = genre,
                            title = genre,
                            subtitle = "${items.size} tracks",
                            countLabel = "${items.size} tracks",
                            artworkUri = items.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri,
                            isFolder = false,
                            tracks = items
                        )
                    }
            }
            LibrarySection.TRACKS -> emptyList()
        }
        val groupComparator: Comparator<LibraryGroupCardModel> = when (sortOption) {
            LibrarySortOption.LATEST -> if (sortHighFirst) {
                compareByDescending<LibraryGroupCardModel> { g -> g.tracks.maxOfOrNull { it.dateAddedMs } ?: 0L }
                    .thenBy { it.title.lowercase() }
            } else {
                compareBy<LibraryGroupCardModel> { g -> g.tracks.maxOfOrNull { it.dateAddedMs } ?: 0L }
                    .thenBy { it.title.lowercase() }
            }
            LibrarySortOption.TITLE, LibrarySortOption.ARTIST -> if (sortHighFirst) {
                compareByDescending<LibraryGroupCardModel> { it.title.lowercase() }
            } else {
                compareBy<LibraryGroupCardModel> { it.title.lowercase() }
            }
            LibrarySortOption.DURATION -> if (sortHighFirst) {
                compareByDescending<LibraryGroupCardModel> { g -> g.tracks.sumOf { it.durationMs } }
                    .thenBy { it.title.lowercase() }
            } else {
                compareBy<LibraryGroupCardModel> { g -> g.tracks.sumOf { it.durationMs } }
                    .thenBy { it.title.lowercase() }
            }
            LibrarySortOption.SIZE -> if (sortHighFirst) {
                compareByDescending<LibraryGroupCardModel> { g -> g.tracks.sumOf { it.sizeBytes } }
                    .thenBy { it.title.lowercase() }
            } else {
                compareBy<LibraryGroupCardModel> { g -> g.tracks.sumOf { it.sizeBytes } }
                    .thenBy { it.title.lowercase() }
            }
        }
        rawGroups.sortedWith(groupComparator)
    }

    val displayedTracks = remember(section, selectedGroupKey, baseFilteredTracks, groupItems) {
        if (section == LibrarySection.TRACKS) {
            baseFilteredTracks
        } else if (selectedGroupKey != null) {
            groupItems.firstOrNull { it.key == selectedGroupKey }?.tracks.orEmpty()
        } else {
            emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg)
    ) {
        // Clean Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MizzSpacing.md, bottom = MizzSpacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Library", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "${baseFilteredTracks.size} tracks · ${folders.size} folders",
                    style = MizzTextStyles.TabularSmall
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Minimal Sort / Filter pill + one-tap Flip direction toggle
                Box {
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OledColors.Surface2)
                            .border(1.dp, OledColors.Hairline, RoundedCornerShape(8.dp))
                            .clickable { showSortMenu = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Sort Library",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = sortOption.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = OledColors.TextPrimary
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        containerColor = OledColors.Surface2
                    ) {
                        LibrarySortOption.entries.forEach { option ->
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
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(OledColors.Surface2)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(8.dp))
                        .clickable(onClick = onFlipSortOrder),
                    contentAlignment = Alignment.Center
                ) {
                    // Strictly aligned with sort direction:
                    // Arrow UP (↑)   = Highest / Largest / Longest / Newest / Z → A at index 0
                    // Arrow DOWN (↓) = Lowest / Smallest / Shortest / Oldest / A → Z at index 0
                    Icon(
                        imageVector = if (sortHighFirst) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                        contentDescription = "${sortOption.directionLabel(sortHighFirst)} (Tap to Flip)",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconButton(onClick = onRescan, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Rescan Library",
                        tint = OledColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        if (isScanning) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = OledColors.Surface2
            )
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
        }

        // Search Field + View Mode Switcher (strictly matched 42.dp height on one crisp horizontal row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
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
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                )
            }

            Row(
                modifier = Modifier
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OledColors.Surface2)
                    .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ViewModeToggle(Icons.AutoMirrored.Rounded.FormatListBulleted, viewMode == LibraryViewMode.LIST) {
                    onViewModeChange(LibraryViewMode.LIST)
                }
                ViewModeToggle(Icons.Rounded.ViewAgenda, viewMode == LibraryViewMode.POSTCARD) {
                    onViewModeChange(LibraryViewMode.POSTCARD)
                }
                ViewModeToggle(Icons.Rounded.GridView, viewMode == LibraryViewMode.GRID) {
                    onViewModeChange(LibraryViewMode.GRID)
                }
            }
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        // Section Strip: Tracks | Folders | Albums | Artists | Genres
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
        ) {
            LibrarySection.entries.forEach { sec ->
                val active = sec == section
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) OledColors.Surface3 else OledColors.CanvasBlack)
                        .border(
                            1.dp,
                            if (active) OledColors.HairlineStrong else OledColors.Hairline,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable {
                            selectedGroupKey = null
                            selectedGroupTitle = null
                            onSectionChange(sec)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = sec.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) OledColors.TextPrimary else OledColors.TextSecondary
                    )
                }
            }
        }

        if (section == LibrarySection.TRACKS) {
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("ALL", "FLAC", "DSD", "WAV", "MP3", "AAC", "OPUS").forEach { fmt ->
                    val active = codecFilter == fmt
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) OledColors.Surface2 else OledColors.CanvasBlack)
                            .border(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable { onCodecFilterChange(fmt) }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (fmt == "ALL") "All" else fmt,
                            style = MizzTextStyles.TabularSmall,
                            color = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        // Main Library Content: Group View (Folders/Albums/Artists/Genres) OR Track List/Postcard/Grid
        // Keying scroll container on discrete filter/sort/view switches prevents Compose's key-anchoring
        // (`updateScrollPositionIfTheFirstItemWasMoved`) from keeping a shifted scroll offset; LaunchedEffect
        // additionally resets live search typing strictly to (0, 0) across all view modes.
        key(section, selectedGroupKey, viewMode, codecFilter, sortOption, sortHighFirst) {
            val groupListState = rememberLazyListState()
            val groupGridState = rememberLazyGridState()
            val trackListState = rememberLazyListState()
            val trackGridState = rememberLazyGridState()

            LaunchedEffect(searchQuery) {
                // Unconditionally calling scrollToItem(0, 0) clears LazyListScrollPosition's
                // lastKnownFirstItemKey even when currently at index 0, preventing Compose's
                // measure pass from anchoring to a moved item when typing or clearing search.
                trackListState.scrollToItem(0, 0)
                trackGridState.scrollToItem(0, 0)
                groupListState.scrollToItem(0, 0)
                groupGridState.scrollToItem(0, 0)
                // Guard after the post-layout measure frame so Compose key-anchoring can never shift index 0 off-screen
                withFrameNanos { }
                if (trackListState.firstVisibleItemIndex != 0 || trackListState.firstVisibleItemScrollOffset != 0) {
                    trackListState.scrollToItem(0, 0)
                }
                if (trackGridState.firstVisibleItemIndex != 0 || trackGridState.firstVisibleItemScrollOffset != 0) {
                    trackGridState.scrollToItem(0, 0)
                }
                if (groupListState.firstVisibleItemIndex != 0 || groupListState.firstVisibleItemScrollOffset != 0) {
                    groupListState.scrollToItem(0, 0)
                }
                if (groupGridState.firstVisibleItemIndex != 0 || groupGridState.firstVisibleItemScrollOffset != 0) {
                    groupGridState.scrollToItem(0, 0)
                }
            }

            if (section != LibrarySection.TRACKS && selectedGroupKey == null) {
                if (groupItems.isEmpty()) {
                    EmptyLibraryCard("No matching ${section.label.lowercase()} found. Tap Refresh to rescan your library.")
                } else {
                    when (viewMode) {
                        LibraryViewMode.GRID -> {
                            LazyVerticalGrid(
                                state = groupGridState,
                                columns = GridCells.Fixed(2),
                                horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                                verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                                contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                            ) {
                                items(groupItems, key = { it.key }) { item ->
                                    GroupGridCard(item = item) {
                                        selectedGroupKey = item.key
                                        selectedGroupTitle = item.title
                                    }
                                }
                            }
                        }

                        LibraryViewMode.POSTCARD -> {
                            LazyColumn(
                                state = groupListState,
                                verticalArrangement = Arrangement.spacedBy(MizzSpacing.md),
                                contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                            ) {
                                items(groupItems, key = { it.key }) { item ->
                                    GroupPostcardCard(item = item) {
                                        selectedGroupKey = item.key
                                        selectedGroupTitle = item.title
                                    }
                                }
                            }
                        }

                        LibraryViewMode.LIST -> {
                            LazyColumn(
                                state = groupListState,
                                verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                                contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                            ) {
                                items(groupItems, key = { it.key }) { item ->
                                    GroupListCard(item = item) {
                                        selectedGroupKey = item.key
                                        selectedGroupTitle = item.title
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Drill-down Header with visible Back Arrow for selected Folder / Album / Artist / Genre
                if (selectedGroupKey != null) {
                    SubScreenTopBar(
                        title = selectedGroupTitle.orEmpty(),
                        subtitle = "${displayedTracks.size} tracks",
                        onBack = {
                            selectedGroupKey = null
                            selectedGroupTitle = null
                        },
                        actions = {
                            if (displayedTracks.isNotEmpty()) {
                                Button(
                                    onClick = { onPlayQueue(displayedTracks, 0) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = OledColors.CanvasBlack
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Play All", style = MaterialTheme.typography.labelMedium, color = OledColors.CanvasBlack)
                                }
                            }
                        }
                    )
                }

                if (displayedTracks.isEmpty()) {
                    EmptyLibraryCard("No local audio files found. Tap Refresh to rescan your device audio.")
                } else if (viewMode == LibraryViewMode.GRID) {
                    LazyVerticalGrid(
                        state = trackGridState,
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                        contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                    ) {
                        itemsIndexed(displayedTracks, key = { _, t -> t.id }) { idx, track ->
                            GridTrackCard(
                                track = track,
                                isPlaying = track.id == currentTrackId,
                                onClick = { onPlayQueue(displayedTracks, idx) },
                                onAddToPlaylist = { addToPlaylistTarget = track },
                                onEditTags = { editTagTarget = track },
                                onDelete = { deleteTarget = track }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = trackListState,
                        verticalArrangement = Arrangement.spacedBy(if (viewMode == LibraryViewMode.POSTCARD) MizzSpacing.md else 0.dp),
                        contentPadding = PaddingValues(top = 0.dp, bottom = 120.dp)
                    ) {
                        itemsIndexed(displayedTracks, key = { _, t -> t.id }) { idx, track ->
                            if (viewMode == LibraryViewMode.POSTCARD) {
                                PostcardTrackCard(
                                    track = track,
                                    isPlaying = track.id == currentTrackId,
                                    onClick = { onPlayQueue(displayedTracks, idx) },
                                    onAddToPlaylist = { addToPlaylistTarget = track },
                                    onEditTags = { editTagTarget = track },
                                    onDelete = { deleteTarget = track }
                                )
                            } else {
                                ListTrackRow(
                                    track = track,
                                    isPlaying = track.id == currentTrackId,
                                    listDensity = listDensity,
                                    onClick = { onPlayQueue(displayedTracks, idx) },
                                    onAddToPlaylist = { addToPlaylistTarget = track },
                                    onEditTags = { editTagTarget = track },
                                    onDelete = { deleteTarget = track }
                                )
                                OledHairlineDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    editTagTarget?.let { target ->
        TrackTagEditorDialog(
            track = target,
            onSave = { req ->
                onEditTrackTags(target, req)
                editTagTarget = null
            },
            onDismiss = { editTagTarget = null }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = OledColors.Surface2,
            title = { Text("Delete Track") },
            text = { Text("Permanently delete \"${target.title}\" from device storage?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteTrack(target)
                    deleteTarget = null
                }) { Text("Delete", color = OledColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    addToPlaylistTarget?.let { target ->
        val localPlaylists = playlists.filter { !it.isYouTubeReference }
        AlertDialog(
            onDismissRequest = { addToPlaylistTarget = null },
            containerColor = OledColors.Surface2,
            title = { Text("Add to Playlist") },
            text = {
                if (localPlaylists.isEmpty()) {
                    Text("Create a local playlist in the Playlists tab first.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(MizzSpacing.xs)) {
                        localPlaylists.forEach { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(OledColors.Surface3)
                                    .clickable {
                                        onAddTrackToPlaylist(pl, target.id)
                                        addToPlaylistTarget = null
                                    }
                                    .padding(MizzSpacing.md),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(pl.name, style = MaterialTheme.typography.titleSmall)
                                Text("${pl.trackCount}", style = MizzTextStyles.TabularSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addToPlaylistTarget = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun GroupListCard(item: LibraryGroupCardModel, onClick: () -> Unit) {
    OledSurfaceCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MizzSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item.isFolder && item.artworkUri.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(OledColors.Surface2),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else {
                ArtworkImage(
                    artworkUri = item.artworkUri,
                    contentDescription = item.title,
                    modifier = Modifier.size(46.dp),
                    cornerRadius = 8.dp
                )
            }
            Spacer(modifier = Modifier.width(MizzSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(modifier = Modifier.width(MizzSpacing.sm))
            Text(item.countLabel, style = MizzTextStyles.TabularSmall)
        }
    }
}

@Composable
private fun GroupPostcardCard(item: LibraryGroupCardModel, onClick: () -> Unit) {
    OledSurfaceCard(modifier = Modifier.clickable(onClick = onClick)) {
        if (item.isFolder && item.artworkUri.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(OledColors.Surface2),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
            }
        } else {
            ArtworkImage(
                artworkUri = item.artworkUri,
                contentDescription = item.title,
                cornerRadius = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(164.dp)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MizzSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(modifier = Modifier.width(MizzSpacing.sm))
            Text(item.countLabel, style = MizzTextStyles.TabularSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun GroupGridCard(item: LibraryGroupCardModel, onClick: () -> Unit) {
    OledSurfaceCard(modifier = Modifier.clickable(onClick = onClick)) {
        if (item.isFolder && item.artworkUri.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(OledColors.Surface2),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(42.dp)
                )
            }
        } else {
            ArtworkImage(
                artworkUri = item.artworkUri,
                contentDescription = item.title,
                cornerRadius = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            )
        }
        Column(modifier = Modifier.padding(MizzSpacing.sm)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.countLabel, style = MizzTextStyles.TabularSmall, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListTrackRow(
    track: AudioTrack,
    isPlaying: Boolean,
    listDensity: ListDensityStyle,
    onClick: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit,
    onDelete: () -> Unit
) {
    val verticalPad = when (listDensity) {
        ListDensityStyle.COMPACT -> 6.dp
        ListDensityStyle.STANDARD -> 10.dp
        ListDensityStyle.COMFORTABLE -> 14.dp
    }
    val artSize = when (listDensity) {
        ListDensityStyle.COMPACT -> 40.dp
        ListDensityStyle.STANDARD -> 46.dp
        ListDensityStyle.COMFORTABLE -> 54.dp
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = verticalPad),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtworkImage(
            artworkUri = track.artworkUri,
            contentDescription = track.title,
            modifier = Modifier.size(artSize),
            cornerRadius = 8.dp
        )
        Spacer(modifier = Modifier.width(MizzSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 22.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${track.artist} · ${track.formatSummary} · ${formatDurationTabular(track.durationMs)}",
                style = MizzTextStyles.TabularSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TrackOverflowMenu(onAddToPlaylist, onEditTags, onDelete)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PostcardTrackCard(
    track: AudioTrack,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit,
    onDelete: () -> Unit
) {
    OledSurfaceCard(modifier = Modifier.clickable(onClick = onClick)) {
        ArtworkImage(
            artworkUri = track.artworkUri,
            contentDescription = track.title,
            cornerRadius = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MizzSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isPlaying) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 22.dp)
                )
                Text(
                    text = "${track.artist} · ${track.formatSummary}",
                    style = MizzTextStyles.TabularSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TrackOverflowMenu(onAddToPlaylist, onEditTags, onDelete)
        }
    }
}

@Composable
private fun GridTrackCard(
    track: AudioTrack,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit,
    onDelete: () -> Unit
) {
    OledSurfaceCard(modifier = Modifier.clickable(onClick = onClick)) {
        ArtworkImage(
            artworkUri = track.artworkUri,
            contentDescription = track.title,
            cornerRadius = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = MizzSpacing.sm, top = MizzSpacing.sm, bottom = MizzSpacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isPlaying) MaterialTheme.colorScheme.primary else OledColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.formatSummary,
                    style = MizzTextStyles.TabularSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TrackOverflowMenu(onAddToPlaylist, onEditTags, onDelete)
        }
    }
}

@Composable
private fun TrackOverflowMenu(
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Track Options",
                tint = OledColors.TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = OledColors.Surface2
        ) {
            DropdownMenuItem(
                text = { Text("Add to playlist") },
                onClick = { expanded = false; onAddToPlaylist() }
            )
            DropdownMenuItem(
                text = { Text("Edit tags & cover") },
                onClick = { expanded = false; onEditTags() }
            )
            DropdownMenuItem(
                text = { Text("Delete track", color = OledColors.Danger) },
                onClick = { expanded = false; onDelete() }
            )
        }
    }
}

@Composable
private fun TrackTagEditorDialog(
    track: AudioTrack,
    onSave: (TrackTagEditRequest) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var author by remember(track.id) { mutableStateOf(track.composer.ifBlank { track.albumArtist }) }
    var album by remember(track.id) { mutableStateOf(track.album) }
    var genre by remember(track.id) { mutableStateOf(track.genre) }
    var year by remember(track.id) { mutableStateOf(track.year) }
    var pickedCoverUri by remember(track.id) { mutableStateOf<String?>(null) }
    var clearCover by remember(track.id) { mutableStateOf(false) }

    val coverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pickedCoverUri = uri.toString()
            clearCover = false
        }
    }

    val previewCover = when {
        clearCover -> null
        pickedCoverUri != null -> pickedCoverUri
        else -> track.artworkUri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OledColors.Surface2,
        title = { Text("Edit Song Tags", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
            ) {
                // Cover Photo Preview & Change Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MizzSpacing.md)
                ) {
                    ArtworkImage(
                        artworkUri = previewCover,
                        contentDescription = "Cover Preview",
                        modifier = Modifier
                            .size(84.dp)
                            .clickable { coverPickerLauncher.launch("image/*") },
                        cornerRadius = 10.dp
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(OledColors.Surface3)
                                .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(8.dp))
                                .clickable { coverPickerLauncher.launch("image/*") }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Change Cover",
                                style = MaterialTheme.typography.labelMedium,
                                color = OledColors.TextPrimary
                            )
                        }
                        if (!previewCover.isNullOrBlank()) {
                            Text(
                                text = "Remove cover",
                                style = MaterialTheme.typography.labelSmall,
                                color = OledColors.TextMuted,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        pickedCoverUri = null
                                        clearCover = true
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Song Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text("Artist") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Author / Composer") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    label = { Text("Album") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                ) {
                    OutlinedTextField(
                        value = genre,
                        onValueChange = { genre = it },
                        label = { Text("Genre") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = year,
                        onValueChange = { year = it.filter { ch -> ch.isDigit() }.take(4) },
                        label = { Text("Year") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        TrackTagEditRequest(
                            title = title,
                            artist = artist,
                            author = author,
                            album = album,
                            genre = genre,
                            year = year,
                            newCoverUri = pickedCoverUri,
                            clearCover = clearCover
                        )
                    )
                }
            ) {
                Text("Save", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ViewModeToggle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) OledColors.Surface3 else OledColors.Surface2)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextSecondary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun EmptyLibraryCard(message: String) {
    OledSurfaceCard {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(MizzSpacing.xl)
        )
    }
}
