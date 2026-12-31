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
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import com.example.prism.BuildConfig
import com.example.prism.domain.repository.LibraryRepository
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
    private val prismSongId: String? = null,
    private val libraryRepositoryProvider: (() -> LibraryRepository)? = null,
) : Fetcher {

    companion object {
        const val MASTER_ARTWORK_SIZE = 1024
        internal const val MIN_ACCEPTABLE_MASTER_PX = 512
        internal const val COMPRESS_QUALITY = 88
        internal const val JPEG_FALLBACK_QUALITY = 90
        internal const val REENCODE_THRESHOLD_BYTES = 220 * 1024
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

        private fun masterCompressFormat(): Pair<Bitmap.CompressFormat, String> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY to ArtworkFormatDetector.MIME_WEBP
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.JPEG to "image/jpeg"
            }
        }

        private fun masterCompressQuality(): Int {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                COMPRESS_QUALITY
            } else {
                JPEG_FALLBACK_QUALITY
            }
        }

        private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
            var inSampleSize = 1
            val maxSide = maxOf(width, height)
            if (maxSide > maxDimension) {
                while ((maxSide / (inSampleSize * 2)) >= maxDimension) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize
        }

        private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
            val maxSide = maxOf(bitmap.width, bitmap.height)
            if (maxSide <= maxDimension) return bitmap
            val scale = maxDimension.toFloat() / maxSide.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }

        /**
         * Normalizes oversized or heavy static raster images to `<= 1024 px` WebP Q88 (JPEG Q90
         * on API < 30). Vector (`SVG`) and animated (`GIF`, animated `WebP`) payloads are left
         * untouched so Coil's decoders preserve crispness and animation.
         */
        internal fun normalizeRasterBytesIfNeeded(
            bytes: ByteArray,
            mimeType: String? = null,
            maxDimension: Int = MASTER_ARTWORK_SIZE,
            reencodeThresholdBytes: Int = REENCODE_THRESHOLD_BYTES,
        ): Pair<ByteArray, String?> {
            if (bytes.isEmpty()) return bytes to mimeType
            if (ArtworkFormatDetector.shouldPreserveOriginal(bytes, mimeType)) {
                val detectedMime = ArtworkFormatDetector.detectPreservedExtension(bytes, mimeType)?.second ?: mimeType
                return bytes to detectedMime
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            } catch (_: Throwable) {
                return bytes to mimeType
            }
            val outW = bounds.outWidth
            val outH = bounds.outHeight
            if (outW <= 0 || outH <= 0) {
                return bytes to mimeType
            }

            val maxSide = maxOf(outW, outH)
            if (maxSide <= maxDimension && bytes.size <= reencodeThresholdBytes) {
                return bytes to mimeType
            }

            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            return try {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(outW, outH, maxDimension)
                }
                decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    ?: return bytes to mimeType
                scaled = scaleDownIfNeeded(decoded, maxDimension)

                val (format, outMime) = masterCompressFormat()
                val baos = ByteArrayOutputStream()
                val ok = scaled.compress(format, masterCompressQuality(), baos)
                if (!ok) {
                    bytes to mimeType
                } else {
                    val compressed = baos.toByteArray()
                    // Keep compressed bytes whenever dimensions were downscaled or size actually shrank.
                    if (maxSide > maxDimension || compressed.size < bytes.size) {
                        compressed to outMime
                    } else {
                        bytes to mimeType
                    }
                }
            } catch (_: Exception) {
                bytes to mimeType
            } finally {
                if (scaled != null && scaled !== decoded) scaled.recycle()
                decoded?.recycle()
            }
        }
    }

    /**
     * Canonical master disk cache key — intentionally independent of the requested display size
     * so list/grid/hero/notification requests all reuse a single master file in DiskCache.
     */
    private fun resolveDiskCacheKey(): String {
        options?.diskCacheKey?.takeIf { it.isNotEmpty() }?.let { return it }
        if (!prismSongId.isNullOrEmpty()) {
            return "${SONG_CACHE_PREFIX}prism_$prismSongId"
        }
        val mediaHash = mediaUri?.hashCode() ?: 0
        val artHash = artworkUri.hashCode()
        val customHash = customArtworkUri.hashCode()
        return if (!mediaUri.isNullOrEmpty()) {
            "${SONG_CACHE_PREFIX}${albumId}_${mediaHash}_${artHash}_${customHash}_${dateModified}"
        } else {
            "${ALBUM_CACHE_PREFIX}${albumId}_${artHash}_${customHash}"
        }
    }

    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG) {
            ArtworkProbe.onTotalFetch()
            ArtworkProbe.maybeReport()
        }

        // Resolve internal `prism-art://song/<id>` URIs inside the process (Media3 notifications).
        var effectiveAlbumId = albumId
        var effectiveArtworkUri = artworkUri
        var effectiveCustomUri = customArtworkUri
        var effectiveMediaUri = mediaUri
        var effectiveDateModified = dateModified

        if (!prismSongId.isNullOrEmpty()) {
            val resolvedSong = try {
                libraryRepositoryProvider?.invoke()?.getSongById(prismSongId)
            } catch (_: Exception) {
                null
            }
            if (resolvedSong != null) {
                effectiveAlbumId = resolvedSong.albumId
                effectiveArtworkUri = resolvedSong.artworkUri
                effectiveCustomUri = resolvedSong.customArtworkUri
                effectiveMediaUri = resolvedSong.mediaUri
                effectiveDateModified = resolvedSong.dateModified
            } else {
                prismSongId.toLongOrNull()?.let { id ->
                    effectiveMediaUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id,
                    ).toString()
                }
            }
        }

        val negativeKey = negativeCacheKey(
            albumId = effectiveAlbumId,
            artworkUri = effectiveArtworkUri,
            customArtworkUri = effectiveCustomUri,
            mediaUri = effectiveMediaUri,
            dateModified = effectiveDateModified,
        )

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

        val result = if (!effectiveMediaUri.isNullOrEmpty()) {
            fetchSongArtwork(
                customUri = effectiveCustomUri,
                mediaUriStr = effectiveMediaUri!!,
                artworkUriStr = effectiveArtworkUri,
                signal = signal,
            )
        } else {
            fetchAlbumArtwork(
                albumId = effectiveAlbumId,
                customUri = effectiveCustomUri,
                artworkUriStr = effectiveArtworkUri,
                signal = signal,
            )
        }

        if (result == null && coroutineContext.isActive && !signal.isCanceled) {
            recordNegative(negativeKey)
            if (BuildConfig.DEBUG) ArtworkProbe.onNullFetch()
        }

        result
    }

    private suspend fun fetchSongArtwork(
        customUri: String,
        mediaUriStr: String,
        artworkUriStr: String,
        signal: CancellationSignal,
    ): FetchResult? {
        if (customUri.isNotEmpty()) {
            fetchFromCustomUri(customUri)?.let { return it }
        }

        var smallSystemThumb: Bitmap? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = loadSystemMasterThumbnail(mediaUriStr.toUri(), signal)
            if (loaded != null) {
                if (maxOf(loaded.width, loaded.height) >= MIN_ACCEPTABLE_MASTER_PX) {
                    if (BuildConfig.DEBUG) ArtworkProbe.onSystemThumb()
                    return encodeAndCacheMasterBitmap(loaded)
                }
                // OEM/MediaStore returned a small thumbnail; try embedded artwork for crisper master.
                smallSystemThumb = loaded
            }
        }

        extractEmbeddedArtwork(mediaUriStr)?.let {
            smallSystemThumb?.recycle()
            if (BuildConfig.DEBUG) ArtworkProbe.onEmbedded()
            return it
        }

        if (smallSystemThumb != null) {
            if (BuildConfig.DEBUG) ArtworkProbe.onSystemThumb()
            return encodeAndCacheMasterBitmap(smallSystemThumb)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUriStr.isNotEmpty()) {
            fetchFromCustomUri(artworkUriStr)?.let { return it }
        }

        return null
    }

    private suspend fun fetchAlbumArtwork(
        albumId: Long,
        customUri: String,
        artworkUriStr: String,
        signal: CancellationSignal,
    ): FetchResult? {
        if (customUri.isNotEmpty()) {
            fetchFromCustomUri(customUri)?.let { return it }
        }

        if (albumId > 0) {
            fetchAlbumSongArtwork(albumId, signal)?.let { return it }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && artworkUriStr.isNotEmpty()) {
            fetchFromCustomUri(artworkUriStr)?.let { return it }
        }

        return null
    }

    private suspend fun fetchAlbumSongArtwork(albumId: Long, signal: CancellationSignal): FetchResult? {
        val songUri = if (!representativeMediaUri.isNullOrEmpty()) {
            representativeMediaUri.toUri()
        } else {
            querySongUriForAlbum(albumId) ?: return null
        }

        var smallSystemThumb: Bitmap? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = loadSystemMasterThumbnail(songUri, signal)
            if (loaded != null) {
                if (maxOf(loaded.width, loaded.height) >= MIN_ACCEPTABLE_MASTER_PX) {
                    if (BuildConfig.DEBUG) ArtworkProbe.onSystemThumb()
                    return encodeAndCacheMasterBitmap(loaded)
                }
                smallSystemThumb = loaded
            }
        }

        extractEmbeddedArtwork(songUri.toString())?.let {
            smallSystemThumb?.recycle()
            if (BuildConfig.DEBUG) ArtworkProbe.onEmbedded()
            return it
        }

        if (smallSystemThumb != null) {
            if (BuildConfig.DEBUG) ArtworkProbe.onSystemThumb()
            return encodeAndCacheMasterBitmap(smallSystemThumb)
        }

        return null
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

    private suspend fun loadSystemMasterThumbnail(uri: Uri, signal: CancellationSignal): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return mediaStoreSemaphore.withPermit {
            try {
                // Always request master resolution so DiskCache never stores a tiny pixelated thumbnail.
                context.contentResolver.loadThumbnail(
                    uri,
                    Size(MASTER_ARTWORK_SIZE, MASTER_ARTWORK_SIZE),
                    signal,
                )
            } catch (e: Exception) {
                Timber.tag("AlbumArtFetcher").w(e, "loadThumbnail failed for %s", uri)
                null
            }
        }
    }

    private fun encodeAndCacheMasterBitmap(rawBitmap: Bitmap): FetchResult {
        val cache = diskCache
        val diskKey = resolveDiskCacheKey()
        val canWrite = options?.diskCachePolicy?.writeEnabled != false
        if (cache != null && canWrite && diskKey.isNotEmpty()) {
            val scaled = scaleDownIfNeeded(rawBitmap, MASTER_ARTWORK_SIZE)
            try {
                val (format, mimeType) = masterCompressFormat()
                val baos = ByteArrayOutputStream()
                if (scaled.compress(format, masterCompressQuality(), baos)) {
                    writeBytesToDiskCache(cache, diskKey, baos.toByteArray())?.let { snapshot ->
                        if (scaled !== rawBitmap) scaled.recycle()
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
            } finally {
                if (scaled !== rawBitmap && !scaled.isRecycled) scaled.recycle()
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
                    else {
                        val rawBytes = file.readBytes()
                        val inferredMime = when (file.extension.lowercase()) {
                            "svg" -> ArtworkFormatDetector.MIME_SVG
                            "gif" -> ArtworkFormatDetector.MIME_GIF
                            "webp" -> ArtworkFormatDetector.MIME_WEBP
                            else -> null
                        }
                        val (normalized, mime) = normalizeRasterBytesIfNeeded(rawBytes, inferredMime)
                        cacheAndReturnBytes(normalized, DataSource.DISK, mime)
                            ?.also { if (BuildConfig.DEBUG) ArtworkProbe.onCustomUri() }
                    }
                }
                else -> {
                    context.contentResolver.openInputStream(parsedUri)?.use { stream ->
                        val bytes = readStreamBounded(stream, MAX_ARTWORK_BYTES) ?: return@use null
                        val mimeHint = try { context.contentResolver.getType(parsedUri) } catch (_: Exception) { null }
                        val (normalized, mime) = normalizeRasterBytesIfNeeded(bytes, mimeHint)
                        cacheAndReturnBytes(normalized, DataSource.DISK, mime)
                    }?.also { if (BuildConfig.DEBUG) ArtworkProbe.onCustomUri() }
                }
            }
        } catch (e: Exception) {
            Timber.tag("AlbumArtFetcher").w(e, "fetchFromCustomUri failed for %s", uri)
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
                val (normalized, outMime) = normalizeRasterBytesIfNeeded(bytes, mimeType)
                cacheAndReturnBytes(normalized, DataSource.NETWORK, outMime)
            }
        } catch (e: Exception) {
            Timber.tag("AlbumArtFetcher").w(e, "fetchNetworkBitmap failed for %s", url)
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
                val (normalized, mime) = normalizeRasterBytesIfNeeded(picture)
                cacheAndReturnBytes(normalized, DataSource.DISK, mime)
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

    /**
     * Handles internal `prism-art://` and MediaStore audio [CoilUri] requests.
     *
     * Typed to [CoilUri] because Coil 3's built-in `AndroidUriMapper` converts `android.net.Uri`
     * to [CoilUri] before keyers and fetchers run.
     */
    class UriFactory(
        private val libraryRepositoryProvider: (() -> LibraryRepository)? = null,
    ) : Fetcher.Factory<CoilUri> {
        override fun create(
            data: CoilUri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            val androidUri = data.toAndroidUri()
            PrismArtworkUri.parseSongId(androidUri)?.let { songId ->
                return AlbumArtFetcher(
                    albumId = 0L,
                    artworkUri = "",
                    customArtworkUri = "",
                    mediaUri = null,
                    context = options.context,
                    options = options,
                    diskCache = imageLoader.diskCache,
                    prismSongId = songId,
                    libraryRepositoryProvider = libraryRepositoryProvider,
                )
            }
            PrismArtworkUri.parseAlbumId(androidUri)?.let { albumId ->
                return AlbumArtFetcher(
                    albumId = albumId,
                    artworkUri = "",
                    customArtworkUri = "",
                    mediaUri = null,
                    context = options.context,
                    options = options,
                    diskCache = imageLoader.diskCache,
                )
            }

            val uriStr = androidUri.toString()
            val isAudioAlbum = uriStr.contains("audio/albums") || uriStr.contains("audio/albumart")
            val isAudioMedia = uriStr.contains("audio/media") ||
                (androidUri.authority == MediaStore.AUTHORITY &&
                    androidUri.path?.contains("audio") == true &&
                    androidUri.path?.contains("albums") != true)

            return when {
                isAudioAlbum -> {
                    val albumId = try { ContentUris.parseId(androidUri) } catch (_: Exception) { 0L }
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
