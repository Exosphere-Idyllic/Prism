package com.example.prism.data.artwork

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import java.io.File
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.FileSystem
import okio.buffer

/**
 * High-performance Coil [Fetcher] that loads artwork using a multi-strategy fallback approach
 * backed explicitly by Coil 3's [DiskCache].
 *
 * ## Fetch & Cache Strategy:
 *  - High-res sources (custom URIs, embedded ID3 art, and >= 512px thumbnails) are persisted
 *    under the canonical [Options.diskCacheKey] (`masterKey`) and served as [SourceFetchResult].
 *  - Small list thumbnails (`requestedSize < MASTER_ARTWORK_SIZE`) loaded via `loadThumbnail`
 *    are persisted under `${masterKey}_t${targetSize}` and always returned with `isSampled = true`
 *    so larger targets (e.g. `PlayerScreen` 512px) never upscale a 160px cached thumbnail.
 */
class AlbumArtFetcher(
    private val albumId: Long,
    private val artworkUri: String,
    private val customArtworkUri: String,
    private val mediaUri: String?,
    private val context: Context,
    private val requestedSize: Int,
    private val dateModified: Long = 0L,
    private val options: Options? = null,
    private val diskCache: DiskCache? = null,
) : Fetcher {

    companion object {
        /** Standard master resolution for cached thumbnails. */
        const val MASTER_ARTWORK_SIZE = 512

        private data class NegativeEntry(val timestampMs: Long)

        /**
         * Thread-safe LRU negative cache.
         * Eviction: access-order LRU with a cap of 2000 entries (~80 KB RAM) and 5-min TTL.
         */
        private val noArtworkCache: MutableMap<String, NegativeEntry> =
            Collections.synchronizedMap(
                object : LinkedHashMap<String, NegativeEntry>(512, 0.75f, true) {
                    override fun removeEldestEntry(
                        eldest: MutableMap.MutableEntry<String, NegativeEntry>?
                    ): Boolean = size > 2000
                }
            )

        /**
         * Thread-safe LRU cache: albumId -> representative song MediaStore URI (or Uri.EMPTY if none).
         * Avoids repeated ContentResolver IPC calls per album cell during fast scroll.
         */
        private val albumSongUriCache: MutableMap<Long, Uri> =
            Collections.synchronizedMap(
                object : LinkedHashMap<Long, Uri>(128, 0.75f, true) {
                    override fun removeEldestEntry(
                        eldest: MutableMap.MutableEntry<Long, Uri>?
                    ): Boolean = size > 500
                }
            )

        internal var NEGATIVE_CACHE_TTL_MS = 5 * 60 * 1000L

        internal fun hasRecentNegative(key: String, now: Long = System.currentTimeMillis()): Boolean {
            val entry = noArtworkCache[key] ?: return false
            if (now - entry.timestampMs > NEGATIVE_CACHE_TTL_MS) {
                noArtworkCache.remove(key)
                return false
            }
            return true
        }

        internal fun recordNegative(key: String, now: Long = System.currentTimeMillis()) {
            noArtworkCache[key] = NegativeEntry(now)
        }

        /**
         * Builds the negative-cache key for a given artwork request.
         */
        fun negativeCacheKey(
            albumId: Long,
            artworkUri: String,
            customArtworkUri: String,
            mediaUri: String?,
            dateModified: Long = 0L,
        ): String {
            val customHash = if (customArtworkUri.isNotEmpty()) "_c${customArtworkUri.hashCode()}" else ""
            val modHash = if (dateModified > 0L) "_m$dateModified" else ""
            return if (!mediaUri.isNullOrEmpty()) "song_${albumId}_${mediaUri.hashCode()}$customHash$modHash"
            else "album_${albumId}_${artworkUri.hashCode()}$customHash"
        }

        /**
         * Clears the in-memory negative cache, e.g. after a MediaStore rescan or artwork update.
         */
        fun clearNegativeCache() {
            noArtworkCache.clear()
        }

        /**
         * Clears negative cache entries for a specific song or album when modified.
         */
        fun clearNegativeCacheFor(albumId: Long, mediaUri: String?) {
            if (!mediaUri.isNullOrEmpty()) {
                val prefix = "song_${albumId}_${mediaUri.hashCode()}"
                synchronized(noArtworkCache) {
                    noArtworkCache.keys.removeIf { it.startsWith(prefix) }
                }
            } else {
                val prefix = "album_${albumId}_"
                synchronized(noArtworkCache) {
                    noArtworkCache.keys.removeIf { it.startsWith(prefix) }
                }
            }
        }

        val okHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10L, TimeUnit.SECONDS)
                .readTimeout(15L, TimeUnit.SECONDS)
                .build()
        }

        /** Limits concurrent [MediaMetadataRetriever] native allocations during fast scroll. */
        private val retrieverSemaphore = Semaphore(3)

        /** Limits concurrent MediaStore IPC thumbnail/cursor calls during fast scroll. */
        private val mediaStoreSemaphore = Semaphore(3)

        private fun resolveFactorySize(dataSize: Int, options: Options): Int {
            if (dataSize != MASTER_ARTWORK_SIZE && dataSize > 0) return dataSize.coerceIn(128, MASTER_ARTWORK_SIZE)
            val optionDim = maxOf(options.size.width.pxOrElse { 0 }, options.size.height.pxOrElse { 0 })
            return if (optionDim > 0) optionDim.coerceIn(128, MASTER_ARTWORK_SIZE) else MASTER_ARTWORK_SIZE
        }
    }

    private val targetSize: Int
        get() = if (requestedSize > 0) requestedSize.coerceIn(128, MASTER_ARTWORK_SIZE) else MASTER_ARTWORK_SIZE

    // Note: Uses Dispatchers.IO directly instead of DispatcherProvider because Coil Fetcher
    // instances are created by Coil's Factory system without access to the DI container.
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        ArtworkProbe.onTotalFetch()
        ArtworkProbe.maybeReport()

        val negativeKey = negativeCacheKey(albumId, artworkUri, customArtworkUri, mediaUri, dateModified)

        // Fast path 1: in-memory negative cache
        if (hasRecentNegative(negativeKey)) {
            ArtworkProbe.onNegativeHit()
            return@withContext null
        }
        ArtworkProbe.onNegativeMiss()

        // Fast path 2: explicit Coil DiskCache lookup before hitting MediaStore / MMR / Network
        val masterKey = options?.diskCacheKey
        val canReadDisk = options?.diskCachePolicy?.readEnabled == true
        val cache = diskCache
        if (canReadDisk && cache != null && !masterKey.isNullOrEmpty()) {
            openMasterSnapshotResult(cache, masterKey)?.let {
                ArtworkProbe.onDiskCacheHit()
                return@withContext it
            }
            if (targetSize < MASTER_ARTWORK_SIZE) {
                openThumbSnapshotResult(cache, "${masterKey}_t$targetSize")?.let {
                    ArtworkProbe.onDiskCacheHit()
                    return@withContext it
                }
            }
        }

        val signal = CancellationSignal()
        coroutineContext[Job]?.invokeOnCompletion { signal.cancel() }

        val result = if (!mediaUri.isNullOrEmpty()) {
            fetchSongArtwork(signal)
        } else {
            fetchAlbumArtwork(signal)
        }

        if (result == null && coroutineContext.isActive && !signal.isCanceled) {
            recordNegative(negativeKey)
            ArtworkProbe.onNullFetch()
        }

        result
    }

    // ── Song artwork ─────────────────────────────────────────────────────────

    private suspend fun fetchSongArtwork(signal: CancellationSignal): FetchResult? {
        // Strategy 1: Custom user-selected artwork URI (highest priority)
        if (customArtworkUri.isNotEmpty()) {
            fetchFromCustomUri(customArtworkUri)?.let { return it }
        }

        // Strategy 2: System thumbnail by song MediaStore URI (API 29+)
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) && !mediaUri.isNullOrEmpty()) {
            fetchSystemThumbnailResult(mediaUri.toUri(), signal)?.let {
                ArtworkProbe.onSystemThumb()
                return it
            }
        }

        // Strategy 3: Embedded ID3 artwork via MediaMetadataRetriever
        if (!mediaUri.isNullOrEmpty()) {
            extractEmbeddedArtwork(mediaUri)?.let {
                ArtworkProbe.onEmbedded()
                return it
            }
        }

        // Strategy 4: Fallback on legacy Android (< API 29)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUri.isNotEmpty()) {
            fetchFromCustomUri(artworkUri)?.let { return it }
        }

        return null
    }

    // ── Album artwork ────────────────────────────────────────────────────────

    private suspend fun fetchAlbumArtwork(signal: CancellationSignal): FetchResult? {
        // Strategy 1: Custom user-selected cover URI
        if (customArtworkUri.isNotEmpty()) {
            fetchFromCustomUri(customArtworkUri)?.let { return it }
        }

        // Strategy 2: Look up a song from this album and extract its artwork
        if (albumId > 0) {
            fetchAlbumSongArtwork(albumId, signal)?.let { return it }
        }

        // Strategy 3: Fallback on legacy Android (< API 29)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUri.isNotEmpty()) {
            fetchFromCustomUri(artworkUri)?.let { return it }
        }

        return null
    }

    private suspend fun fetchAlbumSongArtwork(albumId: Long, signal: CancellationSignal): FetchResult? {
        val songUri = querySongUriForAlbum(albumId) ?: return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            fetchSystemThumbnailResult(songUri, signal)?.let {
                ArtworkProbe.onSystemThumb()
                return it
            }
        }

        return extractEmbeddedArtwork(songUri.toString())?.also {
            ArtworkProbe.onEmbedded()
        }
    }

    private suspend fun querySongUriForAlbum(albumId: Long): Uri? {
        albumSongUriCache[albumId]?.let { cached ->
            return if (cached == Uri.EMPTY) null else cached
        }
        return mediaStoreSemaphore.withPermit {
            // Re-check inside permit in case another coroutine already resolved this albumId.
            albumSongUriCache[albumId]?.let { cached ->
                return@withPermit if (cached == Uri.EMPTY) null else cached
            }
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Audio.Media._ID)
            val selection = "${MediaStore.Audio.Media.ALBUM_ID} = ? AND ${MediaStore.Audio.Media.IS_MUSIC} != 0"
            val selectionArgs = arrayOf(albumId.toString())
            val resolved = try {
                context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        ContentUris.withAppendedId(uri, cursor.getLong(0))
                    } else null
                }
            } catch (_: Exception) {
                null
            }
            albumSongUriCache[albumId] = resolved ?: Uri.EMPTY
            resolved
        }
    }

    // ── Shared strategies ────────────────────────────────────────────────────

    private suspend fun fetchSystemThumbnailResult(uri: Uri, signal: CancellationSignal): FetchResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val dim = targetSize
        val rawBitmap = mediaStoreSemaphore.withPermit {
            try {
                context.contentResolver.loadThumbnail(uri, Size(dim, dim), signal)
            } catch (_: Exception) {
                null
            }
        } ?: return null

        val squared = cropToSquare(rawBitmap)
        if (squared !== rawBitmap) {
            rawBitmap.recycle()
        }

        val isDownsampled = dim < MASTER_ARTWORK_SIZE
        val masterKey = options?.diskCacheKey
        val cache = diskCache
        val canWrite = options?.diskCachePolicy?.writeEnabled == true
        if (!masterKey.isNullOrEmpty() && cache != null && canWrite) {
            val writeKey = if (isDownsampled) "${masterKey}_t$dim" else masterKey
            writeBitmapToDiskCache(cache, writeKey, squared)
        }

        return ImageFetchResult(
            image = squared.asImage(),
            isSampled = isDownsampled,
            dataSource = DataSource.DISK,
        )
    }

    private fun fetchFromCustomUri(uri: String): FetchResult? {
        return try {
            val parsedUri = uri.toUri()
            val scheme = parsedUri.scheme?.lowercase()
            when {
                scheme == "http" || scheme == "https" -> fetchNetworkBitmap(uri)
                scheme == "file" || scheme.isNullOrEmpty() -> {
                    val file = File(parsedUri.path ?: uri)
                    if (!file.exists()) null
                    else cacheAndReturnBytes(file.readBytes(), DataSource.DISK)?.also { ArtworkProbe.onCustomUri() }
                }
                else -> {
                    context.contentResolver.openInputStream(parsedUri)?.use { stream ->
                        cacheAndReturnBytes(stream.readBytes(), DataSource.DISK)
                    }?.also { ArtworkProbe.onCustomUri() }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchNetworkBitmap(url: String): FetchResult? {
        return try {
            val request = Request.Builder().url(url).build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body
                val mimeType = body.contentType()?.toString()
                val bytes = body.bytes()
                ArtworkProbe.onNetwork()
                cacheAndReturnBytes(bytes, DataSource.NETWORK, mimeType)
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun extractEmbeddedArtwork(uri: String): FetchResult? {
        return retrieverSemaphore.withPermit {
            val retriever = MediaMetadataRetriever()
            try {
                val parsedUri = uri.toUri()
                if (parsedUri.scheme.isNullOrEmpty()) {
                    retriever.setDataSource(uri)
                } else {
                    retriever.setDataSource(context, parsedUri)
                }
                val picture = retriever.embeddedPicture ?: return@withPermit null
                cacheAndReturnBytes(picture, DataSource.DISK)
            } catch (_: Exception) {
                null
            } finally {
                try { retriever.release() } catch (_: Exception) { }
            }
        }
    }

    // ── DiskCache & ImageSource helpers ──────────────────────────────────────

    private fun cacheAndReturnBytes(
        bytes: ByteArray,
        dataSource: DataSource,
        mimeType: String? = null,
    ): FetchResult? {
        if (bytes.isEmpty()) return null
        val masterKey = options?.diskCacheKey
        val cache = diskCache
        val canWrite = options?.diskCachePolicy?.writeEnabled == true
        if (!masterKey.isNullOrEmpty() && cache != null && canWrite) {
            writeBytesToDiskCache(cache, masterKey, bytes)?.let { snapshot ->
                return SourceFetchResult(
                    source = ImageSource(
                        file = snapshot.data,
                        fileSystem = cache.fileSystem,
                        diskCacheKey = masterKey,
                        closeable = snapshot,
                    ),
                    mimeType = mimeType,
                    dataSource = dataSource,
                )
            }
        }
        return SourceFetchResult(
            source = ImageSource(source = Buffer().write(bytes), fileSystem = FileSystem.SYSTEM),
            mimeType = mimeType,
            dataSource = dataSource,
        )
    }

    private fun openMasterSnapshotResult(cache: DiskCache, key: String): FetchResult? {
        val snapshot = cache.openSnapshot(key) ?: return null
        return try {
            SourceFetchResult(
                source = ImageSource(
                    file = snapshot.data,
                    fileSystem = cache.fileSystem,
                    diskCacheKey = key,
                    closeable = snapshot,
                ),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        } catch (t: Throwable) {
            try { snapshot.close() } catch (_: Exception) { }
            throw t
        }
    }

    private fun openThumbSnapshotResult(cache: DiskCache, thumbKey: String): FetchResult? {
        val snapshot = cache.openSnapshot(thumbKey) ?: return null
        return try {
            val bytes = snapshot.use { snap ->
                cache.fileSystem.read(snap.data) { readByteArray() }
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            ImageFetchResult(
                image = bitmap.asImage(),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeBytesToDiskCache(cache: DiskCache, key: String, bytes: ByteArray): DiskCache.Snapshot? {
        val editor = cache.openEditor(key) ?: return null
        return try {
            cache.fileSystem.write(editor.data) {
                write(bytes)
            }
            editor.commitAndOpenSnapshot()
        } catch (_: Exception) {
            try { editor.abort() } catch (_: Exception) { }
            null
        }
    }

    private fun writeBitmapToDiskCache(cache: DiskCache, key: String, bitmap: Bitmap) {
        val editor = cache.openEditor(key) ?: return
        try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.JPEG
            }
            cache.fileSystem.sink(editor.data).buffer().use { sink ->
                sink.outputStream().use { out ->
                    bitmap.compress(format, 85, out)
                }
            }
            editor.commit()
        } catch (_: Exception) {
            try { editor.abort() } catch (_: Exception) { }
        }
    }

    private fun cropToSquare(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width == height) return bitmap
        val size = minOf(width, height)
        val x = (width - size) / 2
        val y = (height - size) / 2
        return Bitmap.createBitmap(bitmap, x, y, size, size)
    }

    // ── Factories ────────────────────────────────────────────────────────────

    class SongFactory : Fetcher.Factory<SongArtworkParams> {
        override fun create(
            data: SongArtworkParams,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = AlbumArtFetcher(
            albumId = data.song.albumId,
            artworkUri = data.song.artworkUri,
            customArtworkUri = data.song.customArtworkUri,
            mediaUri = data.song.mediaUri,
            context = options.context,
            requestedSize = resolveFactorySize(data.size, options),
            dateModified = data.song.dateModified,
            options = options,
            diskCache = imageLoader.diskCache,
        )
    }

    class AlbumFactory : Fetcher.Factory<AlbumArtworkParams> {
        override fun create(
            data: AlbumArtworkParams,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = AlbumArtFetcher(
            albumId = data.albumId,
            artworkUri = data.coverUri,
            customArtworkUri = data.customCoverUri,
            mediaUri = null,
            context = options.context,
            requestedSize = resolveFactorySize(data.size, options),
            dateModified = 0L,
            options = options,
            diskCache = imageLoader.diskCache,
        )
    }

    class UriFactory : Fetcher.Factory<Uri> {
        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            val uriStr = data.toString()
            val isAudioAlbum = uriStr.contains("audio/albums") || uriStr.contains("audio/albumart")
            val isAudioMedia = uriStr.contains("audio/media") ||
                (data.authority == MediaStore.AUTHORITY && data.path?.contains("audio") == true && data.path?.contains("albums") != true)

            return when {
                isAudioAlbum -> {
                    val albumId = try { ContentUris.parseId(data) } catch (_: Exception) { 0L }
                    if (albumId > 0L) {
                        AlbumArtFetcher(
                            albumId = albumId,
                            artworkUri = uriStr,
                            customArtworkUri = "",
                            mediaUri = null,
                            context = options.context,
                            requestedSize = resolveFactorySize(MASTER_ARTWORK_SIZE, options),
                            options = options,
                            diskCache = imageLoader.diskCache,
                        )
                    } else null
                }
                isAudioMedia -> AlbumArtFetcher(
                    albumId = 0L,
                    artworkUri = "",
                    customArtworkUri = "",
                    mediaUri = uriStr,
                    context = options.context,
                    requestedSize = resolveFactorySize(MASTER_ARTWORK_SIZE, options),
                    options = options,
                    diskCache = imageLoader.diskCache,
                )
                else -> null
            }
        }
    }
}
