package com.mizz.player.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mizz.player.audio.engine.AudioEngineRepository
import com.mizz.player.audio.explore.ExploreDetailPage
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreRepository
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.audio.explore.ExploreTrack
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.PlaybackUiState
import com.mizz.player.audio.model.StreamLogEntry
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.LoadedYouTubePlaylist
import com.mizz.player.audio.stream.TrackTagEditor
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.dsp.model.AudioModPreset
import com.mizz.player.dsp.model.DitherMode
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.PeqBand
import com.mizz.player.dsp.model.ReplayGainMode
import com.mizz.player.dsp.model.ResamplerPhase
import com.mizz.player.dsp.model.ReverbRoomPreset
import com.mizz.player.dsp.repository.DspRepository
import com.mizz.player.library.db.MusicFolderEntity
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.FolderNode
import com.mizz.player.library.model.LibrarySection
import com.mizz.player.library.model.LibrarySortOption
import com.mizz.player.library.model.LibraryViewMode
import com.mizz.player.library.model.Playlist
import com.mizz.player.library.model.PlaylistSortOption
import com.mizz.player.library.model.PlaylistSourceFilter
import com.mizz.player.library.model.TrackTagEditRequest
import com.mizz.player.library.model.countSavedYouTubeTracks as countSavedYtTracksHelper
import com.mizz.player.library.model.findMatchingLocalTrack
import com.mizz.player.library.model.resolveYouTubeReferenceTracks
import com.mizz.player.library.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    private val audioEngine: AudioEngineRepository,
    private val libraryRepository: LibraryRepository,
    private val exploreRepository: ExploreRepository,
    private val dspRepository: DspRepository,
    private val trackTagEditor: TrackTagEditor
) : ViewModel() {

    val playbackState: StateFlow<PlaybackUiState> = audioEngine.playbackState
    val preferences: StateFlow<AppPreferencesState> = audioEngine.preferences
    val dspState: StateFlow<DspChainState> = dspRepository.state
    val streamLogs: StateFlow<List<StreamLogEntry>> = audioEngine.streamLogs
    val loadedYouTubePlaylist: StateFlow<LoadedYouTubePlaylist?> = audioEngine.loadedYouTubePlaylist
    val downloadQueueState: StateFlow<DownloadQueueUiState> = audioEngine.downloadQueueState
    val isStreamLoading: StateFlow<Boolean> = audioEngine.isStreamLoading
    val openPlayerSignal: StateFlow<Long> = audioEngine.openPlayerSignal

    private val spotifyToYtmMap: StateFlow<Map<String, String>> = exploreRepository.spotifyToYtmVideoMap
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val tracks: StateFlow<List<AudioTrack>> = libraryRepository.tracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<Playlist>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folderNodes: StateFlow<List<FolderNode>> = libraryRepository.folderNodes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val musicFolders: StateFlow<List<MusicFolderEntity>> = libraryRepository.musicFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isScanning: StateFlow<Boolean> = libraryRepository.isScanning
    val libraryViewMode: StateFlow<LibraryViewMode> = libraryRepository.viewMode

    private val _refreshingPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    val refreshingPlaylistIds: StateFlow<Set<String>> = _refreshingPlaylistIds.asStateFlow()

    private val _librarySection = MutableStateFlow(LibrarySection.TRACKS)
    val librarySection: StateFlow<LibrarySection> = _librarySection.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _codecFilter = MutableStateFlow("ALL")
    val codecFilter: StateFlow<String> = _codecFilter.asStateFlow()

    val sortOption: StateFlow<LibrarySortOption> = preferences
        .map { LibrarySortOption.fromNameOrDefault(it.librarySortOption) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LibrarySortOption.TITLE)

    /**
     * `true`  = Arrow UP (↑): Highest / Largest / Longest / Newest / Z → A at index 0.
     * `false` = Arrow DOWN (↓): Lowest / Smallest / Shortest / Oldest / A → Z at index 0.
     */
    val sortHighFirst: StateFlow<Boolean> = preferences
        .map { it.librarySortHighFirst }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Playlists search, source filter & DataStore-persisted sort controls
    private val _playlistSearchQuery = MutableStateFlow("")
    val playlistSearchQuery: StateFlow<String> = _playlistSearchQuery.asStateFlow()

    private val _playlistSourceFilter = MutableStateFlow(PlaylistSourceFilter.ALL)
    val playlistSourceFilter: StateFlow<PlaylistSourceFilter> = _playlistSourceFilter.asStateFlow()

    val playlistSortOption: StateFlow<PlaylistSortOption> = preferences
        .map { PlaylistSortOption.fromNameOrDefault(it.playlistSortOption) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlaylistSortOption.LATEST)

    val playlistSortHighFirst: StateFlow<Boolean> = preferences
        .map { it.playlistSortHighFirst }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    init {
        rescanLibrary()
    }

    // Library controls
    fun setLibrarySection(section: LibrarySection) { _librarySection.value = section }
    fun setSearchQuery(query: String) { _searchQuery.value = query }
    fun setCodecFilter(codec: String) { _codecFilter.value = codec }
    fun setLibraryViewMode(mode: LibraryViewMode) = libraryRepository.setViewMode(mode)

    fun setLibrarySortOption(option: LibrarySortOption) {
        audioEngine.updatePreferences { cur ->
            val currentOption = LibrarySortOption.fromNameOrDefault(cur.librarySortOption)
            if (currentOption == option) {
                cur.copy(librarySortHighFirst = !cur.librarySortHighFirst)
            } else {
                cur.copy(
                    librarySortOption = option.name,
                    librarySortHighFirst = option.defaultHighFirst
                )
            }
        }
    }

    fun flipLibrarySortOrder() {
        audioEngine.updatePreferences { cur ->
            cur.copy(librarySortHighFirst = !cur.librarySortHighFirst)
        }
    }

    fun setPlaylistSearchQuery(query: String) { _playlistSearchQuery.value = query }
    fun setPlaylistSourceFilter(filter: PlaylistSourceFilter) { _playlistSourceFilter.value = filter }

    fun setPlaylistSortOption(option: PlaylistSortOption) {
        audioEngine.updatePreferences { cur ->
            val currentOption = PlaylistSortOption.fromNameOrDefault(cur.playlistSortOption)
            if (currentOption == option) {
                cur.copy(playlistSortHighFirst = !cur.playlistSortHighFirst)
            } else {
                cur.copy(
                    playlistSortOption = option.name,
                    playlistSortHighFirst = option.defaultHighFirst
                )
            }
        }
    }

    fun flipPlaylistSortOrder() {
        audioEngine.updatePreferences { cur ->
            cur.copy(playlistSortHighFirst = !cur.playlistSortHighFirst)
        }
    }

    fun rescanLibrary() {
        viewModelScope.launch { libraryRepository.scanDeviceLibrary() }
    }

    fun addSafFolder(treeUri: String, displayName: String) {
        viewModelScope.launch {
            libraryRepository.addSafFolder(treeUri, displayName)
            libraryRepository.scanDeviceLibrary()
        }
    }

    fun removeSafFolder(treeUri: String) {
        viewModelScope.launch { libraryRepository.removeSafFolder(treeUri) }
    }

    fun renameTrack(track: AudioTrack, newTitle: String) {
        viewModelScope.launch { libraryRepository.renameTrack(track, newTitle) }
    }

    fun editTrackTags(track: AudioTrack, request: TrackTagEditRequest) {
        viewModelScope.launch {
            val (updatedTrack, newCoverBytes) = libraryRepository.updateTrackTags(track, request)
            val writtenToDisk = trackTagEditor.writeTagsToFileIfPermitted(
                track = updatedTrack,
                coverBytesOverride = newCoverBytes,
                clearCover = request.clearCover
            )
            val msg = if (writtenToDisk) {
                "Updated tags & file for \"${updatedTrack.title}\""
            } else {
                "Updated tags for \"${updatedTrack.title}\""
            }
            audioEngine.syncEditedTrackMetadata(updatedTrack, msg)
        }
    }

    fun deleteTrack(track: AudioTrack) {
        viewModelScope.launch { libraryRepository.deleteTrack(track) }
    }

    // Playlist controls
    fun createPlaylist(name: String) {
        viewModelScope.launch { libraryRepository.createPlaylist(name) }
    }

    fun saveLoadedYouTubePlaylistReference(customName: String) {
        val loaded = loadedYouTubePlaylist.value ?: return
        val cleanName = customName.trim().ifBlank { loaded.title }
        viewModelScope.launch {
            libraryRepository.saveYouTubeReferencePlaylist(
                name = cleanName,
                listId = if (loaded.isSpotify) null else loaded.listId,
                sourceUrl = loaded.sourceUrl,
                tracks = loaded.tracks
            )
            val kind = if (loaded.isSpotify) "Spotify" else "YouTube"
            val msg = "Saved $kind reference \"$cleanName\" (${loaded.tracks.size} tracks)."
            audioEngine.appendStreamLog("OK", msg)
            audioEngine.postStatusNotice(msg)
        }
    }

    fun saveExploreDetailAsReferencePlaylist(
        page: ExploreDetailPage,
        spotifyToYtmMap: Map<String, String> = emptyMap()
    ) {
        if (page.tracks.isEmpty()) return
        val audioTracks = page.tracks.map { tr ->
            val cachedYt = tr.spotifyTrackId?.let { spotifyToYtmMap[it] }
            tr.toAudioTrack(cachedYtmVideoId = cachedYt)
        }
        val listId = if (page.source == ExploreSource.YTM) {
            page.id.removePrefix("VL")
        } else {
            null
        }
        viewModelScope.launch {
            libraryRepository.saveYouTubeReferencePlaylist(
                name = page.title,
                listId = listId,
                sourceUrl = page.sourceUrl.ifBlank { null },
                tracks = audioTracks
            )
            val msg = "Saved \"${page.title}\" (${audioTracks.size} tracks) to Playlists"
            audioEngine.appendStreamLog("OK", msg)
            audioEngine.postStatusNotice(msg)
        }
    }

    fun playExploreQueue(
        exploreTracks: List<ExploreTrack>,
        startIndex: Int,
        spotifyToYtmMap: Map<String, String> = emptyMap()
    ) {
        if (exploreTracks.isEmpty()) return
        val localSaved = tracks.value.filter { it.isSavedLocally }
        val resolvedQueue = exploreTracks.map { tr ->
            val cachedYt = tr.spotifyTrackId?.let { spotifyToYtmMap[it] }
            val candidate = tr.toAudioTrack(cachedYtmVideoId = cachedYt)
            findMatchingLocalTrack(candidate, localSaved, spotifyToYtmMap) ?: candidate
        }
        audioEngine.playQueue(resolvedQueue, startIndex.coerceIn(0, resolvedQueue.lastIndex))
    }

    fun enqueueExploreTrackDownload(
        exploreTrack: ExploreTrack,
        spotifyToYtmMap: Map<String, String> = emptyMap()
    ) {
        val cachedYt = exploreTrack.spotifyTrackId?.let { spotifyToYtmMap[it] }
        val audioTrack = exploreTrack.toAudioTrack(cachedYtmVideoId = cachedYt)
        audioEngine.enqueueTrackDownload(audioTrack, tracks.value)
    }

    fun deletePlaylist(playlist: Playlist) {
        viewModelScope.launch { libraryRepository.deletePlaylist(playlist) }
    }

    fun renamePlaylist(playlist: Playlist, newName: String) {
        viewModelScope.launch {
            libraryRepository.renamePlaylist(playlist, newName)
        }
    }

    fun setPlaylistCustomCover(playlist: Playlist, imageUri: Uri) {
        viewModelScope.launch {
            libraryRepository.setPlaylistCustomCover(playlist, imageUri)
        }
    }

    fun removePlaylistCustomCover(playlist: Playlist) {
        viewModelScope.launch {
            libraryRepository.removePlaylistCustomCover(playlist)
        }
    }

    fun countSavedYouTubeTracks(playlist: Playlist, allTracks: List<AudioTrack>): Int {
        if (!playlist.isYouTubeReference) return 0
        return countSavedYtTracksHelper(playlist.youtubeTracks, allTracks, spotifyToYtmMap.value)
    }

    /**
     * Re-checks a saved YouTube or Spotify Reference playlist against live data:
     * - Adds newly added songs and updates the live reference count cleanly.
     * - Never touches or deletes already-saved local files or Library entries.
     */
    fun refreshYouTubePlaylist(playlist: Playlist) {
        if (!playlist.isYouTubeReference) return
        if (playlist.id in _refreshingPlaylistIds.value) return
        val sourceUrl = playlist.sourceUrl.orEmpty()
        val isSpotifyRef = sourceUrl.contains("open.spotify.com", ignoreCase = true) ||
            sourceUrl.contains("deezer.com", ignoreCase = true)

        val fetchUrl = playlist.youtubeListId?.takeIf { it.isNotBlank() }
            ?.let { "https://www.youtube.com/playlist?list=$it" }
            ?: sourceUrl.takeIf { it.isNotBlank() }
            ?: run {
                audioEngine.postStatusNotice("Missing playlist link to recheck")
                return
            }

        viewModelScope.launch {
            _refreshingPlaylistIds.update { it + playlist.id }
            try {
                val freshTracks: List<AudioTrack>? = if (isSpotifyRef) {
                    val spMatch = Regex("open\\.spotify\\.com/(?:intl-[a-z]{2}/)?(playlist|album)/([a-zA-Z0-9]{22})")
                        .find(sourceUrl)
                    val dzMatch = Regex("deezer\\.com/(?:[a-z]{2}/)?(playlist|album)/(\\d+)")
                        .find(sourceUrl)
                    val page = when {
                        spMatch != null -> {
                            val type = if (spMatch.groupValues[1] == "album") ExploreDetailType.ALBUM else ExploreDetailType.PLAYLIST
                            exploreRepository.loadDetailPage(ExploreSource.SPOTIFY, type, "sp_${spMatch.groupValues[2]}", forceRefresh = true)
                        }
                        dzMatch != null -> {
                            val type = if (dzMatch.groupValues[1] == "album") ExploreDetailType.ALBUM else ExploreDetailType.PLAYLIST
                            exploreRepository.loadDetailPage(ExploreSource.SPOTIFY, type, "dz_${dzMatch.groupValues[2]}", forceRefresh = true)
                        }
                        else -> null
                    }
                    page?.tracks?.map { tr ->
                        tr.toAudioTrack(cachedYtmVideoId = tr.spotifyTrackId?.let { spotifyToYtmMap.value[it] })
                    }
                } else {
                    audioEngine.fetchLatestYouTubePlaylist(fetchUrl)?.tracks
                }

                if (freshTracks == null) {
                    if (!preferences.value.zeroNetworkOfflineMode) {
                        audioEngine.postStatusNotice("Couldn't recheck playlist — check connection")
                    }
                    return@launch
                }
                val latestPlaylist = playlists.value.firstOrNull { it.id == playlist.id } ?: playlist
                val summary = libraryRepository.syncYouTubeReferencePlaylist(
                    existing = latestPlaylist,
                    freshYouTubeTracks = freshTracks,
                    allLocalTracks = tracks.value
                )
                val notice = if (summary.addedCount == 0 && summary.removedCount == 0) {
                    "Up to date · ${summary.liveYouTubeCount} tracks · ${summary.savedLocalCount} saved locally"
                } else {
                    val delta = buildList {
                        if (summary.addedCount > 0) add("+${summary.addedCount} added")
                        if (summary.removedCount > 0) add("-${summary.removedCount} removed")
                    }.joinToString(", ")
                    "Playlist updated ($delta) · ${summary.liveYouTubeCount} tracks · ${summary.savedLocalCount} local"
                }
                audioEngine.appendStreamLog("OK", notice)
                audioEngine.postStatusNotice(notice)
            } finally {
                _refreshingPlaylistIds.update { it - playlist.id }
            }
        }
    }

    fun addTrackToPlaylist(playlist: Playlist, trackId: String) {
        viewModelScope.launch { libraryRepository.addTrackToPlaylist(playlist, trackId) }
    }

    fun reorderPlaylistTrack(playlist: Playlist, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch { libraryRepository.reorderPlaylistTrack(playlist, fromIndex, toIndex) }
    }

    fun reorderLoadedYouTubePlaylist(fromIndex: Int, toIndex: Int) {
        audioEngine.reorderLoadedYouTubePlaylist(fromIndex, toIndex)
    }

    fun clearLoadedYouTubePlaylist() {
        audioEngine.clearLoadedYouTubePlaylist()
    }

    fun removeTrackFromPlaylist(playlist: Playlist, index: Int) {
        viewModelScope.launch { libraryRepository.removeTrackFromPlaylist(playlist, index) }
    }

    fun resolvePlaylistTracks(playlist: Playlist, allTracks: List<AudioTrack>): List<AudioTrack> {
        if (playlist.isYouTubeReference) {
            // If any YT-REF / SP-REF song was downloaded locally, resolve to the local file automatically!
            return resolveYouTubeReferenceTracks(playlist.youtubeTracks, allTracks, spotifyToYtmMap.value)
        }
        val byId = allTracks.associateBy { it.id }
        return playlist.trackIds.mapNotNull { byId[it] }
    }

    // Playback & Safety controls
    fun playQueue(tracks: List<AudioTrack>, startIndex: Int = 0) = audioEngine.playQueue(tracks, startIndex)
    fun togglePlayPause() = audioEngine.togglePlayPause()
    fun skipNext() = audioEngine.skipNext()
    fun skipPrevious() = audioEngine.skipPrevious()
    fun seekTo(ms: Long) = audioEngine.seekTo(ms)
    fun toggleShuffle() = audioEngine.toggleShuffle()
    fun cycleRepeatMode() = audioEngine.cycleRepeatMode()
    fun setAbLoopPointA() = audioEngine.setAbLoopPointA()
    fun setAbLoopPointB() = audioEngine.setAbLoopPointB()
    fun clearAbLoop() = audioEngine.clearAbLoop()
    fun setFineVolumeStep(step: Int) = audioEngine.setFineVolumeStep(step)
    fun setSleepTimerMinutes(minutes: Int) = audioEngine.setSleepTimerMinutes(minutes)
    fun enqueueTrackDownload(track: AudioTrack) = audioEngine.enqueueTrackDownload(track, tracks.value)
    fun enqueuePlaylistDownloadAll(ownerId: String, tracksInOrder: List<AudioTrack>) {
        audioEngine.enqueueTrackDownloads(tracksInOrder, tracks.value, batchOwnerId = ownerId)
    }
    fun cancelTrackDownload(trackKey: String) = audioEngine.cancelTrackDownload(trackKey)
    fun cancelPlaylistDownloadAll(ownerId: String, tracksInPlaylist: List<AudioTrack>) {
        val keys = tracksInPlaylist.map { canonicalDownloadKey(it) }.toSet()
        audioEngine.cancelDownloadBatch(ownerId, keys)
    }
    fun cancelAllDownloads() = audioEngine.cancelAllDownloads()
    fun saveCurrentStreamLocally() = audioEngine.triggerSaveCurrentStreamLocally(tracks.value)
    fun clearStatusNotice() = audioEngine.clearStatusNotice()
    fun refreshHardwareTelemetry() = audioEngine.refreshHardwareOutputTelemetry()

    fun updateVolumeSafety(
        startupSafeStep: Int? = null,
        maxCapStep: Int? = null,
        clickPopRampMs: Int? = null,
        useDbReadout: Boolean? = null,
        hardwareSync: Boolean? = null
    ) = audioEngine.updateVolumeSafetySettings(startupSafeStep, maxCapStep, clickPopRampMs, useDbReadout, hardwareSync)

    fun updatePreferences(transform: (AppPreferencesState) -> AppPreferencesState) =
        audioEngine.updatePreferences(transform)

    fun resetAudioEngineAndSafetyDefaults() = audioEngine.resetAudioEngineAndSafetyDefaults()
    fun resetUiCustomizationDefaults() = audioEngine.resetUiCustomizationDefaults()

    // DSP & PEQ controls
    fun setBitPerfectMode(enabled: Boolean) = dspRepository.setBitPerfectMode(enabled)
    fun setEqualizerEnabled(enabled: Boolean) = dspRepository.setEqualizerEnabled(enabled)
    fun selectIemProfile(profileId: String) = dspRepository.selectIemProfile(profileId)
    fun createCustomPeqProfile(name: String, copyFromActive: Boolean) = dspRepository.createCustomProfile(name, copyFromActive)
    fun deleteCustomPeqProfile(profileId: String) = dspRepository.deleteCustomProfile(profileId)
    fun updatePeqBand(bandId: Int, transform: (PeqBand) -> PeqBand) = dspRepository.updateBand(bandId, transform)
    fun addPeqBand() = dspRepository.addBand()
    fun removePeqBand(bandId: Int) = dspRepository.removeBand(bandId)
    fun resetActiveEqualizerToFlat() = dspRepository.resetActiveEqualizerToFlat()
    fun resetAllDspToDefaults() = dspRepository.resetAllDspToDefaults()
    fun setBalanceDb(balanceDb: Double) = dspRepository.setBalanceDb(balanceDb)
    fun importAutoEq(name: String, rawText: String): Boolean = dspRepository.importAutoEq(name, rawText)
    fun setLookaheadLimiter(enabled: Boolean) = dspRepository.setLookaheadLimiter(enabled)
    fun setCrossfeed(enabled: Boolean, cutoffHz: Int = dspState.value.crossfeedCutoffHz, feedDb: Double = dspState.value.crossfeedFeedDb) =
        dspRepository.setCrossfeed(enabled, cutoffHz, feedDb)
    fun setReplayGainMode(mode: ReplayGainMode) = dspRepository.setReplayGainMode(mode)
    fun setDitherMode(mode: DitherMode) = dspRepository.setDitherMode(mode)
    fun setOversampling(enabled: Boolean, phase: ResamplerPhase = dspState.value.resamplerPhase) =
        dspRepository.setOversampling(enabled, phase)
    fun applyAudioModPreset(preset: AudioModPreset) = dspRepository.applyAudioModPreset(preset)
    fun updateAudioModParameters(speed: Float, pitch: Float, reverb: Int, orbit8d: Int) =
        dspRepository.updateAudioModParameters(speed, pitch, reverb, orbit8d)
    fun setAudioModReverbRoom(room: ReverbRoomPreset) = dspRepository.setAudioModReverbRoom(room)

    // Live Network & YouTube Stream actions
    fun requestNetworkStream(url: String) = audioEngine.startNetworkOrYouTubeStream(url)
    fun clearStreamLogs() = audioEngine.clearStreamLogs()
}
