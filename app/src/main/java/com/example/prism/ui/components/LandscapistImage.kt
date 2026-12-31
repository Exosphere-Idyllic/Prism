package com.example.prism.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import coil3.request.ImageRequest
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppSurface3
import com.kmpalette.palette.graphics.Palette
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.coil3.CoilImage
import com.skydoves.landscapist.components.ImageComponent
import com.skydoves.landscapist.components.rememberImageComponent
import com.skydoves.landscapist.crossfade.CrossfadePlugin
import com.skydoves.landscapist.palette.PalettePlugin
import com.skydoves.landscapist.placeholder.placeholder.PlaceholderPlugin
import com.skydoves.landscapist.placeholder.shimmer.Shimmer
import com.skydoves.landscapist.placeholder.shimmer.ShimmerPlugin

/**
 * Landscapist-powered image composable for use in detail/player screens.
 *
 * Designed to avoid subcomposition overhead in fast-scrolling lists; adopt this composable
 * only in hero, player, and detail-screen contexts where a richer loading animation
 * is appropriate. For list rows use [SongArtwork] / [AlbumArtwork] with Coil [AsyncImage].
 */
@Composable
fun PrismCoilImage(
    imageRequest: ImageRequest,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholderRes: Int? = null,
    errorRes: Int? = null,
    crossfadeDuration: Int = 350,
    contentScale: ContentScale = ContentScale.Crop,
    onPaletteLoaded: ((Palette) -> Unit)? = null,
    onPrimaryColorExtracted: ((Color) -> Unit)? = null,
) {
    PrismCoilImageImpl(
        imageRequest = imageRequest,
        imageModel = null,
        contentDescription = contentDescription,
        modifier = modifier,
        placeholderRes = placeholderRes,
        errorRes = errorRes,
        crossfadeDuration = crossfadeDuration,
        contentScale = contentScale,
        onPaletteLoaded = onPaletteLoaded,
        onPrimaryColorExtracted = onPrimaryColorExtracted,
    )
}

@Composable
fun PrismCoilImage(
    imageModel: () -> Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholderRes: Int? = null,
    errorRes: Int? = null,
    crossfadeDuration: Int = 350,
    contentScale: ContentScale = ContentScale.Crop,
    onPaletteLoaded: ((Palette) -> Unit)? = null,
    onPrimaryColorExtracted: ((Color) -> Unit)? = null,
) {
    PrismCoilImageImpl(
        imageRequest = null,
        imageModel = imageModel,
        contentDescription = contentDescription,
        modifier = modifier,
        placeholderRes = placeholderRes,
        errorRes = errorRes,
        crossfadeDuration = crossfadeDuration,
        contentScale = contentScale,
        onPaletteLoaded = onPaletteLoaded,
        onPrimaryColorExtracted = onPrimaryColorExtracted,
    )
}

@Composable
private fun PrismCoilImageImpl(
    imageRequest: ImageRequest?,
    imageModel: (() -> Any?)?,
    contentDescription: String?,
    modifier: Modifier,
    placeholderRes: Int?,
    errorRes: Int?,
    crossfadeDuration: Int,
    contentScale: ContentScale,
    onPaletteLoaded: ((Palette) -> Unit)?,
    onPrimaryColorExtracted: ((Color) -> Unit)?,
) {
    if (LocalInspectionMode.current) {
        val previewRes = placeholderRes ?: errorRes
        if (previewRes != null) {
            Image(
                painter = painterResource(previewRes),
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = modifier,
            )
        } else {
            Box(modifier = modifier.background(AppSurface2))
        }
        return
    }

    val currentOnPaletteLoaded by rememberUpdatedState(onPaletteLoaded)
    val currentOnColorExtracted by rememberUpdatedState(onPrimaryColorExtracted)
    val hasPaletteCallback = onPaletteLoaded != null || onPrimaryColorExtracted != null

    val component = rememberPrismImageComponent(
        crossfadeDuration = crossfadeDuration,
        placeholderRes = placeholderRes,
        errorRes = errorRes,
        hasPaletteCallback = hasPaletteCallback,
        onPaletteReady = { palette ->
            currentOnPaletteLoaded?.invoke(palette)
            currentOnColorExtracted?.let { callback ->
                val swatch = palette.dominantSwatch
                    ?: palette.vibrantSwatch
                    ?: palette.darkVibrantSwatch
                    ?: palette.lightVibrantSwatch
                swatch?.rgb?.let { rgb -> callback(Color(rgb)) }
            }
        },
    )

    val imageOptions = remember(contentScale, contentDescription) {
        ImageOptions(
            contentScale = contentScale,
            contentDescription = contentDescription,
        )
    }

    if (imageRequest != null) {
        CoilImage(
            imageRequest = { imageRequest },
            modifier = modifier,
            imageOptions = imageOptions,
            component = component,
            failure = {
                PrismImageFailureFallback(
                    errorRes = errorRes,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                )
            },
        )
    } else if (imageModel != null) {
        CoilImage(
            imageModel = imageModel,
            modifier = modifier,
            imageOptions = imageOptions,
            component = component,
            failure = {
                PrismImageFailureFallback(
                    errorRes = errorRes,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                )
            },
        )
    }
}

@Composable
private fun PrismImageFailureFallback(
    errorRes: Int?,
    contentDescription: String?,
    contentScale: ContentScale,
) {
    if (errorRes != null) {
        Image(
            painter = painterResource(errorRes),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun rememberPrismImageComponent(
    crossfadeDuration: Int,
    placeholderRes: Int?,
    errorRes: Int?,
    hasPaletteCallback: Boolean,
    onPaletteReady: (Palette) -> Unit,
): ImageComponent = key(crossfadeDuration, placeholderRes, errorRes, hasPaletteCallback) {
    rememberImageComponent {
        if (crossfadeDuration > 0) {
            +CrossfadePlugin(duration = crossfadeDuration)
        }
        if (placeholderRes != null) {
            +PlaceholderPlugin.Loading(source = painterResource(placeholderRes))
        } else {
            +ShimmerPlugin(
                shimmer = Shimmer.Flash(
                    baseColor = AppSurface2,
                    highlightColor = AppSurface3,
                )
            )
        }
        if (errorRes != null) {
            +PlaceholderPlugin.Failure(source = painterResource(errorRes))
        }
        if (hasPaletteCallback) {
            +PalettePlugin(useCache = true) { palette -> onPaletteReady(palette) }
        }
    }
}
