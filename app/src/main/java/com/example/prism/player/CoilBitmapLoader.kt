package com.example.prism.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.BitmapLoader
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.artwork.ArtworkTier
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * A [BitmapLoader] for [androidx.media3.session.MediaSession] that delegates all bitmap
 * loading to Coil's [SingletonImageLoader].
 *
 * Handles internal `prism-art://` URIs, `file://` custom covers, and MediaStore URIs in-process
 * through [com.example.prism.data.artwork.AlbumArtFetcher.UriFactory], returning a crisp
 * `512 px` software [Bitmap] (`allowHardware(false)`) suitable for system notifications and
 * lockscreen controls. Animated formats (GIF / animated WebP) are flattened to a static frame.
 */
@UnstableApi
class CoilBitmapLoader(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
) : BitmapLoader {

    companion object {
        const val NOTIFICATION_ARTWORK_SIZE = 512
    }

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(dispatchers.io) {
            try {
                val imageLoader = SingletonImageLoader.get(context)
                val request = ImageRequest.Builder(context)
                    .data(data)
                    .size(NOTIFICATION_ARTWORK_SIZE)
                    .precision(Precision.INEXACT)
                    .scale(Scale.FILL)
                    .memoryCacheKeyExtras(mapOf("tier" to ArtworkTier.GRID.cacheKey))
                    .allowHardware(false) // Notification bitmaps must be software-rendered
                    .build()
                val result = imageLoader.execute(request)
                if (result is SuccessResult) {
                    val bitmap = result.image.toBitmap(
                        width = result.image.width.coerceIn(1, NOTIFICATION_ARTWORK_SIZE),
                        height = result.image.height.coerceIn(1, NOTIFICATION_ARTWORK_SIZE),
                        config = Bitmap.Config.ARGB_8888,
                    )
                    future.set(bitmap)
                } else {
                    future.setException(
                        IllegalStateException("Coil returned a non-success result for byte array")
                    )
                }
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        future.addListener({
            if (future.isCancelled) {
                job.cancel()
            }
        }, ContextCompat.getMainExecutor(context))
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(dispatchers.io) {
            try {
                val imageLoader = SingletonImageLoader.get(context)
                val request = ImageRequest.Builder(context)
                    .data(uri)
                    .size(NOTIFICATION_ARTWORK_SIZE)
                    .precision(Precision.INEXACT)
                    .scale(Scale.FILL)
                    .memoryCacheKeyExtras(mapOf("tier" to ArtworkTier.GRID.cacheKey))
                    .allowHardware(false) // Notification bitmaps must be software-rendered
                    .build()
                val result = imageLoader.execute(request)
                if (result is SuccessResult) {
                    val bitmap = result.image.toBitmap(
                        width = result.image.width.coerceIn(1, NOTIFICATION_ARTWORK_SIZE),
                        height = result.image.height.coerceIn(1, NOTIFICATION_ARTWORK_SIZE),
                        config = Bitmap.Config.ARGB_8888,
                    )
                    future.set(bitmap)
                } else {
                    future.setException(
                        IllegalStateException("Coil returned a non-success result for URI: $uri")
                    )
                }
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        future.addListener({
            if (future.isCancelled) {
                job.cancel()
            }
        }, ContextCompat.getMainExecutor(context))
        return future
    }
}
