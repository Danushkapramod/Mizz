package com.mizz.player.audio.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class Id3v2AndMp3EncodingTest {

    @Test
    fun id3v23HeaderContainsAllRequiredMetadataAndApicFrames() {
        val fakeJpeg = ByteArray(256).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
            this[3] = 0xE0.toByte()
            this[size - 2] = 0xFF.toByte()
            this[size - 1] = 0xD9.toByte()
        }
        val header = Id3v2TagWriter.buildId3v23Header(
            Mp3MetadataTags(
                title = "Sanda Numba Awidin",
                artist = "Kovizz Audio",
                album = "Calm2",
                genre = "Lo-Fi",
                year = "2025",
                coverImageBytes = fakeJpeg
            )
        )

        // ID3v2.3 magic bytes
        assertEquals('I'.code.toByte(), header[0])
        assertEquals('D'.code.toByte(), header[1])
        assertEquals('3'.code.toByte(), header[2])
        assertEquals(3.toByte(), header[3]) // v2.3
        assertEquals(0.toByte(), header[4])

        // Synchsafe header length matches payload exactly
        val synchsafeSize = ((header[6].toInt() and 0x7F) shl 21) or
            ((header[7].toInt() and 0x7F) shl 14) or
            ((header[8].toInt() and 0x7F) shl 7) or
            (header[9].toInt() and 0x7F)
        assertEquals(header.size - 10, synchsafeSize)

        val ascii = String(header, Charsets.ISO_8859_1)
        assertTrue("Missing TIT2 frame", ascii.contains("TIT2"))
        assertTrue("Missing TPE1 frame", ascii.contains("TPE1"))
        assertTrue("Missing TALB frame", ascii.contains("TALB"))
        assertTrue("Missing TCON frame", ascii.contains("TCON"))
        assertTrue("Missing TYER frame", ascii.contains("TYER"))
        assertTrue("Missing APIC cover art frame", ascii.contains("APIC"))
        assertTrue("Missing image/jpeg MIME in APIC", ascii.contains("image/jpeg"))
    }

    @Test
    fun pureJvmLameSessionEncodesValidMpeg1Layer3Frames() {
        val sampleRate = 44100
        val session = Mp3Transcoder.createLameSession(sampleRate = sampleRate, channels = 2, bitrateKbps = 256)
        val totalFrames = sampleRate / 2 // 0.5 sec 440 Hz stereo sine wave
        val left = IntArray(totalFrames)
        val right = IntArray(totalFrames)
        for (i in 0 until totalFrames) {
            val s16 = (sin(2.0 * PI * 440.0 * i / sampleRate) * 20000.0).toInt()
            left[i] = s16 shl 16
            right[i] = s16 shl 16
        }

        val outBuf = ByteArray(32768)
        val mp3Bytes = ByteArrayOutputStream()
        var offset = 0
        while (offset < totalFrames) {
            val chunk = minOf(2048, totalFrames - offset)
            val lSlice = left.copyOfRange(offset, offset + chunk)
            val rSlice = right.copyOfRange(offset, offset + chunk)
            val n = session.lame.lame_encode_buffer_int(session.gfp, lSlice, rSlice, chunk, outBuf, 0, outBuf.size)
            assertTrue("LAME encode returned error: $n", n >= 0)
            if (n > 0) mp3Bytes.write(outBuf, 0, n)
            offset += chunk
        }
        val flushed = session.lame.lame_encode_flush(session.gfp, outBuf, 0, outBuf.size)
        if (flushed > 0) mp3Bytes.write(outBuf, 0, flushed)
        session.lame.lame_close(session.gfp)

        val rawMp3 = mp3Bytes.toByteArray()
        assertTrue("Expected > 8 KB of 256 kbps MP3 data, got ${rawMp3.size}", rawMp3.size > 8000)
        // Verify MPEG-1 Layer III frame sync word (0xFF 0xFB / 0xFF 0xFA)
        assertEquals(0xFF, rawMp3[0].toInt() and 0xFF)
        assertEquals(0xE0, rawMp3[1].toInt() and 0xE0)
    }

    @Test
    fun m4aTaggerEmbedsValidUdtaMetaIlstAndPreservesTrailingMoovAndStcoOffsets() {
        fun makeBox(type: String, payload: ByteArray): ByteArray {
            val out = ByteArray(8 + payload.size)
            ByteBuffer.wrap(out, 0, 4).order(ByteOrder.BIG_ENDIAN).putInt(out.size)
            System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
            System.arraycopy(payload, 0, out, 8, payload.size)
            return out
        }

        val fakeJpeg = ByteArray(256).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
            this[3] = 0xE0.toByte()
            this[size - 2] = 0xFF.toByte()
            this[size - 1] = 0xD9.toByte()
        }
        val tags = Mp3MetadataTags(
            title = "Pera Bawe (slowed+reverb)",
            artist = "Kovizz Audio",
            album = "Calm2",
            genre = "Music",
            year = "2025",
            coverImageBytes = fakeJpeg
        )

        // 1. Standard MediaMuxer layout: ftyp -> mdat -> trailing moov
        val ftyp = makeBox("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray(Charsets.ISO_8859_1))
        val mdatPayload = ByteArray(512) { (it and 0xFF).toByte() }
        val mdat = makeBox("mdat", mdatPayload)
        val mvhd = makeBox("mvhd", ByteArray(32))
        val trailingMoov = makeBox("moov", mvhd)

        val trailingFile = File.createTempFile("mizz_m4a_trailing_", ".m4a")
        try {
            trailingFile.writeBytes(ftyp + mdat + trailingMoov)
            assertTrue("Trailing moov tag embed failed", M4aRemuxAndTagger.embedMp4Tags(trailingFile, tags))
            val result = trailingFile.readBytes()
            // Verify ftyp & mdat untouched
            assertArrayEquals(mdat, result.copyOfRange(ftyp.size, ftyp.size + mdat.size))
            // Verify moov size matches remaining length and contains udta/meta/hdlr(mdir)/ilst/covr
            val newMoovSize = ByteBuffer.wrap(result, ftyp.size + mdat.size, 4).order(ByteOrder.BIG_ENDIAN).int
            assertEquals(result.size - ftyp.size - mdat.size, newMoovSize)
            val ascii = String(result, ftyp.size + mdat.size, newMoovSize, Charsets.ISO_8859_1)
            assertTrue("Missing udta", ascii.contains("udta"))
            assertTrue("Missing meta", ascii.contains("meta"))
            assertTrue("Missing mdir handler", ascii.contains("mdir"))
            assertTrue("Missing ilst", ascii.contains("ilst"))
            assertTrue("Missing title", ascii.contains("Pera Bawe (slowed+reverb)"))
            assertTrue("Missing artist", ascii.contains("Kovizz Audio"))
            assertTrue("Missing covr", ascii.contains("covr"))
        } finally {
            trailingFile.delete()
        }

        // 2. Leading moov layout: ftyp -> moov(trak/mdia/minf/stbl/stco) -> mdat
        val stcoPlaceholder = ByteArray(12).apply {
            // version/flags = 0 (4B), entry_count = 1 (4B), chunk_offset = placeholder (4B)
            ByteBuffer.wrap(this, 4, 4).order(ByteOrder.BIG_ENDIAN).putInt(1)
        }
        val stcoBox = makeBox("stco", stcoPlaceholder)
        val leadingMoov = makeBox("moov", makeBox("trak", makeBox("mdia", makeBox("minf", makeBox("stbl", stcoBox)))))
        val origMdatDataOffset = ftyp.size + leadingMoov.size + 8
        // Write exact original mdat data offset into stco
        val stcoPosInMoov = String(leadingMoov, Charsets.ISO_8859_1).indexOf("stco")
        ByteBuffer.wrap(leadingMoov, stcoPosInMoov + 12, 4).order(ByteOrder.BIG_ENDIAN).putInt(origMdatDataOffset)

        val leadingFile = File.createTempFile("mizz_m4a_leading_", ".m4a")
        try {
            leadingFile.writeBytes(ftyp + leadingMoov + mdat)
            assertTrue("Leading moov tag embed failed", M4aRemuxAndTagger.embedMp4Tags(leadingFile, tags))
            val result = leadingFile.readBytes()
            val newMoovSize = ByteBuffer.wrap(result, ftyp.size, 4).order(ByteOrder.BIG_ENDIAN).int
            val expectedNewMdatDataOffset = ftyp.size + newMoovSize + 8
            val stcoIdx = String(result, ftyp.size, newMoovSize, Charsets.ISO_8859_1).indexOf("stco")
            val patchedOffset = ByteBuffer.wrap(result, ftyp.size + stcoIdx + 12, 4).order(ByteOrder.BIG_ENDIAN).int
            assertEquals("stco chunk offset must shift by exact moov growth delta", expectedNewMdatDataOffset, patchedOffset)
            // Verify patched offset points to exact start of mdatPayload!
            assertArrayEquals(mdatPayload, result.copyOfRange(patchedOffset, patchedOffset + mdatPayload.size))
        } finally {
            leadingFile.delete()
        }
    }

    @Test
    fun streamingM4aTaggerInjectsTagsIntoYoutubeDashFragmentedMp4WithoutRemux() {
        fun makeBox(type: String, payload: ByteArray): ByteArray {
            val out = ByteArray(8 + payload.size)
            ByteBuffer.wrap(out, 0, 4).order(ByteOrder.BIG_ENDIAN).putInt(out.size)
            System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
            System.arraycopy(payload, 0, out, 8, payload.size)
            return out
        }

        val fakeJpeg = ByteArray(300).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
            this[size - 2] = 0xFF.toByte()
            this[size - 1] = 0xD9.toByte()
        }
        val ftyp = makeBox("ftyp", "dash\u0000\u0000\u0000\u0000iso6mp41".toByteArray(Charsets.ISO_8859_1))
        val mvhd = makeBox("mvhd", ByteArray(32))
        val emptyStco = makeBox("stco", ByteArray(8)) // entry_count = 0 (DASH fMP4)
        val oldUdta = makeBox("udta", "GoogleOldTag".toByteArray(Charsets.ISO_8859_1))
        val moov = makeBox("moov", mvhd + emptyStco + oldUdta)
        val sidx = makeBox("sidx", ByteArray(48) { (it * 3).toByte() })
        val moof = makeBox("moof", ByteArray(64) { (it * 5).toByte() })
        val mdat = makeBox("mdat", ByteArray(2048) { (it and 0xFF).toByte() })
        val tail = sidx + moof + mdat

        val srcFile = File.createTempFile("mizz_dash140_", ".m4a")
        try {
            srcFile.writeBytes(ftyp + moov + tail)
            val baos = ByteArrayOutputStream()
            val tags = Mp3MetadataTags(
                title = "1 Hour Ambient Mix",
                artist = "Studio Artist",
                album = "Long Mixes",
                genre = "Ambient",
                year = "2026",
                coverImageBytes = fakeJpeg
            )
            val written = M4aRemuxAndTagger.writeTaggedM4aToStream(srcFile, baos, tags)
            val out = baos.toByteArray()
            assertEquals(out.size.toLong(), written)

            // Verify ftyp untouched
            assertArrayEquals(ftyp, out.copyOfRange(0, ftyp.size))
            // Verify moov header size and tags
            val newMoovSize = ByteBuffer.wrap(out, ftyp.size, 4).order(ByteOrder.BIG_ENDIAN).int
            val moovAscii = String(out, ftyp.size, newMoovSize, Charsets.ISO_8859_1)
            assertTrue("Missing title in streamed moov", moovAscii.contains("1 Hour Ambient Mix"))
            assertTrue("Missing artist in streamed moov", moovAscii.contains("Studio Artist"))
            assertTrue("Missing covr in streamed moov", moovAscii.contains("covr"))
            assertTrue("Old udta should have been replaced", !moovAscii.contains("GoogleOldTag"))
            // Verify sidx + moof + mdat tail is 100% bit-identical
            assertArrayEquals(tail, out.copyOfRange(ftyp.size + newMoovSize, out.size))
        } finally {
            srcFile.delete()
        }
    }
}
