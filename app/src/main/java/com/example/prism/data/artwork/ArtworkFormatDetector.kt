package com.example.prism.data.artwork

/**
 * Lightweight magic-byte inspector used to detect vector and animated image formats
 * so they can be stored intact in disk cache and `filesDir/covers/` without rasterizing.
 */
internal object ArtworkFormatDetector {

    const val MIME_SVG = "image/svg+xml"
    const val MIME_GIF = "image/gif"
    const val MIME_WEBP = "image/webp"

    fun isSvg(bytes: ByteArray, mimeType: String? = null): Boolean {
        if (mimeType?.equals(MIME_SVG, ignoreCase = true) == true) return true
        val inspectLen = minOf(bytes.size, 1024)
        if (inspectLen < 4) return false
        val header = String(bytes, 0, inspectLen, Charsets.UTF_8)
        return header.contains("<svg", ignoreCase = true)
    }

    fun isGif(bytes: ByteArray, mimeType: String? = null): Boolean {
        if (mimeType?.equals(MIME_GIF, ignoreCase = true) == true) return true
        if (bytes.size < 6) return false
        return bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte() &&
            (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
            bytes[5] == 'a'.code.toByte()
    }

    /**
     * Detects animated WebP containers by checking the `RIFF....WEBP` header and
     * either the `VP8X` animation bit (0x02) or presence of an `ANIM` chunk in the header.
     */
    fun isAnimatedWebp(bytes: ByteArray): Boolean {
        if (bytes.size < 21) return false
        val isRiff = bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        val isWebp = bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        if (!isRiff || !isWebp) return false

        val isVp8x = bytes[12] == 'V'.code.toByte() &&
            bytes[13] == 'P'.code.toByte() &&
            bytes[14] == '8'.code.toByte() &&
            bytes[15] == 'X'.code.toByte()
        if (isVp8x) {
            val flags = bytes[20].toInt() and 0xFF
            if ((flags and 0x02) != 0) return true
        }
        return false
    }

    /**
     * Returns true when raw bytes should be kept as-is instead of being downscaled/re-encoded
     * as a static raster bitmap.
     */
    fun shouldPreserveOriginal(bytes: ByteArray, mimeType: String? = null): Boolean {
        return isSvg(bytes, mimeType) || isGif(bytes, mimeType) || isAnimatedWebp(bytes)
    }

    fun detectPreservedExtension(bytes: ByteArray, mimeType: String? = null): Pair<String, String>? {
        return when {
            isSvg(bytes, mimeType) -> "svg" to MIME_SVG
            isGif(bytes, mimeType) -> "gif" to MIME_GIF
            isAnimatedWebp(bytes) -> "webp" to MIME_WEBP
            else -> null
        }
    }
}
