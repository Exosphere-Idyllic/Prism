package com.example.prism.data.artwork

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
class ArtworkStorageTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "covers").deleteRecursively()
    }

    @Test
    fun copyUriToInternalStorage_resizesOversizedImageTo1024AndCompresses() = runTest {
        val sourceFile = File(app.cacheDir, "oversized_${System.nanoTime()}.png")
        try {
            val largeBmp = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888)
            FileOutputStream(sourceFile).use { out ->
                largeBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            largeBmp.recycle()

            val resultUriStr = ArtworkStorage.copyUriToInternalStorage(app, Uri.parse(sourceFile.toURI().toString()))
            assertNotNull(resultUriStr)

            val savedFile = File(Uri.parse(resultUriStr!!).path!!)
            assertTrue(savedFile.exists())
            assertTrue(savedFile.length() > 0L)

            val decoded = BitmapFactory.decodeFile(savedFile.absolutePath)
            assertNotNull(decoded)
            assertTrue(maxOf(decoded.width, decoded.height) <= ArtworkStorage.MAX_COVER_DIMENSION)
            assertEquals(1024, decoded.width)
            assertEquals(512, decoded.height)
            decoded.recycle()
        } finally {
            sourceFile.delete()
        }
    }

    @Test
    fun copyUriToInternalStorage_emptyOrMissingSource_returnsNullAndCleansUpTempFiles() = runTest {
        val emptyFile = File(app.cacheDir, "empty_image_${System.nanoTime()}.bin")
        try {
            emptyFile.writeBytes(ByteArray(0))
            assertNull(ArtworkStorage.copyUriToInternalStorage(app, Uri.parse(emptyFile.toURI().toString())))
            assertNull(ArtworkStorage.copyUriToInternalStorage(app, Uri.parse("file:///nonexistent/missing.png")))

            val coversDir = File(app.filesDir, "covers")
            val remainingFiles = coversDir.listFiles().orEmpty()
            assertTrue("No temp or empty cover files should remain", remainingFiles.isEmpty())
        } finally {
            emptyFile.delete()
        }
    }

    @Test
    fun deleteOrphanedCovers_deletesOldUnreferencedFilesButSparesRecentAndReferencedOnes() = runTest {
        val coversDir = File(app.filesDir, "covers").apply { mkdirs() }
        val referenced = File(coversDir, "cover_referenced.jpg").apply { writeText("ref") }
        val orphanOld = File(coversDir, "cover_orphan_old.jpg").apply { writeText("old") }
        val orphanRecent = File(coversDir, "cover_orphan_recent.jpg").apply { writeText("recent") }
        val staleTemp = File(coversDir, "tmp_leftover").apply { writeText("tmp") }

        val now = 1_000_000_000L
        val oldTimestamp = now - ArtworkStorage.ORPHAN_GRACE_PERIOD_MS - 1_000L
        referenced.setLastModified(oldTimestamp)
        orphanOld.setLastModified(oldTimestamp)
        staleTemp.setLastModified(oldTimestamp)
        orphanRecent.setLastModified(now - 10_000L) // Within grace period

        val deletedCount = ArtworkStorage.deleteOrphanedCovers(
            context = app,
            keepUris = setOf(referenced.toURI().toString()),
            nowMs = now,
        )

        assertEquals(2, deletedCount)
        assertTrue(referenced.exists())
        assertTrue(orphanRecent.exists())
        assertFalse(orphanOld.exists())
        assertFalse(staleTemp.exists())
    }

    @Test
    fun copyUriToInternalStorage_preservesSvgAndGifOriginals() = runTest {
        val svgFile = File(app.cacheDir, "cover_${System.nanoTime()}.svg")
        val gifFile = File(app.cacheDir, "cover_${System.nanoTime()}.gif")
        try {
            val svgContent = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\"><rect width=\"100\" height=\"100\"/></svg>"
            svgFile.writeText(svgContent)
            val savedSvgUri = ArtworkStorage.copyUriToInternalStorage(app, Uri.parse(svgFile.toURI().toString()))
            assertNotNull(savedSvgUri)
            val savedSvgFile = File(Uri.parse(savedSvgUri!!).path!!)
            assertTrue(savedSvgFile.name.endsWith(".svg"))
            assertEquals(svgContent, savedSvgFile.readText())

            val gifBytes = "GIF89a\u0001\u0000\u0001\u0000\u0080\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
            gifFile.writeBytes(gifBytes)
            val savedGifUri = ArtworkStorage.copyUriToInternalStorage(app, Uri.parse(gifFile.toURI().toString()))
            assertNotNull(savedGifUri)
            val savedGifFile = File(Uri.parse(savedGifUri!!).path!!)
            assertTrue(savedGifFile.name.endsWith(".gif"))
            assertTrue(savedGifFile.readBytes().contentEquals(gifBytes))
        } finally {
            svgFile.delete()
            gifFile.delete()
        }
    }
}
