package com.example.prism.data.artwork

import android.net.Uri
import androidx.core.net.toUri
import com.example.prism.data.entity.Song

/**
 * Memory-cache resolution tiers so list thumbnails never pollute full-screen player artwork.
 * Disk cache always stores a single canonical master image (`<= 1024 px`, WebP Q88).
 */
enum class ArtworkTier(val cacheKey: String, val targetPx: Int) {
    LIST("list", 192),
    GRID("grid", 512),
    HERO("hero", 1024),
}

/**
 * Helpers for constructing internal Prism artwork URIs (`prism-art://`) used by Media3
 * `MediaSession` and notifications without passing raw `content://` URIs over Binder IPC.
 */
object PrismArtworkUri {
    const val SCHEME = "prism-art"
    const val HOST_SONG = "song"
    const val HOST_ALBUM = "album"

    fun forSong(songId: String): Uri =
        "$SCHEME://$HOST_SONG/${Uri.encode(songId)}".toUri()

    fun forAlbum(albumId: Long): Uri =
        "$SCHEME://$HOST_ALBUM/$albumId".toUri()

    fun parseSongId(uri: Uri): String? {
        if (uri.scheme != SCHEME || uri.host != HOST_SONG) return null
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    fun parseAlbumId(uri: Uri): Long? {
        if (uri.scheme != SCHEME || uri.host != HOST_ALBUM) return null
        return uri.lastPathSegment?.toLongOrNull()?.takeIf { it > 0L }
    }
}

/**
 * Request parameters for a song artwork image in Coil.
 */
data class SongArtworkParams(
    val song: Song,
    val size: Int = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
    val tier: ArtworkTier = tierForSize(size),
)

/**
 * Request parameters for an album artwork image in Coil.
 */
data class AlbumArtworkParams(
    val albumId: Long,
    val coverUri: String,
    val customCoverUri: String = "",
    val size: Int = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
    val representativeMediaUri: String = "",
    val tier: ArtworkTier = tierForSize(size),
)

private fun tierForSize(size: Int): ArtworkTier = when {
    size <= ArtworkTier.LIST.targetPx -> ArtworkTier.LIST
    size <= ArtworkTier.GRID.targetPx -> ArtworkTier.GRID
    else -> ArtworkTier.HERO
}
