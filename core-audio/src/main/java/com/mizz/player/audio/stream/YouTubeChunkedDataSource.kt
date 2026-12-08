package com.mizz.player.audio.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Progressive anti-throttle HTTP DataSource for YouTube (`googlevideo.com`) & Direct HTTP audio streams.
 *
 * YouTube CDN throttles open-ended (`Range: bytes=0-`) HTTP connections on long mixes (30 min – 2 hr+)
 * after ~10 MB. This DataSource transparently slices open-ended or large reads against `googlevideo.com`
 * into sequential finite 1.5 MB HTTP Range chunks, allowing:
 * - Instant playback start within 1–2 seconds on 1-hour+ videos
 * - Instant seeking to any timestamp via HTTP Range
 * - Zero mid-stream bandwidth throttling stalls
 * - Seamless progressive caching when wrapped in Media3 CacheDataSource + SimpleCache
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val userAgentProvider: (Uri) -> String,
    private val knownLengthProvider: (Uri) -> Long
) : DataSource {

    companion object {
        // 1.5 MB finite Range chunks prevent googlevideo.com throttling while minimizing round-trips
        private const val CHUNK_BYTES = 1_572_864L
    }

    private var upstream: DefaultHttpDataSource? = null
    private val transferListeners = mutableListOf<TransferListener>()

    private var activeSpec: DataSpec? = null
    private var chunkedMode = false
    private var currentPos = 0L
    private var requestEndExclusive = C.LENGTH_UNSET.toLong()
    private var knownTotalResourceLength = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining = 0L

    class Factory(
        private val userAgentProvider: (Uri) -> String,
        private val knownLengthProvider: (Uri) -> Long
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeChunkedDataSource(userAgentProvider, knownLengthProvider)
    }

    override fun addTransferListener(transferListener: TransferListener) {
        if (transferListener !in transferListeners) {
            transferListeners += transferListener
        }
        upstream?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        activeSpec = dataSpec
        val uri = dataSpec.uri
        val ua = userAgentProvider(uri)
        val ds = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .createDataSource()
        transferListeners.forEach { ds.addTransferListener(it) }
        upstream = ds

        val host = uri.host.orEmpty().lowercase()
        val isGoogleVideo = host.contains("googlevideo.com") || host.contains("youtube.com")

        if (!isGoogleVideo) {
            chunkedMode = false
            return ds.open(dataSpec)
        }

        // YouTube googlevideo.com chunked range path
        chunkedMode = true
        currentPos = dataSpec.position
        val hintedTotal = knownLengthProvider(uri).takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
        knownTotalResourceLength = hintedTotal
        requestEndExclusive = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.position + dataSpec.length
        } else {
            C.LENGTH_UNSET.toLong()
        }

        val firstChunkLen = computeNextChunkLength()
        if (firstChunkLen == 0L) {
            currentChunkRemaining = 0L
            return 0L
        }

        val chunkSpec = dataSpec.buildUpon()
            .setPosition(currentPos)
            .setLength(firstChunkLen)
            .build()

        val openedLen = ds.open(chunkSpec)
        learnTotalLengthFromHeaders(ds)

        currentChunkRemaining = if (openedLen != C.LENGTH_UNSET.toLong()) openedLen else firstChunkLen

        // Report full remaining content length back to ExoPlayer & SimpleCache so duration/seeking/buffering work accurately!
        if (requestEndExclusive != C.LENGTH_UNSET.toLong()) {
            return (requestEndExclusive - currentPos).coerceAtLeast(0L)
        }
        if (knownTotalResourceLength > 0L) {
            return (knownTotalResourceLength - currentPos).coerceAtLeast(0L)
        }
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val ds = upstream ?: throw IOException("DataSource not opened")

        if (!chunkedMode) {
            return ds.read(buffer, offset, length)
        }

        while (true) {
            if (currentChunkRemaining > 0L) {
                val readCount = ds.read(buffer, offset, length)
                if (readCount != C.RESULT_END_OF_INPUT) {
                    currentPos += readCount
                    currentChunkRemaining = (currentChunkRemaining - readCount).coerceAtLeast(0L)
                    return readCount
                }
                currentChunkRemaining = 0L
            }

            // Check if we reached requested end or total resource end
            if (requestEndExclusive != C.LENGTH_UNSET.toLong() && currentPos >= requestEndExclusive) {
                return C.RESULT_END_OF_INPUT
            }
            if (knownTotalResourceLength > 0L && currentPos >= knownTotalResourceLength) {
                return C.RESULT_END_OF_INPUT
            }

            // Seamlessly open the next 1.5 MB HTTP Range chunk
            val nextLen = computeNextChunkLength()
            if (nextLen <= 0L) return C.RESULT_END_OF_INPUT

            try {
                ds.close()
            } catch (_: Exception) {
            }

            val baseSpec = activeSpec ?: return C.RESULT_END_OF_INPUT
            val nextSpec = baseSpec.buildUpon()
                .setPosition(currentPos)
                .setLength(nextLen)
                .build()

            val openedLen = ds.open(nextSpec)
            learnTotalLengthFromHeaders(ds)
            currentChunkRemaining = if (openedLen != C.LENGTH_UNSET.toLong()) openedLen else nextLen
            if (currentChunkRemaining <= 0L) {
                return C.RESULT_END_OF_INPUT
            }
        }
    }

    override fun getUri(): Uri? = upstream?.uri ?: activeSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        upstream?.responseHeaders ?: emptyMap()

    override fun close() {
        closeQuietly()
        activeSpec = null
        chunkedMode = false
        currentChunkRemaining = 0L
    }

    private fun closeQuietly() {
        try {
            upstream?.close()
        } catch (_: Exception) {
        }
        upstream = null
    }

    private fun computeNextChunkLength(): Long {
        var remaining = Long.MAX_VALUE
        if (requestEndExclusive != C.LENGTH_UNSET.toLong()) {
            remaining = minOf(remaining, (requestEndExclusive - currentPos).coerceAtLeast(0L))
        }
        if (knownTotalResourceLength > 0L) {
            remaining = minOf(remaining, (knownTotalResourceLength - currentPos).coerceAtLeast(0L))
        }
        return if (remaining == Long.MAX_VALUE) CHUNK_BYTES else minOf(CHUNK_BYTES, remaining)
    }

    private fun learnTotalLengthFromHeaders(ds: DefaultHttpDataSource) {
        val headers = ds.responseHeaders
        val contentRange = headers["Content-Range"]?.firstOrNull()
            ?: headers["content-range"]?.firstOrNull()
        val parsed = HttpUtil.getDocumentSize(contentRange)
        if (parsed > 0L) {
            knownTotalResourceLength = parsed
        }
    }
}
