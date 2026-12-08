package com.mizz.player.audio.stream

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mizz.player.nativeengine.NativeBridge
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteOrder

/**
 * Decodes any Android-supported cached audio stream (AAC/M4A, Opus/WebM, FLAC, WAV) via MediaCodec
 * into stereo 16-bit PCM, encodes genuine 256 kbps CBR MPEG-1 Layer III (.mp3) frames using our
 * native `-O3` fixed-point C `shine` encoder (sub-second on ARM!), with a pure-JVM LAME (`jump3r`)
 * fallback for unsupported sample rates or host JVM unit tests, and embeds full ID3v2.3 + APIC art.
 */
object Mp3Transcoder {

    internal class PureJvmLameSession(
        val lame: Lame,
        val gfp: LameGlobalFlags
    )

    /**
     * Initializes pure-JVM LAME with the exact module graph required by jump3r (zero javax.sound usage).
     */
    internal fun createLameSession(sampleRate: Int, channels: Int, bitrateKbps: Int): PureJvmLameSession {
        val lame = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val gaud = GetAudio()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        val validSr = if (sampleRate in setOf(32000, 44100, 48000)) sampleRate else 44100
        gfp.num_channels = channels.coerceIn(1, 2)
        gfp.in_samplerate = sampleRate.coerceAtLeast(8000)
        gfp.out_samplerate = validSr
        gfp.brate = bitrateKbps
        gfp.quality = 9 // Fastest pure-JVM fallback profile (~3.2x faster than quality 7)
        gfp.mode = if (gfp.num_channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.bWriteVbrTag = false
        gfp.write_id3tag_automatic = false
        lame.lame_init_params(gfp)
        return PureJvmLameSession(lame, gfp)
    }

    fun transcodeToTaggedMp3(
        sourceFile: File,
        destMp3File: File,
        tags: Mp3MetadataTags,
        bitrateKbps: Int = 256,
        expectedDurationMs: Long = 0L,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Float) -> Unit)? = null
    ): Boolean {
        if (isCancelled()) return false
        val id3Header = Id3v2TagWriter.buildId3v23Header(tags)

        // If source is already a genuine MP3, avoid redundant lossy transcoding — strip old ID3v2 if present and write fresh full ID3v2.3 tags!
        if (sourceFile.extension.equals("mp3", ignoreCase = true) && isAlreadyMp3Stream(sourceFile)) {
            onProgress?.invoke(0.5f)
            val ok = writeTaggedExistingMp3(sourceFile, destMp3File, id3Header, isCancelled)
            if (ok) onProgress?.invoke(1f)
            return ok
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var nativeHandle = 0L
        var lameSession: PureJvmLameSession? = null
        return try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIdx = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    trackFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || trackFormat == null) return false
            extractor.selectTrack(audioTrackIdx)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return false
            var sampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            var channelCount = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                trackFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                (expectedDurationMs * 1000L).coerceAtLeast(0L)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            var encoderInitialized = false
            var useNativeEncoder = false
            val mp3ChunkOut = ByteArray(65536)
            val pcmInterleavedChunk = ShortArray(16384)
            // LAME fallback buffers (16-bit PCM shifted << 16)
            var leftChunk: IntArray? = null
            var rightChunk: IntArray? = null

            BufferedOutputStream(FileOutputStream(destMp3File), 65536).use { bos ->
                // 1. Write complete ID3v2.3 header (Title, Artist, Album, Genre, Year, APIC Front Cover JPEG)
                bos.write(id3Header)

                val info = MediaCodec.BufferInfo()
                var inputEof = false
                var outputEof = false
                var eofTryAgainCount = 0
                var totalStallCount = 0
                var lastReportedProgress = -1f

                while (!outputEof) {
                    if (isCancelled()) {
                        runCatching { destMp3File.delete() }
                        return false
                    }

                    // 1. Burst-fill ALL currently free input buffers with timeoutUs = 0 (ZERO blocking!)
                    var didWork = false
                    while (!inputEof) {
                        val inIdx = codec.dequeueInputBuffer(0)
                        if (inIdx < 0) break
                        didWork = true
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEof = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, size, pts, 0)
                                extractor.advance()
                            }
                        }
                    }

                    // 2. Burst-drain ALL currently ready output buffers (wait at most 2ms ONLY if neither input nor output made progress!)
                    var drainTimeoutUs = 0L
                    while (!outputEof) {
                        if (isCancelled()) {
                            runCatching { destMp3File.delete() }
                            return false
                        }
                        val outIdx = codec.dequeueOutputBuffer(info, drainTimeoutUs)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                didWork = true
                                totalStallCount = 0
                                val outFmt = codec.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                            }
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!didWork && drainTimeoutUs == 0L) {
                                    // Nothing queued and nothing ready yet -> brief 2ms wait once before checking stalls
                                    drainTimeoutUs = 2000L
                                    continue
                                }
                                if (!didWork) {
                                    // Prevent infinite spin on MediaTek/Samsung MediaCodec implementations
                                    // that never emit an explicit output BUFFER_FLAG_END_OF_STREAM flag after input EOF!
                                    if (inputEof) {
                                        if (++eofTryAgainCount >= 40) {
                                            outputEof = true
                                        }
                                    } else {
                                        if (++totalStallCount >= 300) {
                                            outputEof = true
                                        }
                                    }
                                }
                                break
                            }
                            outIdx >= 0 -> {
                                didWork = true
                                drainTimeoutUs = 0L
                                eofTryAgainCount = 0
                                totalStallCount = 0
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && info.size > 0) {
                                    val encChannels = channelCount.coerceIn(1, 2)
                                    if (!encoderInitialized) {
                                        encoderInitialized = true
                                        if (NativeBridge.isNativeLibraryLoaded) {
                                            nativeHandle = NativeBridge.mp3Create(sampleRate, encChannels, bitrateKbps)
                                            useNativeEncoder = nativeHandle != 0L
                                        }
                                        if (!useNativeEncoder) {
                                            lameSession = createLameSession(sampleRate, encChannels, bitrateKbps)
                                            leftChunk = IntArray(4096)
                                            rightChunk = IntArray(4096)
                                        }
                                    }

                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val srcChannels = channelCount.coerceAtLeast(1)

                                    if (useNativeEncoder) {
                                        if (srcChannels == encChannels) {
                                            while (shortBuf.hasRemaining()) {
                                                if (isCancelled()) {
                                                    codec.releaseOutputBuffer(outIdx, false)
                                                    runCatching { destMp3File.delete() }
                                                    return false
                                                }
                                                val count = minOf(pcmInterleavedChunk.size, shortBuf.remaining())
                                                shortBuf.get(pcmInterleavedChunk, 0, count)
                                                val encoded = NativeBridge.mp3EncodeInterleaved(
                                                    nativeHandle,
                                                    pcmInterleavedChunk,
                                                    count,
                                                    mp3ChunkOut
                                                )
                                                if (encoded > 0) bos.write(mp3ChunkOut, 0, encoded)
                                            }
                                        } else {
                                            // Downmix multichannel (>2ch) to stereo L/R interleaved
                                            val maxFrames = pcmInterleavedChunk.size / 2
                                            val totalFrames = shortBuf.remaining() / srcChannels
                                            var offset = 0
                                            while (offset < totalFrames) {
                                                if (isCancelled()) {
                                                    codec.releaseOutputBuffer(outIdx, false)
                                                    runCatching { destMp3File.delete() }
                                                    return false
                                                }
                                                val frames = minOf(maxFrames, totalFrames - offset)
                                                for (i in 0 until frames) {
                                                    pcmInterleavedChunk[i * 2] = shortBuf.get()
                                                    pcmInterleavedChunk[i * 2 + 1] = shortBuf.get()
                                                    for (skip in 2 until srcChannels) shortBuf.get()
                                                }
                                                val encoded = NativeBridge.mp3EncodeInterleaved(
                                                    nativeHandle,
                                                    pcmInterleavedChunk,
                                                    frames * 2,
                                                    mp3ChunkOut
                                                )
                                                if (encoded > 0) bos.write(mp3ChunkOut, 0, encoded)
                                                offset += frames
                                            }
                                        }
                                    } else {
                                        val session = lameSession!!
                                        val lBuf = leftChunk!!
                                        val rBuf = rightChunk!!
                                        val totalFrames = shortBuf.remaining() / srcChannels
                                        var frameOffset = 0
                                        while (frameOffset < totalFrames) {
                                            if (isCancelled()) {
                                                codec.releaseOutputBuffer(outIdx, false)
                                                runCatching { destMp3File.delete() }
                                                return false
                                            }
                                            val chunkFrames = minOf(lBuf.size, totalFrames - frameOffset)
                                            if (srcChannels >= 2) {
                                                for (i in 0 until chunkFrames) {
                                                    lBuf[i] = shortBuf.get().toInt() shl 16
                                                    rBuf[i] = shortBuf.get().toInt() shl 16
                                                    for (skip in 2 until srcChannels) shortBuf.get()
                                                }
                                            } else {
                                                for (i in 0 until chunkFrames) {
                                                    val s = shortBuf.get().toInt() shl 16
                                                    lBuf[i] = s
                                                    rBuf[i] = s
                                                }
                                            }
                                            val encoded = session.lame.lame_encode_buffer_int(
                                                session.gfp,
                                                lBuf,
                                                rBuf,
                                                chunkFrames,
                                                mp3ChunkOut,
                                                0,
                                                mp3ChunkOut.size
                                            )
                                            if (encoded > 0) bos.write(mp3ChunkOut, 0, encoded)
                                            frameOffset += chunkFrames
                                        }
                                    }

                                    if (durationUs > 0L && info.presentationTimeUs > 0L) {
                                        val frac = (info.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                                        if (frac - lastReportedProgress >= 0.03f || frac >= 0.99f) {
                                            lastReportedProgress = frac
                                            onProgress?.invoke(frac)
                                        }
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputEof = true
                                }
                            }
                            else -> {
                                if (++totalStallCount >= 80) outputEof = true
                                break
                            }
                        }
                    }
                }

                if (useNativeEncoder && nativeHandle != 0L) {
                    val flushed = NativeBridge.mp3Flush(nativeHandle, mp3ChunkOut)
                    if (flushed > 0) bos.write(mp3ChunkOut, 0, flushed)
                } else {
                    lameSession?.let { session ->
                        val flushed = session.lame.lame_encode_flush(session.gfp, mp3ChunkOut, 0, mp3ChunkOut.size)
                        if (flushed > 0) bos.write(mp3ChunkOut, 0, flushed)
                    }
                }
                bos.flush()
            }

            if (isCancelled()) {
                runCatching { destMp3File.delete() }
                false
            } else {
                onProgress?.invoke(1f)
                destMp3File.exists() && destMp3File.length() > id3Header.size + 1024
            }
        } catch (_: Exception) {
            runCatching { destMp3File.delete() }
            false
        } finally {
            if (nativeHandle != 0L) {
                NativeBridge.mp3Close(nativeHandle)
                nativeHandle = 0L
            }
            lameSession?.let { runCatching { it.lame.lame_close(it.gfp) } }
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun isAlreadyMp3Stream(file: File): Boolean {
        return try {
            val head = ByteArray(10)
            FileInputStream(file).use { if (it.read(head) < 3) return false }
            val hasId3 = head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()
            val hasMpegSync = (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0
            hasId3 || hasMpegSync
        } catch (_: Exception) {
            false
        }
    }

    private fun writeTaggedExistingMp3(
        source: File,
        dest: File,
        id3Header: ByteArray,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        return try {
            var skipBytes = 0L
            FileInputStream(source).use { fis ->
                val head = ByteArray(10)
                if (fis.read(head) == 10 &&
                    head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()
                ) {
                    val tagSize = ((head[6].toInt() and 0x7F) shl 21) or
                        ((head[7].toInt() and 0x7F) shl 14) or
                        ((head[8].toInt() and 0x7F) shl 7) or
                        (head[9].toInt() and 0x7F)
                    skipBytes = 10L + tagSize.toLong()
                }
            }
            BufferedOutputStream(FileOutputStream(dest), 32768).use { bos ->
                bos.write(id3Header)
                FileInputStream(source).use { fis ->
                    if (skipBytes > 0) fis.skip(skipBytes)
                    val buf = ByteArray(32768)
                    while (true) {
                        if (isCancelled()) {
                            runCatching { dest.delete() }
                            return false
                        }
                        val r = fis.read(buf)
                        if (r <= 0) break
                        bos.write(buf, 0, r)
                    }
                }
                bos.flush()
            }
            if (isCancelled()) {
                runCatching { dest.delete() }
                false
            } else {
                dest.exists() && dest.length() > id3Header.size + 512
            }
        } catch (_: Exception) {
            runCatching { dest.delete() }
            false
        }
    }
}
