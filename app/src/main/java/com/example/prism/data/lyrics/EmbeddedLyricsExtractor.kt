package com.example.prism.data.lyrics

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.example.prism.domain.model.LyricsContent
import com.example.prism.domain.model.LyricsLine
import com.example.prism.domain.model.LyricsSource
import timber.log.Timber
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Extracts embedded lyrics from audio files (ID3v2 USLT/SYLT, Vorbis comments)
 * using standard Android stream I/O without requiring third-party libraries.
 */
object EmbeddedLyricsExtractor {

    private const val MAX_TAG_HEADER_SEARCH_BYTES = 8 * 1024 * 1024 // 8 MB stream walk budget (large APIC covers are skipped without allocation)
    private const val MAX_LYRIC_FRAME_BYTES = 256 * 1024 // Cap single USLT/SYLT frame at 256 KB

    fun extract(context: Context, mediaUriString: String): LyricsContent? {
        return try {
            val uri = mediaUriString.toUri()
            context.contentResolver.openInputStream(uri)?.use { stream ->
                extractFromStream(stream)
            }
        } catch (e: Exception) {
            Timber.d(e, "Could not extract embedded lyrics from %s", mediaUriString)
            null
        }
    }

    fun extractFromStream(stream: InputStream): LyricsContent? {
        val header = ByteArray(10)
        if (!readFully(stream, header, 10)) return null

        // Check for ID3v2 tag: "ID3"
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return null
        }

        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion != 3 && majorVersion != 4) return null

        val headerFlags = header[5].toInt() and 0xFF
        val hasUnsyncFlag = (headerFlags and 0x80) != 0
        val hasExtendedHeader = (headerFlags and 0x40) != 0
        // ID3v2.3 whole-tag unsynchronization shifts raw frame boundaries across the stream.
        if (majorVersion == 3 && hasUnsyncFlag) {
            Timber.d("Skipping ID3v2.3 tag with whole-tag unsynchronization flag")
            return null
        }

        val tagSize = decodeSyncSafeInt(header, 6)
        if (tagSize <= 0) return null

        val searchLimit = minOf(tagSize, MAX_TAG_HEADER_SEARCH_BYTES)
        val frameHeader = ByteArray(10)
        var consumed = 0

        if (hasExtendedHeader) {
            val extSizeBytes = ByteArray(4)
            if (consumed + 4 > searchLimit || !readFully(stream, extSizeBytes, 4)) return null
            consumed += 4
            val bytesToSkip = if (majorVersion >= 4) {
                // ID3v2.4 extended header size (syncsafe) includes its own 4 size bytes (min 6).
                val totalExtSize = decodeSyncSafeInt(extSizeBytes, 0)
                if (totalExtSize < 6) return null
                totalExtSize - 4
            } else {
                // ID3v2.3 extended header size excludes the 4 size bytes.
                decode32BitInt(extSizeBytes, 0)
            }
            if (bytesToSkip < 0 || consumed + bytesToSkip > searchLimit) return null
            if (bytesToSkip > 0 && !skipExactly(stream, bytesToSkip.toLong())) return null
            consumed += bytesToSkip
        }

        // Walk frame headers sequentially (10 bytes each) and skip non-lyric frames (such as large
        // embedded APIC album art) directly in the stream without allocating a buffer on heap.
        while (consumed + 10 <= searchLimit) {
            if (!readFully(stream, frameHeader, 10)) break
            consumed += 10

            // Padding (0x00) marks end of frames inside the ID3 tag
            if (frameHeader[0] == 0.toByte()) break

            val frameSize = if (majorVersion >= 4) {
                decodeSyncSafeInt(frameHeader, 4)
            } else {
                decode32BitInt(frameHeader, 4)
            }
            if (frameSize <= 0 || consumed + frameSize > searchLimit) break

            val isUslt = frameHeader[0] == 'U'.code.toByte() &&
                frameHeader[1] == 'S'.code.toByte() &&
                frameHeader[2] == 'L'.code.toByte() &&
                frameHeader[3] == 'T'.code.toByte()
            val isSylt = !isUslt &&
                frameHeader[0] == 'S'.code.toByte() &&
                frameHeader[1] == 'Y'.code.toByte() &&
                frameHeader[2] == 'L'.code.toByte() &&
                frameHeader[3] == 'T'.code.toByte()

            val frameFlagsLow = frameHeader[9].toInt() and 0xFF
            val isCompressedOrEncrypted = if (majorVersion >= 4) {
                (frameFlagsLow and 0x0C) != 0 // 0x08 compression, 0x04 encryption
            } else {
                (frameFlagsLow and 0xC0) != 0 // 0x80 compression, 0x40 encryption
            }

            if ((isUslt || isSylt) && !isCompressedOrEncrypted && frameSize <= MAX_LYRIC_FRAME_BYTES) {
                val frameBytes = ByteArray(frameSize)
                if (!readFully(stream, frameBytes, frameSize)) break
                consumed += frameSize

                val normalizedBytes = normalizeFramePayload(
                    raw = frameBytes,
                    majorVersion = majorVersion,
                    frameFlagsLow = frameFlagsLow,
                ) ?: continue

                if (isUslt) {
                    val lyricsText = parseUsltFrame(normalizedBytes, 0, normalizedBytes.size)
                    if (!lyricsText.isNullOrBlank()) {
                        val parsed = LrcParser.parse(lyricsText, source = LyricsSource.EMBEDDED)
                        if (parsed.lines.isNotEmpty()) return parsed
                    }
                } else {
                    val syltLyrics = parseSyltFrame(normalizedBytes, 0, normalizedBytes.size)
                    if (syltLyrics != null && syltLyrics.lines.isNotEmpty()) {
                        return syltLyrics
                    }
                }
            } else {
                if (!skipExactly(stream, frameSize.toLong())) break
                consumed += frameSize
            }
        }

        return null
    }

    private fun normalizeFramePayload(
        raw: ByteArray,
        majorVersion: Int,
        frameFlagsLow: Int,
    ): ByteArray? {
        if (majorVersion < 4) return raw
        val hasDataLengthIndicator = (frameFlagsLow and 0x01) != 0
        val hasPerFrameUnsync = (frameFlagsLow and 0x02) != 0
        val startOffset = if (hasDataLengthIndicator) {
            if (raw.size <= 4) return null
            4
        } else 0
        val sliced = if (startOffset == 0) raw else raw.copyOfRange(startOffset, raw.size)
        return if (hasPerFrameUnsync) deUnsync(sliced) else sliced
    }

    /** Reverses ID3v2 unsynchronization (`0xFF 0x00` -> `0xFF`). */
    private fun deUnsync(data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var writeIdx = 0
        var i = 0
        while (i < data.size) {
            val b = data[i]
            out[writeIdx++] = b
            if ((b.toInt() and 0xFF) == 0xFF && i + 1 < data.size && data[i + 1] == 0.toByte()) {
                i += 2
            } else {
                i++
            }
        }
        return if (writeIdx == data.size) out else out.copyOf(writeIdx)
    }

    private fun readFully(stream: InputStream, target: ByteArray, length: Int): Boolean {
        var total = 0
        while (total < length) {
            val read = stream.read(target, total, length - total)
            if (read == -1) return false
            total += read
        }
        return true
    }

    private fun skipExactly(stream: InputStream, byteCount: Long): Boolean {
        var remaining = byteCount
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                // InputStream.skip() may return 0 without EOF; verify with single-byte drain.
                if (stream.read() == -1) return false
                remaining--
            }
        }
        return true
    }

    private fun parseUsltFrame(data: ByteArray, offset: Int, size: Int): String? {
        if (size < 5) return null
        val encodingByte = data[offset].toInt() and 0xFF
        val charset = getCharset(encodingByte)

        // 3 bytes language code (offset + 1 .. offset + 3)
        var descriptorEnd = offset + 4
        val delimiterSize = if (encodingByte == 1 || encodingByte == 2) 2 else 1

        // Skip descriptor string
        while (descriptorEnd + delimiterSize <= offset + size) {
            if (delimiterSize == 1) {
                if (data[descriptorEnd] == 0.toByte()) {
                    descriptorEnd += 1
                    break
                }
                descriptorEnd++
            } else {
                if (data[descriptorEnd] == 0.toByte() && data[descriptorEnd + 1] == 0.toByte()) {
                    descriptorEnd += 2
                    break
                }
                descriptorEnd += 2
            }
        }

        val textLength = (offset + size) - descriptorEnd
        if (textLength <= 0) return null

        return String(data, descriptorEnd, textLength, charset).trim()
    }

    private fun parseSyltFrame(data: ByteArray, offset: Int, size: Int): LyricsContent? {
        if (size < 7) return null
        val encodingByte = data[offset].toInt() and 0xFF
        val charset = getCharset(encodingByte)
        val timeFormat = data[offset + 4].toInt() and 0xFF
        // ID3v2 spec: 2 = ms, 1 = MPEG frames (some taggers use 1 for ms)
        if (timeFormat != 1 && timeFormat != 2) return null

        var pos = offset + 6
        val delimiterSize = if (encodingByte == 1 || encodingByte == 2) 2 else 1

        // Skip content descriptor
        while (pos + delimiterSize <= offset + size) {
            if (delimiterSize == 1 && data[pos] == 0.toByte()) {
                pos += 1
                break
            } else if (delimiterSize == 2 && data[pos] == 0.toByte() && data[pos + 1] == 0.toByte()) {
                pos += 2
                break
            }
            pos += delimiterSize
        }

        val lines = mutableListOf<LyricsLine>()
        while (pos + 4 <= offset + size) {
            val textStart = pos
            while (pos + delimiterSize <= offset + size) {
                if (delimiterSize == 1 && data[pos] == 0.toByte()) {
                    pos += 1
                    break
                } else if (delimiterSize == 2 && data[pos] == 0.toByte() && data[pos + 1] == 0.toByte()) {
                    pos += 2
                    break
                }
                pos += delimiterSize
            }
            val textLen = (pos - delimiterSize) - textStart
            if (pos + 4 > offset + size) break
            val timestampMs = decode32BitInt(data, pos).toLong().coerceAtLeast(0L)
            pos += 4

            if (textLen > 0) {
                val text = String(data, textStart, textLen, charset).trim()
                if (text.isNotEmpty()) {
                    lines.add(LyricsLine(timestampMs = timestampMs, text = text))
                }
            }
        }

        return if (lines.isNotEmpty()) {
            lines.sortBy { it.timestampMs }
            LyricsContent(source = LyricsSource.EMBEDDED, isSynced = true, lines = lines)
        } else null
    }

    private fun getCharset(encodingByte: Int): Charset = when (encodingByte) {
        1 -> StandardCharsets.UTF_16
        2 -> StandardCharsets.UTF_16BE
        3 -> StandardCharsets.UTF_8
        else -> StandardCharsets.ISO_8859_1
    }

    private fun decodeSyncSafeInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0x7F) shl 21) or
                ((data[offset + 1].toInt() and 0x7F) shl 14) or
                ((data[offset + 2].toInt() and 0x7F) shl 7) or
                (data[offset + 3].toInt() and 0x7F)
    }

    private fun decode32BitInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 24) or
                ((data[offset + 1].toInt() and 0xFF) shl 16) or
                ((data[offset + 2].toInt() and 0xFF) shl 8) or
                (data[offset + 3].toInt() and 0xFF)
    }
}
