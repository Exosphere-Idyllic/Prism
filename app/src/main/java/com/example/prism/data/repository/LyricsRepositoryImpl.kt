package com.example.prism.data.repository

import android.content.Context
import android.provider.MediaStore
import androidx.core.net.toUri
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.entity.Song
import com.example.prism.data.lyrics.EmbeddedLyricsExtractor
import com.example.prism.data.lyrics.LrcParser
import com.example.prism.data.lyrics.LyricsStorage
import com.example.prism.domain.model.LyricsContent
import com.example.prism.domain.model.LyricsSource
import com.example.prism.domain.model.SongLyrics
import com.example.prism.domain.repository.LyricsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Collections

/**
 * Implementation of [LyricsRepository] handling lyrics resolution from
 * embedded ID3 tags, external .lrc sidecars, and user-selected files.
 * Follows the Single Responsibility Principle (SRP) and ISP.
 */
class LyricsRepositoryImpl(
    context: Context,
    private val database: AppDatabase,
    private val dispatchers: DispatcherProvider,
) : LyricsRepository {

    companion object {
        internal const val MAX_LRC_BYTES = 512 * 1024L // 512 KB cap to guard against OOM on huge files
        private const val MAX_CACHE_ENTRIES = 32
    }

    private data class LyricsCacheKey(
        val songId: String,
        val dateModified: Long,
        val customLyricsUri: String,
        val mediaUri: String,
        val title: String,
    )

    private val context = context.applicationContext
    private val songDao = database.songDao()

    private val lyricsCache: MutableMap<LyricsCacheKey, SongLyrics> =
        Collections.synchronizedMap(
            object : LinkedHashMap<LyricsCacheKey, SongLyrics>(MAX_CACHE_ENTRIES, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<LyricsCacheKey, SongLyrics>?
                ): Boolean = size > MAX_CACHE_ENTRIES
            }
        )

    override suspend fun getLyrics(song: Song): SongLyrics {
        val key = cacheKeyFor(song)
        lyricsCache[key]?.let { return it }

        val resolved = withContext(dispatchers.io) {
            val lrcDeferred = async { resolveLrcLyrics(song) }
            val embeddedDeferred = async { resolveEmbeddedLyrics(song) }
            val lrcLyrics = lrcDeferred.await()
            val embeddedLyrics = embeddedDeferred.await()

            SongLyrics(
                songId = song.id,
                embeddedLyrics = embeddedLyrics,
                lrcLyrics = lrcLyrics,
                selectedSource = when {
                    lrcLyrics != null -> LyricsSource.LRC_FILE
                    embeddedLyrics != null -> LyricsSource.EMBEDDED
                    else -> null
                },
            )
        }

        lyricsCache[key] = resolved
        return resolved
    }

    override suspend fun setCustomLyricsUri(songId: String, lyricsUri: String) {
        withContext(dispatchers.io) {
            val oldUri = songDao.getSongByIdSync(songId)?.customLyricsUri
            val normalizedUri = LyricsStorage.normalizeAndValidateCustomUri(context, lyricsUri)
            songDao.updateCustomLyricsUri(songId, normalizedUri)
            if (!oldUri.isNullOrEmpty() && oldUri != normalizedUri) {
                LyricsStorage.deleteIfInternalFile(context, oldUri)
            }
            synchronized(lyricsCache) {
                lyricsCache.keys.removeAll { it.songId == songId }
            }
        }
    }

    private fun cacheKeyFor(song: Song) = LyricsCacheKey(
        songId = song.id,
        dateModified = song.dateModified,
        customLyricsUri = song.customLyricsUri,
        mediaUri = song.mediaUri,
        title = song.title,
    )

    private fun resolveLrcLyrics(song: Song): LyricsContent? {
        // 1. User-selected custom lyrics URI (highest priority for LRC)
        if (song.customLyricsUri.isNotEmpty()) {
            try {
                val uri = song.customLyricsUri.toUri()
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val text = readStreamBounded(stream, MAX_LRC_BYTES)
                    if (text != null) {
                        val parsed = LrcParser.parse(text, LyricsSource.LRC_FILE)
                        if (parsed.lines.isNotEmpty()) return parsed
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read custom lyrics URI: %s", song.customLyricsUri)
            }
        }

        // 2. Discover auto-placed .lrc sidecar file next to the audio file
        val sidecarText = findSidecarLrcText(song)
        if (!sidecarText.isNullOrBlank()) {
            val parsed = LrcParser.parse(sidecarText, LyricsSource.LRC_FILE)
            if (parsed.lines.isNotEmpty()) return parsed
        }

        return null
    }

    private fun resolveEmbeddedLyrics(song: Song): LyricsContent? {
        return EmbeddedLyricsExtractor.extract(context, song.mediaUri)
    }

    @Suppress("DEPRECATION")
    private fun findSidecarLrcText(song: Song): String? {
        return try {
            val uri = song.mediaUri.toUri()
            var filePath: String? = null

            if (uri.scheme == "file") {
                filePath = uri.path
            } else if (uri.scheme == "content") {
                // MediaStore.Audio.Media.DATA is deprecated since API 29, but remains the primary
                // fallback for locating local sibling .lrc sidecars on device storage.
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.Audio.Media.DATA),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val col = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    if (col != -1 && cursor.moveToFirst()) {
                        filePath = cursor.getString(col)
                    }
                }
            }

            if (!filePath.isNullOrEmpty()) {
                val mediaFile = File(filePath)

                // Check same name with .lrc extension: song.mp3 -> song.lrc
                val dotIndex = filePath.lastIndexOf('.')
                val lrcPath = if (dotIndex != -1) filePath.substring(0, dotIndex) + ".lrc" else "$filePath.lrc"
                readBoundedFileText(File(lrcPath))?.let { return it }

                // Check directory for file matching song title: <title>.lrc
                val parent = mediaFile.parentFile
                if (parent != null && parent.exists()) {
                    val safeTitle = song.title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    readBoundedFileText(File(parent, "$safeTitle.lrc"))?.let { return it }
                }
            }
            null
        } catch (e: Exception) {
            Timber.d(e, "Failed to resolve sidecar .lrc for %s", song.title)
            null
        }
    }

    private fun readBoundedFileText(file: File): String? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        if (file.length() > MAX_LRC_BYTES) {
            Timber.w("Skipping oversized LRC file (%d bytes): %s", file.length(), file.name)
            return null
        }
        return file.readText()
    }

    private fun readStreamBounded(stream: InputStream, maxBytes: Long): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                Timber.w("Skipping oversized LRC stream (> %d bytes)", maxBytes)
                return null
            }
            out.write(buffer, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }
}
