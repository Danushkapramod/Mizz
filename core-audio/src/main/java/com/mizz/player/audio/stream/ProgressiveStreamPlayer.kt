package com.mizz.player.audio.stream

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.mizz.player.dsp.model.DspChainState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class StreamPlaybackSnapshot(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val sampleRateHz: Int = 0,
    val bitrateKbps: Int = 0,
    val codec: String = ""
)

/**
 * Instant progressive HTTP/YouTube player backed by Media3 ExoPlayer + SimpleCache + YouTubeChunkedDataSource.
 *
 * Key guarantees:
 * - Starts playback within 1–2 seconds (even on 1-hour+ YouTube videos) via 1,200 ms playback buffer threshold.
 * - Supports immediate seeking to any timestamp via HTTP Range requests.
 * - Progressively caches played/buffered chunks to disk (`media3_stream_cache`, 256 MB LRU) keyed by stable video ID.
 * - Runs live 64-bit PEQ / Balance / Fine Volume via `MizzExoDspAudioProcessor`.
 * - Strictly isolated from `MizzNativePlayer` (local files), guarded by monotonic `generation` tokens so stale events never leak.
 */
@Singleton
@OptIn(UnstableApi::class)
class ProgressiveStreamPlayer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    interface Listener {
        fun onBufferingChanged(generation: Long, isBuffering: Boolean)
        fun onReady(generation: Long, durationMs: Long, isPlaying: Boolean)
        fun onIsPlayingChanged(generation: Long, isPlaying: Boolean)
        fun onTrackEnded(generation: Long)
        fun onStreamError(generation: Long, httpCode: Int?, message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val dspProcessor = MizzExoDspAudioProcessor()
    private val uriUserAgents = ConcurrentHashMap<String, String>()
    private val uriContentLengths = ConcurrentHashMap<String, Long>()

    private val defaultUa = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36"

    private var simpleCache: SimpleCache? = null
    private var exoPlayer: ExoPlayer? = null

    @Volatile
    private var activeGeneration: Long = -1L

    @Volatile
    private var listener: Listener? = null

    @Volatile
    private var endedReportedForGen: Long = -1L

    fun setListener(l: Listener) {
        listener = l
    }

    private fun getOrCreateCache(): SimpleCache {
        simpleCache?.let { return it }
        val cacheDir = File(context.cacheDir, "media3_stream_cache").apply { if (!exists()) mkdirs() }
        val evictor = LeastRecentlyUsedCacheEvictor(256L * 1024L * 1024L) // 256 MB progressive LRU cache
        val dbProvider = StandaloneDatabaseProvider(context)
        return SimpleCache(cacheDir, evictor, dbProvider).also { simpleCache = it }
    }

    private fun ensurePlayerOnMain(): ExoPlayer {
        exoPlayer?.let { return it }

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(dspProcessor))
                    .setEnableFloatOutput(false) // Keep PCM-16 into our 64-bit internal PEQ processor
                    .build()
            }
        }

        // Fast-start progressive load control: starts audio as soon as 1.2s is buffered!
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                60_000, // maxBufferMs
                1_200,  // bufferForPlaybackMs (instant startup even on 1-hour mixes!)
                2_000   // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(false) // Managed centrally by AudioEngineRepository
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val gen = activeGeneration
                if (gen < 0L) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        listener?.onBufferingChanged(gen, true)
                    }
                    Player.STATE_READY -> {
                        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                        listener?.onReady(gen, dur, player.isPlaying)
                    }
                    Player.STATE_ENDED -> {
                        if (endedReportedForGen != gen) {
                            endedReportedForGen = gen
                            listener?.onTrackEnded(gen)
                        }
                    }
                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val gen = activeGeneration
                if (gen < 0L) return
                listener?.onIsPlayingChanged(gen, isPlaying)
            }

            override fun onPlayerError(error: PlaybackException) {
                val gen = activeGeneration
                if (gen < 0L) return
                var httpCode: Int? = null
                var cause: Throwable? = error.cause
                while (cause != null) {
                    if (cause is HttpDataSource.InvalidResponseCodeException) {
                        httpCode = cause.responseCode
                        break
                    }
                    cause = cause.cause
                }
                listener?.onStreamError(gen, httpCode, error.localizedMessage ?: error.errorCodeName)
            }
        })

        exoPlayer = player
        return player
    }

    fun playProgressive(
        generation: Long,
        audioUrl: String,
        cacheKey: String,
        userAgent: String,
        contentLength: Long,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true
    ) {
        runOnMain {
            activeGeneration = generation
            endedReportedForGen = -1L

            if (uriUserAgents.size > 64) uriUserAgents.clear()
            if (uriContentLengths.size > 64) uriContentLengths.clear()
            uriUserAgents[audioUrl] = userAgent.ifBlank { defaultUa }
            if (contentLength > 0L) {
                uriContentLengths[audioUrl] = contentLength
            }

            val player = ensurePlayerOnMain()
            player.stop()
            player.clearMediaItems()

            val upstreamFactory = YouTubeChunkedDataSource.Factory(
                userAgentProvider = { uri -> uriUserAgents[uri.toString()] ?: userAgent.ifBlank { defaultUa } },
                knownLengthProvider = { uri -> uriContentLengths[uri.toString()] ?: contentLength }
            )

            val cacheDataSourceFactory = CacheDataSource.Factory()
                .setCache(getOrCreateCache())
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(audioUrl))
                .setCustomCacheKey(cacheKey)
                .build()

            val mediaSource = ProgressiveMediaSource.Factory(cacheDataSourceFactory)
                .createMediaSource(mediaItem)

            player.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
            player.playWhenReady = autoPlay
            player.prepare()
        }
    }

    fun stopAndClear() {
        activeGeneration = -1L
        endedReportedForGen = -1L
        runOnMain {
            exoPlayer?.let { p ->
                p.playWhenReady = false
                p.stop()
                p.clearMediaItems()
            }
        }
    }

    fun play(): Boolean {
        var started = false
        val player = exoPlayer ?: return false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                player.prepare()
            }
            player.playWhenReady = true
            player.play()
            started = player.mediaItemCount > 0
        } else {
            mainHandler.post {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
                player.playWhenReady = true
                player.play()
            }
            started = true
        }
        return started
    }

    fun pause() {
        runOnMain {
            exoPlayer?.let {
                it.playWhenReady = false
                it.pause()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        runOnMain {
            exoPlayer?.let { p ->
                val target = positionMs.coerceAtLeast(0L)
                if (p.playbackState == Player.STATE_ENDED) {
                    endedReportedForGen = -1L
                }
                p.seekTo(target)
            }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.55f, 1.55f)
        runOnMain {
            exoPlayer?.playbackParameters = PlaybackParameters(clamped, 1.0f)
        }
    }

    fun updateDsp(dsp: DspChainState, volumeLinear: Double, bypassSoftVolume: Boolean) {
        dspProcessor.updateParameters(dsp, volumeLinear, bypassSoftVolume)
        val effectiveSpeed = if (dsp.bitPerfectMode) 1.0f else dsp.audioModSpeed
        setPlaybackSpeed(effectiveSpeed)
    }

    /**
     * Must be called on Main thread (AudioEngineRepository's telemetry loop runs on Dispatchers.Main.immediate).
     */
    fun getSnapshot(): StreamPlaybackSnapshot {
        val p = exoPlayer ?: return StreamPlaybackSnapshot()
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val pos = p.currentPosition.coerceAtLeast(0L)
        val bufPos = p.bufferedPosition.coerceAtLeast(pos)
        val bufFrac = when {
            dur > 0L -> (bufPos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            else -> (p.bufferedPercentage.toFloat() / 100f).coerceIn(0f, 1f)
        }
        val audioFmt = p.audioFormat
        val codec = when {
            audioFmt?.sampleMimeType?.contains("opus", true) == true -> "OPUS"
            audioFmt?.sampleMimeType?.contains("mp4a", true) == true -> "AAC"
            audioFmt?.sampleMimeType?.contains("mpeg", true) == true -> "MP3"
            audioFmt?.sampleMimeType?.contains("flac", true) == true -> "FLAC"
            else -> ""
        }
        return StreamPlaybackSnapshot(
            isPlaying = p.isPlaying,
            isBuffering = p.playbackState == Player.STATE_BUFFERING,
            positionMs = pos,
            durationMs = dur,
            bufferedPositionMs = bufPos,
            bufferedFraction = bufFrac,
            sampleRateHz = audioFmt?.sampleRate?.takeIf { it > 0 } ?: 0,
            bitrateKbps = audioFmt?.bitrate?.takeIf { it > 0 }?.div(1000) ?: 0,
            codec = codec
        )
    }

    fun release() {
        runOnMain {
            exoPlayer?.release()
            exoPlayer = null
            runCatching { simpleCache?.release() }
            simpleCache = null
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
