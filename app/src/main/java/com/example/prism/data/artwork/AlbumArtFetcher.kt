package com.example.prism.data.artwork

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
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
import com.example.prism.BuildConfig
import java.io.ByteArrayOutputStream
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
import timber.log.Timber

class AlbumArtFetcher(
    private val albumId: Long,
    private val artworkUri: String,
    private val customArtworkUri: String,
    private val mediaUri: String?,
    private val context: Context,
    private val dateModified: Long = 0L,
    private val options: Options? = null,
    private val diskCache: DiskCache? = null,
    private val representativeMediaUri: String? = null,
) : Fetcher {

    companion object {
        const val MASTER_ARTWORK_SIZE = 512
        private const val MAX_ARTWORK_BYTES = 20L * 1024 * 1024

        private data class NegativeEntry(val timestampMs: Long)

        private val noArtworkCache: MutableMap<String, NegativeEntry> =
            Collections.synchronizedMap(
                object : LinkedHashMap<String, NegativeEntry>(512, 0.75f, true) {
                    override fun removeEldestEntry(
                        eldest: MutableMap.MutableEntry<String, NegativeEntry>?
                    ): Boolean = size > 2000
                }
            )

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

        fun clearNegativeCache() {
            noArtworkCache.clear()
        }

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

        private val retrieverSemaphore = Semaphore(3)
        private val mediaStoreSemaphore = Semaphore(8)
    }

    private fun resolveTargetSize(): Pair<Int, Int> {
        val requestedSize = options?.size
        val w = requestedSize?.width?.pxOrElse { MASTER_ARTWORK_SIZE }
            ?.coerceIn(64, MASTER_ARTWORK_SIZE) ?: MASTER_ARTWORK_SIZE
        val h = requestedSize?.height?.pxOrElse { MASTER_ARTWORK_SIZE }
            ?.coerceIn(64, MASTER_ARTWORK_SIZE) ?: MASTER_ARTWORK_SIZE
        return w to h
    }

    private fun resolveDiskCacheKey(): String {
        options?.diskCacheKey?.takeIf { it.isNotEmpty() }?.let { return it }
        val (targetW, targetH) = resolveTargetSize()
        val mediaHash = mediaUri?.hashCode() ?: 0
        val artHash = artworkUri.hashCode()
        val customHash = customArtworkUri.hashCode()
        return "art_${albumId}_${mediaHash}_${artHash}_${customHash}_${dateModified}_${targetW}x${targetH}"
    }

    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG) {
            ArtworkProbe.onTotalFetch()
            ArtworkProbe.maybeReport()
        }

        val negativeKey = negativeCacheKey(albumId, artworkUri, customArtworkUri, mediaUri, dateModified)

        if (hasRecentNegative(negativeKey)) {
            if (BuildConfig.DEBUG) ArtworkProbe.onNegativeHit()
            return@withContext null
        }
        if (BuildConfig.DEBUG) ArtworkProbe.onNegativeMiss()

        val cache = diskCache
        val diskKey = resolveDiskCacheKey()
        val canReadDisk = options?.diskCachePolicy?.readEnabled != false
        if (canReadDisk && cache != null && diskKey.isNotEmpty()) {
            openMasterSnapshotResult(cache, diskKey)?.let {
                if (BuildConfig.DEBUG) ArtworkProbe.onDiskCacheHit()
                return@withContext it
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
            if (BuildConfig.DEBUG) ArtworkProbe.onNullFetch()
        }

        result
    }

    private suspend fun fetchSongArtwork(signal: CancellationSignal): FetchResult? {
        if (customArtworkUri.isNotEmpty()) {
            fetchFromCustomUri(customArtworkUri)?.let { return it }
        }

        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) && !mediaUri.isNullOrEmpty()) {
            fetchSystemThumbnailResult(mediaUri.toUri(), signal)?.let { return it }
        }

        if (!mediaUri.isNullOrEmpty()) {
            extractEmbeddedArtwork(mediaUri)?.let {
                if (BuildConfig.DEBUG) ArtworkProbe.onEmbedded()
                return it
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUri.isNotEmpty()) {
            fetchFromCustomUri(artworkUri)?.let { return it }
        }

        return null
    }

    private suspend fun fetchAlbumArtwork(signal: CancellationSignal): FetchResult? {
        if (customArtworkUri.isNotEmpty()) {
            fetchFromCustomUri(customArtworkUri)?.let { return it }
        }

        if (albumId > 0) {
            fetchAlbumSongArtwork(albumId, signal)?.let { return it }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUri.isNotEmpty()) {
            fetchFromCustomUri(artworkUri)?.let { return it }
        }

        return null
    }

    private suspend fun fetchAlbumSongArtwork(albumId: Long, signal: CancellationSignal): FetchResult? {
        val songUri = if (!representativeMediaUri.isNullOrEmpty()) {
            representativeMediaUri.toUri()
        } else {
            querySongUriForAlbum(albumId) ?: return null
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            fetchSystemThumbnailResult(songUri, signal)?.let { return it }
        }

        return extractEmbeddedArtwork(songUri.toString())?.also {
            if (BuildConfig.DEBUG) ArtworkProbe.onEmbedded()
        }
    }

    private suspend fun querySongUriForAlbum(albumId: Long): Uri? {
        albumSongUriCache[albumId]?.let { cached ->
            return if (cached == Uri.EMPTY) null else cached
        }
        return mediaStoreSemaphore.withPermit {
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

        val (targetWidth, targetHeight) = resolveTargetSize()

        val rawBitmap = mediaStoreSemaphore.withPermit {
            try {
                context.contentResolver.loadThumbnail(uri, Size(targetWidth, targetHeight), signal)
            } catch (e: Exception) {
                Timber.tag("AlbumArtFetcher").w(e, "loadThumbnail failed for %s", uri)
                null
            }
        } ?: return null

        if (BuildConfig.DEBUG) ArtworkProbe.onSystemThumb()

        val cache = diskCache
        val diskKey = resolveDiskCacheKey()
        val canWrite = options?.diskCachePolicy?.writeEnabled != false
        if (cache != null && canWrite && diskKey.isNotEmpty()) {
            val (format, mimeType) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY to "image/webp"
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.JPEG to "image/jpeg"
            }
            val baos = ByteArrayOutputStream()
            rawBitmap.compress(format, 80, baos)

            writeBytesToDiskCache(cache, diskKey, baos.toByteArray())?.let { snapshot ->
                rawBitmap.recycle()
                return SourceFetchResult(
                    source = ImageSource(
                        file = snapshot.data,
                        fileSystem = cache.fileSystem,
                        diskCacheKey = diskKey,
                        closeable = snapshot,
                    ),
                    mimeType = mimeType,
                    dataSource = DataSource.DISK,
                )
            }
        }

        return ImageFetchResult(
            image = rawBitmap.asImage(),
            isSampled = true,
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
                    if (!file.exists() || file.length() > MAX_ARTWORK_BYTES) null
                    else cacheAndReturnBytes(file.readBytes(), DataSource.DISK)
                        ?.also { if (BuildConfig.DEBUG) ArtworkProbe.onCustomUri() }
                }
                else -> {
                    context.contentResolver.openInputStream(parsedUri)?.use { stream ->
                        val bytes = readStreamBounded(stream, MAX_ARTWORK_BYTES) ?: return@use null
                        cacheAndReturnBytes(bytes, DataSource.DISK)
                    }?.also { if (BuildConfig.DEBUG) ArtworkProbe.onCustomUri() }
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
                if (body.contentLength() > MAX_ARTWORK_BYTES) return null
                val mimeType = body.contentType()?.toString()
                val bytes = readStreamBounded(body.byteStream(), MAX_ARTWORK_BYTES) ?: return null
                if (BuildConfig.DEBUG) ArtworkProbe.onNetwork()
                cacheAndReturnBytes(bytes, DataSource.NETWORK, mimeType)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readStreamBounded(input: java.io.InputStream, maxBytes: Long): ByteArray? {
        val baos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            baos.write(buffer, 0, read)
        }
        return if (total > 0L) baos.toByteArray() else null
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

    private fun cacheAndReturnBytes(
        bytes: ByteArray,
        dataSource: DataSource,
        mimeType: String? = null,
    ): FetchResult? {
        if (bytes.isEmpty()) return null
        val cache = diskCache
        val diskKey = resolveDiskCacheKey()
        val canWrite = options?.diskCachePolicy?.writeEnabled != false
        if (cache != null && canWrite && diskKey.isNotEmpty()) {
            writeBytesToDiskCache(cache, diskKey, bytes)?.let { snapshot ->
                return SourceFetchResult(
                    source = ImageSource(
                        file = snapshot.data,
                        fileSystem = cache.fileSystem,
                        diskCacheKey = diskKey,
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

    private fun writeBytesToDiskCache(cache: DiskCache, key: String, bytes: ByteArray): DiskCache.Snapshot? {
        val editor = try {
            cache.openEditor(key)
        } catch (e: Exception) {
            Timber.tag("AlbumArtFetcher").e(e, "openEditor failed for key=%s", key)
            null
        } ?: run {
            Timber.tag("AlbumArtFetcher").w("openEditor returned null for key=%s", key)
            return null
        }
        return try {
            cache.fileSystem.write(editor.data) { write(bytes) }
            editor.commitAndOpenSnapshot()
        } catch (e: Exception) {
            Timber.tag("AlbumArtFetcher").e(e, "write failed for key=%s size=%d", key, bytes.size)
            try { editor.abort() } catch (_: Exception) { }
            null
        }
    }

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
            dateModified = 0L,
            options = options,
            diskCache = imageLoader.diskCache,
            representativeMediaUri = data.representativeMediaUri.ifEmpty { null },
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
                    options = options,
                    diskCache = imageLoader.diskCache,
                )
                else -> null
            }
        }
    }
}
