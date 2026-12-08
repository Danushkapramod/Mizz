package com.mizz.player.ui.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreSearchCategory
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.audio.explore.ExploreTrack
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.library.db.ExploreSearchHistoryEntity
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.findMatchingLocalTrack
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.components.OledSurfaceCard
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExploreSearchScreen(
    selectedSource: ExploreSource,
    searchState: ExploreSearchUiState,
    recentSearches: List<ExploreSearchHistoryEntity>,
    allLocalTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String>,
    downloadQueueState: DownloadQueueUiState,
    currentTrackId: String?,
    onBack: () -> Unit,
    onSelectSource: (ExploreSource) -> Unit,
    onQueryChange: (String) -> Unit,
    onCategoryChange: (ExploreSearchCategory) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenDetail: (ExploreSource, ExploreDetailType, String) -> Unit,
    onPlayExploreQueue: (List<ExploreTrack>, Int) -> Unit,
    onDownloadExploreTrack: (ExploreTrack) -> Unit,
    onCancelDownload: (String) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val localSaved = remember(allLocalTracks) { allLocalTracks.filter { it.isSavedLocally } }

    LaunchedEffect(Unit) {
        if (searchState.query.isEmpty()) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(horizontal = MizzSpacing.lg)
    ) {
        // Top Row: Borderless standalone ArrowBack + 42.dp Search Field
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MizzSpacing.xs, bottom = MizzSpacing.sm),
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

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OledColors.Surface2)
                    .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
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
                    value = searchState.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = OledColors.TextPrimary),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            keyboard?.hide()
                            onSubmitSearch(null)
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    decorationBox = { inner ->
                        if (searchState.query.isEmpty()) {
                            Text(
                                text = "Search",
                                style = MaterialTheme.typography.bodyMedium,
                                color = OledColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                )
                if (searchState.query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear Search",
                            tint = OledColors.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // Source Switcher right inside Search
        ExploreSourceSwitcher(
            selected = selectedSource,
            onSelect = onSelectSource
        )

        Spacer(modifier = Modifier.height(MizzSpacing.sm))

        // Category Filter Chips: All | Songs | Albums | Playlists | Artists
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ExploreSearchCategory.entries.forEach { cat ->
                val active = cat == searchState.category
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) OledColors.Surface3 else OledColors.CanvasBlack)
                        .border(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else OledColors.Hairline,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onCategoryChange(cat) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = cat.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) MaterialTheme.colorScheme.primary else OledColors.TextSecondary
                    )
                }
            }
        }

        if (searchState.isSearching) {
            Spacer(modifier = Modifier.height(MizzSpacing.sm))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = OledColors.Surface2
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        // Search Body
        val trimmedQuery = searchState.query.trim()
        when {
            trimmedQuery.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(MizzSpacing.sm)
                ) {
                    if (recentSearches.isNotEmpty()) {
                        OledSectionHeader(
                            title = "Recent Searches",
                            trailing = {
                                Text(
                                    text = "Clear",
                                    style = MizzTextStyles.TabularSmall,
                                    color = OledColors.TextSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = onClearHistory)
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            recentSearches.forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(OledColors.Surface2)
                                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(8.dp))
                                        .clickable {
                                            keyboard?.hide()
                                            onSubmitSearch(item.query)
                                        }
                                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = OledColors.TextMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = item.query,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = OledColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove History",
                                        tint = OledColors.TextMuted,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { onRemoveHistoryItem(item.query) }
                                    )
                                }
                            }
                        }
                    } else {
                        OledSurfaceCard(color = OledColors.Surface1) {
                            Text(
                                text = if (selectedSource == ExploreSource.SPOTIFY) {
                                    "Search songs, albums, playlists, artists, or paste any public Spotify link."
                                } else {
                                    "Search songs, albums, playlists, and artists directly on YouTube Music."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = OledColors.TextSecondary,
                                modifier = Modifier.padding(MizzSpacing.xl)
                            )
                        }
                    }
                }
            }

            searchState.errorMessage != null && searchState.result == null -> {
                ExploreOfflineStateCard(
                    message = searchState.errorMessage,
                    onRetry = { onSubmitSearch(null) }
                )
            }

            searchState.isSearching && searchState.result == null -> {
                ExploreHomeSkeleton()
            }

            searchState.result != null && searchState.result.isEmpty -> {
                OledSurfaceCard(color = OledColors.Surface1) {
                    Text(
                        text = "No ${searchState.category.label.lowercase()} found for \"$trimmedQuery\" on ${selectedSource.label}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OledColors.TextSecondary,
                        modifier = Modifier.padding(MizzSpacing.xl)
                    )
                }
            }

            searchState.result != null -> {
                val res = searchState.result
                // Key viewport on (category, selectedSource) so filter switches always start strictly at index 0
                key(searchState.category, selectedSource) {
                    val listState = rememberLazyListState()
                    val gridState = rememberLazyGridState()

                    LaunchedEffect(searchState.query) {
                        listState.scrollToItem(0, 0)
                        gridState.scrollToItem(0, 0)
                        withFrameNanos { }
                        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                            listState.scrollToItem(0, 0)
                        }
                        if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
                            gridState.scrollToItem(0, 0)
                        }
                    }

                    // Unified compact 2-column vertical grid for BOTH Albums and Playlists filter views
                    if (searchState.category == ExploreSearchCategory.ALBUMS ||
                        searchState.category == ExploreSearchCategory.PLAYLISTS
                    ) {
                        val collections = if (searchState.category == ExploreSearchCategory.ALBUMS) {
                            res.albums
                        } else {
                            res.playlists
                        }
                        val detailType = if (searchState.category == ExploreSearchCategory.ALBUMS) {
                            ExploreDetailType.ALBUM
                        } else {
                            ExploreDetailType.PLAYLIST
                        }

                        if (collections.isEmpty()) {
                            OledSurfaceCard(color = OledColors.Surface1) {
                                Text(
                                    text = "No ${searchState.category.label.lowercase()} found for \"$trimmedQuery\" on ${selectedSource.label}.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = OledColors.TextSecondary,
                                    modifier = Modifier.padding(MizzSpacing.xl)
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(top = 0.dp, bottom = 128.dp)
                            ) {
                                gridItems(
                                    items = collections,
                                    key = { col -> "sr_grid_${col.source}_${col.type}_${col.id}" }
                                ) { col ->
                                    ExploreCollectionCard(
                                        collection = col,
                                        modifier = Modifier.fillMaxWidth(),
                                        cardWidth = Dp.Unspecified,
                                        titleMaxLines = 2,
                                        onClick = {
                                            keyboard?.hide()
                                            onOpenDetail(col.source, detailType, col.id)
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(top = 0.dp, bottom = 128.dp)
                        ) {
                            if (res.songs.isNotEmpty() &&
                                (searchState.category == ExploreSearchCategory.ALL || searchState.category == ExploreSearchCategory.SONGS)
                            ) {
                                item(key = "sr_hdr_songs") { OledSectionHeader(title = "Songs") }
                                itemsIndexed(
                                    items = res.songs,
                                    key = { idx, tr -> "sr_song_${tr.id}_$idx" }
                                ) { idx, track ->
                                    val cachedYt = track.spotifyTrackId?.let { spotifyToYtmMap[it] }
                                    val candidateAudio = remember(track, cachedYt) {
                                        track.toAudioTrack(cachedYtmVideoId = cachedYt)
                                    }
                                    val resolved = remember(candidateAudio, localSaved, spotifyToYtmMap) {
                                        findMatchingLocalTrack(candidateAudio, localSaved, spotifyToYtmMap) ?: candidateAudio
                                    }
                                    ExploreTrackRow(
                                        track = track,
                                        resolvedAudioTrack = resolved,
                                        downloadQueueState = downloadQueueState,
                                        isCurrentPlaying = resolved.id == currentTrackId ||
                                            (resolved.youtubeVideoId != null && currentTrackId == "yt_${resolved.youtubeVideoId}"),
                                        showRank = false,
                                        onPlayClick = {
                                            keyboard?.hide()
                                            onPlayExploreQueue(res.songs, idx)
                                        },
                                        onDownloadClick = { onDownloadExploreTrack(track) },
                                        onCancelDownloadClick = onCancelDownload
                                    )
                                }
                            }

                            // Unified 2-column vertical rows for Albums in "All" view (zero nested horizontal scroll!)
                            if (res.albums.isNotEmpty() && searchState.category == ExploreSearchCategory.ALL) {
                                item(key = "sr_hdr_albums") {
                                    Spacer(modifier = Modifier.height(MizzSpacing.xs))
                                    OledSectionHeader(title = "Albums")
                                }
                                val albumRows = res.albums.take(6).chunked(2)
                                itemsIndexed(
                                    items = albumRows,
                                    key = { rowIdx, _ -> "sr_alb_row_$rowIdx" }
                                ) { _, pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        pair.forEach { alb ->
                                            ExploreCollectionCard(
                                                collection = alb,
                                                modifier = Modifier.weight(1f),
                                                cardWidth = Dp.Unspecified,
                                                titleMaxLines = 2,
                                                onClick = {
                                                    keyboard?.hide()
                                                    onOpenDetail(alb.source, ExploreDetailType.ALBUM, alb.id)
                                                }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }

                            // Unified 2-column vertical rows for Playlists in "All" view (exact same card template!)
                            if (res.playlists.isNotEmpty() && searchState.category == ExploreSearchCategory.ALL) {
                                item(key = "sr_hdr_playlists") {
                                    Spacer(modifier = Modifier.height(MizzSpacing.xs))
                                    OledSectionHeader(title = "Playlists")
                                }
                                val playlistRows = res.playlists.take(6).chunked(2)
                                itemsIndexed(
                                    items = playlistRows,
                                    key = { rowIdx, _ -> "sr_pl_row_$rowIdx" }
                                ) { _, pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        pair.forEach { pl ->
                                            ExploreCollectionCard(
                                                collection = pl,
                                                modifier = Modifier.weight(1f),
                                                cardWidth = Dp.Unspecified,
                                                titleMaxLines = 2,
                                                onClick = {
                                                    keyboard?.hide()
                                                    onOpenDetail(pl.source, ExploreDetailType.PLAYLIST, pl.id)
                                                }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }

                            if (res.artists.isNotEmpty() &&
                                (searchState.category == ExploreSearchCategory.ALL || searchState.category == ExploreSearchCategory.ARTISTS)
                            ) {
                                item(key = "sr_hdr_artists") {
                                    Spacer(modifier = Modifier.height(MizzSpacing.xs))
                                    OledSectionHeader(title = "Artists")
                                }
                                items(res.artists, key = { "sr_art_${it.id}" }) { artist ->
                                    ExploreArtistRow(
                                        artist = artist,
                                        onClick = {
                                            keyboard?.hide()
                                            onOpenDetail(artist.source, ExploreDetailType.ARTIST, artist.id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
