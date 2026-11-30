package com.example.prism.data.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArtworkFetcherTest {

    @Test
    fun negativeCacheKey_generatesDistinctKeys() {
        val songKey = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "", "media1")
        val albumKey = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "", null)
        assertNotEquals(songKey, albumKey)
        assertTrue(songKey.startsWith("song_"))
        assertTrue(albumKey.startsWith("album_"))
    }

    @Test
    fun negativeCacheKey_includesDateModified_forSongs() {
        val keyOld = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "", "media1", dateModified = 1000L)
        val keyNew = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "", "media1", dateModified = 2000L)
        assertNotEquals(keyOld, keyNew)
        assertTrue(keyOld.contains("_m1000"))
        assertTrue(keyNew.contains("_m2000"))
    }

    @Test
    fun negativeCacheKey_handlesCustomArtworkUri() {
        val keyDefault = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "", "media1")
        val keyCustom = AlbumArtFetcher.negativeCacheKey(1L, "uri1", "custom_uri", "media1")
        assertNotEquals(keyDefault, keyCustom)
        assertTrue(keyCustom.contains("_c"))
    }

    @Test
    fun albumArtworkKeyer_producesValidCacheKeyWithoutIllegalChars() {
        val keyer = AlbumArtworkKeyer()
        val params = AlbumArtworkParams(
            albumId = 42L,
            coverUri = "content://media/external/audio/albums/42",
            customCoverUri = "https://example.com/art:work/1.jpg",
            size = 256,
        )
        val key = keyer.key(params, coil3.request.Options(android.app.Application()))
        assertTrue(key.matches(Regex("^[a-zA-Z0-9_-]+$")))
    }

    @Test
    fun songArtworkKeyer_unifiesKeyAcrossDifferentSizes() {
        val keyer = SongArtworkKeyer()
        val song = com.example.prism.data.entity.Song(
            id = "song_1",
            title = "Test",
            artist = "Artist",
            album = "Album",
            albumId = 1L,
            mediaUri = "content://media/1",
            artworkUri = "",
            duration = 180000L,
            dateModified = 123456L,
        )
        val options = coil3.request.Options(android.app.Application())
        val key160 = keyer.key(SongArtworkParams(song = song, size = 160), options)
        val key512 = keyer.key(SongArtworkParams(song = song, size = 512), options)
        assertEquals(key160, key512)
        assertEquals("sa_song_1_123456", key160)
    }

    @Test
    fun albumArtworkKeyer_unifiesKeyAcrossDifferentSizes() {
        val keyer = AlbumArtworkKeyer()
        val options = coil3.request.Options(android.app.Application())
        val key256 = keyer.key(AlbumArtworkParams(albumId = 42L, coverUri = "uri", size = 256), options)
        val key512 = keyer.key(AlbumArtworkParams(albumId = 42L, coverUri = "uri", size = 512), options)
        assertEquals(key256, key512)
    }

    @Test
    fun mediaStoreArtworkKeyer_mapsAlbumUrisCorrectly() {
        val keyer = MediaStoreArtworkKeyer()
        val options = coil3.request.Options(android.app.Application())
        val albumUri = android.net.Uri.parse("content://media/external/audio/albums/42")
        val key = keyer.key(albumUri, options)
        assertEquals("aa_42", key)
    }

    @Test
    fun albumArtworkKeyer_matchesMediaStoreArtworkKeyerForAlbumUris() {
        val albumKeyer = AlbumArtworkKeyer()
        val mediaStoreKeyer = MediaStoreArtworkKeyer()
        val options = coil3.request.Options(android.app.Application())
        val albumUri = android.net.Uri.parse("content://media/external/audio/albums/42")

        val keyFromParams = albumKeyer.key(
            AlbumArtworkParams(albumId = 42L, coverUri = albumUri.toString()),
            options
        )
        val keyFromUri = mediaStoreKeyer.key(albumUri, options)

        assertEquals("aa_42", keyFromParams)
        assertEquals(keyFromParams, keyFromUri)
    }

    @Test
    fun mediaStoreArtworkKeyer_mapsSongUrisCorrectly() {
        val keyer = MediaStoreArtworkKeyer()
        val options = coil3.request.Options(android.app.Application())
        val songUri = android.net.Uri.parse("content://media/external/audio/media/100")
        val key = keyer.key(songUri, options)
        assertEquals("sa_media_100", key)
    }

    @Test
    fun mediaStoreArtworkKeyer_returnsNullForNonAudioUris() {
        val keyer = MediaStoreArtworkKeyer()
        val options = coil3.request.Options(android.app.Application())
        val imageUri = android.net.Uri.parse("content://media/external/images/media/5")
        val key = keyer.key(imageUri, options)
        org.junit.Assert.assertNull(key)
    }

    @Test
    fun uriFactory_createsFetcherForAudioUris() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val factory = AlbumArtFetcher.UriFactory()
        val options = coil3.request.Options(app)
        val imageLoader = coil3.ImageLoader(app)

        val albumUri = android.net.Uri.parse("content://media/external/audio/albums/42")
        val fetcherAlbum = factory.create(albumUri, options, imageLoader)
        org.junit.Assert.assertNotNull(fetcherAlbum)

        val songUri = android.net.Uri.parse("content://media/external/audio/media/100")
        val fetcherSong = factory.create(songUri, options, imageLoader)
        org.junit.Assert.assertNotNull(fetcherSong)

        val webUri = android.net.Uri.parse("https://example.com/art.jpg")
        val fetcherWeb = factory.create(webUri, options, imageLoader)
        org.junit.Assert.assertNull(fetcherWeb)
    }

    @Test
    fun negativeCache_ttlExpiration() {
        val key = "test_key"
        val t0 = 100_000L
        AlbumArtFetcher.clearNegativeCache()

        AlbumArtFetcher.recordNegative(key, now = t0)
        // Immediately after insertion
        org.junit.Assert.assertTrue(AlbumArtFetcher.hasRecentNegative(key, now = t0))
        // 4 minutes later (within 5-min TTL)
        org.junit.Assert.assertTrue(AlbumArtFetcher.hasRecentNegative(key, now = t0 + 4 * 60 * 1000L))
        // Exactly 5 minutes + 1 ms later (expired)
        org.junit.Assert.assertFalse(AlbumArtFetcher.hasRecentNegative(key, now = t0 + AlbumArtFetcher.NEGATIVE_CACHE_TTL_MS + 1L))
        // Once expired, subsequent lookup is false as it got removed
        org.junit.Assert.assertFalse(AlbumArtFetcher.hasRecentNegative(key, now = t0 + 10L))
    }

    @Test
    fun negativeCache_clearNegativeCacheFor_removesMatchingPrefix() {
        AlbumArtFetcher.clearNegativeCache()
        val songKey = AlbumArtFetcher.negativeCacheKey(albumId = 5L, artworkUri = "", customArtworkUri = "", mediaUri = "content://media/10")
        val otherSongKey = AlbumArtFetcher.negativeCacheKey(albumId = 6L, artworkUri = "", customArtworkUri = "", mediaUri = "content://media/20")
        AlbumArtFetcher.recordNegative(songKey)
        AlbumArtFetcher.recordNegative(otherSongKey)

        org.junit.Assert.assertTrue(AlbumArtFetcher.hasRecentNegative(songKey))
        org.junit.Assert.assertTrue(AlbumArtFetcher.hasRecentNegative(otherSongKey))

        AlbumArtFetcher.clearNegativeCacheFor(albumId = 5L, mediaUri = "content://media/10")
        org.junit.Assert.assertFalse(AlbumArtFetcher.hasRecentNegative(songKey))
        org.junit.Assert.assertTrue(AlbumArtFetcher.hasRecentNegative(otherSongKey))
    }

    @Test
    fun diskCache_writesFileArtworkAndServesFromDiskAfterSourceRemoved() = kotlinx.coroutines.runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val cacheDir = java.io.File(app.cacheDir, "test_coil_disk_${System.nanoTime()}").apply { mkdirs() }
        val tempSourceFile = java.io.File(app.cacheDir, "test_cover_${System.nanoTime()}.png")
        try {
            // Write a minimal valid 2x2 PNG bitmap to temp file
            val bmp = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
            java.io.FileOutputStream(tempSourceFile).use { out ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()

            val diskCache = coil3.disk.DiskCache.Builder()
                .directory(okio.Path.Companion.run { cacheDir.absolutePath.toPath() })
                .maxSizeBytes(4L * 1024 * 1024)
                .build()

            val song = com.example.prism.data.entity.Song(
                id = "disk_1",
                title = "Disk Song",
                artist = "Artist",
                album = "Album",
                albumId = 10L,
                mediaUri = "content://media/10",
                artworkUri = "",
                customArtworkUri = tempSourceFile.toURI().toString(),
                duration = 120_000L,
                dateModified = 1000L,
            )
            val key = SongArtworkKeyer().key(SongArtworkParams(song = song, size = 512), coil3.request.Options(app))
            val options160 = coil3.request.Options(
                context = app,
                size = coil3.size.Size(160, 160),
                diskCacheKey = key,
                diskCachePolicy = coil3.request.CachePolicy.ENABLED,
            )

            AlbumArtFetcher.clearNegativeCache()
            val fetcher1 = AlbumArtFetcher(
                albumId = song.albumId,
                artworkUri = song.artworkUri,
                customArtworkUri = song.customArtworkUri,
                mediaUri = song.mediaUri,
                context = app,
                dateModified = song.dateModified,
                options = options160,
                diskCache = diskCache,
            )
            val firstResult = fetcher1.fetch()
            org.junit.Assert.assertTrue(firstResult is coil3.fetch.SourceFetchResult)
            (firstResult as coil3.fetch.SourceFetchResult).source.close()

            // Master-only strategy: no _t160 side-entry should be created in DiskCache
            org.junit.Assert.assertNull(diskCache.openSnapshot("${key}_t160"))

            // Remove the original file; a subsequent 512px fetch must still succeed purely from DiskCache
            org.junit.Assert.assertTrue(tempSourceFile.delete())

            val options512 = coil3.request.Options(
                context = app,
                size = coil3.size.Size(512, 512),
                diskCacheKey = key,
                diskCachePolicy = coil3.request.CachePolicy.ENABLED,
            )
            val fetcher2 = AlbumArtFetcher(
                albumId = song.albumId,
                artworkUri = song.artworkUri,
                customArtworkUri = song.customArtworkUri,
                mediaUri = song.mediaUri,
                context = app,
                dateModified = song.dateModified,
                options = options512,
                diskCache = diskCache,
            )
            val cachedResult = fetcher2.fetch()
            org.junit.Assert.assertTrue(cachedResult is coil3.fetch.SourceFetchResult)
            val sourceResult = cachedResult as coil3.fetch.SourceFetchResult
            assertEquals(coil3.decode.DataSource.DISK, sourceResult.dataSource)
            sourceResult.source.close()
            diskCache.shutdown()
        } finally {
            tempSourceFile.delete()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun networkFetch_readsAndClosesResponseCleanlyAndCachesToDisk() = kotlinx.coroutines.runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val cacheDir = java.io.File(app.cacheDir, "test_coil_net_${System.nanoTime()}").apply { mkdirs() }
        val server = java.net.ServerSocket(0)
        val payload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(header.toByteArray())
                    socket.getOutputStream().write(payload)
                    socket.getOutputStream().flush()
                }
            } catch (_: Exception) { }
        }.apply { start() }

        try {
            val diskCache = coil3.disk.DiskCache.Builder()
                .directory(okio.Path.Companion.run { cacheDir.absolutePath.toPath() })
                .maxSizeBytes(4L * 1024 * 1024)
                .build()
            val url = "http://127.0.0.1:${server.localPort}/cover.png"
            val diskKey = "net_test_key_${server.localPort}"
            val options = coil3.request.Options(
                context = app,
                diskCacheKey = diskKey,
                diskCachePolicy = coil3.request.CachePolicy.ENABLED,
            )
            AlbumArtFetcher.clearNegativeCache()
            val fetcher = AlbumArtFetcher(
                albumId = 99L,
                artworkUri = "",
                customArtworkUri = url,
                mediaUri = "content://media/99",
                context = app,
                dateModified = 2000L,
                options = options,
                diskCache = diskCache,
            )
            val result = fetcher.fetch()
            org.junit.Assert.assertTrue(result is coil3.fetch.SourceFetchResult)
            val sourceResult = result as coil3.fetch.SourceFetchResult
            assertEquals(coil3.decode.DataSource.NETWORK, sourceResult.dataSource)
            sourceResult.source.close()

            // Verify DiskCache snapshot was populated from network bytes
            diskCache.openSnapshot(diskKey).use { snap ->
                org.junit.Assert.assertNotNull(snap)
            }
            diskCache.shutdown()
        } finally {
            server.close()
            serverThread.join(2_000)
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun diskCache_writesAndReadsWhenOptionsDiskCacheKeyIsNull() = kotlinx.coroutines.runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val cacheDir = java.io.File(app.cacheDir, "test_coil_disk_null_key_${System.nanoTime()}").apply { mkdirs() }
        val tempSourceFile = java.io.File(app.cacheDir, "test_cover_null_key_${System.nanoTime()}.png")
        try {
            val bmp = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
            java.io.FileOutputStream(tempSourceFile).use { out ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()

            val diskCache = coil3.disk.DiskCache.Builder()
                .directory(okio.Path.Companion.run { cacheDir.absolutePath.toPath() })
                .maxSizeBytes(4L * 1024 * 1024)
                .build()

            val song = com.example.prism.data.entity.Song(
                id = "disk_null_key",
                title = "Disk Song",
                artist = "Artist",
                album = "Album",
                albumId = 10L,
                mediaUri = "content://media/10",
                artworkUri = "",
                customArtworkUri = tempSourceFile.toURI().toString(),
                duration = 120_000L,
                dateModified = 1000L,
            )
            // Production ImageRequest does not set diskCacheKey on Options
            val optionsNoKey = coil3.request.Options(
                context = app,
                size = coil3.size.Size(64, 64),
                diskCacheKey = null,
                diskCachePolicy = coil3.request.CachePolicy.ENABLED,
            )

            AlbumArtFetcher.clearNegativeCache()
            val fetcher1 = AlbumArtFetcher(
                albumId = song.albumId,
                artworkUri = song.artworkUri,
                customArtworkUri = song.customArtworkUri,
                mediaUri = song.mediaUri,
                context = app,
                dateModified = song.dateModified,
                options = optionsNoKey,
                diskCache = diskCache,
            )
            val firstResult = fetcher1.fetch()
            org.junit.Assert.assertTrue(firstResult is coil3.fetch.SourceFetchResult)
            (firstResult as coil3.fetch.SourceFetchResult).source.close()

            // Remove source file: second fetch with null diskCacheKey must still hit DiskCache
            org.junit.Assert.assertTrue(tempSourceFile.delete())

            val fetcher2 = AlbumArtFetcher(
                albumId = song.albumId,
                artworkUri = song.artworkUri,
                customArtworkUri = song.customArtworkUri,
                mediaUri = song.mediaUri,
                context = app,
                dateModified = song.dateModified,
                options = optionsNoKey,
                diskCache = diskCache,
            )
            val cachedResult = fetcher2.fetch()
            org.junit.Assert.assertTrue(cachedResult is coil3.fetch.SourceFetchResult)
            val sourceResult = cachedResult as coil3.fetch.SourceFetchResult
            assertEquals(coil3.decode.DataSource.DISK, sourceResult.dataSource)
            sourceResult.source.close()
            diskCache.shutdown()
        } finally {
            tempSourceFile.delete()
            cacheDir.deleteRecursively()
        }
    }
}

