package com.mizz.player.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.library.model.Playlist
import com.mizz.player.ui.MainViewModel
import com.mizz.player.ui.components.DownloadQueueStatusBar
import com.mizz.player.ui.components.FineVolumeSheet
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.components.PeqAndProfileSheet
import com.mizz.player.ui.components.QueueSheet
import com.mizz.player.ui.components.SignalPathInspectorSheet
import com.mizz.player.ui.components.SleepTimerSheet
import com.mizz.player.ui.explore.ExploreDetailScreen
import com.mizz.player.ui.explore.ExploreDetailUiState
import com.mizz.player.ui.explore.ExploreHomeScreen
import com.mizz.player.ui.explore.ExploreHomeUiState
import com.mizz.player.ui.explore.ExploreSearchScreen
import com.mizz.player.ui.explore.ExploreViewModel
import com.mizz.player.ui.library.LibraryScreen
import com.mizz.player.ui.player.NowPlayingScreen
import com.mizz.player.ui.player.PersistentMiniPlayer
import com.mizz.player.ui.playlists.PlaylistsScreen
import com.mizz.player.ui.settings.SettingsScreen
import com.mizz.player.ui.settings.UiCustomizationScreen
import com.mizz.player.ui.stream.StreamScreen
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.MizzTheme
import com.mizz.player.ui.theme.OledColors
import java.net.URLDecoder
import java.net.URLEncoder

private enum class TopTab(val label: String, val icon: ImageVector) {
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    EXPLORE("Explore", Icons.Rounded.Explore),
    PLAYLISTS("Playlists", Icons.AutoMirrored.Rounded.PlaylistPlay),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

private const val ROUTE_EXPLORE_HOME = "explore_home"
private const val ROUTE_EXPLORE_SEARCH = "explore_search"
private const val ROUTE_EXPLORE_STREAM = "explore_stream"
private const val ROUTE_EXPLORE_DETAIL = "explore_detail/{source}/{type}/{id}"

private fun buildExploreDetailRoute(source: ExploreSource, type: ExploreDetailType, id: String): String {
    val encodedId = URLEncoder.encode(id, "UTF-8")
    return "explore_detail/${source.name}/${type.routeSegment}/$encodedId"
}

@Composable
fun MizzAppShell(
    viewModel: MainViewModel,
    onRequestStandardPermissions: () -> Unit,
    onPickSafFolder: () -> Unit,
    onPickPlaylistCover: (Playlist) -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val dspState by viewModel.dspState.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val folders by viewModel.folderNodes.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val musicFolders by viewModel.musicFolders.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val refreshingPlaylistIds by viewModel.refreshingPlaylistIds.collectAsStateWithLifecycle()
    val viewMode by viewModel.libraryViewMode.collectAsStateWithLifecycle()
    val librarySection by viewModel.librarySection.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val codecFilter by viewModel.codecFilter.collectAsStateWithLifecycle()
    val sortOption by viewModel.sortOption.collectAsStateWithLifecycle()
    val sortHighFirst by viewModel.sortHighFirst.collectAsStateWithLifecycle()
    val playlistSearchQuery by viewModel.playlistSearchQuery.collectAsStateWithLifecycle()
    val playlistSourceFilter by viewModel.playlistSourceFilter.collectAsStateWithLifecycle()
    val playlistSortOption by viewModel.playlistSortOption.collectAsStateWithLifecycle()
    val playlistSortHighFirst by viewModel.playlistSortHighFirst.collectAsStateWithLifecycle()
    val streamLogs by viewModel.streamLogs.collectAsStateWithLifecycle()
    val loadedYouTubePlaylist by viewModel.loadedYouTubePlaylist.collectAsStateWithLifecycle()
    val downloadQueueState by viewModel.downloadQueueState.collectAsStateWithLifecycle()
    val isStreamLoading by viewModel.isStreamLoading.collectAsStateWithLifecycle()
    val openPlayerSignal by viewModel.openPlayerSignal.collectAsStateWithLifecycle()

    val exploreViewModel: ExploreViewModel = hiltViewModel()
    val exploreSource by exploreViewModel.selectedSource.collectAsStateWithLifecycle()
    val exploreHomeStates by exploreViewModel.homeStates.collectAsStateWithLifecycle()
    val exploreSearchState by exploreViewModel.searchState.collectAsStateWithLifecycle()
    val exploreRecentSearches by exploreViewModel.recentSearches.collectAsStateWithLifecycle()
    val exploreDetailStates by exploreViewModel.detailStates.collectAsStateWithLifecycle()
    val spotifyToYtmMap by exploreViewModel.spotifyToYtmVideoMap.collectAsStateWithLifecycle()

    val exploreNavController = rememberNavController()
    val exploreNavEntry by exploreNavController.currentBackStackEntryAsState()
    val isExploreAtRoot = exploreNavEntry?.destination?.route == null ||
        exploreNavEntry?.destination?.route == ROUTE_EXPLORE_HOME

    var activeTab by remember { mutableStateOf(TopTab.LIBRARY) }
    var activePlaylistId by remember { mutableStateOf<String?>(null) }
    var showUiCustomization by remember { mutableStateOf(false) }
    var isNowPlayingExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(openPlayerSignal) {
        if (openPlayerSignal > 0L) {
            isNowPlayingExpanded = true
        }
    }

    var showSignalPathSheet by remember { mutableStateOf(false) }
    var showFineVolumeSheet by remember { mutableStateOf(false) }
    var showPeqSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showAddCurrentToPlaylistDialog by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(playbackState.statusNotice) {
        val msg = playbackState.statusNotice
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusNotice()
        }
    }

    // If strict offline mode hides Explore tab, seamlessly move back to Library
    LaunchedEffect(preferences.zeroNetworkOfflineMode) {
        if (preferences.zeroNetworkOfflineMode && activeTab == TopTab.EXPLORE) {
            activeTab = TopTab.LIBRARY
        }
    }

    // Complete deterministic Android System Back navigation hierarchy:
    // 1. Sub-screens (Library drilldown, Explore NavHost sub-routes, Playlist Detail, UI Customization) pop first
    // 2. Non-home top tabs return cleanly to Library instead of exiting the app
    // 3. Expanded Now Playing collapses cleanly back to the active screen
    // 4. Only exits the app when on top-level Library root with nothing expanded
    BackHandler(
        enabled = activeTab != TopTab.LIBRARY &&
            !showUiCustomization &&
            activePlaylistId == null &&
            !(activeTab == TopTab.EXPLORE && !isExploreAtRoot) &&
            !isNowPlayingExpanded
    ) {
        activeTab = TopTab.LIBRARY
    }

    BackHandler(enabled = isNowPlayingExpanded) {
        isNowPlayingExpanded = false
    }

    MizzTheme(
        accentPreset = preferences.accentPreset,
        pureOledBlack = preferences.pureOledBlack
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                // Active Tab Viewport
                Box(modifier = Modifier.weight(1f)) {
                    when (activeTab) {
                        TopTab.LIBRARY -> LibraryScreen(
                            tracks = tracks,
                            folders = folders,
                            playlists = playlists,
                            currentTrackId = playbackState.currentTrack?.id,
                            section = librarySection,
                            viewMode = viewMode,
                            searchQuery = searchQuery,
                            codecFilter = codecFilter,
                            sortOption = sortOption,
                            sortHighFirst = sortHighFirst,
                            isScanning = isScanning,
                            listDensity = preferences.listDensity,
                            onSectionChange = viewModel::setLibrarySection,
                            onViewModeChange = viewModel::setLibraryViewMode,
                            onSearchChange = viewModel::setSearchQuery,
                            onCodecFilterChange = viewModel::setCodecFilter,
                            onSortOptionChange = viewModel::setLibrarySortOption,
                            onFlipSortOrder = viewModel::flipLibrarySortOrder,
                            onRescan = viewModel::rescanLibrary,
                            onPickSafFolder = onPickSafFolder,
                            onPlayQueue = { q, idx -> viewModel.playQueue(q, idx) },
                            onEditTrackTags = viewModel::editTrackTags,
                            onDeleteTrack = viewModel::deleteTrack,
                            onAddTrackToPlaylist = viewModel::addTrackToPlaylist
                        )

                        TopTab.PLAYLISTS -> PlaylistsScreen(
                            playlists = playlists,
                            allTracks = tracks,
                            downloadQueueState = downloadQueueState,
                            refreshingPlaylistIds = refreshingPlaylistIds,
                            currentTrackId = playbackState.currentTrack?.id,
                            activePlaylistId = activePlaylistId,
                            searchQuery = playlistSearchQuery,
                            sourceFilter = playlistSourceFilter,
                            sortOption = playlistSortOption,
                            sortHighFirst = playlistSortHighFirst,
                            onSearchChange = viewModel::setPlaylistSearchQuery,
                            onSourceFilterChange = viewModel::setPlaylistSourceFilter,
                            onSortOptionChange = viewModel::setPlaylistSortOption,
                            onFlipSortOrder = viewModel::flipPlaylistSortOrder,
                            onSelectPlaylist = { activePlaylistId = it },
                            resolveTracks = viewModel::resolvePlaylistTracks,
                            countSavedYouTubeTracks = viewModel::countSavedYouTubeTracks,
                            onCreatePlaylist = viewModel::createPlaylist,
                            onRenamePlaylist = viewModel::renamePlaylist,
                            onDeletePlaylist = viewModel::deletePlaylist,
                            onRefreshYouTubePlaylist = viewModel::refreshYouTubePlaylist,
                            onPickCoverForPlaylist = onPickPlaylistCover,
                            onRemoveCoverForPlaylist = viewModel::removePlaylistCustomCover,
                            onReorderTrack = viewModel::reorderPlaylistTrack,
                            onRemoveTrack = viewModel::removeTrackFromPlaylist,
                            onPlayQueue = { q, idx -> viewModel.playQueue(q, idx) },
                            onDownloadTrack = viewModel::enqueueTrackDownload,
                            onCancelDownload = viewModel::cancelTrackDownload,
                            onDownloadAllPlaylistTracks = viewModel::enqueuePlaylistDownloadAll,
                            onCancelPlaylistDownloads = viewModel::cancelPlaylistDownloadAll
                        )

                        TopTab.EXPLORE -> NavHost(
                            navController = exploreNavController,
                            startDestination = ROUTE_EXPLORE_HOME,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable(ROUTE_EXPLORE_HOME) {
                                ExploreHomeScreen(
                                    selectedSource = exploreSource,
                                    homeState = exploreHomeStates[exploreSource] ?: ExploreHomeUiState(),
                                    allLocalTracks = tracks,
                                    spotifyToYtmMap = spotifyToYtmMap,
                                    downloadQueueState = downloadQueueState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    onSelectSource = exploreViewModel::selectSource,
                                    onEnsureLoaded = exploreViewModel::ensureHomeLoaded,
                                    onRefresh = exploreViewModel::refreshHome,
                                    onOpenStream = {
                                        exploreNavController.navigate(ROUTE_EXPLORE_STREAM) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenSearch = {
                                        exploreNavController.navigate(ROUTE_EXPLORE_SEARCH) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenDetail = { src, type, id ->
                                        exploreNavController.navigate(buildExploreDetailRoute(src, type, id))
                                    },
                                    onPlayExploreQueue = { q, idx ->
                                        viewModel.playExploreQueue(q, idx, spotifyToYtmMap)
                                    },
                                    onDownloadExploreTrack = { tr ->
                                        viewModel.enqueueExploreTrackDownload(tr, spotifyToYtmMap)
                                    },
                                    onCancelDownload = viewModel::cancelTrackDownload
                                )
                            }

                            composable(ROUTE_EXPLORE_SEARCH) {
                                ExploreSearchScreen(
                                    selectedSource = exploreSource,
                                    searchState = exploreSearchState,
                                    recentSearches = exploreRecentSearches,
                                    allLocalTracks = tracks,
                                    spotifyToYtmMap = spotifyToYtmMap,
                                    downloadQueueState = downloadQueueState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    onBack = { exploreNavController.popBackStack() },
                                    onSelectSource = exploreViewModel::selectSource,
                                    onQueryChange = exploreViewModel::onSearchQueryChange,
                                    onCategoryChange = exploreViewModel::onSearchCategoryChange,
                                    onSubmitSearch = exploreViewModel::submitSearch,
                                    onRemoveHistoryItem = exploreViewModel::removeSearchHistory,
                                    onClearHistory = exploreViewModel::clearSearchHistory,
                                    onOpenDetail = { src, type, id ->
                                        exploreNavController.navigate(buildExploreDetailRoute(src, type, id))
                                    },
                                    onPlayExploreQueue = { q, idx ->
                                        viewModel.playExploreQueue(q, idx, spotifyToYtmMap)
                                    },
                                    onDownloadExploreTrack = { tr ->
                                        viewModel.enqueueExploreTrackDownload(tr, spotifyToYtmMap)
                                    },
                                    onCancelDownload = viewModel::cancelTrackDownload
                                )
                            }

                            composable(ROUTE_EXPLORE_STREAM) {
                                StreamScreen(
                                    logs = streamLogs,
                                    loadedPlaylist = loadedYouTubePlaylist,
                                    allLocalTracks = tracks,
                                    spotifyToYtmMap = spotifyToYtmMap,
                                    downloadQueueState = downloadQueueState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    isLoading = isStreamLoading,
                                    onStartStream = viewModel::requestNetworkStream,
                                    onClearLogs = viewModel::clearStreamLogs,
                                    onPlayQueue = { q, idx -> viewModel.playQueue(q, idx) },
                                    onReorderLoadedPlaylist = viewModel::reorderLoadedYouTubePlaylist,
                                    onSaveReferencePlaylist = viewModel::saveLoadedYouTubePlaylistReference,
                                    onDismissLoadedPlaylist = viewModel::clearLoadedYouTubePlaylist,
                                    onDownloadTrack = viewModel::enqueueTrackDownload,
                                    onCancelDownload = viewModel::cancelTrackDownload,
                                    onDownloadAllPlaylistTracks = viewModel::enqueuePlaylistDownloadAll,
                                    onCancelPlaylistDownloads = viewModel::cancelPlaylistDownloadAll,
                                    onBack = { exploreNavController.popBackStack() }
                                )
                            }

                            composable(
                                route = ROUTE_EXPLORE_DETAIL,
                                arguments = listOf(
                                    navArgument("source") { type = NavType.StringType },
                                    navArgument("type") { type = NavType.StringType },
                                    navArgument("id") { type = NavType.StringType }
                                )
                            ) { backStackEntry ->
                                val srcArg = backStackEntry.arguments?.getString("source")
                                val typeArg = backStackEntry.arguments?.getString("type")
                                val rawIdArg = backStackEntry.arguments?.getString("id").orEmpty()
                                val src = runCatching { ExploreSource.valueOf(srcArg.orEmpty()) }
                                    .getOrDefault(ExploreSource.YTM)
                                val detailType = ExploreDetailType.fromRoute(typeArg)
                                val decodedId = runCatching { URLDecoder.decode(rawIdArg, "UTF-8") }
                                    .getOrDefault(rawIdArg)
                                val detailKey = exploreViewModel.detailKey(src, detailType, decodedId)

                                ExploreDetailScreen(
                                    source = src,
                                    type = detailType,
                                    id = decodedId,
                                    detailState = exploreDetailStates[detailKey] ?: ExploreDetailUiState(),
                                    allLocalTracks = tracks,
                                    spotifyToYtmMap = spotifyToYtmMap,
                                    downloadQueueState = downloadQueueState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    onEnsureLoaded = { exploreViewModel.loadDetail(src, detailType, decodedId) },
                                    onRetry = {
                                        exploreViewModel.loadDetail(src, detailType, decodedId, forceRefresh = true)
                                    },
                                    onBack = { exploreNavController.popBackStack() },
                                    onOpenNestedDetail = { nextSrc, nextType, nextId ->
                                        exploreNavController.navigate(buildExploreDetailRoute(nextSrc, nextType, nextId))
                                    },
                                    onPlayExploreQueue = { q, idx ->
                                        viewModel.playExploreQueue(q, idx, spotifyToYtmMap)
                                    },
                                    onSaveReference = { page ->
                                        viewModel.saveExploreDetailAsReferencePlaylist(page, spotifyToYtmMap)
                                    },
                                    onDownloadExploreTrack = { tr ->
                                        viewModel.enqueueExploreTrackDownload(tr, spotifyToYtmMap)
                                    },
                                    onCancelDownload = viewModel::cancelTrackDownload,
                                    onDownloadAllUnsaved = viewModel::enqueuePlaylistDownloadAll,
                                    onCancelDownloadAll = viewModel::cancelPlaylistDownloadAll
                                )
                            }
                        }

                        TopTab.SETTINGS -> {
                            if (showUiCustomization) {
                                UiCustomizationScreen(
                                    preferences = preferences,
                                    onUpdatePreferences = viewModel::updatePreferences,
                                    onResetToDefaults = viewModel::resetUiCustomizationDefaults,
                                    onBack = { showUiCustomization = false }
                                )
                            } else {
                                SettingsScreen(
                                    preferences = preferences,
                                    volumeState = playbackState.volume,
                                    dspState = dspState,
                                    musicFolders = musicFolders,
                                    nativeEngineInfo = playbackState.nativeEngineInfo,
                                    onUpdatePreferences = viewModel::updatePreferences,
                                    onUpdateVolumeSafety = viewModel::updateVolumeSafety,
                                    onToggleBitPerfect = viewModel::setBitPerfectMode,
                                    onSetDitherMode = viewModel::setDitherMode,
                                    onSetReplayGainMode = viewModel::setReplayGainMode,
                                    onSetCrossfeed = { enabled -> viewModel.setCrossfeed(enabled) },
                                    onSetLookaheadLimiter = viewModel::setLookaheadLimiter,
                                    onOpenPeqSheet = { showPeqSheet = true },
                                    onOpenUiCustomization = { showUiCustomization = true },
                                    onResetAudioEngineDefaults = viewModel::resetAudioEngineAndSafetyDefaults,
                                    onResetAllDspDefaults = viewModel::resetAllDspToDefaults,
                                    onRequestStandardPermissions = onRequestStandardPermissions,
                                    onAddSafFolder = onPickSafFolder,
                                    onRemoveSafFolder = viewModel::removeSafFolder,
                                    onRescanLibrary = viewModel::rescanLibrary
                                )
                            }
                        }
                    }

                    // Compact Download Queue Pill + Persistent Mini-Player floating cleanly above bottom nav
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = MizzSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DownloadQueueStatusBar(
                            state = downloadQueueState,
                            onCancelAll = viewModel::cancelAllDownloads
                        )
                        PersistentMiniPlayer(
                            playbackState = playbackState,
                            preferences = preferences,
                            onExpand = { isNowPlayingExpanded = true },
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext
                        )
                    }
                }

                // Clean Bottom Navigation Dock (Max 4 Tabs)
                OledHairlineDivider()
                val visibleTabs = if (preferences.zeroNetworkOfflineMode) {
                    listOf(TopTab.LIBRARY, TopTab.PLAYLISTS, TopTab.SETTINGS)
                } else {
                    TopTab.entries
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OledColors.Surface1)
                        .navigationBarsPadding()
                        .padding(horizontal = MizzSpacing.sm, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    visibleTabs.forEach { tab ->
                        val selected = tab == activeTab
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (tab != TopTab.SETTINGS) showUiCustomization = false
                                    if (tab == TopTab.PLAYLISTS && activeTab == TopTab.PLAYLISTS) {
                                        activePlaylistId = null
                                    }
                                    if (tab == TopTab.EXPLORE && activeTab == TopTab.EXPLORE) {
                                        exploreNavController.popBackStack(ROUTE_EXPLORE_HOME, inclusive = false)
                                    }
                                    activeTab = tab
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextMuted,
                                modifier = Modifier.size(21.dp)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else OledColors.TextMuted
                            )
                        }
                    }
                }
            }

            // Spring-Expandable Distraction-Free Now Playing Overlay
            AnimatedVisibility(
                visible = isNowPlayingExpanded,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = spring(
                        dampingRatio = 0.92f,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            ) {
                NowPlayingScreen(
                    playbackState = playbackState,
                    dspState = dspState,
                    preferences = preferences,
                    downloadQueueState = downloadQueueState,
                    allLocalTracks = tracks,
                    onCollapse = { isNowPlayingExpanded = false },
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSkipNext = viewModel::skipNext,
                    onSkipPrevious = viewModel::skipPrevious,
                    onSeekTo = viewModel::seekTo,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onCycleRepeat = viewModel::cycleRepeatMode,
                    onSetAbPointA = viewModel::setAbLoopPointA,
                    onSetAbPointB = viewModel::setAbLoopPointB,
                    onClearAbLoop = viewModel::clearAbLoop,
                    onOpenSignalPath = { showSignalPathSheet = true },
                    onOpenQueue = { showQueueSheet = true },
                    onOpenPeq = { showPeqSheet = true },
                    onOpenFineVolume = { showFineVolumeSheet = true },
                    onOpenSleepTimer = { showSleepTimerSheet = true },
                    onAddCurrentToPlaylist = { showAddCurrentToPlaylistDialog = true },
                    onDownloadTrack = viewModel::enqueueTrackDownload,
                    onCancelDownload = viewModel::cancelTrackDownload
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 84.dp)
            )
        }

        // Pro-Audio Modal Bottom Sheets
        if (showSignalPathSheet) {
            SignalPathInspectorSheet(
                signalPath = playbackState.signalPath,
                bitPerfectEnabled = dspState.bitPerfectMode,
                onToggleBitPerfect = viewModel::setBitPerfectMode,
                onDismiss = { showSignalPathSheet = false }
            )
        }

        if (showFineVolumeSheet) {
            FineVolumeSheet(
                volume = playbackState.volume,
                balanceDb = dspState.activeIemProfile.balanceDb,
                hapticsEnabled = preferences.hapticsEnabled,
                onVolumeStepChange = viewModel::setFineVolumeStep,
                onBalanceChange = viewModel::setBalanceDb,
                onDismiss = { showFineVolumeSheet = false }
            )
        }

        if (showPeqSheet) {
            PeqAndProfileSheet(
                dspState = dspState,
                onToggleBitPerfect = viewModel::setBitPerfectMode,
                onToggleEqualizer = viewModel::setEqualizerEnabled,
                onSelectIemProfile = viewModel::selectIemProfile,
                onCreateCustomProfile = viewModel::createCustomPeqProfile,
                onDeleteCustomProfile = viewModel::deleteCustomPeqProfile,
                onUpdateBand = viewModel::updatePeqBand,
                onAddBand = viewModel::addPeqBand,
                onRemoveBand = viewModel::removePeqBand,
                onResetEqualizer = viewModel::resetActiveEqualizerToFlat,
                onImportAutoEq = viewModel::importAutoEq,
                onApplyAudioModPreset = viewModel::applyAudioModPreset,
                onUpdateAudioModParams = viewModel::updateAudioModParameters,
                onSelectReverbRoom = viewModel::setAudioModReverbRoom,
                onDismiss = { showPeqSheet = false }
            )
        }

        if (showSleepTimerSheet) {
            SleepTimerSheet(
                remainingSeconds = playbackState.sleepTimer.remainingSeconds,
                onSelectMinutes = viewModel::setSleepTimerMinutes,
                onDismiss = { showSleepTimerSheet = false }
            )
        }

        if (showQueueSheet) {
            QueueSheet(
                queue = playbackState.queue,
                currentIndex = playbackState.currentIndex,
                onSelectIndex = { idx -> viewModel.playQueue(playbackState.queue, idx) },
                onDismiss = { showQueueSheet = false }
            )
        }

        if (showAddCurrentToPlaylistDialog) {
            val current = playbackState.currentTrack
            val localPlaylists = playlists.filter { !it.isYouTubeReference }
            AlertDialog(
                onDismissRequest = { showAddCurrentToPlaylistDialog = false },
                containerColor = OledColors.Surface2,
                title = { Text("Add to Playlist") },
                text = {
                    if (current == null || localPlaylists.isEmpty()) {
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
                                            viewModel.addTrackToPlaylist(pl, current.id)
                                            showAddCurrentToPlaylistDialog = false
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
                    TextButton(onClick = { showAddCurrentToPlaylistDialog = false }) { Text("Close") }
                }
            )
        }
    }
}
