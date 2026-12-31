package com.example.prism.data.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.entity.Song
import com.example.prism.player.SongTechnicalDetails
import kotlinx.coroutines.withContext

/**
 * Resolves technical audio and file metadata for a [Song] on demand without requiring
 * extra columns or schema migrations in Room.
 */
open class SongDetailsResolver(
    private val context: Context,
    private val dispatchers: DispatcherProvider,
) {
    open suspend fun resolve(song: Song): SongTechnicalDetails = withContext(dispatchers.io) {
        var fileName = ""
        var displayPath = ""
        var fileSizeBytes = 0L
        var mimeType = ""
        var bitrateBps = 0
        var sampleRateHz = 0
        var dateModifiedSec = song.dateModified

        val uri = song.mediaUri.toUri()

        try {
            val projection = buildList {
                add(OpenableColumns.DISPLAY_NAME)
                add(OpenableColumns.SIZE)
                add(MediaStore.MediaColumns.MIME_TYPE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(MediaStore.MediaColumns.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    add(MediaStore.MediaColumns.DATA)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    add(MediaStore.Audio.Media.BITRATE)
                }
                add(MediaStore.MediaColumns.DATE_MODIFIED)
            }.toTypedArray()

            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        fileName = cursor.getString(nameIdx).orEmpty()
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        fileSizeBytes = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                    val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                    if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) {
                        mimeType = cursor.getString(mimeIdx).orEmpty()
                    }
                    val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        MediaStore.MediaColumns.RELATIVE_PATH
                    } else {
                        @Suppress("DEPRECATION")
                        MediaStore.MediaColumns.DATA
                    }
                    val pathIdx = cursor.getColumnIndex(pathCol)
                    if (pathIdx >= 0 && !cursor.isNull(pathIdx)) {
                        val rawPath = cursor.getString(pathIdx).orEmpty()
                        displayPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && fileName.isNotEmpty()) {
                            "$rawPath$fileName"
                        } else {
                            rawPath
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val brIdx = cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE)
                        if (brIdx >= 0 && !cursor.isNull(brIdx)) {
                            bitrateBps = cursor.getInt(brIdx).coerceAtLeast(0)
                        }
                    }
                    val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        dateModifiedSec = cursor.getLong(modIdx).coerceAtLeast(0L)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to MediaMetadataRetriever below.
        }

        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme.isNullOrEmpty()) {
                retriever.setDataSource(song.mediaUri)
            } else {
                retriever.setDataSource(context, uri)
            }
            if (bitrateBps <= 0) {
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull() ?: 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                sampleRateHz = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                    ?.toIntOrNull() ?: 0
            }
            if (mimeType.isBlank()) {
                mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
            }
        } catch (_: Exception) {
            // Graceful degradation if file is inaccessible or lacks metadata tags.
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore release errors.
            }
        }

        SongTechnicalDetails(
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.duration,
            trackNumber = song.track,
            fileName = fileName,
            displayPath = displayPath.ifBlank { song.mediaUri },
            fileSizeBytes = fileSizeBytes,
            mimeType = mimeType,
            bitrateBps = bitrateBps,
            sampleRateHz = sampleRateHz,
            dateModifiedSec = dateModifiedSec,
        )
    }
}
