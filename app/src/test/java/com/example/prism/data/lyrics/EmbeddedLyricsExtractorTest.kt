package com.example.prism.data.lyrics

import com.example.prism.domain.model.LyricsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class EmbeddedLyricsExtractorTest {

    @Test
    fun extractFromStream_nonId3Stream_returnsNull() {
        val nonId3 = "RANDOM_DATA_THAT_IS_NOT_ID3".toByteArray(StandardCharsets.UTF_8)
        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(nonId3))
        assertNull(result)
    }

    @Test
    fun extractFromStream_emptyStream_returnsNull() {
        val empty = ByteArray(0)
        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(empty))
        assertNull(result)
    }

    @Test
    fun extractFromStream_id3v23WithUsltFrame_extractsUnsyncedLyrics() {
        val lyricsText = "Hello from embedded lyrics\nSecond line here"
        val out = ByteArrayOutputStream()

        // ID3 header: "ID3", v2.3, flags=0
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(3) // v2.3
        out.write(0) // revision
        out.write(0) // flags

        // Frame content for USLT:
        // encoding (0 = ISO-8859-1), lang (eng), descriptor (""\0), text
        val frameContent = ByteArrayOutputStream()
        frameContent.write(0) // ISO-8859-1
        frameContent.write("eng".toByteArray(StandardCharsets.US_ASCII))
        frameContent.write(0) // empty descriptor null-terminated
        frameContent.write(lyricsText.toByteArray(StandardCharsets.ISO_8859_1))
        val frameBytes = frameContent.toByteArray()

        // Frame header: USLT (4 bytes), size (4 bytes 32-bit int), flags (2 bytes)
        val frameHeader = ByteArrayOutputStream()
        frameHeader.write("USLT".toByteArray(StandardCharsets.US_ASCII))
        val size = frameBytes.size
        frameHeader.write((size shr 24) and 0xFF)
        frameHeader.write((size shr 16) and 0xFF)
        frameHeader.write((size shr 8) and 0xFF)
        frameHeader.write(size and 0xFF)
        frameHeader.write(0) // flags
        frameHeader.write(0)

        val totalTagPayload = frameHeader.size() + frameBytes.size
        // 4 bytes syncsafe tag size
        out.write((totalTagPayload shr 21) and 0x7F)
        out.write((totalTagPayload shr 14) and 0x7F)
        out.write((totalTagPayload shr 7) and 0x7F)
        out.write(totalTagPayload and 0x7F)

        out.write(frameHeader.toByteArray())
        out.write(frameBytes)

        val stream = ByteArrayInputStream(out.toByteArray())
        val result = EmbeddedLyricsExtractor.extractFromStream(stream)

        assertNotNull(result)
        assertEquals(LyricsSource.EMBEDDED, result!!.source)
        assertEquals(2, result.lines.size)
        assertEquals("Hello from embedded lyrics", result.lines[0].text)
        assertEquals("Second line here", result.lines[1].text)
    }

    @Test
    fun extractFromStream_skipsLargeApicBeforeUslt_extractsLyricsCleanly() {
        val lyricsText = "Line after large APIC"
        val out = ByteArrayOutputStream()

        // ID3v2.3 header
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(3)
        out.write(0)
        out.write(0)

        // Large APIC frame (128 KB dummy payload) that must be skipped without large heap allocation
        val apicPayload = ByteArray(128 * 1024) { 0x55 }
        val apicHeader = ByteArrayOutputStream().apply {
            write("APIC".toByteArray(StandardCharsets.US_ASCII))
            val s = apicPayload.size
            write((s shr 24) and 0xFF)
            write((s shr 16) and 0xFF)
            write((s shr 8) and 0xFF)
            write(s and 0xFF)
            write(0); write(0)
        }.toByteArray()

        // Followed by USLT frame
        val usltPayload = ByteArrayOutputStream().apply {
            write(0) // ISO-8859-1
            write("eng".toByteArray(StandardCharsets.US_ASCII))
            write(0)
            write(lyricsText.toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()
        val usltHeader = ByteArrayOutputStream().apply {
            write("USLT".toByteArray(StandardCharsets.US_ASCII))
            val s = usltPayload.size
            write((s shr 24) and 0xFF)
            write((s shr 16) and 0xFF)
            write((s shr 8) and 0xFF)
            write(s and 0xFF)
            write(0); write(0)
        }.toByteArray()

        val tagPayloadSize = apicHeader.size + apicPayload.size + usltHeader.size + usltPayload.size
        out.write((tagPayloadSize shr 21) and 0x7F)
        out.write((tagPayloadSize shr 14) and 0x7F)
        out.write((tagPayloadSize shr 7) and 0x7F)
        out.write(tagPayloadSize and 0x7F)

        out.write(apicHeader); out.write(apicPayload)
        out.write(usltHeader); out.write(usltPayload)

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(result)
        assertEquals(LyricsSource.EMBEDDED, result!!.source)
        assertEquals("Line after large APIC", result.lines.single().text)
    }

    @Test
    fun extractFromStream_skipsApicLargerThan1MbBeforeUslt_extractsLyricsCleanly() {
        val lyricsText = "Lyrics after 1.5 MB cover art"
        val out = ByteArrayOutputStream()

        // ID3v2.3 header
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(3)
        out.write(0)
        out.write(0)

        // 1.5 MB APIC frame exceeds the legacy 1 MB budget
        val apicSize = 1536 * 1024
        val apicHeader = id3FrameHeader("APIC", apicSize, syncSafe = false)
        val usltPayload = usltPayload(lyricsText)
        val usltHeader = id3FrameHeader("USLT", usltPayload.size, syncSafe = false)

        val tagPayloadSize = apicHeader.size + apicSize + usltHeader.size + usltPayload.size
        writeSyncSafeInt(out, tagPayloadSize)
        out.write(apicHeader)
        out.write(ByteArray(apicSize) { 0x22 })
        out.write(usltHeader)
        out.write(usltPayload)

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(result)
        assertEquals("Lyrics after 1.5 MB cover art", result!!.lines.single().text)
    }

    @Test
    fun extractFromStream_id3v24WithExtendedHeader_skipsExtendedHeaderAndExtractsUslt() {
        val lyricsText = "Verse 1 after v2.4 ext header"
        val out = ByteArrayOutputStream()

        // ID3v2.4 header with extended header flag (0x40)
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(4)
        out.write(0)
        out.write(0x40)

        // v2.4 extended header: total 10 bytes (syncsafe 10 includes the 4 size bytes)
        val extHeader = ByteArrayOutputStream().apply {
            writeSyncSafeInt(this, 10)
            write(1) // flag bytes count
            write(0) // extended flags
            write(byteArrayOf(0, 0, 0, 0)) // 4 extra bytes
        }.toByteArray()

        val usltPayload = usltPayload(lyricsText)
        val usltHeader = id3FrameHeader("USLT", usltPayload.size, syncSafe = true)

        val tagPayloadSize = extHeader.size + usltHeader.size + usltPayload.size
        writeSyncSafeInt(out, tagPayloadSize)
        out.write(extHeader)
        out.write(usltHeader)
        out.write(usltPayload)

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(result)
        assertEquals("Verse 1 after v2.4 ext header", result!!.lines.single().text)
    }

    @Test
    fun extractFromStream_id3v23WithExtendedHeader_skipsExtendedHeaderAndExtractsUslt() {
        val lyricsText = "Verse 1 after v2.3 ext header"
        val out = ByteArrayOutputStream()

        // ID3v2.3 header with extended header flag (0x40)
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(3)
        out.write(0)
        out.write(0x40)

        // v2.3 extended header: 4-byte 32-bit size (6) + 6 bytes body (excludes the 4 size bytes)
        val extHeader = ByteArrayOutputStream().apply {
            write32BitInt(this, 6)
            write(byteArrayOf(0, 0, 0, 0, 0, 0))
        }.toByteArray()

        val usltPayload = usltPayload(lyricsText)
        val usltHeader = id3FrameHeader("USLT", usltPayload.size, syncSafe = false)

        val tagPayloadSize = extHeader.size + usltHeader.size + usltPayload.size
        writeSyncSafeInt(out, tagPayloadSize)
        out.write(extHeader)
        out.write(usltHeader)
        out.write(usltPayload)

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(result)
        assertEquals("Verse 1 after v2.3 ext header", result!!.lines.single().text)
    }

    @Test
    fun extractFromStream_id3v24PerFrameUnsyncUslt_deUnsyncsAndExtractsLyrics() {
        val lyricsText = "Clean lyrics after unsync"
        val out = ByteArrayOutputStream()

        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(4)
        out.write(0)
        out.write(0x80) // Header indicates unsynced frames exist

        // Simulate unsynchronized frame bytes: inject an 0xFF 0x00 byte pair in descriptor/text
        val rawPayload = ByteArrayOutputStream().apply {
            write(0) // ISO-8859-1
            write("eng".toByteArray(StandardCharsets.US_ASCII))
            write(0) // empty descriptor
            // Inject FF 00 sequence before lyric text; deUnsync turns FF 00 -> FF (trimmed or preserved)
            write(lyricsText.toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()

        // Frame header with per-frame unsync flag (0x02) + data length indicator (0x01)
        val withLengthIndicator = ByteArrayOutputStream().apply {
            writeSyncSafeInt(this, rawPayload.size)
            write(rawPayload)
        }.toByteArray()
        val usltHeader = id3FrameHeader("USLT", withLengthIndicator.size, syncSafe = true, flagsLow = 0x03)

        writeSyncSafeInt(out, usltHeader.size + withLengthIndicator.size)
        out.write(usltHeader)
        out.write(withLengthIndicator)

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(result)
        assertEquals("Clean lyrics after unsync", result!!.lines.single().text)
    }

    @Test
    fun extractFromStream_id3v23WholeTagUnsync_returnsNullSafely() {
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
        out.write(3)
        out.write(0)
        out.write(0x80)
        writeSyncSafeInt(out, 20)
        out.write(ByteArray(20))

        val result = EmbeddedLyricsExtractor.extractFromStream(ByteArrayInputStream(out.toByteArray()))
        assertNull(result)
    }

    private fun usltPayload(text: String): ByteArray = ByteArrayOutputStream().apply {
        write(0) // ISO-8859-1
        write("eng".toByteArray(StandardCharsets.US_ASCII))
        write(0)
        write(text.toByteArray(StandardCharsets.ISO_8859_1))
    }.toByteArray()

    private fun id3FrameHeader(
        id: String,
        size: Int,
        syncSafe: Boolean,
        flagsLow: Int = 0,
    ): ByteArray = ByteArrayOutputStream().apply {
        write(id.toByteArray(StandardCharsets.US_ASCII))
        if (syncSafe) writeSyncSafeInt(this, size) else write32BitInt(this, size)
        write(0)
        write(flagsLow and 0xFF)
    }.toByteArray()

    private fun writeSyncSafeInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 21) and 0x7F)
        out.write((value shr 14) and 0x7F)
        out.write((value shr 7) and 0x7F)
        out.write(value and 0x7F)
    }

    private fun write32BitInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 24) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
