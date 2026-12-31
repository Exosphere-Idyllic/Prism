package com.example.prism.data.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ArtworkStorage(
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) {

    /**
     * Copies an image from a content URI (e.g., from Android PhotoPicker) into internal app storage
     * so that permission grants do not expire when the app process is terminated or recreated.
     *
     * - Preserves vector (`SVG`) and animated (`GIF`, animated `WebP`) files intact when under
     *   [MAX_PRESERVED_ANIMATED_BYTES].
     * - For static raster images (JPEG, PNG, WebP, HEIF, AVIF), downscales oversized images to at
     *   most [MAX_COVER_DIMENSION] px (`1024 px`) and re-encodes to `WEBP_LOSSY` Q88 (API 30+) or
     *   JPEG Q90 (API < 30).
     *
     * Returns a `file://` URI string pointing to the persistent copy, or `null` on failure.
     */
    suspend fun copyUriToInternalStorage(context: Context, sourceUri: Uri): String? = withContext(dispatchers.io) {
        val coversDir = File(context.filesDir, COVERS_DIR).apply {
            if (!exists()) mkdirs()
        }
        val tempFile = File(coversDir, "${TEMP_PREFIX}${UUID.randomUUID()}")
        var targetFile: File? = null
        var decoded: Bitmap? = null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null

        try {
            val copied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    copyBounded(input, output, MAX_SOURCE_IMAGE_BYTES)
                }
            } ?: false
            if (!copied || !tempFile.exists() || tempFile.length() <= 0L) {
                return@withContext null
            }

            // Preserve SVG / GIF / animated WebP originals without rasterizing.
            val mimeType = try { context.contentResolver.getType(sourceUri) } catch (_: Exception) { null }
            val headerBytes = readHeaderBytes(tempFile, 1024)
            val preserved = ArtworkFormatDetector.detectPreservedExtension(headerBytes, mimeType)
            if (preserved != null && tempFile.length() <= MAX_PRESERVED_ANIMATED_BYTES) {
                val (ext, _) = preserved
                val fileName = "cover_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext"
                val finalFile = File(coversDir, fileName)
                targetFile = finalFile
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                return@withContext finalFile.toURI().toString()
            }

            // Decode static raster image (ImageDecoder on API 28+ applies EXIF automatically).
            val (decodedBmp, alreadyOriented) = decodeStaticBitmap(tempFile) ?: return@withContext null
            decoded = decodedBmp
            oriented = if (alreadyOriented) decodedBmp else applyExifOrientationIfNeeded(tempFile, decodedBmp)
            scaled = scaleDownIfNeeded(oriented, MAX_COVER_DIMENSION)

            val (format, ext, quality) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Triple(Bitmap.CompressFormat.WEBP_LOSSY, "webp", COMPRESS_QUALITY)
            } else {
                @Suppress("DEPRECATION")
                Triple(Bitmap.CompressFormat.JPEG, "jpg", JPEG_FALLBACK_QUALITY)
            }

            val fileName = "cover_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext"
            val finalFile = File(coversDir, fileName)
            targetFile = finalFile

            val compressed = FileOutputStream(finalFile).use { out ->
                scaled.compress(format, quality, out)
            }
            if (!compressed) {
                finalFile.delete()
                return@withContext null
            }

            finalFile.toURI().toString()
        } catch (_: Exception) {
            targetFile?.let { if (it.exists()) it.delete() }
            null
        } finally {
            if (scaled != null && scaled !== oriented) scaled.recycle()
            if (oriented != null && oriented !== decoded) oriented.recycle()
            decoded?.recycle()
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun decodeStaticBitmap(file: File): Pair<Bitmap, Boolean>? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(file)
                val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > MAX_COVER_DIMENSION) {
                        val scale = MAX_COVER_DIMENSION.toFloat() / maxSide.toFloat()
                        val targetW = (info.size.width * scale).toInt().coerceAtLeast(1)
                        val targetH = (info.size.height * scale).toInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
                return bmp to true
            } catch (_: Throwable) {
                // Fallback to BitmapFactory (e.g. JVM Robolectric or unsupported codec quirks).
            }
        }
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            return null
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                width = boundsOpts.outWidth,
                height = boundsOpts.outHeight,
                maxDimension = MAX_COVER_DIMENSION,
            )
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        return bmp to false
    }

    private fun readHeaderBytes(file: File, maxBytes: Int): ByteArray {
        val len = minOf(file.length(), maxBytes.toLong()).toInt()
        if (len <= 0) return ByteArray(0)
        val buffer = ByteArray(len)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < len) {
                val read = input.read(buffer, offset, len - offset)
                if (read <= 0) break
                offset += read
            }
            return if (offset == len) buffer else buffer.copyOf(offset)
        }
    }

    /**
     * Validates and normalizes a custom artwork URI before persisting it in Room:
     * - Rejects `data:` URIs (base64 blobs must never be stored in SQLite).
     * - Rejects oversized URI strings (> [MAX_CUSTOM_URI_LENGTH]).
     * - Copies transient `content://` URIs into internal `filesDir/covers/` storage.
     */
    suspend fun normalizeAndValidateCustomUri(context: Context, rawUri: String): String {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("data:", ignoreCase = true)) return ""
        if (trimmed.startsWith("content://", ignoreCase = true)) {
            return copyUriToInternalStorage(context, Uri.parse(trimmed)) ?: ""
        }
        if (trimmed.length > MAX_CUSTOM_URI_LENGTH) return ""
        return trimmed
    }

    private fun copyBounded(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        maxBytes: Long,
    ): Boolean {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return false
            output.write(buffer, 0, read)
        }
        return total > 0L
    }

    /**
     * Clean up an old custom cover file from internal storage if it starts with `file://` and lives in `covers/`.
     */
    suspend fun deleteIfInternalFile(context: Context, uriString: String) = withContext(dispatchers.io) {
        try {
            val file = resolveInternalCoverFile(context, uriString)
            if (file != null && file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
            // Ignore deletion failures
        }
    }

    /**
     * Deletes orphaned files inside `filesDir/covers/` that are no longer referenced by any
     * song or album in Room, as well as stale leftover temporary files.
     *
     * Files modified within [ORPHAN_GRACE_PERIOD_MS] are spared so an in-flight cover pick
     * cannot be deleted before Room persists its URI.
     */
    suspend fun deleteOrphanedCovers(
        context: Context,
        keepUris: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = withContext(dispatchers.io) {
        try {
            val coversDir = File(context.filesDir, COVERS_DIR)
            if (!coversDir.exists() || !coversDir.isDirectory) return@withContext 0

            val keepPaths = keepUris.mapNotNullTo(HashSet()) { uri ->
                resolveInternalCoverFile(context, uri)?.canonicalPath
            }

            val files = coversDir.listFiles() ?: return@withContext 0
            var deleted = 0
            for (file in files) {
                if (!file.isFile) continue
                val ageMs = nowMs - file.lastModified()
                if (ageMs < ORPHAN_GRACE_PERIOD_MS) continue

                val isStaleTemp = file.name.startsWith(TEMP_PREFIX)
                val isOrphanCover = file.canonicalPath !in keepPaths
                if ((isStaleTemp || isOrphanCover) && file.delete()) {
                    deleted++
                }
            }
            deleted
        } catch (_: Exception) {
            0
        }
    }

    private fun resolveInternalCoverFile(context: Context, uriString: String): File? {
        if (uriString.isBlank()) return null
        val parsedUri = Uri.parse(uriString)
        if (parsedUri.scheme != "file") return null
        val path = parsedUri.path ?: return null
        val coversDir = File(context.filesDir, COVERS_DIR).canonicalFile
        val coversDirPath = coversDir.path + File.separator
        val file = File(path).canonicalFile
        return if (file.path.startsWith(coversDirPath)) file else null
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

    private fun applyExifOrientationIfNeeded(file: File, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }

        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / maxSide.toFloat()
        val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    companion object {
        private const val COVERS_DIR = "covers"
        private const val TEMP_PREFIX = "tmp_"
        internal const val MAX_COVER_DIMENSION = 1024
        internal const val MAX_SOURCE_IMAGE_BYTES = 20L * 1024 * 1024 // 20 MiB cap
        internal const val MAX_PRESERVED_ANIMATED_BYTES = 5L * 1024 * 1024 // 5 MiB cap for raw SVG/GIF/anim WebP
        internal const val MAX_CUSTOM_URI_LENGTH = 2048
        private const val COMPRESS_QUALITY = 88
        private const val JPEG_FALLBACK_QUALITY = 90
        internal const val ORPHAN_GRACE_PERIOD_MS = 5 * 60 * 1000L

        private val defaultInstance by lazy { ArtworkStorage(DefaultDispatcherProvider()) }

        suspend fun copyUriToInternalStorage(context: Context, sourceUri: Uri): String? =
            defaultInstance.copyUriToInternalStorage(context, sourceUri)

        suspend fun normalizeAndValidateCustomUri(context: Context, rawUri: String): String =
            defaultInstance.normalizeAndValidateCustomUri(context, rawUri)

        suspend fun deleteIfInternalFile(context: Context, uriString: String) =
            defaultInstance.deleteIfInternalFile(context, uriString)

        suspend fun deleteOrphanedCovers(
            context: Context,
            keepUris: Set<String>,
            nowMs: Long = System.currentTimeMillis(),
        ): Int = defaultInstance.deleteOrphanedCovers(context, keepUris, nowMs)
    }
}
