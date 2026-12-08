package com.mizz.player.audio.stream

import com.mizz.player.audio.explore.TrackMatcher
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.TrackSourceType
import com.mizz.player.library.model.findMatchingLocalTrack
import com.mizz.player.library.repository.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class DownloadQueueUiState(
    val activeTrackKey: String? = null,
    val activeTrackTitle: String = "",
    /** `-1f` = indeterminate/probing, `0f..1f` = live combined download + encode + save progress. */
    val activeTrackProgress: Float = -1f,
    val queuedTrackKeys: Set<String> = emptySet(),
    val completedCount: Int = 0,
    val totalBatchCount: Int = 0,
    val isBatchCompletedNoticeVisible: Boolean = false,
    /** Per-playlist batch tracking for accurate Download All progress and scoped cancellation. */
    val ownerBatchInitialCounts: Map<String, Int> = emptyMap(),
    val ownerBatchKeys: Map<String, Set<String>> = emptyMap()
) {
    val activeAndQueuedKeys: Set<String>
        get() = if (activeTrackKey != null) queuedTrackKeys + activeTrackKey else queuedTrackKeys

    val remainingCount: Int
        get() = (if (activeTrackKey != null) 1 else 0) + queuedTrackKeys.size

    val isBannerVisible: Boolean
        get() = remainingCount > 0 || isBatchCompletedNoticeVisible

    fun isTrackActiveOrQueued(trackKey: String): Boolean =
        trackKey == activeTrackKey || trackKey in queuedTrackKeys

    fun progressForTrack(trackKey: String): Float =
        if (trackKey == activeTrackKey) activeTrackProgress else -1f

    /**
     * Returns true when a playlist Download All batch is actively running for [ownerId],
     * OR when every remaining unsaved track in that playlist is currently active/queued.
     */
    fun isBatchActiveForOwner(ownerId: String, unsavedTrackKeys: List<String>): Boolean {
        if (unsavedTrackKeys.isEmpty()) return false
        val tracked = ownerBatchKeys[ownerId]
        if (tracked != null && tracked.any { isTrackActiveOrQueued(it) }) {
            return true
        }
        return unsavedTrackKeys.all { isTrackActiveOrQueued(it) }
    }

    /**
     * Computes aggregate `0f..1f` progress across an opened playlist's Download All batch,
     * returning `-1f` while still probing/queued before the first track reports byte progress.
     */
    fun progressForOwnerBatch(ownerId: String, unsavedTrackKeys: List<String>): Float {
        if (unsavedTrackKeys.isEmpty()) return -1f
        val batchKeys = ownerBatchKeys[ownerId]?.takeIf { it.isNotEmpty() } ?: unsavedTrackKeys.toSet()
        val remainingInBatch = batchKeys.count { isTrackActiveOrQueued(it) }
        if (remainingInBatch <= 0) return -1f

        val effectiveTotal = maxOf(ownerBatchInitialCounts[ownerId] ?: batchKeys.size, remainingInBatch)
        val completedInOwnerBatch = (effectiveTotal - remainingInBatch).coerceAtLeast(0)
        val activeBelongsToBatch = activeTrackKey != null && activeTrackKey in batchKeys
        val activeFrac = if (activeBelongsToBatch && activeTrackProgress >= 0f) {
            activeTrackProgress.coerceIn(0f, 1f)
        } else {
            0f
        }

        if (completedInOwnerBatch == 0 && (!activeBelongsToBatch || activeTrackProgress < 0f)) {
            return -1f
        }
        return ((completedInOwnerBatch + activeFrac) / effectiveTotal.toFloat()).coerceIn(0f, 1f)
    }
}

fun canonicalDownloadKey(track: AudioTrack): String = when {
    !track.externalSourceId.isNullOrBlank() -> "ext_${track.externalSourceId}"
    !track.youtubeVideoId.isNullOrBlank() -> "yt_${track.youtubeVideoId}"
    else -> track.id
}

/**
 * Immediate, full-speed, deadlock-free on-demand track download queue:
 * - Strict single-copy protection (rejects already-downloaded or already-queued tracks)
 * - Automatic keyless Spotify -> YouTube Music audio bridging via [TrackMatcher] while preserving
 *   Spotify's clean title, artist, album, year, and high-res square artwork in downloaded file tags
 * - Immediate multi-socket disconnect + coroutine cancellation on `"×"` cancel (next queued track starts right away!)
 * - Live `activeTrackProgress` (`-1f` indeterminate -> `0f..1f` real byte & encode progress)
 * - Bounded per-track timeout with guaranteed cleanup & concise error callback on failure (zero popups on normal start/success)
 */
@Singleton
class TrackDownloadManager @Inject constructor(
    private val streamEngine: NetworkStreamEngine,
    private val trackMatcher: TrackMatcher,
    private val libraryRepository: LibraryRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _queueState = MutableStateFlow(DownloadQueueUiState())
    val queueState: StateFlow<DownloadQueueUiState> = _queueState.asStateFlow()

    private val pendingQueue = ArrayDeque<Pair<String, AudioTrack>>()
    private var activeKey: String? = null
    private var activeTitle: String = ""
    private var activeProgress: Float = -1f
    private var activeCancelFlag = AtomicBoolean(false)
    private var activeConns: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet()
    private var activeItemDeferred: Deferred<TrackDownloadResult>? = null
    private var workerJob: Job? = null
    private var hideBannerJob: Job? = null

    private var completedInBatch = 0
    private var totalInBatch = 0
    private val ownerBatchKeys = LinkedHashMap<String, MutableSet<String>>()
    private val ownerBatchInitialCounts = LinkedHashMap<String, Int>()

    @Volatile
    var onTrackDownloadedListener: ((originalTrack: AudioTrack, savedTrack: AudioTrack) -> Unit)? = null

    @Volatile
    var onDownloadLogListener: ((level: String, message: String) -> Unit)? = null

    @Volatile
    var onDownloadErrorListener: ((errorMessage: String) -> Unit)? = null

    private fun isAlreadySavedLocally(track: AudioTrack, existingLocalTracks: List<AudioTrack>): Boolean {
        if (track.isSavedLocally) return true
        val cachedYt = trackMatcher.getCachedVideoIdImmediate(track.externalSourceId)
        val quickMap = if (cachedYt != null && !track.externalSourceId.isNullOrBlank()) {
            mapOf(track.externalSourceId!! to cachedYt)
        } else emptyMap()
        return findMatchingLocalTrack(track, existingLocalTracks, quickMap) != null
    }

    fun enqueue(track: AudioTrack, existingLocalTracks: List<AudioTrack>) {
        if (isAlreadySavedLocally(track, existingLocalTracks)) return

        val key = canonicalDownloadKey(track)

        // Single-copy guard against duplicate concurrent / queued jobs
        if (key == activeKey || pendingQueue.any { it.first == key }) return

        hideBannerJob?.cancel()
        if (activeKey == null && pendingQueue.isEmpty()) {
            completedInBatch = 0
            totalInBatch = 0
        }
        pendingQueue.addLast(key to track)
        totalInBatch++
        publishState(showCompletedBanner = false)
        ensureWorkerRunning()
    }

    /**
     * Enqueues all unsaved tracks from an opened playlist strictly in ascending order (`0, 1, 2, ...`),
     * honoring single-copy protection and tracking aggregate batch progress under [batchOwnerId].
     */
    fun enqueueBatch(
        tracks: List<AudioTrack>,
        existingLocalTracks: List<AudioTrack>,
        batchOwnerId: String? = null
    ) {
        if (tracks.isEmpty()) return
        val localSaved = existingLocalTracks.filter { it.isSavedLocally }
        val eligibleKeysForOwner = LinkedHashSet<String>()
        var addedAny = false

        hideBannerJob?.cancel()
        if (activeKey == null && pendingQueue.isEmpty()) {
            completedInBatch = 0
            totalInBatch = 0
        }

        for (track in tracks) {
            if (isAlreadySavedLocally(track, localSaved)) continue
            val key = canonicalDownloadKey(track)
            eligibleKeysForOwner += key
            if (key == activeKey || pendingQueue.any { it.first == key }) continue
            pendingQueue.addLast(key to track)
            totalInBatch++
            addedAny = true
        }

        if (batchOwnerId != null && eligibleKeysForOwner.isNotEmpty()) {
            val currentSet = ownerBatchKeys.getOrPut(batchOwnerId) { LinkedHashSet() }
            currentSet.addAll(eligibleKeysForOwner)
            val prevInitial = ownerBatchInitialCounts[batchOwnerId] ?: 0
            ownerBatchInitialCounts[batchOwnerId] = maxOf(prevInitial, currentSet.size)
        }

        if (addedAny || (batchOwnerId != null && eligibleKeysForOwner.isNotEmpty())) {
            publishState(showCompletedBanner = false)
            ensureWorkerRunning()
        }
    }

    fun cancelTrack(trackKey: String) {
        removeKeyFromOwnerBatches(trackKey)
        if (trackKey == activeKey) {
            abortActiveExecution()
            activeKey = null
            activeTitle = ""
            activeProgress = -1f
            totalInBatch = (totalInBatch - 1).coerceAtLeast(completedInBatch)
            if (pendingQueue.isEmpty() && completedInBatch == 0) {
                resetBatchImmediately()
            } else {
                publishState(showCompletedBanner = false)
            }
            return
        }
        val removed = pendingQueue.removeAll { it.first == trackKey }
        if (removed) {
            totalInBatch = (totalInBatch - 1).coerceAtLeast(completedInBatch)
            if (activeKey == null && pendingQueue.isEmpty()) {
                resetBatchImmediately()
            } else {
                publishState(showCompletedBanner = false)
            }
        }
    }

    /**
     * Cancels all active and queued downloads associated with an opened playlist batch ([ownerId])
     * without affecting already-completed local files or unrelated downloads from other sources.
     */
    fun cancelOwnerBatch(ownerId: String, fallbackTrackKeys: Set<String>) {
        val tracked = ownerBatchKeys.remove(ownerId).orEmpty()
        ownerBatchInitialCounts.remove(ownerId)
        val targetKeys = tracked + fallbackTrackKeys
        if (targetKeys.isEmpty()) return

        var removedCount = 0
        val iter = pendingQueue.iterator()
        while (iter.hasNext()) {
            val (k, _) = iter.next()
            if (k in targetKeys) {
                iter.remove()
                removedCount++
                removeKeyFromOwnerBatches(k)
            }
        }

        val currentActive = activeKey
        if (currentActive != null && currentActive in targetKeys) {
            removeKeyFromOwnerBatches(currentActive)
            abortActiveExecution()
            activeKey = null
            activeTitle = ""
            activeProgress = -1f
            removedCount++
        }

        if (removedCount > 0) {
            totalInBatch = (totalInBatch - removedCount).coerceAtLeast(completedInBatch)
        }
        if (activeKey == null && pendingQueue.isEmpty()) {
            resetBatchImmediately()
        } else {
            publishState(showCompletedBanner = false)
        }
    }

    private fun removeKeyFromOwnerBatches(trackKey: String) {
        val iter = ownerBatchKeys.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.remove(trackKey)) {
                val curInit = ownerBatchInitialCounts[entry.key] ?: entry.value.size
                val nextInit = (curInit - 1).coerceAtLeast(entry.value.size)
                if (entry.value.isEmpty()) {
                    iter.remove()
                    ownerBatchInitialCounts.remove(entry.key)
                } else {
                    ownerBatchInitialCounts[entry.key] = nextInit
                }
            }
        }
    }

    fun cancelAll() {
        pendingQueue.clear()
        ownerBatchKeys.clear()
        ownerBatchInitialCounts.clear()
        if (activeKey != null) {
            abortActiveExecution()
            activeKey = null
            activeTitle = ""
            activeProgress = -1f
        }
        resetBatchImmediately()
    }

    private fun abortActiveExecution() {
        activeCancelFlag.set(true)
        val connsToClose = activeConns.toList()
        activeConns.clear()
        val deferred = activeItemDeferred
        activeItemDeferred = null
        deferred?.cancel()
        if (connsToClose.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                for (conn in connsToClose) {
                    runCatching { conn.disconnect() }
                }
            }
        }
    }

    private fun ensureWorkerRunning() {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch {
            while (pendingQueue.isNotEmpty()) {
                val (key, track) = pendingQueue.removeFirst()
                val cancelFlag = AtomicBoolean(false)
                val conns = ConcurrentHashMap.newKeySet<HttpURLConnection>()

                activeKey = key
                activeTitle = track.title
                activeProgress = -1f
                activeCancelFlag = cancelFlag
                activeConns = conns
                publishState(showCompletedBanner = false)

                val startedAtMs = System.currentTimeMillis()
                val lastActivityAtMs = AtomicLong(startedAtMs)
                val stalledFlag = AtomicBoolean(false)

                val itemDeferred = scope.async(Dispatchers.IO) {
                    var trackToDownload = track
                    if (trackToDownload.youtubeVideoId.isNullOrBlank() &&
                        trackToDownload.sourceType == TrackSourceType.SPOTIFY_REFERENCE
                    ) {
                        if (cancelFlag.get()) return@async TrackDownloadResult(cancelled = true)
                        onDownloadLogListener?.invoke("INFO", "Matching \"${trackToDownload.title}\" on YouTube Music...")
                        val match = trackMatcher.resolveYouTubeVideoId(
                            spotifyTrackId = trackToDownload.externalSourceId,
                            title = trackToDownload.title,
                            artist = trackToDownload.artist,
                            durationMs = trackToDownload.durationMs
                        )
                        lastActivityAtMs.set(System.currentTimeMillis())
                        if (cancelFlag.get()) return@async TrackDownloadResult(cancelled = true)
                        if (match == null) {
                            val msg = "No matching YouTube audio found for \"${trackToDownload.title}\""
                            onDownloadLogListener?.invoke("ERROR", msg)
                            return@async TrackDownloadResult(errorMessage = msg)
                        }
                        // Preserve Spotify's exact clean title, artist, album, year & high-res square cover!
                        trackToDownload = trackToDownload.copy(
                            youtubeVideoId = match.youtubeVideoId,
                            path = "https://www.youtube.com/watch?v=${match.youtubeVideoId}",
                            contentUri = "https://www.youtube.com/watch?v=${match.youtubeVideoId}"
                        )
                        onDownloadLogListener?.invoke("OK", "Matched \"${trackToDownload.title}\" -> ${match.youtubeVideoId}")
                    }

                    streamEngine.saveCachedTrackAsTaggedMp3(
                        track = trackToDownload,
                        isCancelled = { cancelFlag.get() },
                        activeConns = conns,
                        onProgress = { progress ->
                            lastActivityAtMs.set(System.currentTimeMillis())
                            scope.launch {
                                if (activeKey == key && !cancelFlag.get()) {
                                    activeProgress = progress
                                    publishState(showCompletedBanner = false)
                                }
                            }
                        },
                        onLog = { lvl, msg ->
                            lastActivityAtMs.set(System.currentTimeMillis())
                            onDownloadLogListener?.invoke(lvl, msg)
                        }
                    )
                }
                activeItemDeferred = itemDeferred

                // Activity-based stall watchdog: allows 1-hour+ (60-120 MB) downloads to finish
                // smoothly while still aborting truly frozen/stalled connections after 40s of zero progress.
                val maxWallClockMs = maxOf(180_000L, track.durationMs / 4L + 180_000L).coerceAtMost(900_000L)
                val watchdogJob = scope.launch(Dispatchers.Default) {
                    while (itemDeferred.isActive && !cancelFlag.get()) {
                        delay(2_000L)
                        val now = System.currentTimeMillis()
                        val idleMs = now - lastActivityAtMs.get()
                        val elapsedMs = now - startedAtMs
                        if (idleMs >= 40_000L || elapsedMs >= maxWallClockMs) {
                            stalledFlag.set(true)
                            cancelFlag.set(true)
                            for (c in conns.toList()) {
                                runCatching { c.disconnect() }
                            }
                            itemDeferred.cancel()
                            break
                        }
                    }
                }

                var timedOut = false
                val result: TrackDownloadResult = try {
                    itemDeferred.await()
                } catch (_: CancellationException) {
                    if (stalledFlag.get()) {
                        timedOut = true
                        TrackDownloadResult(errorMessage = "Download stalled — check connection and try again")
                    } else {
                        // Expected when user tapped "×" on this track — keep outer worker loop alive for remaining queued items!
                        TrackDownloadResult(cancelled = true)
                    }
                } catch (e: Exception) {
                    TrackDownloadResult(errorMessage = "Download failed: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    watchdogJob.cancel()
                    if (activeItemDeferred === itemDeferred) {
                        activeItemDeferred = null
                    }
                    val leftoverConns = conns.toList()
                    conns.clear()
                    if (leftoverConns.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            for (c in leftoverConns) runCatching { c.disconnect() }
                        }
                    }
                }

                if (activeKey == key) {
                    activeKey = null
                    activeTitle = ""
                    activeProgress = -1f
                }

                val saved = result.savedTrack
                if (!cancelFlag.get() && !result.cancelled && saved != null) {
                    libraryRepository.upsertLocalDownloadedTrack(saved)
                    completedInBatch++
                    onTrackDownloadedListener?.invoke(track, saved)
                } else if (timedOut || (!cancelFlag.get() && !result.cancelled)) {
                    removeKeyFromOwnerBatches(key)
                    totalInBatch = (totalInBatch - 1).coerceAtLeast(completedInBatch)
                    val err = result.errorMessage ?: "Download failed for \"${track.title}\""
                    if (timedOut) {
                        onDownloadLogListener?.invoke("ERROR", "Download stalled for \"${track.title}\" (no progress for 40s)")
                    }
                    onDownloadErrorListener?.invoke(err)
                }
                publishState(showCompletedBanner = false)
            }

            val hadMultiCompleted = totalInBatch > 1 && completedInBatch > 0
            if (hadMultiCompleted) {
                publishState(showCompletedBanner = true)
                hideBannerJob?.cancel()
                hideBannerJob = scope.launch {
                    delay(1800L)
                    if (activeKey == null && pendingQueue.isEmpty()) {
                        resetBatchImmediately()
                    }
                }
            } else {
                resetBatchImmediately()
            }
        }
    }

    private fun resetBatchImmediately() {
        hideBannerJob?.cancel()
        completedInBatch = 0
        totalInBatch = 0
        activeProgress = -1f
        activeTitle = ""
        ownerBatchKeys.clear()
        ownerBatchInitialCounts.clear()
        _queueState.value = DownloadQueueUiState()
    }

    private fun publishState(showCompletedBanner: Boolean) {
        val queuedSet = pendingQueue.map { it.first }.toSet()
        val liveKeys = if (activeKey != null) queuedSet + activeKey!! else queuedSet

        // Prune finished owner batches once none of their tracked keys remain active or queued
        val ownerIter = ownerBatchKeys.entries.iterator()
        while (ownerIter.hasNext()) {
            val entry = ownerIter.next()
            if (entry.value.none { it in liveKeys }) {
                ownerIter.remove()
                ownerBatchInitialCounts.remove(entry.key)
            }
        }

        _queueState.value = DownloadQueueUiState(
            activeTrackKey = activeKey,
            activeTrackTitle = if (activeKey != null) activeTitle else "",
            activeTrackProgress = if (activeKey != null) activeProgress else -1f,
            queuedTrackKeys = queuedSet,
            completedCount = completedInBatch,
            totalBatchCount = totalInBatch,
            isBatchCompletedNoticeVisible = showCompletedBanner,
            ownerBatchInitialCounts = ownerBatchInitialCounts.toMap(),
            ownerBatchKeys = ownerBatchKeys.mapValues { it.value.toSet() }
        )
    }
}
