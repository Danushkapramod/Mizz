package com.mizz.player.ui.explore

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.explore.ExploreArtistSummary
import com.mizz.player.audio.explore.ExploreCollection
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.audio.explore.ExploreTrack
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.findMatchingLocalTrack
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Pure OLED Keyless Explore Home Screen (YouTube Music + Spotify):
 * - Top bar with `Explore` title on left and compact `Stream` button on right (pushes existing Stream screen).
 * - `YouTube Music | Spotify` segmented switcher with cached per-source feeds (zero flicker on tab switch).
 * - Single-line `42.dp` Search entry bar matching Library's height & styling.
 * - Pull-to-refresh, dark OLED shimmer skeletons, offline fallback with Retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreHomeScreen(
    selectedSource: ExploreSource,
    homeState: ExploreHomeUiState,
    allLocalTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String>,
    downloadQueueState: DownloadQueueUiState,
    currentTrackId: String?,
    onSelectSource: (ExploreSource) -> Unit,
    onEnsureLoaded: (ExploreSource) -> Unit,
    onRefresh: (ExploreSource) -> Unit,
    onOpenStream: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDetail: (ExploreSource, ExploreDetailType, String) -> Unit,
    onPlayExploreQueue: (List<ExploreTrack>, Int) -> Unit,
    onDownloadExploreTrack: (ExploreTrack) -> Unit,
    onCancelDownload: (String) -> Unit
) {
    LaunchedEffect(selectedSource) {
        onEnsureLoaded(selectedSource)
    }

    var expandTrendingSongs by rememberSaveable(selectedSource) { mutableStateOf(false) }
    val localSaved = remember(allLocalTracks) { allLocalTracks.filter { it.isSavedLocally } }
    val listState = rememberLazyListState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg)
    ) {
        // Top Bar: Explore title (left) + Compact Stream button (right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MizzSpacing.md, bottom = MizzSpacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Explore", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "${selectedSource.label} · Keyless Discovery",
                    style = MizzTextStyles.TabularSmall
                )
            }

            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(OledColors.Surface2)
                    .border(1.dp, OledColors.Hairline, RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenStream)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = "Open Stream",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Stream",
                    style = MaterialTheme.typography.labelMedium,
                    color = OledColors.TextPrimary
                )
            }
        }

        // Source Switcher: YouTube Music | Spotify
        ExploreSourceSwitcher(
            selected = selectedSource,
            onSelect = onSelectSource
        )

        Spacer(modifier = Modifier.height(MizzSpacing.sm))

        // Search entry bar strictly matching LibraryScreen's 42.dp height and clean "Search" placeholder
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(OledColors.Surface2)
                .border(1.dp, OledColors.Hairline, RoundedCornerShape(10.dp))
                .clickable(onClick = onOpenSearch)
                .padding(horizontal = MizzSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "Search",
                tint = OledColors.TextMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(MizzSpacing.sm))
            Text(
                text = "Search",
                style = MaterialTheme.typography.bodyMedium,
                color = OledColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(MizzSpacing.md))

        PullToRefreshBox(
            isRefreshing = homeState.isRefreshing,
            onRefresh = { onRefresh(selectedSource) },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val feed = homeState.feed
            when {
                homeState.isLoading && feed == null -> {
                    ExploreHomeSkeleton()
                }

                feed == null || feed.isEmpty -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ExploreOfflineStateCard(
                            message = homeState.errorMessage
                                ?: "Unable to load ${selectedSource.label} discovery feed right now.",
                            onRetry = { onRefresh(selectedSource) }
                        )
                    }
                }

                else -> {
                    val visibleSongs = if (expandTrendingSongs) {
                        feed.trendingSongs
                    } else {
                        feed.trendingSongs.take(10)
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(top = 0.dp, bottom = 128.dp)
                    ) {
                        // 1. Top Trending Songs (with See All / Show Less toggle for full 25–35+ chart)
                        if (feed.trendingSongs.isNotEmpty()) {
                            item(key = "hdr_trending_songs") {
                                OledSectionHeader(
                                    title = "Top Trending Songs",
                                    trailing = if (feed.trendingSongs.size > 10) {
                                        {
                                            Text(
                                                text = if (expandTrendingSongs) "Show less" else "See all (${feed.trendingSongs.size})",
                                                style = MizzTextStyles.TabularSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { expandTrendingSongs = !expandTrendingSongs }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    } else null
                                )
                            }

                            itemsIndexed(
                                items = visibleSongs,
                                key = { idx, tr -> "trend_${tr.source}_${tr.id}_$idx" }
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
                                    showRank = true,
                                    onPlayClick = { onPlayExploreQueue(feed.trendingSongs, idx) },
                                    onDownloadClick = { onDownloadExploreTrack(track) },
                                    onCancelDownloadClick = onCancelDownload
                                )
                            }
                        }

                        // 2. Trending Playlists / Global & Viral Charts Carousel
                        if (feed.trendingPlaylists.isNotEmpty()) {
                            item(key = "hdr_trending_playlists") {
                                Spacer(modifier = Modifier.height(MizzSpacing.sm))
                                OledSectionHeader(
                                    title = if (selectedSource == ExploreSource.SPOTIFY) {
                                        "Global & Viral Charts"
                                    } else {
                                        "Trending Playlists"
                                    }
                                )
                            }
                            item(key = "row_trending_playlists") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(end = 8.dp)
                                ) {
                                    items(
                                        items = feed.trendingPlaylists,
                                        key = { pl -> "pl_${pl.source}_${pl.id}" }
                                    ) { playlist: ExploreCollection ->
                                        ExploreCollectionCard(
                                            collection = playlist,
                                            onClick = {
                                                onOpenDetail(playlist.source, ExploreDetailType.PLAYLIST, playlist.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // 3. New & Top Albums Carousel
                        if (feed.newAndTopAlbums.isNotEmpty()) {
                            item(key = "hdr_new_albums") {
                                Spacer(modifier = Modifier.height(MizzSpacing.sm))
                                OledSectionHeader(title = "New & Top Albums")
                            }
                            item(key = "row_new_albums") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(end = 8.dp)
                                ) {
                                    items(
                                        items = feed.newAndTopAlbums,
                                        key = { alb -> "alb_${alb.source}_${alb.id}" }
                                    ) { album: ExploreCollection ->
                                        ExploreCollectionCard(
                                            collection = album,
                                            onClick = {
                                                onOpenDetail(album.source, ExploreDetailType.ALBUM, album.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // 4. Extra Curated Genre / Mood / More Releases Shelves
                        feed.extraShelves.forEach { shelf ->
                            if (shelf.collections.isNotEmpty()) {
                                item(key = "hdr_shelf_${shelf.id}") {
                                    Spacer(modifier = Modifier.height(MizzSpacing.sm))
                                    OledSectionHeader(title = shelf.title)
                                }
                                item(key = "row_shelf_${shelf.id}") {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        contentPadding = PaddingValues(end = 8.dp)
                                    ) {
                                        items(
                                            items = shelf.collections,
                                            key = { c -> "${shelf.id}_${c.source}_${c.id}" }
                                        ) { item: ExploreCollection ->
                                            ExploreCollectionCard(
                                                collection = item,
                                                onClick = { onOpenDetail(item.source, item.type, item.id) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 5. Popular Artists Carousel
                        if (feed.featuredArtists.isNotEmpty()) {
                            item(key = "hdr_featured_artists") {
                                Spacer(modifier = Modifier.height(MizzSpacing.sm))
                                OledSectionHeader(title = "Popular Artists")
                            }
                            item(key = "row_featured_artists") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    contentPadding = PaddingValues(end = 8.dp)
                                ) {
                                    items(
                                        items = feed.featuredArtists,
                                        key = { ar -> "ar_${ar.source}_${ar.id}" }
                                    ) { artist: ExploreArtistSummary ->
                                        Column(
                                            modifier = Modifier
                                                .width(92.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    onOpenDetail(artist.source, ExploreDetailType.ARTIST, artist.id)
                                                }
                                                .padding(vertical = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            ArtworkImage(
                                                artworkUri = artist.artworkUrl,
                                                contentDescription = artist.name,
                                                modifier = Modifier
                                                    .size(78.dp)
                                                    .clip(CircleShape)
                                                    .border(1.dp, OledColors.Hairline, CircleShape),
                                                cornerRadius = 39.dp
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = artist.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = OledColors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center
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
    }
}
