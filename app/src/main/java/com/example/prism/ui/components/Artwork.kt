package com.example.prism.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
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
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import com.example.prism.R
import com.example.prism.data.artwork.AlbumArtFetcher
import com.example.prism.data.artwork.AlbumArtworkParams
import com.example.prism.data.artwork.SongArtworkParams
import com.example.prism.data.entity.Song
import com.example.prism.ui.theme.AppSurface3
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Drawable resource IDs for the 5 default cover art variations.
 * A deterministic hash of the item's ID picks one, so the same song/album
 * always shows the same default, and it doesn't change on recomposition.
 */
private val DEFAULT_COVERS = intArrayOf(
    R.drawable.default_cover_1,
    R.drawable.default_cover_2,
    R.drawable.default_cover_3,
    R.drawable.default_cover_4,
    R.drawable.default_cover_5,
)

/**
 * Picks a deterministic default cover drawable based on a stable identifier.
 * Uses the hashCode so the same id always maps to the same drawable.
 */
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

internal fun songDiskCacheKey(
    song: Song,
    size: Int = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
): String {
    val custom = if (song.customArtworkUri.isNotEmpty()) "_c${song.customArtworkUri.hashCode()}" else ""
    return "sa_${song.id}_${song.dateModified}${custom}_s$size"
}

internal fun albumDiskCacheKey(
    albumId: Long,
    coverUri: String,
    customCoverUri: String,
    size: Int = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
): String {
    val custom = if (customCoverUri.isNotEmpty()) "_c${customCoverUri.hashCode()}" else ""
    return "aa_${albumId}${custom}_s$size"
}

/**
 * Prefetches upcoming song artwork into Coil's memory/disk cache ahead of scrolling.
 * Tracks scroll direction so upward flings don't waste bandwidth prefetching forward,
 * and conflates emissions so rapid flings only trigger for the latest visible index.
 * No-ops safely inside Compose Preview (`LocalInspectionMode`).
 */
@Composable
fun SongArtworkPrefetchEffect(
    listState: LazyListState,
    itemCount: Int,
    songAt: (Int) -> Song?,
    size: Int = 160,
) {
    if (LocalInspectionMode.current) return
    val context = LocalContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val currentSongAt by rememberUpdatedState(songAt)

    LaunchedEffect(listState, imageLoader, itemCount, size) {
        if (itemCount <= 0) return@LaunchedEffect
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
                        .data(SongArtworkParams(song = nextSong, size = AlbumArtFetcher.MASTER_ARTWORK_SIZE))
                        .size(size)
                        .diskCacheKey(songDiskCacheKey(nextSong, size))
                        .build()
                    imageLoader.enqueue(prefetchRequest)
                }
                lastPrefetchedUpTo = prefetchTarget
            }
    }
}

/**
 * Static [ColorPainter] used as the loading placeholder for song/album artwork in lists.
 *
 * Using a [ColorPainter] here instead of [painterResource] has two important advantages:
 * 1. No XML parsing or VectorDrawable tree construction on the UI thread during fast scroll.
 * 2. Zero per-composition allocations — the same instance is reused by every list cell.
 *
 * The default cover drawables ([DEFAULT_COVERS]) are only shown when artwork definitively
 * fails to load (error / fallback), not during the transient loading state.
 */
private val ArtworkLoadingPlaceholder = ColorPainter(AppSurface3)

/**
 * Displays artwork for a [Song].
 *
 * Loading state: a neutral flat [AppSurface3] background — zero overhead, no XML parse.
 * Error / Fallback (song has no artwork): deterministic default cover drawable.
 *
 * When [onPaletteLoaded] is provided, extracts dynamic theme colors asynchronously
 * via [androidx.palette.graphics.Palette].
 */
@Composable
fun SongArtwork(
    song: Song?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Int = 160,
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
    val imageRequest = remember(
        song.id,
        song.artworkUri,
        song.customArtworkUri,
        song.dateModified,
        size,
        crossfade,
        context,
        currentOnPaletteLoaded != null,
    ) {
        ImageRequest.Builder(context)
            .data(SongArtworkParams(song = song, size = AlbumArtFetcher.MASTER_ARTWORK_SIZE))
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .crossfade(crossfade)
            .diskCacheKey(songDiskCacheKey(song, size))
            .apply {
                if (currentOnPaletteLoaded != null) {
                    allowHardware(false) // Software bitmap required to read pixels for Palette generation
                }
            }
            .build()
    }

    AsyncImage(
        model = imageRequest,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        // Loading: neutral surface color — no XML parsing, no default cover flash
        placeholder = ArtworkLoadingPlaceholder,
        // Error / Fallback: song has no artwork at all → show default cover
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
 *
 * Loading state: neutral [AppSurface3] flat color — no XML parsing overhead.
 * Error / Fallback (album has no artwork): deterministic default cover drawable.
 */
@Composable
fun AlbumArtwork(
    albumId: Long,
    coverUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    customCoverUri: String = "",
    representativeMediaUri: String = "",
    size: Int = 256,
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

    val imageRequest = remember(albumId, coverUri, customCoverUri, representativeMediaUri, size, crossfade, context) {
        ImageRequest.Builder(context)
            .data(
                AlbumArtworkParams(
                    albumId = albumId,
                    coverUri = coverUri,
                    customCoverUri = customCoverUri,
                    size = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
                    representativeMediaUri = representativeMediaUri,
                )
            )
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .crossfade(crossfade)
            .diskCacheKey(albumDiskCacheKey(albumId, coverUri, customCoverUri, size))
            .build()
    }

    AsyncImage(
        model = imageRequest,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        // Loading: neutral surface color — no default cover flash while image loads
        placeholder = ArtworkLoadingPlaceholder,
        // Error / Fallback: album has no artwork → show default cover
        error = defaultCoverPainter,
        fallback = defaultCoverPainter,
        modifier = modifier,
    )
}

/**
 * Displays artwork for the main player screen using Landscapist [PrismCoilImage].
 *
 * Configured specifically for high-res display (512px), smooth CrossfadePlugin transitions,
 * ShimmerPlugin as loading placeholder (animated shimmer — visually rich in a full-screen context),
 * and automatic palette extraction via PalettePlugin to drive dynamic background theming.
 * The default cover is only shown if the song has no artwork (error state).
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
    val imageRequest = remember(song.id, song.artworkUri, song.customArtworkUri, song.dateModified) {
        ImageRequest.Builder(context)
            .data(SongArtworkParams(song = song, size = AlbumArtFetcher.MASTER_ARTWORK_SIZE))
            .size(512)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .diskCacheKey(songDiskCacheKey(song, 512))
            .allowHardware(false) // Software bitmap required for Palette pixel reading
            .build()
    }

    PrismCoilImage(
        imageRequest = imageRequest,
        contentDescription = contentDescription,
        modifier = modifier,
        // No placeholderRes — ShimmerPlugin handles loading state inside PrismCoilImage
        errorRes = defaultCoverRes(song.id),
        crossfadeDuration = 400,
        onPaletteLoaded = onPaletteLoaded,
        onPrimaryColorExtracted = onPrimaryColorExtracted,
    )
}

/**
 * Displays hero artwork for an album in [com.example.prism.ui.album.AlbumDetailScreen]
 * using Landscapist [PrismCoilImage].
 *
 * ShimmerPlugin handles the loading state with an animated shimmer effect.
 * The default cover is only shown if the album has no artwork (error state).
 */
@Composable
fun AlbumHeroArtwork(
    albumId: Long,
    coverUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    customCoverUri: String = "",
    size: Int = 256,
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
    val imageRequest = remember(albumId, coverUri, customCoverUri, size, context) {
        ImageRequest.Builder(context)
            .data(
                AlbumArtworkParams(
                    albumId = albumId,
                    coverUri = coverUri,
                    customCoverUri = customCoverUri,
                    size = AlbumArtFetcher.MASTER_ARTWORK_SIZE,
                )
            )
            .size(size)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .diskCacheKey(albumDiskCacheKey(albumId, coverUri, customCoverUri, size))
            .build()
    }

    PrismCoilImage(
        imageRequest = imageRequest,
        contentDescription = contentDescription,
        modifier = modifier,
        // No placeholderRes — ShimmerPlugin handles loading state inside PrismCoilImage
        errorRes = defaultCoverRes(albumId),
        crossfadeDuration = 350,
    )
}
