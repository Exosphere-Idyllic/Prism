package com.example.prism.player

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.example.prism.data.artwork.PrismArtworkUri
import com.example.prism.data.entity.Song

/**
 * Builds an AndroidX Media3 [MediaItem] with complete metadata for playback,
 * lock-screen controls, and system notifications.
 *
 * Artwork URI resolution order:
 *  1. [Song.customArtworkUri] (user-selected custom art — highest priority)
 *  2. [PrismArtworkUri.forSong] (internal `prism-art://` URI resolved in-process by Coil,
 *     avoiding main-thread `content://` permission checks)
 */
fun Song.toMediaItem(): MediaItem {
    val parsedArtworkUri: Uri? = customArtworkUri
        .trim()
        .takeIf { uri ->
            uri.startsWith("file://", ignoreCase = true) ||
                uri.startsWith("content://", ignoreCase = true) ||
                uri.startsWith("http://", ignoreCase = true) ||
                uri.startsWith("https://", ignoreCase = true)
        }
        ?.toUri()
        ?: id.takeIf { it.isNotBlank() }?.let { PrismArtworkUri.forSong(it) }

    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .apply {
            if (parsedArtworkUri != null) setArtworkUri(parsedArtworkUri)
            if (track > 0) setTrackNumber(track)
        }
        .build()

    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(mediaUri.toUri())
        .setMediaMetadata(metadata)
        .build()
}

fun List<Song>.toMediaItems(): List<MediaItem> = map { it.toMediaItem() }
