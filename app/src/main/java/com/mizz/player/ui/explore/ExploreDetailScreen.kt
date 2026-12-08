package com.mizz.player.ui.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mizz.player.audio.explore.ExploreDetailPage
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.audio.explore.ExploreTrack
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.findMatchingLocalTrack
import com.mizz.player.ui.components.ArtworkImage
import com.mizz.player.ui.components.OledSectionHeader
import com.mizz.player.ui.components.SubScreenTopBar
import com.mizz.player.ui.components.TrackDownloadButton
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors

/**
 * Album, Playlist, and Artist Detail Screen pushed cleanly onto the Explore NavHost back stack:
 * - Borderless top-left Back arrow (`SubScreenTopBar`)
 * - Hero header with reactive local count (`X tracks · Y saved locally`)
 * - Play All, Save Reference (into Playlists tab), and Download All (unsaved tracks only, with cancel)
 * - Supports Artist -> Album nested detail navigation
 */
@Composable
fun ExploreDetailScreen(
    source: ExploreSource,
    type: ExploreDetailType,
    id: String,
    detailState: ExploreDetailUiState,
    allLocalTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String>,
    downloadQueueState: DownloadQueueUiState,
    currentTrackId: String?,
    onEnsureLoaded: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenNestedDetail: (ExploreSource, ExploreDetailType, String) -> Unit,
    onPlayExploreQueue: (List<ExploreTrack>, Int) -> Unit,
    onSaveReference: (ExploreDetailPage) -> Unit,
    onDownloadExploreTrack: (ExploreTrack) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownloadAllUnsaved: (String, List<AudioTrack>) -> Unit,
    onCancelDownloadAll: (String, List<AudioTrack>) -> Unit
) {
    LaunchedEffect(source, type, id) {
        onEnsureLoaded()
    }

    val localSaved = remember(allLocalTracks) { allLocalTracks.filter { it.isSavedLocally } }
    val listState = rememberLazyListState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = MizzSpacing.lg)
    ) {
        val page = detailState.page
        SubScreenTopBar(
            title = page?.title ?: type.label,
            subtitle = null,
            onBack = onBack
        )

        when {
            detailState.isLoading && page == null -> {
                ExploreHomeSkeleton()
            }

            page == null -> {
                ExploreOfflineStateCard(
                    message = detailState.errorMessage ?: "Unable to load ${type.label.lowercase()} details.",
                    onRetry = onRetry
                )
            }

            else -> {
                val resolvedAudioTracks = remember(page.tracks, localSaved, spotifyToYtmMap) {
                    page.tracks.map { tr ->
                        val cachedYt = tr.spotifyTrackId?.let { spotifyToYtmMap[it] }
                        val cand = tr.toAudioTrack(cachedYtmVideoId = cachedYt)
                        findMatchingLocalTrack(cand, localSaved, spotifyToYtmMap) ?: cand
                    }
                }
                val savedLocalCount = remember(resolvedAudioTracks) {
                    resolvedAudioTracks.count { it.isSavedLocally }
                }
                val unsavedAudioTracks = remember(resolvedAudioTracks) {
                    resolvedAudioTracks.filter { !it.isSavedLocally }
                }
                val unsavedKeys = remember(unsavedAudioTracks) {
                    unsavedAudioTracks.map { canonicalDownloadKey(it) }
                }
                val batchOwnerId = "exp_${source.name}_${type.routeSegment}_$id"
                val isBatchDownloading = downloadQueueState.isBatchActiveForOwner(batchOwnerId, unsavedKeys)
                val batchProgress = if (isBatchDownloading) {
                    downloadQueueState.progressForOwnerBatch(batchOwnerId, unsavedKeys)
                } else -1f

                // Hero Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = MizzSpacing.xs, bottom = MizzSpacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArtworkImage(
                        artworkUri = page.artworkUrl,
                        contentDescription = page.title,
                        modifier = Modifier
                            .size(84.dp)
                            .then(if (type == ExploreDetailType.ARTIST) Modifier.clip(CircleShape) else Modifier),
                        cornerRadius = if (type == ExploreDetailType.ARTIST) 42.dp else 12.dp
                    )
                    Spacer(modifier = Modifier.width(MizzSpacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${source.label} · ${type.label}",
                            style = MizzTextStyles.SectionOverline
                        )
                        if (page.subtitle.isNotBlank()) {
                            Text(
                                text = page.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = OledColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (page.tracks.isNotEmpty()) {
                            Text(
                                text = "${page.tracks.size} tracks · $savedLocalCount saved locally",
                                style = MizzTextStyles.TabularSmall,
                                color = if (savedLocalCount > 0) MaterialTheme.colorScheme.primary else OledColors.TextMuted
                            )
                        }
                        Spacer(modifier = Modifier.height(MizzSpacing.sm))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(MizzSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (page.tracks.isNotEmpty()) onPlayExploreQueue(page.tracks, 0)
                                },
                                enabled = page.tracks.isNotEmpty(),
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

                            if (type != ExploreDetailType.ARTIST && page.tracks.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { onSaveReference(page) },
                                    modifier = Modifier.height(36.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                ) {
                                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Save", style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            if (unsavedAudioTracks.isNotEmpty()) {
                                TrackDownloadButton(
                                    isDownloaded = false,
                                    isDownloadingOrQueued = isBatchDownloading,
                                    progress = batchProgress,
                                    onStartDownload = { onDownloadAllUnsaved(batchOwnerId, unsavedAudioTracks) },
                                    onCancelDownload = { onCancelDownloadAll(batchOwnerId, resolvedAudioTracks) },
                                    buttonSize = 36.dp,
                                    iconSize = 18.dp,
                                    cornerRadius = 8.dp,
                                    surfaceColor = OledColors.Surface2
                                )
                            }
                        }
                    }
                }

                // Tracks + Artist Albums/Singles
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 0.dp, bottom = 128.dp)
                ) {
                    if (page.tracks.isNotEmpty()) {
                        if (type == ExploreDetailType.ARTIST) {
                            item(key = "det_hdr_top_songs") { OledSectionHeader(title = "Top Songs") }
                        }
                        itemsIndexed(
                            items = page.tracks,
                            key = { idx, tr -> "det_tr_${tr.id}_$idx" }
                        ) { idx, track ->
                            val resolved = resolvedAudioTracks[idx]
                            ExploreTrackRow(
                                track = track.copy(rank = if (type == ExploreDetailType.ALBUM) idx + 1 else track.rank),
                                resolvedAudioTrack = resolved,
                                downloadQueueState = downloadQueueState,
                                isCurrentPlaying = resolved.id == currentTrackId ||
                                    (resolved.youtubeVideoId != null && currentTrackId == "yt_${resolved.youtubeVideoId}"),
                                showRank = type == ExploreDetailType.ALBUM,
                                onPlayClick = { onPlayExploreQueue(page.tracks, idx) },
                                onDownloadClick = { onDownloadExploreTrack(track) },
                                onCancelDownloadClick = onCancelDownload
                            )
                        }
                    }

                    if (page.albums.isNotEmpty()) {
                        item(key = "det_hdr_albums") {
                            Spacer(modifier = Modifier.height(MizzSpacing.sm))
                            OledSectionHeader(title = "Albums")
                        }
                        item(key = "det_row_albums") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(page.albums, key = { "det_alb_${it.id}" }) { alb ->
                                    ExploreCollectionCard(
                                        collection = alb,
                                        onClick = { onOpenNestedDetail(alb.source, ExploreDetailType.ALBUM, alb.id) }
                                    )
                                }
                            }
                        }
                    }

                    if (page.singles.isNotEmpty()) {
                        item(key = "det_hdr_singles") {
                            Spacer(modifier = Modifier.height(MizzSpacing.sm))
                            OledSectionHeader(title = "Singles & EPs")
                        }
                        item(key = "det_row_singles") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(page.singles, key = { "det_sgl_${it.id}" }) { sgl ->
                                    ExploreCollectionCard(
                                        collection = sgl,
                                        onClick = { onOpenNestedDetail(sgl.source, ExploreDetailType.ALBUM, sgl.id) }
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
