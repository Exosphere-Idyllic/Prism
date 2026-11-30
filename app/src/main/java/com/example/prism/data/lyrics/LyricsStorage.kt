package com.example.prism.data.lyrics

import android.content.Context
import android.net.Uri
import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Manages persistent internal storage (`filesDir/lyrics/`) for user-selected `.lrc` files
 * so transient `content://` picker permissions do not expire across app restarts and
 * large binary/text payloads are never stored directly inside Room.
 */
class LyricsStorage(
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
) {

    /**
     * Copies an LRC stream from [sourceUri] into `filesDir/lyrics/`, enforcing [MAX_LRC_BYTES].
     * Returns a `file://` URI string pointing to the persistent copy, or `null` if the
     * stream cannot be opened, is empty, or exceeds [MAX_LRC_BYTES].
     */
    suspend fun copyUriToInternalStorage(context: Context, sourceUri: Uri): String? =
        withContext(dispatchers.io) {
            val lyricsDir = File(context.filesDir, LYRICS_DIR).apply {
                if (!exists()) mkdirs()
            }
            val fileName = "lrc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.lrc"
            val targetFile = File(lyricsDir, fileName)

            try {
                val copied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > MAX_LRC_BYTES) return@use false
                            output.write(buffer, 0, read)
                        }
                        total > 0L
                    }
                } ?: false

                if (!copied || !targetFile.exists() || targetFile.length() <= 0L) {
                    if (targetFile.exists()) targetFile.delete()
                    return@withContext null
                }

                targetFile.toURI().toString()
            } catch (_: Exception) {
                if (targetFile.exists()) targetFile.delete()
                null
            }
        }

    /**
     * Validates and normalizes a custom lyrics URI before persisting it in Room:
     * - Rejects `data:` URIs and oversized strings (> [MAX_CUSTOM_URI_LENGTH]).
     * - Copies transient `content://` URIs into internal `filesDir/lyrics/` storage.
     */
    suspend fun normalizeAndValidateCustomUri(context: Context, rawUri: String): String {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("data:", ignoreCase = true)) return ""
        if (trimmed.startsWith("content://", ignoreCase = true)) {
            return copyUriToInternalStorage(context, Uri.parse(trimmed)) ?: ""
        }
        if (trimmed.length > MAX_CUSTOM_URI_LENGTH) return ""
        return trimmed
    }

    /**
     * Deletes an internal lyrics file if [uriString] is a `file://` URI inside `filesDir/lyrics/`.
     */
    suspend fun deleteIfInternalFile(context: Context, uriString: String) =
        withContext(dispatchers.io) {
            try {
                val file = resolveInternalLyricsFile(context, uriString)
                if (file != null && file.exists()) {
                    file.delete()
                }
            } catch (_: Exception) {
                // Ignore deletion failures
            }
        }

    private fun resolveInternalLyricsFile(context: Context, uriString: String): File? {
        if (uriString.isBlank()) return null
        val parsedUri = Uri.parse(uriString)
        if (parsedUri.scheme != "file") return null
        val path = parsedUri.path ?: return null
        val lyricsDir = File(context.filesDir, LYRICS_DIR).canonicalFile
        val lyricsDirPath = lyricsDir.path + File.separator
        val file = File(path).canonicalFile
        return if (file.path.startsWith(lyricsDirPath)) file else null
    }

    companion object {
        private const val LYRICS_DIR = "lyrics"
        internal const val MAX_LRC_BYTES = 512L * 1024 // 512 KiB cap
        internal const val MAX_CUSTOM_URI_LENGTH = 2048

        private val defaultInstance by lazy { LyricsStorage(DefaultDispatcherProvider()) }

        suspend fun normalizeAndValidateCustomUri(context: Context, rawUri: String): String =
            defaultInstance.normalizeAndValidateCustomUri(context, rawUri)

        suspend fun deleteIfInternalFile(context: Context, uriString: String) =
            defaultInstance.deleteIfInternalFile(context, uriString)
    }
}
