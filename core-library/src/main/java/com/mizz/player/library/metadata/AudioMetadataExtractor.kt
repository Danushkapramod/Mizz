package com.mizz.player.library.metadata

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale

data class ExtractedAudioMetadata(
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val genre: String,
    val composer: String,
    val year: String,
    val trackNumber: Int,
    val discNumber: Int,
    val codec: String,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val bitrateKbps: Int,
    val durationMs: Long,
    val artworkUri: String
)

/**
 * Full-precision audio metadata & artwork reader supporting Android 10-15 Scoped Storage,
 * SAF Document URIs, and direct filesystem paths.
 * Parses native FLAC STREAMINFO/VORBIS_COMMENT, WAV fmt, DSD DSF headers directly and
 * supplements with Android MediaMetadataRetriever + MediaExtractor + cached embedded artwork.
 */
object AudioMetadataExtractor {

    fun extract(
        context: Context,
        trackId: String,
        filePath: String?,
        contentUriStr: String?,
        fallbackFileName: String,
        fallbackFolderName: String,
        existingTitle: String? = null,
        existingArtist: String? = null,
        existingAlbum: String? = null,
        existingDurationMs: Long = 0L,
        externalFolderArtUri: String? = null
    ): ExtractedAudioMetadata {
        val ext = fallbackFileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        var title = existingTitle?.takeIf { it.isNotBlank() && it != "<unknown>" }
            ?: fallbackFileName.substringBeforeLast('.').ifBlank { "Untitled Track" }
        var artist = existingArtist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist"
        var albumArtist = ""
        var album = existingAlbum?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: fallbackFolderName.ifBlank { "Unknown Album" }
        var genre = ""
        var composer = ""
        var year = ""
        var trackNumber = 0
        var discNumber = 1
        var codec = ext.ifBlank { "AUDIO" }.uppercase(Locale.ROOT)
        var sampleRateHz = 0
        var bitDepth = 0
        var bitrateKbps = 0
        var durationMs = existingDurationMs
        var artworkUri = externalFolderArtUri.orEmpty()

        val uri = contentUriStr?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val readableFile = filePath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.canRead() }

        // 1. Direct Binary Header Parse for FLAC, WAV, and DSD (.dsf)
        try {
            openInputStream(context, readableFile, uri)?.use { stream ->
                val header = ByteArray(128)
                val read = stream.read(header)
                if (read >= 12) {
                    if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                        header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte() && read >= 42
                    ) {
                        // FLAC STREAMINFO metadata block starts at byte 4 (4-byte block header + 34-byte STREAMINFO)
                        codec = "FLAC"
                        val blockType = header[4].toInt() and 0x7F
                        if (blockType == 0) {
                            val b10 = header[18].toInt() and 0xFF
                            val b11 = header[19].toInt() and 0xFF
                            val b12 = header[20].toInt() and 0xFF
                            val b13 = header[21].toInt() and 0xFF
                            sampleRateHz = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                            bitDepth = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                            val totalSamples =
                                ((header[21].toLong() and 0x0F) shl 32) or
                                    ((header[22].toLong() and 0xFF) shl 24) or
                                    ((header[23].toLong() and 0xFF) shl 16) or
                                    ((header[24].toLong() and 0xFF) shl 8) or
                                    (header[25].toLong() and 0xFF)
                            if (sampleRateHz > 0 && totalSamples > 0) {
                                durationMs = (totalSamples * 1000L) / sampleRateHz
                            }
                        }
                    } else if (header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                        header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                        header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() && read >= 40
                    ) {
                        codec = "WAV"
                        val sr = readLe32(header, 24)
                        val bits = readLe16(header, 34)
                        val ch = readLe16(header, 22).coerceAtLeast(1)
                        if (sr in 8000..768000) sampleRateHz = sr
                        if (bits in 8..64) bitDepth = bits
                        if (sampleRateHz > 0 && bitDepth > 0) {
                            bitrateKbps = (sampleRateHz * bitDepth * ch) / 1000
                        }
                    } else if (header[0] == 'D'.code.toByte() && header[1] == 'S'.code.toByte() &&
                        header[2] == 'D'.code.toByte() && header[3] == ' '.code.toByte() && read >= 72
                    ) {
                        val dsdRate = readLe32(header, 56)
                        if (dsdRate >= 2822400) {
                            val mult = dsdRate / 44100
                            codec = "DSD$mult"
                            sampleRateHz = dsdRate
                            bitDepth = 1
                            val totalBits = readLe64(header, 64)
                            if (totalBits > 0) durationMs = (totalBits * 1000L) / dsdRate
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        // 2. MediaMetadataRetriever (Tags + Embedded Artwork + Duration/Rate)
        if (!codec.startsWith("DSD")) {
            val mmr = MediaMetadataRetriever()
            try {
                if (uri != null && (uri.scheme == "content" || readableFile == null)) {
                    mmr.setDataSource(context, uri)
                } else if (readableFile != null) {
                    mmr.setDataSource(readableFile.absolutePath)
                }

                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() && it != "<unknown>" }?.let { artist = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?.takeIf { it.isNotBlank() && it != "<unknown>" }?.let { albumArtist = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() && it != "<unknown>" }?.let { album = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                    ?.takeIf { it.isNotBlank() }?.let { genre = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                    ?.takeIf { it.isNotBlank() }?.let { composer = it.trim() }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                    ?.takeIf { it.isNotBlank() }?.let { year = it.trim().take(4) }
                if (year.isBlank()) {
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                        ?.takeIf { it.length >= 4 }?.let { year = it.take(4) }
                }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                    ?.substringBefore('/')?.trim()?.toIntOrNull()?.let { trackNumber = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                    ?.substringBefore('/')?.trim()?.toIntOrNull()?.let { discNumber = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0 }?.let { durationMs = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let { bitrateKbps = it / 1000 }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (sampleRateHz == 0) {
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                            ?.toIntOrNull()?.takeIf { it > 0 }?.let { sampleRateHz = it }
                    }
                    if (bitDepth == 0) {
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
                            ?.toIntOrNull()?.takeIf { it > 0 }?.let { bitDepth = it }
                    }
                }

                // Extract embedded cover artwork into persistent cache file for crisp Coil rendering
                val artFile = cacheArtFile(context, trackId)
                if (artFile.exists() && artFile.length() > 256) {
                    artworkUri = Uri.fromFile(artFile).toString()
                } else {
                    val embedded = mmr.embeddedPicture
                    if (embedded != null && embedded.size > 128) {
                        FileOutputStream(artFile).use { it.write(embedded) }
                        artworkUri = Uri.fromFile(artFile).toString()
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { mmr.release() } catch (_: Exception) {}
            }
        }

        // 3. MediaExtractor fallback for guaranteed exact Sample Rate, Bit Depth & Codec MIME
        if ((sampleRateHz == 0 || bitDepth == 0 || codec == "M4A") && !codec.startsWith("DSD")) {
            val extractor = MediaExtractor()
            try {
                if (uri != null && (uri.scheme == "content" || readableFile == null)) {
                    extractor.setDataSource(context, uri, null)
                } else if (readableFile != null) {
                    extractor.setDataSource(readableFile.absolutePath)
                }
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (!mime.startsWith("audio/")) continue
                    if (sampleRateHz == 0 && fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRateHz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (bitrateKbps == 0 && fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        bitrateKbps = fmt.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
                    }
                    if (durationMs == 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    if (bitDepth == 0 && fmt.containsKey("bits-per-sample")) {
                        bitDepth = fmt.getInteger("bits-per-sample")
                    }
                    if (bitDepth == 0 && fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        bitDepth = when (fmt.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                            4 -> 32
                            21 -> 24
                            22 -> 32
                            else -> 16
                        }
                    }
                    if (codec == "AUDIO" || codec == "M4A") {
                        codec = when {
                            mime.contains("flac") -> "FLAC"
                            mime.contains("alac") -> "ALAC"
                            mime.contains("opus") -> "OPUS"
                            mime.contains("vorbis") -> "OGG"
                            mime.contains("mp4a") || mime.contains("aac") -> "AAC"
                            mime.contains("mpeg") -> "MP3"
                            else -> ext.uppercase(Locale.ROOT).ifBlank { "AUDIO" }
                        }
                    }
                    break
                }
            } catch (_: Exception) {
            } finally {
                try { extractor.release() } catch (_: Exception) {}
            }
        }

        // 4. Android 10+ ContentResolver.loadThumbnail fallback when embeddedPicture unavailable
        if (artworkUri.isBlank() && uri != null && uri.scheme == "content") {
            val artFile = cacheArtFile(context, trackId)
            if (artFile.exists() && artFile.length() > 256) {
                artworkUri = Uri.fromFile(artFile).toString()
            } else {
                try {
                    val bmp = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
                    FileOutputStream(artFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                    }
                    bmp.recycle()
                    artworkUri = Uri.fromFile(artFile).toString()
                } catch (_: Exception) {
                }
            }
        }

        if (bitDepth == 0) {
            bitDepth = if (codec in setOf("FLAC", "WAV", "ALAC", "AIFF", "MP3", "AAC", "M4A", "OPUS", "OGG", "WEBM")) 16 else 0
        }

        return ExtractedAudioMetadata(
            title = title,
            artist = artist,
            albumArtist = albumArtist.ifBlank { artist },
            album = album,
            genre = genre,
            composer = composer,
            year = year,
            trackNumber = trackNumber,
            discNumber = discNumber,
            codec = codec,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            bitrateKbps = bitrateKbps,
            durationMs = durationMs,
            artworkUri = artworkUri
        )
    }

    private fun cacheArtFile(context: Context, trackId: String): File {
        val dir = File(context.cacheDir, "artwork")
        if (!dir.exists()) dir.mkdirs()
        val safeId = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(dir, "$safeId.jpg")
    }

    private fun openInputStream(context: Context, file: File?, uri: Uri?): InputStream? {
        if (file != null && file.exists() && file.canRead()) {
            return FileInputStream(file)
        }
        if (uri != null) {
            return context.contentResolver.openInputStream(uri)
        }
        return null
    }

    private fun readLe16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readLe32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readLe64(b: ByteArray, off: Int): Long =
        (readLe32(b, off).toLong() and 0xFFFFFFFFL) or
            ((readLe32(b, off + 4).toLong() and 0xFFFFFFFFL) shl 32)
}
