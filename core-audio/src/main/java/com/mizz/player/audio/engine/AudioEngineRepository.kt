package com.mizz.player.audio.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.mizz.player.audio.explore.SpotifyExploreClient
import com.mizz.player.audio.explore.TrackMatcher
import com.mizz.player.audio.model.ABLoopState
import com.mizz.player.audio.model.AppPreferencesState
import com.mizz.player.audio.model.IemVolumeState
import com.mizz.player.audio.model.NativeEngineSummary
import com.mizz.player.audio.model.OutputDriverPreference
import com.mizz.player.audio.model.PlaybackUiState
import com.mizz.player.audio.model.RepeatMode
import com.mizz.player.audio.model.SignalPathQuality
import com.mizz.player.audio.model.SignalPathState
import com.mizz.player.audio.model.SignalStage
import com.mizz.player.audio.model.SleepTimerState
import com.mizz.player.audio.model.StreamLogEntry
import com.mizz.player.audio.prefs.AppPreferencesStore
import com.mizz.player.audio.routing.BitPerfectRouteManager
import com.mizz.player.audio.routing.UsbDacHardwareInfo
import com.mizz.player.audio.service.MizzPlaybackService
import com.mizz.player.audio.stream.DownloadQueueUiState
import com.mizz.player.audio.stream.LoadedYouTubePlaylist
import com.mizz.player.audio.stream.NetworkStreamEngine
import com.mizz.player.audio.stream.ProgressiveStreamPlayer
import com.mizz.player.audio.stream.StreamPlaybackSnapshot
import com.mizz.player.audio.stream.TrackDownloadManager
import com.mizz.player.audio.stream.canonicalDownloadKey
import com.mizz.player.dsp.model.AudioModPreset
import com.mizz.player.dsp.model.DspChainState
import com.mizz.player.dsp.model.ReplayGainMode
import com.mizz.player.dsp.repository.DspRepository
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.TrackSourceType
import com.mizz.player.library.repository.LibraryRepository
import com.mizz.player.nativeengine.NativeBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow
import kotlin.random.Random

/**
 * Fault-isolated dual-pipeline audiophile playback coordinator:
 * 1. Local Audio (`ActiveBackend.NATIVE_LOCAL`): Deadlock-free C++20 `MizzNativePlayer` + AAudio/USB-DAC Bit-Perfect + 64-bit DSP.
 * 2. YouTube & HTTP Streams (`ActiveBackend.PROGRESSIVE_STREAM`): Instant-start Media3 ExoPlayer + anti-throttle chunked Range
 *    `YouTubeChunkedDataSource` + progressive `SimpleCache` + live 64-bit PEQ `MizzExoDspAudioProcessor`.
 *
 * Guarantees:
 * - Zero deadlocks across Track 1 -> Track 2 -> Track 3 auto-advance and Local <-> YouTube transitions.
 * - Instant playback start (1–2s) & immediate HTTP Range seeking on 1-hour+ YouTube videos.
 * - Live YouTube-style progressive buffering fraction synced to the seek bar.
 * - Clean 3.5mm wired headset & USB DAC plug/unplug handling across both backends.
 */
@Singleton
class AudioEngineRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dspRepository: DspRepository,
    private val libraryRepository: LibraryRepository,
    private val routeManager: BitPerfectRouteManager,
    private val streamEngine: NetworkStreamEngine,
    private val spotifyClient: SpotifyExploreClient,
    private val trackMatcher: TrackMatcher,
    private val progressivePlayer: ProgressiveStreamPlayer,
    private val downloadManager: TrackDownloadManager,
    private val preferencesStore: AppPreferencesStore
) {
    private enum class ActiveBackend {
        NONE,
        NATIVE_LOCAL,
        PROGRESSIVE_STREAM
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _preferences = MutableStateFlow(AppPreferencesState())
    val preferences: StateFlow<AppPreferencesState> = _preferences.asStateFlow()

    private val _playbackState = MutableStateFlow(
        PlaybackUiState(
            nativeEngineInfo = NativeEngineSummary.parse(NativeBridge.getEngineCapabilitiesJson())
        )
    )
    val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

    private val _streamLogs = MutableStateFlow(
        listOf(
            StreamLogEntry(
                timestamp = currentTimeStamp(),
                level = "SYS",
                message = "Mizz Progressive Stream Engine ready (Instant YouTube streaming, HTTP Range seek & playlists)."
            )
        )
    )
    val streamLogs: StateFlow<List<StreamLogEntry>> = _streamLogs.asStateFlow()

    private val _loadedYouTubePlaylist = MutableStateFlow<LoadedYouTubePlaylist?>(null)
    val loadedYouTubePlaylist: StateFlow<LoadedYouTubePlaylist?> = _loadedYouTubePlaylist.asStateFlow()

    private val _isStreamLoading = MutableStateFlow(false)
    val isStreamLoading: StateFlow<Boolean> = _isStreamLoading.asStateFlow()

    val downloadQueueState: StateFlow<DownloadQueueUiState> = downloadManager.queueState

    private val _openPlayerSignal = MutableStateFlow(0L)
    val openPlayerSignal: StateFlow<Long> = _openPlayerSignal.asStateFlow()

    // Strict single-flight monotonic generation guarantees stale jobs/events NEVER corrupt current playback
    private val playbackGeneration = AtomicLong(0L)

    @Volatile
    private var activeBackend: ActiveBackend = ActiveBackend.NONE

    private var activeLoadJob: Job? = null
    private var activeStreamJob: Job? = null
    private var prefetchJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var telemetryPollJob: Job? = null
    private var idleUsbReleaseJob: Job? = null
    private var routeRebindJob: Job? = null

    private var lastGaplessCount: Long = 0L
    private var lastHardwareInfo: UsbDacHardwareInfo? = null
    private var lastNotifPushMs: Long = 0L
    private var streamRetryCount: Int = 0
    private var preEndPrefetchedGen: Long = -1L

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (_playbackState.value.isPlaying) pauseInternal()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                pushDspToActiveEngines(dspRepository.state.value)
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                handleOutputDeviceRemoved(isNoisyUnplug = true)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val relevant = addedDevices?.any { isExternalOrWiredOutput(it) } == true
            if (!relevant) return
            handleOutputDeviceAdded()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val relevant = removedDevices?.any { isExternalOrWiredOutput(it) } == true
            if (!relevant) return
            handleOutputDeviceRemoved(isNoisyUnplug = true)
        }
    }

    private val progressiveListener = object : ProgressiveStreamPlayer.Listener {
        override fun onBufferingChanged(generation: Long, isBuffering: Boolean) {
            if (generation != playbackGeneration.get() || activeBackend != ActiveBackend.PROGRESSIVE_STREAM) return
            _playbackState.update { it.copy(isBuffering = isBuffering) }
        }

        override fun onReady(generation: Long, durationMs: Long, isPlaying: Boolean) {
            if (generation != playbackGeneration.get() || activeBackend != ActiveBackend.PROGRESSIVE_STREAM) return
            streamRetryCount = 0
            _isStreamLoading.value = false
            val snap = progressivePlayer.getSnapshot()
            _playbackState.update { cur ->
                val updatedDur = if (durationMs > 0L) durationMs else cur.durationMs
                val updatedTrack = cur.currentTrack?.let { t ->
                    t.copy(
                        durationMs = if (updatedDur > 0L) updatedDur else t.durationMs,
                        sampleRateHz = if (snap.sampleRateHz > 0) snap.sampleRateHz else t.sampleRateHz,
                        bitrateKbps = if (snap.bitrateKbps > 0) snap.bitrateKbps else t.bitrateKbps,
                        codec = snap.codec.ifBlank { t.codec }
                    )
                }
                cur.copy(
                    currentTrack = updatedTrack,
                    isBuffering = false,
                    isPlaying = isPlaying,
                    durationMs = updatedDur,
                    streamCacheFraction = snap.bufferedFraction
                )
            }
            rebuildSignalPath(dspRepository.state.value, nativeSnap = null, streamSnap = snap)
            pushLockScreenNotification(force = true)
            prefetchNextTrack(generation)
        }

        override fun onIsPlayingChanged(generation: Long, isPlaying: Boolean) {
            if (generation != playbackGeneration.get() || activeBackend != ActiveBackend.PROGRESSIVE_STREAM) return
            _playbackState.update { it.copy(isPlaying = isPlaying) }
            pushLockScreenNotification(force = true)
        }

        override fun onTrackEnded(generation: Long) {
            if (generation != playbackGeneration.get() || activeBackend != ActiveBackend.PROGRESSIVE_STREAM) return
            handleCurrentTrackCompleted()
        }

        override fun onStreamError(generation: Long, httpCode: Int?, message: String) {
            if (generation != playbackGeneration.get() || activeBackend != ActiveBackend.PROGRESSIVE_STREAM) return
            val state = _playbackState.value
            val track = state.currentTrack
            val resumePos = state.positionMs.coerceAtLeast(0L)

            // Auto-recover once if YouTube URL expired (403/410) or transient CDN error occurred
            if (streamRetryCount == 0 && track != null && !track.youtubeVideoId.isNullOrBlank()) {
                streamRetryCount = 1
                appendStreamLog("WARN", "Stream interrupted (${httpCode ?: message}) — refreshing YouTube URL...")
                streamEngine.invalidateCachedUrl(track.youtubeVideoId)
                startProgressiveStreamForTrack(track, generation, forceRefresh = true, resumePosMs = resumePos)
                return
            }

            // Clean fault isolation: reset progressive player & clear buffering so local/other tracks NEVER deadlock!
            progressivePlayer.stopAndClear()
            _isStreamLoading.value = false
            appendStreamLog("ERROR", "Stream error (${httpCode ?: "net"}): $message")
            _playbackState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    statusNotice = "Stream error — tap another track or check connection"
                )
            }
            pushLockScreenNotification(force = true)
        }
    }

    init {
        progressivePlayer.setListener(progressiveListener)
        downloadManager.onDownloadLogListener = { lvl, msg -> appendStreamLog(lvl, msg) }
        downloadManager.onDownloadErrorListener = { errorMsg ->
            _playbackState.update { it.copy(statusNotice = errorMsg) }
        }
        downloadManager.onTrackDownloadedListener = { original, saved ->
            _playbackState.update { cur ->
                val origKey = canonicalDownloadKey(original)
                val updatedQueue = cur.queue.map { item ->
                    if (canonicalDownloadKey(item) == origKey || item.id == original.id) saved else item
                }
                val updatedCurrent = cur.currentTrack?.let { curTrack ->
                    if (canonicalDownloadKey(curTrack) == origKey || curTrack.id == original.id) saved else curTrack
                }
                cur.copy(
                    currentTrack = updatedCurrent,
                    queue = updatedQueue,
                    isSavingStreamLocally = false
                )
            }
        }

        MizzPlaybackService.commandListener = { cmd, arg ->
            scope.launch {
                when (cmd) {
                    "play" -> if (!_playbackState.value.isPlaying) togglePlayPause()
                    "pause" -> if (_playbackState.value.isPlaying) togglePlayPause()
                    "toggle" -> togglePlayPause()
                    "next" -> skipNext()
                    "prev" -> skipPrevious()
                    "seek" -> seekTo(arg)
                }
            }
        }

        scope.launch {
            preferencesStore.preferencesFlow.collect { persisted ->
                _preferences.value = persisted
                rebuildSignalPath(dspRepository.state.value, null, null)
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            }
        } catch (_: Exception) {
        }

        try {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
        }

        refreshHardwareOutputTelemetry()
        scope.launch {
            dspRepository.state.collect { dspState ->
                pushDspToActiveEngines(dspState)
                rebuildSignalPath(dspState, null, null)
            }
        }
        startTelemetryLoop()
    }

    private fun isExternalOrWiredOutput(info: AudioDeviceInfo): Boolean {
        if (!info.isSink) return false
        return info.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            info.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            info.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            info.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            info.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
            info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private fun handleOutputDeviceAdded() {
        routeRebindJob?.cancel()
        routeRebindJob = scope.launch {
            delay(160L)
            refreshHardwareOutputTelemetry()
            if (_playbackState.value.currentTrack == null) return@launch

            if (activeBackend == ActiveBackend.NATIVE_LOCAL) {
                val hw = lastHardwareInfo
                val targetId = if (hw?.isUsbDac == true) hw.audioDeviceId else 0
                val reqBitPerfect = dspRepository.state.value.bitPerfectMode ||
                    _preferences.value.outputDriverPreference != OutputDriverPreference.AAUDIO_DIRECT
                val wasPlaying = _playbackState.value.isPlaying
                val ok = withTimeoutOrNull(2000L) {
                    withContext(Dispatchers.IO) { NativeBridge.reopenOutput(targetId, reqBitPerfect) }
                } ?: false
                val snap = parseNativeTelemetry()
                val syncedPlaying = if (wasPlaying) (ok && snap.isPlaying) else false
                _playbackState.update { it.copy(isPlaying = syncedPlaying) }
                pushDspToActiveEngines(dspRepository.state.value)
                rebuildSignalPath(dspRepository.state.value, snap, null)
                pushLockScreenNotification(force = true)
            } else if (activeBackend == ActiveBackend.PROGRESSIVE_STREAM) {
                // Media3 AudioTrack automatically re-routes to newly attached 3.5mm/Bluetooth/USB output
                pushDspToActiveEngines(dspRepository.state.value)
                rebuildSignalPath(dspRepository.state.value, null, progressivePlayer.getSnapshot())
                pushLockScreenNotification(force = true)
            }
        }
    }

    private fun handleOutputDeviceRemoved(isNoisyUnplug: Boolean) {
        routeRebindJob?.cancel()
        if (isNoisyUnplug && _playbackState.value.isPlaying) {
            pauseInternal()
        }
        routeManager.releaseUsbConnection()
        routeRebindJob = scope.launch {
            delay(180L)
            refreshHardwareOutputTelemetry()
            if (_playbackState.value.currentTrack != null && activeBackend == ActiveBackend.NATIVE_LOCAL) {
                withTimeoutOrNull(2000L) {
                    withContext(Dispatchers.IO) { NativeBridge.reopenOutput(0, false) }
                }
                _playbackState.update { it.copy(isPlaying = false) }
                pushLockScreenNotification(force = true)
            }
        }
    }

    fun refreshHardwareOutputTelemetry() {
        val trackRate = _playbackState.value.currentTrack?.sampleRateHz ?: 0
        val reqBitPerfect = dspRepository.state.value.bitPerfectMode ||
            _preferences.value.outputDriverPreference != OutputDriverPreference.AAUDIO_DIRECT
        val hw = routeManager.inspectActiveOutput(trackRate, reqBitPerfect)
        lastHardwareInfo = hw

        _playbackState.update { cur ->
            val wasUsb = cur.volume.isUsbDacAttached
            val safeStep = if (hw.isUsbDac && !wasUsb) {
                cur.volume.startupSafeVolumeStep.coerceAtMost(cur.volume.maxVolumeCapStep)
            } else {
                cur.volume.stepIndex.coerceAtMost(cur.volume.maxVolumeCapStep)
            }
            cur.copy(
                volume = cur.volume.copy(
                    stepIndex = safeStep,
                    currentDb = stepToDb(safeStep),
                    connectedDeviceName = hw.deviceName,
                    connectedUsbVidPid = hw.vidPidHex,
                    isUsbDacAttached = hw.isUsbDac,
                    hardwareVolumeActive = hw.isUsbDac && cur.volume.hardwareVolumeSyncEnabled
                )
            )
        }
        if (hw.isUsbDac) {
            applyFineVolumeToHardwareAndNative(_playbackState.value.volume.stepIndex)
        }
        pushDspToActiveEngines(dspRepository.state.value)
        rebuildSignalPath(dspRepository.state.value, null, null)
    }

    fun playQueue(tracks: List<AudioTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val effectiveIndex = if (_playbackState.value.isShuffleEnabled && startIndex == 0 && tracks.size > 1) {
            Random.nextInt(tracks.size)
        } else {
            startIndex.coerceIn(0, tracks.lastIndex)
        }
        transitionToTrack(tracks, effectiveIndex)
    }

    fun startNetworkOrYouTubeStream(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) {
            appendStreamLog("WARN", "Enter a YouTube, Spotify, or direct HTTP audio link.")
            return
        }
        if (_preferences.value.zeroNetworkOfflineMode) {
            appendStreamLog("WARN", "Strict Offline Mode is active in Settings. Disable it to stream.")
            return
        }

        // Direct Spotify track, album, playlist, or shortened spotify.link URL (100% keyless!)
        if (spotifyClient.isSpotifyUrl(url)) {
            activeStreamJob?.cancel()
            _isStreamLoading.value = true
            activeStreamJob = scope.launch {
                try {
                    val resolved = withTimeoutOrNull(25_000L) {
                        spotifyClient.resolveSpotifyUrl(url) { lvl, msg -> appendStreamLog(lvl, msg) }
                    }
                    if (resolved == null) {
                        appendStreamLog("ERROR", "Spotify link could not be loaded (check link or connection).")
                        _playbackState.update {
                            it.copy(statusNotice = "Couldn't load Spotify link — check it is public")
                        }
                        return@launch
                    }

                    val audioTracks = resolved.page.tracks.map { tr ->
                        val cachedYt = trackMatcher.getCachedVideoIdImmediate(tr.spotifyTrackId)
                        tr.toAudioTrack(cachedYtmVideoId = cachedYt)
                    }
                    if (audioTracks.isEmpty()) {
                        appendStreamLog("ERROR", "Spotify link returned no playable tracks.")
                        return@launch
                    }

                    if (resolved.kind == "track") {
                        val spTrack = audioTracks.first()
                        appendStreamLog("MATCH", "Preparing progressive stream for \"${spTrack.title}\"...")
                        val newQueue = listOf(spTrack) + _playbackState.value.queue.filter { it.id != spTrack.id }
                        transitionToTrack(newQueue, 0, autoOpenPlayerOnReady = _preferences.value.autoOpenPlayerOnStream)
                    } else {
                        val label = when (resolved.kind) {
                            "album" -> "SPOTIFY ALBUM"
                            "artist" -> "SPOTIFY ARTIST"
                            else -> "SPOTIFY PLAYLIST"
                        }
                        _loadedYouTubePlaylist.value = LoadedYouTubePlaylist(
                            listId = "sp_${resolved.spotifyId}",
                            title = resolved.page.title,
                            sourceUrl = resolved.canonicalUrl,
                            tracks = audioTracks,
                            sourceLabel = label,
                            isSpotify = true
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    appendStreamLog("ERROR", "Spotify load failed: ${e.message}")
                } finally {
                    _isStreamLoading.value = false
                }
            }
            return
        }

        if (streamEngine.isYouTubePlaylistUrl(url)) {
            activeStreamJob?.cancel()
            _isStreamLoading.value = true
            activeStreamJob = scope.launch {
                try {
                    val pl = withTimeoutOrNull(20_000L) {
                        streamEngine.extractYouTubePlaylist(url) { lvl, msg -> appendStreamLog(lvl, msg) }
                    }
                    if (pl != null) {
                        _loadedYouTubePlaylist.value = pl
                    } else {
                        appendStreamLog("ERROR", "YouTube playlist load timed out or returned empty.")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    appendStreamLog("ERROR", "Playlist load failed: ${e.message}")
                } finally {
                    _isStreamLoading.value = false
                }
            }
            return
        }

        // Single YouTube video or direct HTTP stream -> progressive streaming immediately!
        val vid = if (streamEngine.isYouTubeUrl(url)) streamEngine.extractYouTubeVideoId(url) else null
        val placeholder = AudioTrack(
            id = vid?.let { "yt_$it" } ?: "http_${url.hashCode().toUInt()}",
            title = if (vid != null) "Connecting YouTube stream..." else url.substringAfterLast('/').substringBefore('?').ifBlank { "Network Stream" },
            artist = if (vid != null) "YouTube Music" else "HTTP Stream",
            album = if (vid != null) "YouTube Stream" else "Network Stream",
            path = url,
            folderPath = "/Stream",
            contentUri = url,
            artworkUri = vid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty(),
            codec = if (vid != null) "YT-STREAM" else "HTTP",
            sourceType = if (vid != null) TrackSourceType.YOUTUBE_REFERENCE else TrackSourceType.NETWORK_STREAM,
            youtubeVideoId = vid,
            isSavedLocally = false
        )
        val newQueue = listOf(placeholder) + _playbackState.value.queue.filter { it.id != placeholder.id }
        transitionToTrack(newQueue, 0, autoOpenPlayerOnReady = _preferences.value.autoOpenPlayerOnStream)
    }

    fun reorderLoadedYouTubePlaylist(fromIndex: Int, toIndex: Int) {
        val pl = _loadedYouTubePlaylist.value ?: return
        if (fromIndex !in pl.tracks.indices || toIndex !in pl.tracks.indices || fromIndex == toIndex) return
        val mutable = pl.tracks.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        _loadedYouTubePlaylist.value = pl.copy(tracks = mutable)
    }

    fun clearLoadedYouTubePlaylist() {
        _loadedYouTubePlaylist.value = null
    }

    /**
     * Unified fault-isolated transition handler for ALL transitions:
     * Local -> Local, Local -> YouTube, YouTube -> Local, YouTube -> YouTube.
     */
    private fun transitionToTrack(
        queue: List<AudioTrack>,
        index: Int,
        autoOpenPlayerOnReady: Boolean = false
    ) {
        val track = queue.getOrNull(index) ?: return
        val gen = playbackGeneration.incrementAndGet()

        // Immediately cancel ALL stale jobs & reset per-track state
        activeStreamJob?.cancel()
        activeLoadJob?.cancel()
        prefetchJob?.cancel()
        idleUsbReleaseJob?.cancel()
        streamRetryCount = 0
        preEndPrefetchedGen = -1L

        // Synchronously halt ExoPlayer on Main thread so stale stream audio/events stop in 0ms
        progressivePlayer.stopAndClear()

        val isRemoteProgressive = !track.isSavedLocally &&
            (track.sourceType == TrackSourceType.YOUTUBE_REFERENCE ||
                track.sourceType == TrackSourceType.SPOTIFY_REFERENCE ||
                track.sourceType == TrackSourceType.NETWORK_STREAM ||
                track.path.startsWith("http"))

        // Instant UI update on tap
        _playbackState.update {
            it.copy(
                queue = queue,
                currentIndex = index,
                currentTrack = track,
                isPlaying = false,
                isBuffering = true,
                isSavingStreamLocally = false,
                positionMs = track.cueStartMs,
                durationMs = track.durationMs,
                abLoop = ABLoopState(),
                streamCacheFraction = if (isRemoteProgressive) 0f else 1f
            )
        }
        if (autoOpenPlayerOnReady) {
            _openPlayerSignal.value = System.currentTimeMillis()
        }
        rebuildSignalPath(dspRepository.state.value, null, null)
        pushLockScreenNotification(force = true)

        if (isRemoteProgressive) {
            activeBackend = ActiveBackend.PROGRESSIVE_STREAM
            startProgressiveStreamForTrack(track, gen, forceRefresh = false, resumePosMs = 0L)
        } else {
            _isStreamLoading.value = false
            activeBackend = ActiveBackend.NATIVE_LOCAL
            loadLocalFileIntoNativeEngine(track, gen)
        }
    }

    private fun startProgressiveStreamForTrack(
        track: AudioTrack,
        gen: Long,
        forceRefresh: Boolean,
        resumePosMs: Long
    ) {
        activeStreamJob?.cancel()
        _isStreamLoading.value = true
        activeStreamJob = scope.launch {
            try {
                // Cleanly stop native local playback (deadlock-free + bounded timeout safety guard)
                withTimeoutOrNull(1500L) {
                    withContext(Dispatchers.IO) { NativeBridge.stop() }
                }
                if (gen != playbackGeneration.get()) return@launch

                var workingTrack = track
                if (workingTrack.youtubeVideoId.isNullOrBlank() &&
                    workingTrack.sourceType == TrackSourceType.SPOTIFY_REFERENCE
                ) {
                    appendStreamLog("MATCH", "Matching \"${workingTrack.title}\" -> YouTube Music audio...")
                    val match = withTimeoutOrNull(12_000L) {
                        trackMatcher.resolveYouTubeVideoId(
                            spotifyTrackId = workingTrack.externalSourceId,
                            title = workingTrack.title,
                            artist = workingTrack.artist,
                            durationMs = workingTrack.durationMs
                        )
                    }
                    if (gen != playbackGeneration.get()) return@launch
                    if (match == null) {
                        _isStreamLoading.value = false
                        appendStreamLog("ERROR", "Could not match YouTube audio for \"${workingTrack.title}\".")
                        _playbackState.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = false,
                                statusNotice = "No audio stream matched for \"${workingTrack.title}\""
                            )
                        }
                        pushLockScreenNotification(force = true)
                        return@launch
                    }
                    // Preserve Spotify's clean title, artist, album, year & high-res square artwork!
                    workingTrack = workingTrack.copy(youtubeVideoId = match.youtubeVideoId)
                    appendStreamLog("MATCH", "Matched \"${workingTrack.title}\" -> ${match.youtubeVideoId}")
                }

                val targetUrl = workingTrack.youtubeVideoId?.let { "https://www.youtube.com/watch?v=$it" }
                    ?: workingTrack.contentUri.ifBlank { workingTrack.path }

                // Fast URL-only resolution (no full-file download!) with strict 15-second timeout
                val descriptor = withTimeoutOrNull(15_000L) {
                    streamEngine.resolveStreamDescriptor(
                        rawUrl = targetUrl,
                        forceRefresh = forceRefresh,
                        hintTitle = workingTrack.title.takeUnless { it.startsWith("Connecting ") },
                        hintArtist = workingTrack.artist.takeUnless { it == "YouTube Music" && workingTrack.title.startsWith("Connecting ") },
                        onLog = { lvl, msg -> appendStreamLog(lvl, msg) }
                    )
                }

                if (gen != playbackGeneration.get()) return@launch

                if (descriptor == null) {
                    _isStreamLoading.value = false
                    appendStreamLog("ERROR", "Could not resolve stream URL for \"${workingTrack.title}\".")
                    _playbackState.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = false,
                            statusNotice = "Stream unavailable — check connection or try another track"
                        )
                    }
                    pushLockScreenNotification(force = true)
                    return@launch
                }

                val enrichedTrack = workingTrack.copy(
                    title = if (workingTrack.title.startsWith("Connecting ")) descriptor.title else workingTrack.title,
                    artist = if (workingTrack.title.startsWith("Connecting ")) descriptor.artist else workingTrack.artist,
                    album = workingTrack.album.ifBlank { if (descriptor.isYouTube) "YouTube Stream" else "Network Stream" },
                    genre = workingTrack.genre.ifBlank { descriptor.genre },
                    year = workingTrack.year.ifBlank { descriptor.year },
                    artworkUri = workingTrack.artworkUri.ifBlank {
                        descriptor.videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty()
                    },
                    codec = descriptor.formatLabel.ifBlank { workingTrack.codec },
                    bitrateKbps = if (descriptor.bitrateKbps > 0) descriptor.bitrateKbps else workingTrack.bitrateKbps,
                    durationMs = if (workingTrack.durationMs > 0L) workingTrack.durationMs
                        else if (descriptor.durationSec > 0) descriptor.durationSec * 1000L else workingTrack.durationMs,
                    youtubeVideoId = workingTrack.youtubeVideoId ?: descriptor.videoId
                )

                _playbackState.update { cur ->
                    val updatedQueue = cur.queue.mapIndexed { idx, item ->
                        if (idx == cur.currentIndex) enrichedTrack else item
                    }
                    cur.copy(
                        queue = updatedQueue,
                        currentTrack = enrichedTrack,
                        durationMs = enrichedTrack.durationMs
                    )
                }

                requestAudioFocus()
                pushDspToActiveEngines(dspRepository.state.value)

                // Start instant progressive streaming (starts audio in ~1–2s even on 1-hour+ videos!)
                progressivePlayer.playProgressive(
                    generation = gen,
                    audioUrl = descriptor.audioUrl,
                    cacheKey = descriptor.cacheKey,
                    userAgent = descriptor.userAgent,
                    contentLength = descriptor.contentLength,
                    startPositionMs = resumePosMs,
                    autoPlay = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == playbackGeneration.get()) {
                    progressivePlayer.stopAndClear()
                    _isStreamLoading.value = false
                    appendStreamLog("ERROR", "Stream setup error: ${e.message}")
                    _playbackState.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = false,
                            statusNotice = "Unable to stream track — try again"
                        )
                    }
                }
            } finally {
                if (gen == playbackGeneration.get()) {
                    _isStreamLoading.value = false
                }
            }
        }
    }

    private fun loadLocalFileIntoNativeEngine(track: AudioTrack, gen: Long) {
        activeLoadJob = scope.launch {
            try {
                if (gen != playbackGeneration.get()) return@launch
                requestAudioFocus()

                val hw = routeManager.inspectActiveOutput(
                    requestedSampleRateHz = track.sampleRateHz,
                    requestBitPerfect = dspRepository.state.value.bitPerfectMode ||
                        _preferences.value.outputDriverPreference != OutputDriverPreference.AAUDIO_DIRECT
                )
                lastHardwareInfo = hw

                val dsp = dspRepository.state.value
                val volState = _playbackState.value.volume
                pushDspToActiveEngines(dsp)

                val loadedOk = withTimeoutOrNull(8000L) {
                    withContext(Dispatchers.IO) {
                        if (gen != playbackGeneration.get()) return@withContext false
                        openInNativeBridge(
                            track = track,
                            requestBitPerfect = dsp.bitPerfectMode ||
                                _preferences.value.outputDriverPreference != OutputDriverPreference.AAUDIO_DIRECT,
                            targetDeviceId = if (hw.isUsbDac) hw.audioDeviceId else 0,
                            clickPopRampMs = volState.clickPopRampMs,
                            autoPlay = true,
                            isPreloadNext = false
                        )
                    }
                } ?: false

                if (gen != playbackGeneration.get()) return@launch

                if (loadedOk) {
                    if (track.cueStartMs > 0L) {
                        NativeBridge.seekMs(track.cueStartMs)
                    }
                    val snap = parseNativeTelemetry()
                    val realTrack = track.copy(
                        sampleRateHz = if (snap.sourceSampleRateHz > 0) snap.sourceSampleRateHz else track.sampleRateHz,
                        bitDepth = if (snap.sourceBitDepth > 0) snap.sourceBitDepth else track.bitDepth,
                        bitrateKbps = if (snap.sourceBitrateKbps > 0) snap.sourceBitrateKbps else track.bitrateKbps,
                        codec = snap.sourceCodec.ifBlank { track.codec },
                        durationMs = if (snap.durationMs > 0) snap.durationMs else track.durationMs
                    )
                    _playbackState.update {
                        it.copy(
                            currentTrack = realTrack,
                            isPlaying = snap.isPlaying,
                            isBuffering = false,
                            durationMs = realTrack.durationMs,
                            streamCacheFraction = 1f
                        )
                    }
                    rebuildSignalPath(dspRepository.state.value, snap, null)
                    pushLockScreenNotification(force = true)
                    prefetchNextTrack(gen)
                } else {
                    _playbackState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            statusNotice = "Could not open \"${track.title}\". Check audio permission."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == playbackGeneration.get()) {
                    _playbackState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            statusNotice = "Playback error: ${e.message ?: "unable to decode file"}"
                        )
                    }
                }
            }
        }
    }

    /**
     * Lightweight upcoming-track preparation:
     * - For YouTube tracks: resolves ONLY the Innertube JSON URL in RAM (~300ms, zero multi-MB download blocking!)
     * - For local tracks: preloads next native decoder for gapless handoff
     */
    private fun prefetchNextTrack(gen: Long) {
        val state = _playbackState.value
        if (state.repeatMode == RepeatMode.ONE || state.queue.size < 2) return
        val nextIdx = (state.currentIndex + 1) % state.queue.size
        val nextTrack = state.queue[nextIdx]

        val nextYtId = nextTrack.youtubeVideoId
        if (!nextTrack.isSavedLocally && !nextYtId.isNullOrBlank()) {
            prefetchJob?.cancel()
            prefetchJob = scope.launch {
                delay(1200L)
                if (gen != playbackGeneration.get()) return@launch
                withTimeoutOrNull(10_000L) {
                    streamEngine.prefetchYouTubeUrl(nextYtId)
                }
            }
            return
        }

        if (!nextTrack.isSavedLocally && nextTrack.sourceType == TrackSourceType.SPOTIFY_REFERENCE) {
            prefetchJob?.cancel()
            prefetchJob = scope.launch {
                delay(1500L)
                if (gen != playbackGeneration.get()) return@launch
                val matched = withTimeoutOrNull(10_000L) {
                    trackMatcher.resolveYouTubeVideoId(
                        spotifyTrackId = nextTrack.externalSourceId,
                        title = nextTrack.title,
                        artist = nextTrack.artist,
                        durationMs = nextTrack.durationMs
                    )
                }
                if (gen != playbackGeneration.get() || matched == null) return@launch
                withTimeoutOrNull(8_000L) {
                    streamEngine.prefetchYouTubeUrl(matched.youtubeVideoId)
                }
            }
            return
        }

        if (activeBackend == ActiveBackend.NATIVE_LOCAL && !state.isShuffleEnabled && nextTrack.isSavedLocally) {
            prefetchJob?.cancel()
            prefetchJob = scope.launch(Dispatchers.IO) {
                if (gen != playbackGeneration.get()) return@launch
                openInNativeBridge(
                    track = nextTrack,
                    requestBitPerfect = false,
                    targetDeviceId = 0,
                    clickPopRampMs = 80,
                    autoPlay = false,
                    isPreloadNext = true
                )
            }
        }
    }

    private fun openInNativeBridge(
        track: AudioTrack,
        requestBitPerfect: Boolean,
        targetDeviceId: Int,
        clickPopRampMs: Int,
        autoPlay: Boolean,
        isPreloadNext: Boolean
    ): Boolean {
        val directFile = track.path.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { File(it) }
        if (directFile != null && directFile.exists() && directFile.canRead()) {
            return if (isPreloadNext) {
                NativeBridge.preloadNext(directFile.absolutePath, -1, 0L, directFile.length())
            } else {
                NativeBridge.loadTrack(
                    directFile.absolutePath, -1, 0L, directFile.length(),
                    requestBitPerfect, targetDeviceId, clickPopRampMs, autoPlay
                )
            }
        }

        val uriStr = track.contentUri.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: return false
        var pfd: ParcelFileDescriptor? = null
        return try {
            pfd = context.contentResolver.openFileDescriptor(Uri.parse(uriStr), "r") ?: return false
            val len = pfd.statSize.takeIf { it > 0 } ?: 0x7fffffffffffffffL
            if (isPreloadNext) {
                NativeBridge.preloadNext("", pfd.fd, 0L, len)
            } else {
                NativeBridge.loadTrack(
                    "", pfd.fd, 0L, len,
                    requestBitPerfect, targetDeviceId, clickPopRampMs, autoPlay
                )
            }
        } catch (_: Exception) {
            false
        } finally {
            try { pfd?.close() } catch (_: Exception) {}
        }
    }

    fun togglePlayPause() {
        val state = _playbackState.value
        val track = state.currentTrack ?: return

        if (state.isPlaying) {
            pauseInternal()
            return
        }

        idleUsbReleaseJob?.cancel()
        requestAudioFocus()
        refreshHardwareOutputTelemetry()

        when (activeBackend) {
            ActiveBackend.PROGRESSIVE_STREAM -> {
                if (progressivePlayer.play()) {
                    _playbackState.update { it.copy(isPlaying = true) }
                    pushLockScreenNotification(force = true)
                } else {
                    transitionToTrack(state.queue, state.currentIndex)
                }
            }
            ActiveBackend.NATIVE_LOCAL -> {
                if (state.isBuffering) return
                scope.launch {
                    val started = withTimeoutOrNull(2500L) {
                        withContext(Dispatchers.IO) {
                            var ok = NativeBridge.play()
                            if (!ok) {
                                val hw = lastHardwareInfo
                                val targetId = if (hw?.isUsbDac == true) hw.audioDeviceId else 0
                                val reqBp = dspRepository.state.value.bitPerfectMode
                                NativeBridge.reopenOutput(targetId, reqBp)
                                ok = NativeBridge.play()
                            }
                            ok
                        }
                    } ?: false
                    if (started) {
                        _playbackState.update { it.copy(isPlaying = true) }
                        pushLockScreenNotification(force = true)
                    } else {
                        transitionToTrack(state.queue, state.currentIndex)
                    }
                }
            }
            ActiveBackend.NONE -> {
                transitionToTrack(state.queue, state.currentIndex)
            }
        }
    }

    private fun pauseInternal() {
        when (activeBackend) {
            ActiveBackend.PROGRESSIVE_STREAM -> progressivePlayer.pause()
            ActiveBackend.NATIVE_LOCAL -> NativeBridge.pause()
            ActiveBackend.NONE -> Unit
        }
        _playbackState.update { it.copy(isPlaying = false) }
        pushLockScreenNotification(force = true)
        scheduleIdleUsbRelease()
    }

    private fun scheduleIdleUsbRelease() {
        idleUsbReleaseJob?.cancel()
        val timeoutSec = _preferences.value.usbIdleReleaseSeconds.coerceAtLeast(5)
        idleUsbReleaseJob = scope.launch {
            delay(timeoutSec * 1000L)
            if (!_playbackState.value.isPlaying) {
                routeManager.releaseUsbConnection()
            }
        }
    }

    private fun handleCurrentTrackCompleted() {
        val state = _playbackState.value
        val track = state.currentTrack ?: return
        when (state.repeatMode) {
            RepeatMode.ONE -> {
                seekTo(track.cueStartMs)
                if (activeBackend == ActiveBackend.PROGRESSIVE_STREAM) {
                    progressivePlayer.play()
                } else {
                    NativeBridge.play()
                }
            }
            RepeatMode.ALL -> skipNext()
            RepeatMode.OFF -> {
                if (state.currentIndex < state.queue.lastIndex || state.isShuffleEnabled) {
                    skipNext()
                } else {
                    _playbackState.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                    pushLockScreenNotification(force = true)
                }
            }
        }
    }

    fun skipNext() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return
        val nextIndex = if (state.isShuffleEnabled && state.queue.size > 1) {
            var pick = state.currentIndex
            repeat(6) {
                val candidate = Random.nextInt(state.queue.size)
                if (candidate != state.currentIndex) {
                    pick = candidate
                    return@repeat
                }
            }
            pick
        } else {
            (state.currentIndex + 1) % state.queue.size
        }
        transitionToTrack(state.queue, nextIndex)
    }

    fun skipPrevious() {
        val state = _playbackState.value
        if (state.positionMs > 3000L && !state.isBuffering) {
            seekTo(state.currentTrack?.cueStartMs ?: 0L)
            return
        }
        if (state.queue.isEmpty()) return
        val prevIndex = (state.currentIndex - 1 + state.queue.size) % state.queue.size
        transitionToTrack(state.queue, prevIndex)
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _playbackState.value.durationMs.coerceAtLeast(0L))
        when (activeBackend) {
            ActiveBackend.PROGRESSIVE_STREAM -> progressivePlayer.seekTo(clamped)
            ActiveBackend.NATIVE_LOCAL -> NativeBridge.seekMs(clamped)
            ActiveBackend.NONE -> Unit
        }
        _playbackState.update { it.copy(positionMs = clamped) }
        pushLockScreenNotification(force = true)
    }

    fun toggleShuffle() {
        _playbackState.update { it.copy(isShuffleEnabled = !it.isShuffleEnabled) }
    }

    fun cycleRepeatMode() {
        _playbackState.update { state ->
            val next = when (state.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            state.copy(repeatMode = next)
        }
    }

    fun setAbLoopPointA() {
        val pos = _playbackState.value.positionMs
        if (activeBackend == ActiveBackend.NATIVE_LOCAL) {
            NativeBridge.setAbLoop(pos, -1L)
        }
        _playbackState.update { it.copy(abLoop = ABLoopState(pointAMs = pos, pointBMs = null)) }
    }

    fun setAbLoopPointB() {
        val a = _playbackState.value.abLoop.pointAMs ?: return
        val b = _playbackState.value.positionMs
        if (b <= a) return
        if (activeBackend == ActiveBackend.NATIVE_LOCAL) {
            NativeBridge.setAbLoop(a, b)
        }
        _playbackState.update { it.copy(abLoop = ABLoopState(pointAMs = a, pointBMs = b)) }
    }

    fun clearAbLoop() {
        if (activeBackend == ActiveBackend.NATIVE_LOCAL) {
            NativeBridge.setAbLoop(-1L, -1L)
        }
        _playbackState.update { it.copy(abLoop = ABLoopState()) }
    }

    fun setFineVolumeStep(requestedStep: Int) {
        val capped = requestedStep.coerceIn(0, _playbackState.value.volume.maxVolumeCapStep)
        _playbackState.update { state ->
            state.copy(
                volume = state.volume.copy(
                    stepIndex = capped,
                    currentDb = stepToDb(capped)
                )
            )
        }
        applyFineVolumeToHardwareAndNative(capped)
    }

    private fun applyFineVolumeToHardwareAndNative(step: Int) {
        val db = stepToDb(step)
        val vol = _playbackState.value.volume
        var hwHandled = false
        if (vol.isUsbDacAttached && vol.hardwareVolumeSyncEnabled) {
            hwHandled = routeManager.tryApplyUsbHardwareVolumeDb(db)
        }
        _playbackState.update { it.copy(volume = it.volume.copy(hardwareVolumeActive = hwHandled)) }
        pushDspToActiveEngines(dspRepository.state.value)
    }

    fun updateVolumeSafetySettings(
        startupSafeStep: Int? = null,
        maxCapStep: Int? = null,
        clickPopRampMs: Int? = null,
        useDbReadout: Boolean? = null,
        hardwareSync: Boolean? = null
    ) {
        _playbackState.update { state ->
            val v = state.volume
            val newMaxCap = (maxCapStep ?: v.maxVolumeCapStep).coerceIn(20, 100)
            val newStartup = (startupSafeStep ?: v.startupSafeVolumeStep).coerceIn(5, newMaxCap)
            val clampedCurrent = v.stepIndex.coerceAtMost(newMaxCap)
            state.copy(
                volume = v.copy(
                    stepIndex = clampedCurrent,
                    currentDb = stepToDb(clampedCurrent),
                    startupSafeVolumeStep = newStartup,
                    maxVolumeCapStep = newMaxCap,
                    clickPopRampMs = (clickPopRampMs ?: v.clickPopRampMs).coerceIn(50, 150),
                    useDbReadout = useDbReadout ?: v.useDbReadout,
                    hardwareVolumeSyncEnabled = hardwareSync ?: v.hardwareVolumeSyncEnabled
                )
            )
        }
        pushDspToActiveEngines(dspRepository.state.value)
    }

    fun resetAudioEngineAndSafetyDefaults() {
        val defaults = AppPreferencesState()
        updatePreferences { current ->
            current.copy(
                outputDriverPreference = defaults.outputDriverPreference,
                dsdOutputMode = defaults.dsdOutputMode,
                usbBufferMs = defaults.usbBufferMs,
                usbIdleReleaseSeconds = defaults.usbIdleReleaseSeconds,
                appleDongleGainUnlock = defaults.appleDongleGainUnlock
            )
        }
        val defaultVol = IemVolumeState()
        _playbackState.update { state ->
            state.copy(
                volume = state.volume.copy(
                    startupSafeVolumeStep = defaultVol.startupSafeVolumeStep,
                    maxVolumeCapStep = defaultVol.maxVolumeCapStep,
                    clickPopRampMs = defaultVol.clickPopRampMs,
                    useDbReadout = defaultVol.useDbReadout,
                    hardwareVolumeSyncEnabled = defaultVol.hardwareVolumeSyncEnabled
                ),
                statusNotice = "Audio output & IEM safety settings reset to defaults"
            )
        }
        pushDspToActiveEngines(dspRepository.state.value)
    }

    fun resetUiCustomizationDefaults() {
        val defaults = AppPreferencesState()
        updatePreferences { current ->
            current.copy(
                accentPreset = defaults.accentPreset,
                pureOledBlack = defaults.pureOledBlack,
                useArtworkAccentOnNowPlaying = defaults.useArtworkAccentOnNowPlaying,
                nowPlayingLayout = defaults.nowPlayingLayout,
                albumArtCornerDp = defaults.albumArtCornerDp,
                listDensity = defaults.listDensity,
                miniPlayerShowSignalPath = defaults.miniPlayerShowSignalPath,
                miniPlayerShowProgress = defaults.miniPlayerShowProgress
            )
        }
        _playbackState.update { it.copy(statusNotice = "UI customization reset to defaults") }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _playbackState.update { it.copy(sleepTimer = SleepTimerState(0)) }
            return
        }
        val clampedSec = minutes.coerceAtMost(720) * 60
        _playbackState.update { it.copy(sleepTimer = SleepTimerState(clampedSec)) }
        sleepTimerJob = scope.launch {
            var remaining = clampedSec
            while (isActive && remaining > 0) {
                delay(1000L)
                remaining--
                _playbackState.update { it.copy(sleepTimer = SleepTimerState(remaining)) }
            }
            if (remaining <= 0) {
                pauseInternal()
                _playbackState.update { it.copy(sleepTimer = SleepTimerState(0)) }
            }
        }
    }

    fun enqueueTrackDownload(track: AudioTrack, existingLocalTracks: List<AudioTrack>) {
        downloadManager.enqueue(track, existingLocalTracks)
    }

    fun enqueueTrackDownloads(
        tracks: List<AudioTrack>,
        existingLocalTracks: List<AudioTrack>,
        batchOwnerId: String? = null
    ) {
        downloadManager.enqueueBatch(tracks, existingLocalTracks, batchOwnerId)
    }

    fun cancelTrackDownload(trackKey: String) {
        downloadManager.cancelTrack(trackKey)
    }

    fun cancelDownloadBatch(ownerId: String, trackKeys: Set<String>) {
        downloadManager.cancelOwnerBatch(ownerId, trackKeys)
    }

    fun cancelAllDownloads() {
        downloadManager.cancelAll()
    }

    suspend fun fetchLatestYouTubePlaylist(urlOrListId: String): LoadedYouTubePlaylist? {
        if (_preferences.value.zeroNetworkOfflineMode) {
            appendStreamLog("WARN", "Strict Offline Mode is active in Settings. Disable it to reload YouTube playlists.")
            postStatusNotice("Strict Offline Mode is active in Settings")
            return null
        }
        return withTimeoutOrNull(35_000L) {
            streamEngine.extractYouTubePlaylist(urlOrListId) { lvl, msg -> appendStreamLog(lvl, msg) }
        }
    }

    fun postStatusNotice(message: String) {
        _playbackState.update { it.copy(statusNotice = message) }
    }

    fun triggerSaveCurrentStreamLocally(existingLocalTracks: List<AudioTrack> = emptyList()) {
        val track = _playbackState.value.currentTrack ?: return
        downloadManager.enqueue(track, existingLocalTracks)
    }

    fun clearStatusNotice() {
        _playbackState.update { it.copy(statusNotice = null) }
    }

    fun updatePreferences(transform: (AppPreferencesState) -> AppPreferencesState) {
        val next = transform(_preferences.value)
        _preferences.value = next
        scope.launch(Dispatchers.IO) { preferencesStore.save(next) }
        rebuildSignalPath(dspRepository.state.value, null, null)
    }

    fun appendStreamLog(level: String, message: String) {
        _streamLogs.update { list ->
            (list + StreamLogEntry(currentTimeStamp(), level, message)).takeLast(160)
        }
    }

    fun clearStreamLogs() {
        _streamLogs.value = listOf(StreamLogEntry(currentTimeStamp(), "SYS", "Stream log cleared."))
    }

    private fun pushDspToActiveEngines(dsp: DspChainState) {
        val profile = dsp.activeIemProfile
        val bands = profile.bands.take(20)
        val types = IntArray(bands.size) { bands[it].type.ordinal }
        val freqs = DoubleArray(bands.size) { bands[it].frequencyHz }
        val gains = DoubleArray(bands.size) { bands[it].gainDb }
        val qs = DoubleArray(bands.size) { bands[it].qFactor }
        val enabled = BooleanArray(bands.size) { bands[it].enabled }

        val vol = _playbackState.value.volume
        val linearVol = if (vol.stepIndex <= 0) 0.0 else 10.0.pow(vol.currentDb / 20.0)
        val bypassSoftVol = dsp.bitPerfectMode || vol.hardwareVolumeActive

        // 1. Update live 64-bit DSP on progressive streaming ExoPlayer
        progressivePlayer.updateDsp(dsp, linearVol, bypassSoftVol)

        // 2. Update live 64-bit DSP on C++20 native engine
        val effectiveSpeed = if (dsp.bitPerfectMode) 1.0 else dsp.audioModSpeed.toDouble()
        NativeBridge.setPlaybackSpeed(effectiveSpeed)

        NativeBridge.updateDsp(
            bitPerfectBypass = dsp.bitPerfectMode,
            eqEnabled = dsp.equalizerEnabled && !dsp.bitPerfectMode,
            types = types,
            freqs = freqs,
            gains = gains,
            qs = qs,
            enabled = enabled,
            preampDb = dsp.autoPreampDb + profile.gainOffsetDb,
            limiterEnabled = dsp.lookaheadLimiterEnabled,
            crossfeedEnabled = dsp.crossfeedEnabled && !dsp.bitPerfectMode,
            crossfeedCutoffHz = dsp.crossfeedCutoffHz.toDouble(),
            crossfeedFeedDb = dsp.crossfeedFeedDb,
            replayGainDb = if (dsp.replayGainMode != ReplayGainMode.OFF) dsp.replayGainUntaggedPreampDb else 0.0,
            balanceDb = profile.balanceDb,
            volumeLinear = linearVol,
            bypassSoftwareVolume = bypassSoftVol,
            ditherMode = dsp.ditherMode.ordinal,
            reverbMix = if (dsp.bitPerfectMode) 0.0 else (dsp.audioModReverbPercent / 100.0),
            reverbRoomId = dsp.audioModReverbRoom.ordinal,
            orbit8dDepth = if (dsp.bitPerfectMode) 0.0 else (dsp.audioMod8dIntensity / 100.0),
            clickPopRampMs = vol.clickPopRampMs
        )
    }

    fun syncEditedTrackMetadata(updatedTrack: AudioTrack, notice: String? = null) {
        _playbackState.update { cur ->
            val updatedQueue = cur.queue.map { item ->
                if (item.id == updatedTrack.id) updatedTrack else item
            }
            val updatedCurrent = cur.currentTrack?.let { ct ->
                if (ct.id == updatedTrack.id) updatedTrack else ct
            }
            cur.copy(
                currentTrack = updatedCurrent,
                queue = updatedQueue,
                statusNotice = notice ?: cur.statusNotice
            )
        }
        if (_playbackState.value.currentTrack?.id == updatedTrack.id) {
            pushLockScreenNotification(force = true)
        }
    }

    private fun startTelemetryLoop() {
        telemetryPollJob?.cancel()
        telemetryPollJob = scope.launch {
            while (isActive) {
                delay(250L)
                val state = _playbackState.value
                if (state.currentTrack == null) continue

                when (activeBackend) {
                    ActiveBackend.PROGRESSIVE_STREAM -> {
                        val snap = progressivePlayer.getSnapshot()
                        val effectiveDur = if (snap.durationMs > 0L) snap.durationMs else state.durationMs

                        // A-B Loop check for progressive streams
                        if (state.abLoop.isActive && snap.isPlaying) {
                            val bMs = state.abLoop.pointBMs
                            val aMs = state.abLoop.pointAMs
                            if (aMs != null && bMs != null && snap.positionMs >= bMs) {
                                progressivePlayer.seekTo(aMs)
                                continue
                            }
                        }

                        // Pre-resolve next YT track URL ~25s before current track ends so Track 1 -> Track 2 is instant even on 1-hour mixes!
                        val curGen = playbackGeneration.get()
                        if (effectiveDur > 30_000L && (effectiveDur - snap.positionMs) in 1L..25_000L && preEndPrefetchedGen != curGen) {
                            preEndPrefetchedGen = curGen
                            prefetchNextTrack(curGen)
                        }

                        _playbackState.update {
                            it.copy(
                                positionMs = snap.positionMs,
                                durationMs = effectiveDur,
                                streamCacheFraction = snap.bufferedFraction
                            )
                        }
                        if (snap.isPlaying) {
                            rebuildSignalPath(dspRepository.state.value, null, snap)
                            pushLockScreenNotification(force = false)
                        }
                    }

                    ActiveBackend.NATIVE_LOCAL -> {
                        if (state.isBuffering) continue
                        val snap = parseNativeTelemetry()

                        if (snap.streamDisconnected && state.isPlaying) {
                            val hw = lastHardwareInfo
                            val targetId = if (hw?.isUsbDac == true) hw.audioDeviceId else 0
                            val ok = withTimeoutOrNull(2000L) {
                                withContext(Dispatchers.IO) {
                                    NativeBridge.reopenOutput(targetId, dspRepository.state.value.bitPerfectMode)
                                }
                            } ?: false
                            if (!ok) {
                                _playbackState.update { it.copy(isPlaying = false) }
                                pushLockScreenNotification(force = true)
                            }
                            continue
                        }

                        if (snap.gaplessTransitions > lastGaplessCount) {
                            lastGaplessCount = snap.gaplessTransitions
                            if (state.queue.isNotEmpty()) {
                                val nextIdx = (state.currentIndex + 1) % state.queue.size
                                _playbackState.update {
                                    it.copy(
                                        currentIndex = nextIdx,
                                        currentTrack = state.queue[nextIdx],
                                        positionMs = snap.positionMs,
                                        durationMs = if (snap.durationMs > 0) snap.durationMs else state.queue[nextIdx].durationMs
                                    )
                                }
                                pushLockScreenNotification(force = true)
                                prefetchNextTrack(playbackGeneration.get())
                                continue
                            }
                        }

                        if (snap.trackEnded && state.isPlaying) {
                            handleCurrentTrackCompleted()
                            continue
                        }

                        if (state.isPlaying) {
                            _playbackState.update {
                                it.copy(
                                    positionMs = snap.positionMs,
                                    durationMs = if (snap.durationMs > 0) snap.durationMs else it.durationMs
                                )
                            }
                            rebuildSignalPath(dspRepository.state.value, snap, null)
                            pushLockScreenNotification(force = false)
                        }
                    }

                    ActiveBackend.NONE -> Unit
                }
            }
        }
    }

    private data class NativeSnap(
        val isPlaying: Boolean = false,
        val trackEnded: Boolean = false,
        val streamDisconnected: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val sourceSampleRateHz: Int = 0,
        val sourceBitDepth: Int = 0,
        val sourceBitrateKbps: Int = 0,
        val sourceCodec: String = "",
        val outputSampleRateHz: Int = 0,
        val outputBitDepth: Int = 0,
        val framesPerBurst: Int = 0,
        val isBitPerfectVerified: Boolean = false,
        val outputDriverNote: String = "",
        val gaplessTransitions: Long = 0L
    )

    private fun parseNativeTelemetry(): NativeSnap {
        return try {
            val raw = NativeBridge.getTelemetryJson()
            val obj = JSONObject(raw)
            NativeSnap(
                isPlaying = obj.optBoolean("isPlaying", false),
                trackEnded = obj.optBoolean("trackEnded", false),
                streamDisconnected = obj.optBoolean("streamDisconnected", false),
                positionMs = obj.optLong("positionMs", 0L),
                durationMs = obj.optLong("durationMs", 0L),
                sourceSampleRateHz = obj.optInt("sourceSampleRateHz", 0),
                sourceBitDepth = obj.optInt("sourceBitDepth", 0),
                sourceBitrateKbps = obj.optInt("sourceBitrateKbps", 0),
                sourceCodec = obj.optString("sourceCodec", ""),
                outputSampleRateHz = obj.optInt("outputSampleRateHz", 0),
                outputBitDepth = obj.optInt("outputBitDepth", 0),
                framesPerBurst = obj.optInt("framesPerBurst", 0),
                isBitPerfectVerified = obj.optBoolean("isBitPerfectVerified", false),
                outputDriverNote = obj.optString("outputDriverNote", ""),
                gaplessTransitions = obj.optLong("gaplessTransitions", 0L)
            )
        } catch (_: Exception) {
            NativeSnap()
        }
    }

    private fun requestAudioFocus() {
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioManager.requestAudioFocus(req)
        } catch (_: Exception) {
        }
    }

    private fun pushLockScreenNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifPushMs < 2500L) return
        lastNotifPushMs = now
        val state = _playbackState.value
        val track = state.currentTrack ?: return
        try {
            val intent = Intent(context, MizzPlaybackService::class.java).apply {
                action = MizzPlaybackService.ACTION_UPDATE
                putExtra("title", track.title)
                putExtra("artist", track.artist)
                putExtra("artUri", track.artworkUri)
                putExtra("isPlaying", state.isPlaying)
                putExtra("positionMs", state.positionMs)
                putExtra("durationMs", state.durationMs)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun rebuildSignalPath(
        dsp: DspChainState,
        nativeSnap: NativeSnap?,
        streamSnap: StreamPlaybackSnapshot?
    ) {
        val state = _playbackState.value
        val prefs = _preferences.value
        val track = state.currentTrack
        val hw = lastHardwareInfo
        val isProgressive = activeBackend == ActiveBackend.PROGRESSIVE_STREAM

        val actualOutRate = when {
            isProgressive -> streamSnap?.sampleRateHz?.takeIf { it > 0 } ?: track?.sampleRateHz ?: 48000
            else -> nativeSnap?.outputSampleRateHz?.takeIf { it > 0 } ?: 0
        }
        val outRateStr = formatRate(actualOutRate)
        val driverHeadline = when {
            isProgressive -> "Progressive HTTP · Media3"
            hw?.bitPerfectApiConfigured == true -> "Android 14+ Bit-Perfect USB"
            nativeSnap?.outputDriverNote?.isNotBlank() == true -> nativeSnap.outputDriverNote
            hw?.isUsbDac == true -> "USB DAC · AAudio Direct"
            else -> "AAudio Direct"
        }

        if (track == null) {
            _playbackState.update {
                it.copy(
                    signalPath = SignalPathState(
                        quality = SignalPathQuality.IDLE,
                        compactLabel = "Standby · $driverHeadline",
                        sourceStage = SignalStage("1. Source File", "No Track Selected", "Select audio from Library or Stream", false),
                        dspStage = SignalStage(
                            "2. DSP Pipeline",
                            if (dsp.bitPerfectMode) "Pure Bit-Perfect Bypass" else "64-Bit Float Engine Ready",
                            if (dsp.bitPerfectMode) "All DSP & software volume bypassed" else "Double-precision DSP standby",
                            true
                        ),
                        driverStage = SignalStage("3. Output Driver", driverHeadline, "Click/Pop Ramp ${state.volume.clickPopRampMs} ms", true),
                        hardwareStage = SignalStage(
                            "4. Final DAC Output",
                            state.volume.connectedDeviceName,
                            hw?.vidPidHex?.let { "USB VID:PID $it" } ?: "Android ${Build.VERSION.RELEASE}",
                            true
                        ),
                        diagnosticMessage = hw?.diagnosticNote
                    )
                )
            }
            return
        }

        val srcRate = when {
            isProgressive -> streamSnap?.sampleRateHz?.takeIf { it > 0 } ?: track.sampleRateHz
            else -> nativeSnap?.sourceSampleRateHz?.takeIf { it > 0 } ?: track.sampleRateHz
        }
        val srcDepth = if (isProgressive) 16 else (nativeSnap?.sourceBitDepth?.takeIf { it > 0 } ?: track.bitDepth)
        val srcCodec = when {
            isProgressive -> streamSnap?.codec?.ifBlank { track.codec } ?: track.codec
            else -> nativeSnap?.sourceCodec?.ifBlank { track.codec } ?: track.codec
        }
        val srcRateText = formatRate(srcRate)
        val srcDepthText = if (srcDepth > 0) "${srcDepth}-bit" else "Auto"
        val effectiveBitrate = streamSnap?.bitrateKbps?.takeIf { it > 0 } ?: track.bitrateKbps
        val bitrateText = if (effectiveBitrate > 0) " · $effectiveBitrate kbps" else ""

        val activeModules = buildList {
            if (dsp.equalizerEnabled) add("PEQ (${dsp.activeIemProfile.bands.count { it.enabled }} bands, ${String.format(Locale.US, "%+.1f", dsp.autoPreampDb)} dB)")
            if (dsp.crossfeedEnabled && !isProgressive) add("BS2B Crossfeed")
            if (dsp.replayGainMode != ReplayGainMode.OFF && !isProgressive) add("ReplayGain (${dsp.replayGainMode.label})")
            if (dsp.audioModPreset != AudioModPreset.ORIGINAL || dsp.audioModReverbPercent > 0 || dsp.audioMod8dIntensity > 0) {
                add("AudioMod (${dsp.audioModPreset.displayName})")
            }
            if (kotlin.math.abs(dsp.activeIemProfile.balanceDb) >= 0.05) {
                add("Balance ${String.format(Locale.US, "%+.1f", dsp.activeIemProfile.balanceDb)} dB")
            }
        }

        val rateMatched = actualOutRate == 0 || srcRate == 0 || actualOutRate == srcRate
        val verifiedBitPerfect = !isProgressive && dsp.bitPerfectMode && track.isLossless &&
            (hw?.bitPerfectApiConfigured == true || nativeSnap?.isBitPerfectVerified == true) && rateMatched

        val quality = when {
            verifiedBitPerfect -> SignalPathQuality.BIT_PERFECT
            dsp.isAnyDspActive -> SignalPathQuality.ENHANCED_64BIT
            else -> SignalPathQuality.STANDARD
        }

        val compact = buildString {
            append(srcCodec.uppercase(Locale.US))
            if (srcRate > 0) append(" ").append(srcRateText)
            if (srcDepth > 0 && !isProgressive) append("/").append(srcDepth).append("b")
            append(" · ")
            append(if (verifiedBitPerfect) "Bit-Perfect" else driverHeadline)
        }

        val outDetail = if (isProgressive) {
            val pct = (state.streamCacheFraction.coerceIn(0f, 1f) * 100f).toInt()
            "Chunked Range Streaming · Buffered $pct%"
        } else {
            buildString {
                if (actualOutRate > 0) append("Negotiated $outRateStr")
                if (nativeSnap != null && nativeSnap.framesPerBurst > 0) append(" · Burst ${nativeSnap.framesPerBurst} frames")
                if (actualOutRate > 0 && srcRate > 0 && actualOutRate != srcRate) {
                    append(" · 64-bit Hermite Resampled")
                }
            }.ifBlank { "Ramp ${state.volume.clickPopRampMs} ms · Buffer ${prefs.usbBufferMs} ms" }
        }

        _playbackState.update {
            it.copy(
                signalPath = SignalPathState(
                    quality = quality,
                    compactLabel = compact,
                    sourceStage = SignalStage(
                        title = "1. Source File",
                        headline = "${srcCodec.uppercase(Locale.US)} · $srcRateText / $srcDepthText$bitrateText",
                        detail = if (track.isSavedLocally) "Local Storage" else "Progressive Stream + Cache",
                        isLossless = track.isLossless
                    ),
                    dspStage = SignalStage(
                        title = "2. DSP Pipeline",
                        headline = when {
                            dsp.bitPerfectMode -> "Bypassed (Pure Bit-Perfect)"
                            activeModules.isEmpty() -> "64-Bit Float Pass-Through"
                            else -> "64-Bit Double-Precision Active"
                        },
                        detail = when {
                            dsp.bitPerfectMode -> "PEQ, Crossfeed, ReplayGain, AudioMod & software gain bypassed"
                            activeModules.isEmpty() -> "Zero EQ applied · Dither: ${dsp.ditherMode.label}"
                            else -> activeModules.joinToString(" · ")
                        },
                        isLossless = dsp.bitPerfectMode || activeModules.isEmpty()
                    ),
                    driverStage = SignalStage(
                        title = "3. Output Driver",
                        headline = driverHeadline,
                        detail = outDetail,
                        isLossless = verifiedBitPerfect || (!isProgressive && actualOutRate == srcRate && srcRate > 0)
                    ),
                    hardwareStage = SignalStage(
                        title = "4. Final DAC Output",
                        headline = state.volume.connectedDeviceName,
                        detail = if (state.volume.hardwareVolumeActive) {
                            "UAC2 Hardware Volume · ${state.volume.formattedReadout()} (Cap ${state.volume.maxVolumeCapStep}%)"
                        } else {
                            "Fine Volume ${state.volume.formattedReadout()} · Cap ${state.volume.maxVolumeCapStep}%"
                        },
                        isLossless = verifiedBitPerfect
                    ),
                    diagnosticMessage = hw?.diagnosticNote
                )
            )
        }
    }

    private fun formatRate(rateHz: Int): String = when {
        rateHz <= 0 -> "Native"
        rateHz >= 1_000_000 -> String.format(Locale.US, "%.2f MHz", rateHz / 1_000_000.0)
        rateHz % 1000 == 0 -> "${rateHz / 1000} kHz"
        else -> String.format(Locale.US, "%.1f kHz", rateHz / 1000.0)
    }

    private fun stepToDb(step: Int): Float = if (step <= 0) -60.0f else -((100 - step) * 0.5f)
    private fun currentTimeStamp(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
