package com.example.prism.data.artwork

import android.content.ContentUris
import coil3.Uri
import coil3.key.Keyer
import coil3.request.Options
import coil3.toAndroidUri

/**
 * Cache key version prefix. Bumping from `sa_`/`aa_` to `sa2_`/`aa2_` ensures old pixelated
 * thumbnails stored in DiskCache before the 1024px WebP Q88 master upgrade are bypassed cleanly.
 */
internal const val SONG_CACHE_PREFIX = "sa2_"
internal const val ALBUM_CACHE_PREFIX = "aa2_"

/**
 * Coil [Keyer] for [SongArtworkParams] — returns a canonical master key.
 * Different display sizes are separated in MemoryCache via `memoryCacheKeyExtras("tier" -> ...)`,
 * while sharing a single master file in DiskCache.
 */
class SongArtworkKeyer : Keyer<SongArtworkParams> {
    override fun key(data: SongArtworkParams, options: Options): String {
        val customPart = if (data.song.customArtworkUri.isNotEmpty())
            "_c${data.song.customArtworkUri.hashCode()}" else ""
        val artPart = if (data.song.artworkUri.isNotEmpty())
            "_a${data.song.artworkUri.hashCode()}" else ""
        return "${SONG_CACHE_PREFIX}${data.song.id}_${data.song.dateModified}$customPart$artPart"
    }
}

/**
 * Coil [Keyer] for [AlbumArtworkParams] — returns a canonical master key.
 */
class AlbumArtworkKeyer : Keyer<AlbumArtworkParams> {
    override fun key(data: AlbumArtworkParams, options: Options): String {
        val customPart = if (data.customCoverUri.isNotEmpty()) "_c${data.customCoverUri.hashCode()}" else ""
        val coverPart = if (data.coverUri.isNotEmpty() && !data.coverUri.contains("audio/albums") && !data.coverUri.contains("audio/albumart"))
            "_a${data.coverUri.hashCode()}" else ""
        return "${ALBUM_CACHE_PREFIX}${data.albumId}$customPart$coverPart"
    }
}

/**
 * Coil [Keyer] for MediaStore and internal `prism-art://` [coil3.Uri] instances.
 * Maps album and song URIs to the unified v2 cache key so notifications and UI share cached bitmaps.
 *
 * Uses [coil3.Uri] because Coil 3's built-in `AndroidUriMapper` converts `android.net.Uri` to
 * [coil3.Uri] before keyers and fetchers run.
 */
class MediaStoreArtworkKeyer : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? {
        val androidUri = data.toAndroidUri()
        PrismArtworkUri.parseSongId(androidUri)?.let { songId ->
            return "${SONG_CACHE_PREFIX}prism_$songId"
        }
        PrismArtworkUri.parseAlbumId(androidUri)?.let { albumId ->
            return "${ALBUM_CACHE_PREFIX}$albumId"
        }
        val uriStr = androidUri.toString()
        return when {
            uriStr.contains("audio/albums") || uriStr.contains("audio/albumart") -> {
                val albumId = try {
                    ContentUris.parseId(androidUri)
                } catch (_: Exception) {
                    0L
                }
                if (albumId > 0L) "${ALBUM_CACHE_PREFIX}$albumId" else null
            }
            uriStr.contains("audio/media") -> {
                val songId = try {
                    ContentUris.parseId(androidUri)
                } catch (_: Exception) {
                    0L
                }
                if (songId > 0L) "${SONG_CACHE_PREFIX}media_$songId" else null
            }
            else -> null
        }
    }
}
