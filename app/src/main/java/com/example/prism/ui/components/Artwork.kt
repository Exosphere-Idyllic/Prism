package com.example.prism.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import com.example.prism.R
import com.example.prism.data.artwork.ALBUM_CACHE_PREFIX
import com.example.prism.data.artwork.AlbumArtFetcher
import com.example.prism.data.artwork.AlbumArtworkParams
import com.example.prism.data.artwork.ArtworkTier
import com.example.prism.data.artwork.SONG_CACHE_PREFIX
import com.example.prism.data.artwork.SongArtworkParams
import com.example.prism.data.entity.Song
import com.example.prism.ui.theme.AppSurface3
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

private val DEFAULT_COVERS = intArrayOf(
    R.drawable.default_cover_1,
    R.drawable.default_cover_2,
    R.drawable.default_cover_3,
    R.drawable.default_cover_4,
    R.drawable.default_cover_5,
)

internal fun defaultCoverRes(stableId: Any): Int {
    val index = (stableId.hashCode() and 0x7FFFFFFF) % DEFAULT_COVERS.size
    return DEFAULT_COVERS[index]
}

internal fun defaultCoverIndex(stableId: Any): Int {
    return (stableId.hashCode() and 0x7FFFFFFF) % DEFAULT_COVERS.size
}

@Composable
fun rememberDefaultCoverPainters(): ImmutableList<Painter> {
    val p1 = painterResource(R.drawable.default_cover_1)
    val p2 = painterResource(R.drawable.default_cover_2)
    val p3 = painterResource(R.drawable.default_cover_3)
    val p4 = painterResource(R.drawable.default_cover_4)
    val p5 = painterResource(R.drawable.default_cover_5)
    return remember(p1, p2, p3, p4, p5) {
        persistentListOf(p1, p2, p3, p4, p5)
    }
}

/**
 * Canonical master disk cache key for a song — intentionally independent of display size so
 * list rows, grids, player hero, and notifications share one `<= 1024 px` WebP Q88 file on disk.
 */
internal fun songDiskCacheKey(song: Song): String {
    val custom = if (song.customArtworkUri.isNotEmpty()) "_c${song.customArtworkUri.hashCode()}" else ""
    val art = if (song.artworkUri.isNotEmpty()) "_a${song.artworkUri.hashCode()}" else ""
    return "${SONG_CACHE_PREFIX}${song.id}_${song.dateModified}$custom$art"
}

/**
 * Canonical master disk cache key for an album.
 */
internal fun albumDiskCacheKey(
    albumId: Long,
    coverUri: String,
    customCoverUri: String,
): String {
    val custom = if (customCoverUri.isNotEmpty()) "_c${customCoverUri.hashCode()}" else ""
    val cover = if (coverUri.isNotEmpty() && !coverUri.contains("audio/albums") && !coverUri.contains("audio/albumart"))
        "_a${coverUri.hashCode()}" else ""
    return "${ALBUM_CACHE_PREFIX}${albumId}$custom$cover"
}

private fun tierForSize(size: Int): ArtworkTier = when {
    size <= ArtworkTier.LIST.targetPx -> ArtworkTier.LIST
    size <= ArtworkTier.GRID.targetPx -> ArtworkTier.GRID
    else -> ArtworkTier.HERO
}

/**
 * Prefetches upcoming song artwork into Coil's memory/disk cache ahead of scrolling.
 */
@Composable
fun SongArtworkPrefetchEffect(
    listState: LazyListState,
    itemCount: Int,
    songAt: (Int) -> Song?,
    size: Int = ArtworkTier.LIST.targetPx,
) {
    if (LocalInspectionMode.current) return
    val context = LocalContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val currentSongAt by rememberUpdatedState(songAt)

    LaunchedEffect(listState, imageLoader, itemCount, size) {
        if (itemCount <= 0) return@LaunchedEffect
        val tier = tierForSize(size)
        var lastFirstIndex = 0
        var lastPrefetchedUpTo = -1
        snapshotFlow { listState.firstVisibleItemIndex to listState.isScrollInProgress }
            .distinctUntilChanged()
            .conflate()
            .collect { (firstIndex, isScrolling) ->
                if (firstIndex < 0 || isScrolling) return@collect
                val scrollingForward = firstIndex >= lastFirstIndex
                lastFirstIndex = firstIndex
                if (!scrollingForward) {
                    lastPrefetchedUpTo = (firstIndex - 1).coerceAtLeast(-1)
                    return@collect
                }
                val visibleCount = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(8)
                if (firstIndex < lastPrefetchedUpTo - visibleCount - 6) {
                    lastPrefetchedUpTo = firstIndex + visibleCount
                }
                val prefetchTarget = (firstIndex + visibleCount + 6).coerceAtMost(itemCount - 1)
                if (prefetchTarget <= lastPrefetchedUpTo) return@collect
                val start = (firstIndex + visibleCount).coerceAtMost(prefetchTarget)
                for (i in start..prefetchTarget) {
                    val nextSong = currentSongAt(i) ?: continue
                    val prefetchRequest = ImageRequest.Builder(context)
                        .data(SongArtworkParams(song = nextSong, size = size, tier = tier))
                        .size(size)
                        .precision(Precision.INEXACT)
                        .scale(Scale.FILL)
                        .diskCacheKey(songDiskCacheKey(nextSong))
                        .memoryCacheKeyExtras(mapOf("tier" to tier.cacheKey))
                        .build()
                    imageLoader.enqueue(prefetchRequest)
                }
                lastPrefetchedUpTo = prefetchTarget
            }
    }
}

private val ArtworkLoadingPlaceholder = ColorPainter(AppSurface3)

/**
 * Displays artwork for a [Song] using a single master file in DiskCache and tier-isolated
 * entries in MemoryCache so small list bitmaps never pollute the full-screen player.
 */
@Composable
fun SongArtwork(
    song: Song?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Int = ArtworkTier.LIST.targetPx,
    crossfade: Boolean = false,
    defaultCoverPainters: ImmutableList<Painter>? = null,
    onPaletteLoaded: ((androidx.palette.graphics.Palette) -> Unit)? = null,
) {
    if (song == null) {
        Image(
            painter = defaultCoverPainters?.firstOrNull() ?: painterResource(DEFAULT_COVERS[0]),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val defaultCoverPainter = if (defaultCoverPainters != null) {
        defaultCoverPainters[defaultCoverIndex(song.id)]
    } else {
        painterResource(defaultCoverRes(song.id))
    }

    if (LocalInspectionMode.current) {
        Image(
            painter = defaultCoverPainter,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val currentOnPaletteLoaded by rememberUpdatedState(onPaletteLoaded)
    val tier = remember(size) { tierForSize(size) }
    val imageRequest = remember(
        song.id,
        song.artworkUri,
        song.customArtworkUri,
        song.dateModified,
        size,
        tier,
        crossfade,
        context,
        currentOnPaletteLoaded != null,
    ) {
        ImageRequest.Builder(context)
            .data(SongArtworkParams(song = song, size = size, tier = tier))
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .crossfade(crossfade)
            .diskCacheKey(songDiskCacheKey(song))
            .memoryCacheKeyExtras(mapOf("tier" to tier.cacheKey))
            .apply {
                if (currentOnPaletteLoaded != null) {
                    allowHardware(false)
                }
            }
            .build()
    }

    AsyncImage(
        model = imageRequest,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        placeholder = ArtworkLoadingPlaceholder,
        error = defaultCoverPainter,
        fallback = defaultCoverPainter,
        onSuccess = { state ->
            currentOnPaletteLoaded?.let { callback ->
                val bitmap = state.result.image.toBitmap()
                androidx.palette.graphics.Palette.from(bitmap)
                    .maximumColorCount(16)
                    .generate { palette ->
                        if (palette != null) {
                            callback(palette)
                        }
                    }
            }
        },
        modifier = modifier,
    )
}

/**
 * Displays artwork for an album using lightweight [AsyncImage].
 */
@Composable
fun AlbumArtwork(
    albumId: Long,
    coverUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    customCoverUri: String = "",
    representativeMediaUri: String = "",
    size: Int = ArtworkTier.GRID.targetPx,
    crossfade: Boolean = false,
    defaultCoverPainters: ImmutableList<Painter>? = null,
) {
    val defaultCoverPainter = if (defaultCoverPainters != null) {
        defaultCoverPainters[defaultCoverIndex(albumId)]
    } else {
        painterResource(defaultCoverRes(albumId))
    }

    if (LocalInspectionMode.current) {
        Image(
            painter = defaultCoverPainter,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val tier = remember(size) { tierForSize(size) }

    val imageRequest = remember(albumId, coverUri, customCoverUri, representativeMediaUri, size, tier, crossfade, context) {
        ImageRequest.Builder(context)
            .data(
                AlbumArtworkParams(
                    albumId = albumId,
                    coverUri = coverUri,
                    customCoverUri = customCoverUri,
                    size = size,
                    representativeMediaUri = representativeMediaUri,
                    tier = tier,
                )
            )
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .crossfade(crossfade)
            .diskCacheKey(albumDiskCacheKey(albumId, coverUri, customCoverUri))
            .memoryCacheKeyExtras(mapOf("tier" to tier.cacheKey))
            .build()
    }

    AsyncImage(
        model = imageRequest,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        placeholder = ArtworkLoadingPlaceholder,
        error = defaultCoverPainter,
        fallback = defaultCoverPainter,
        modifier = modifier,
    )
}

/**
 * Displays high-resolution (`1024 px` HERO tier) artwork for the main player screen using
 * Landscapist [PrismCoilImage] with cached `PalettePlugin` extraction.
 */
@Composable
fun PlayerSongArtwork(
    song: Song?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    onPrimaryColorExtracted: ((androidx.compose.ui.graphics.Color) -> Unit)? = null,
    onPaletteLoaded: ((com.kmpalette.palette.graphics.Palette) -> Unit)? = null,
) {
    if (song == null || LocalInspectionMode.current) {
        val coverRes = if (song != null) defaultCoverRes(song.id) else DEFAULT_COVERS[0]
        Image(
            painter = painterResource(coverRes),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val heroSize = AlbumArtFetcher.MASTER_ARTWORK_SIZE
    val imageRequest = remember(song.id, song.artworkUri, song.customArtworkUri, song.dateModified) {
        ImageRequest.Builder(context)
            .data(SongArtworkParams(song = song, size = heroSize, tier = ArtworkTier.HERO))
            .size(heroSize)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .diskCacheKey(songDiskCacheKey(song))
            .memoryCacheKeyExtras(mapOf("tier" to ArtworkTier.HERO.cacheKey))
            .allowHardware(false) // Software bitmap required for Palette pixel reading
            .build()
    }

    PrismCoilImage(
        imageRequest = imageRequest,
        contentDescription = contentDescription,
        modifier = modifier,
        errorRes = defaultCoverRes(song.id),
        crossfadeDuration = 400,
        onPaletteLoaded = onPaletteLoaded,
        onPrimaryColorExtracted = onPrimaryColorExtracted,
    )
}

/**
 * Displays hero artwork for an album in [com.example.prism.ui.album.AlbumDetailScreen].
 */
@Composable
fun AlbumHeroArtwork(
    albumId: Long,
    coverUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    customCoverUri: String = "",
    size: Int = ArtworkTier.GRID.targetPx,
) {
    if (LocalInspectionMode.current) {
        Image(
            painter = painterResource(defaultCoverRes(albumId)),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val tier = remember(size) { tierForSize(size) }
    val imageRequest = remember(albumId, coverUri, customCoverUri, size, tier, context) {
        ImageRequest.Builder(context)
            .data(
                AlbumArtworkParams(
                    albumId = albumId,
                    coverUri = coverUri,
                    customCoverUri = customCoverUri,
                    size = size,
                    tier = tier,
                )
            )
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .diskCacheKey(albumDiskCacheKey(albumId, coverUri, customCoverUri))
            .memoryCacheKeyExtras(mapOf("tier" to tier.cacheKey))
            .build()
    }

    PrismCoilImage(
        imageRequest = imageRequest,
        contentDescription = contentDescription,
        modifier = modifier,
        errorRes = defaultCoverRes(albumId),
        crossfadeDuration = 350,
    )
}
