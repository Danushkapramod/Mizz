package com.mizz.player.audio.stream

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import kotlin.math.min

data class Mp3MetadataTags(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String = "",
    val year: String = "",
    val coverImageBytes: ByteArray? = null,
    val author: String = ""
)

/**
 * Pure-Kotlin standards-compliant ID3v2.3 tag serializer.
 * Encodes all text frames in UTF-16 with BOM (`0x01`) for universal Unicode/Sinhala/CJK
 * support across Android MediaMetadataRetriever, MediaStore, and third-party music players,
 * and embeds front cover artwork (`APIC`, picture type `0x03`, square-cropped JPEG).
 */
object Id3v2TagWriter {

    private val utf16LeWithBom: Charset = Charset.forName("UTF-16LE")

    fun buildId3v23Header(tags: Mp3MetadataTags): ByteArray {
        val framesOut = ByteArrayOutputStream()

        if (tags.title.isNotBlank()) writeTextFrame(framesOut, "TIT2", tags.title)
        if (tags.artist.isNotBlank()) writeTextFrame(framesOut, "TPE1", tags.artist)
        val effAuthor = tags.author.ifBlank { tags.artist }
        if (effAuthor.isNotBlank()) writeTextFrame(framesOut, "TPE2", effAuthor)
        if (tags.author.isNotBlank()) writeTextFrame(framesOut, "TCOM", tags.author)
        if (tags.album.isNotBlank()) writeTextFrame(framesOut, "TALB", tags.album)
        if (tags.genre.isNotBlank()) writeTextFrame(framesOut, "TCON", tags.genre)
        val cleanYear = tags.year.filter { it.isDigit() }.take(4)
        if (cleanYear.length == 4) writeTextFrame(framesOut, "TYER", cleanYear)

        tags.coverImageBytes?.takeIf { it.size > 128 }?.let { rawImg ->
            val jpegBytes = normalizeCoverJpeg(rawImg)
            if (jpegBytes != null && jpegBytes.size > 128) {
                writeApicFrame(framesOut, jpegBytes)
            }
        }

        val frameData = framesOut.toByteArray()
        val totalTagSize = frameData.size

        val headerOut = ByteArrayOutputStream(10 + totalTagSize)
        // ID3v2.3.0 magic header
        headerOut.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00))
        // Syncsafe 28-bit integer size
        headerOut.write((totalTagSize ushr 21) and 0x7F)
        headerOut.write((totalTagSize ushr 14) and 0x7F)
        headerOut.write((totalTagSize ushr 7) and 0x7F)
        headerOut.write(totalTagSize and 0x7F)
        headerOut.write(frameData)
        return headerOut.toByteArray()
    }

    private fun writeTextFrame(out: ByteArrayOutputStream, frameId: String, value: String) {
        val payload = ByteArrayOutputStream()
        payload.write(0x01) // UTF-16 with BOM
        payload.write(0xFF) // BOM LE
        payload.write(0xFE)
        payload.write(value.toByteArray(utf16LeWithBom))
        payload.write(0x00)
        payload.write(0x00)
        writeRawFrame(out, frameId, payload.toByteArray())
    }

    private fun writeApicFrame(out: ByteArrayOutputStream, jpegBytes: ByteArray) {
        val payload = ByteArrayOutputStream(jpegBytes.size + 32)
        payload.write(0x00) // ISO-8859-1 encoding for MIME + description
        payload.write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        payload.write(0x00) // Null-terminated MIME
        payload.write(0x03) // Picture Type: 0x03 = Cover (front)
        payload.write(0x00) // Empty description null-terminated
        payload.write(jpegBytes)
        writeRawFrame(out, "APIC", payload.toByteArray())
    }

    private fun writeRawFrame(out: ByteArrayOutputStream, frameId: String, body: ByteArray) {
        out.write(frameId.toByteArray(Charsets.ISO_8859_1), 0, 4)
        // ID3v2.3 uses standard 32-bit big-endian frame sizes
        val len = body.size
        out.write((len ushr 24) and 0xFF)
        out.write((len ushr 16) and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(0x00) // flags byte 1
        out.write(0x00) // flags byte 2
        out.write(body)
    }

    /**
     * Center-crops YouTube 16:9 / 4:3 thumbnails into clean 600x600 square front-cover JPEG
     * so black letterbox bars are trimmed and file size stays crisp & lightweight.
     */
    private fun normalizeCoverJpeg(rawBytes: ByteArray): ByteArray? {
        return try {
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
            // Trim top/bottom 12.5% black bars common on YouTube 480x360 hqdefault thumbnails
            val trimY = if (bmp.width == 480 && bmp.height == 360) 45 else 0
            val usableH = (bmp.height - trimY * 2).coerceAtLeast(1)
            val side = min(bmp.width, usableH)
            val x = (bmp.width - side) / 2
            val y = trimY + (usableH - side) / 2
            val square = Bitmap.createBitmap(bmp, x, y, side, side)
            val target = min(side, 600)
            val scaled = if (target < side) Bitmap.createScaledBitmap(square, target, target, true) else square

            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, bos)
            if (scaled !== square) scaled.recycle()
            if (square !== bmp) square.recycle()
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Exception) {
            rawBytes
        }
    }
}
