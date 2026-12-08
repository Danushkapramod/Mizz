package com.mizz.player.audio.stream

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.mizz.player.library.model.AudioTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Best-effort on-disk audio tag & cover art writer for `.m4a`/`.mp4` (iTunes MP4 `moov/udta/meta/ilst`)
 * and `.mp3` (ID3v2.3 + APIC) files, plus Android MediaStore metadata update.
 *
 * Gracefully tolerates Android 11+ Scoped Storage read-only restrictions on third-party owned files
 * while Mizz's Room database (`hasCustomTags = true`) always preserves the user's edits permanently.
 */
@Singleton
class TrackTagEditor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Attempts to embed updated tags & cover photo directly into the underlying audio file + MediaStore.
     * @return `true` if the audio file on disk was updated, `false` if only Mizz's local database holds the edits.
     */
    suspend fun writeTagsToFileIfPermitted(
        track: AudioTrack,
        coverBytesOverride: ByteArray? = null,
        clearCover: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val coverBytes: ByteArray? = when {
            clearCover -> null
            coverBytesOverride != null -> coverBytesOverride
            else -> readExistingArtworkBytes(track.artworkUri)
        }

        val tags = Mp3MetadataTags(
            title = track.title,
            artist = track.artist,
            album = track.album,
            genre = track.genre,
            year = track.year,
            coverImageBytes = coverBytes,
            author = track.composer.ifBlank { track.albumArtist }
        )

        val ext = track.path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .ifBlank { track.codec.lowercase(Locale.ROOT) }
        val isM4a = ext in setOf("m4a", "mp4", "aac")
        val isMp3 = ext == "mp3"

        var fileUpdated = false

        // 1. Direct filesystem write when permitted (always works for app-owned & legacy writable paths)
        val directFile = track.path.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { File(it) }
        if (directFile != null && directFile.exists() && directFile.canWrite()) {
            fileUpdated = when {
                isM4a -> M4aRemuxAndTagger.embedMp4Tags(directFile, tags)
                isMp3 -> rewriteMp3TagsInPlace(directFile, tags)
                else -> false
            }
        }

        // 2. Scoped Storage MediaStore ContentResolver write fallback (works cleanly for Music/Mizz/Downloads/)
        val contentUri = track.contentUri.takeIf { it.startsWith("content://") }?.let {
            runCatching { Uri.parse(it) }.getOrNull()
        }
        if (!fileUpdated && contentUri != null && (isM4a || isMp3)) {
            fileUpdated = rewriteViaContentResolver(contentUri, isM4a, tags)
        }

        // 3. Update MediaStore text metadata columns where permitted
        if (contentUri != null) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, tags.title)
                    put(MediaStore.Audio.Media.ARTIST, tags.artist)
                    put(MediaStore.Audio.Media.ALBUM, tags.album)
                }
                context.contentResolver.update(contentUri, values, null, null)
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }

        fileUpdated
    }

    private fun rewriteViaContentResolver(uri: Uri, isM4a: Boolean, tags: Mp3MetadataTags): Boolean {
        val tmpDir = File(context.cacheDir, "tag_edit_tmp").apply { if (!exists()) mkdirs() }
        val stamp = System.nanoTime()
        val srcCopy = File(tmpDir, "src_$stamp.${if (isM4a) "m4a" else "mp3"}")
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(srcCopy).use { fos ->
                    ins.copyTo(fos, 262_144)
                    fos.flush()
                }
                true
            } ?: false
            if (!copied || !srcCopy.exists() || srcCopy.length() < 128L) return false

            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                if (isM4a) {
                    M4aRemuxAndTagger.writeTaggedM4aToStream(srcCopy, out, tags) > 0L
                } else {
                    writeTaggedMp3ToStream(srcCopy, out, tags)
                }
            } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        } finally {
            runCatching { srcCopy.delete() }
        }
    }

    private fun rewriteMp3TagsInPlace(mp3File: File, tags: Mp3MetadataTags): Boolean {
        val tmpOut = File(mp3File.parentFile, "${mp3File.name}.tagtmp")
        return try {
            val ok = BufferedOutputStream(FileOutputStream(tmpOut), 65536).use { bos ->
                writeTaggedMp3ToStream(mp3File, bos, tags)
            }
            if (!ok || !tmpOut.exists() || tmpOut.length() < 256L) {
                runCatching { tmpOut.delete() }
                return false
            }
            if (!mp3File.delete() || !tmpOut.renameTo(mp3File)) {
                tmpOut.copyTo(mp3File, overwrite = true)
                tmpOut.delete()
            }
            true
        } catch (_: Exception) {
            runCatching { tmpOut.delete() }
            false
        }
    }

    private fun writeTaggedMp3ToStream(source: File, out: java.io.OutputStream, tags: Mp3MetadataTags): Boolean {
        return try {
            val id3Header = Id3v2TagWriter.buildId3v23Header(tags)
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
            out.write(id3Header)
            FileInputStream(source).use { fis ->
                var rem = skipBytes
                while (rem > 0L) {
                    val s = fis.skip(rem)
                    if (s <= 0L) break
                    rem -= s
                }
                val buf = ByteArray(131_072)
                while (true) {
                    val r = fis.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
            }
            out.flush()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun readExistingArtworkBytes(artworkUri: String): ByteArray? {
        if (artworkUri.isBlank()) return null
        return try {
            when {
                artworkUri.startsWith("file://") -> {
                    val f = File(Uri.parse(artworkUri).path.orEmpty())
                    if (f.exists() && f.length() in 129L..(8L * 1024L * 1024L)) f.readBytes() else null
                }
                artworkUri.startsWith("content://") -> {
                    context.contentResolver.openInputStream(Uri.parse(artworkUri))?.use { it.readBytes() }
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
