package com.example.prism.data.repository

import android.app.Application
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.db.SongDao
import com.example.prism.data.entity.Song
import com.example.prism.domain.model.LyricsSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LyricsRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()
    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
    }

    private lateinit var app: Application
    private lateinit var songDao: SongDao
    private lateinit var database: AppDatabase
    private lateinit var repository: LyricsRepositoryImpl

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        songDao = mockk(relaxed = true)
        database = mockk {
            every { songDao() } returns songDao
        }
        repository = LyricsRepositoryImpl(app, database, dispatchers)
    }

    @Test
    fun getLyrics_cachesSidecarResultInMemoryAcrossRepeatedCalls() = runTest(testDispatcher) {
        val dir = File(app.cacheDir, "lyrics_cache_${System.nanoTime()}").apply { mkdirs() }
        val audioFile = File(dir, "track.mp3").apply { writeBytes(ByteArray(16)) }
        val lrcFile = File(dir, "track.lrc").apply {
            writeText("[00:01.00]First line\n[00:05.00]Second line")
        }
        try {
            val song = sampleSong(mediaUri = audioFile.toURI().toString())
            val first = repository.getLyrics(song)
            assertNotNull(first.lrcLyrics)
            assertEquals(LyricsSource.LRC_FILE, first.selectedSource)

            // Delete the sidecar file; subsequent call for same song state must hit LRU cache.
            lrcFile.delete()
            val second = repository.getLyrics(song)
            assertEquals(first, second)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun getLyrics_skipsOversizedSidecarLrcFile() = runTest(testDispatcher) {
        val dir = File(app.cacheDir, "lyrics_big_${System.nanoTime()}").apply { mkdirs() }
        val audioFile = File(dir, "big.mp3").apply { writeBytes(ByteArray(16)) }
        val lrcFile = File(dir, "big.lrc").apply {
            val line = "[00:01.00]" + "A".repeat(100) + "\n"
            val repetitions = ((LyricsRepositoryImpl.MAX_LRC_BYTES + 4096) / line.length).toInt() + 1
            bufferedWriter().use { w ->
                repeat(repetitions) { w.write(line) }
            }
        }
        try {
            val song = sampleSong(mediaUri = audioFile.toURI().toString())
            val result = repository.getLyrics(song)
            assertNull(result.lrcLyrics)
        } finally {
            lrcFile.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun getLyrics_skipsOversizedCustomUriStream() = runTest(testDispatcher) {
        val bigLrc = File(app.cacheDir, "custom_big_${System.nanoTime()}.lrc").apply {
            val line = "[00:02.00]" + "B".repeat(100) + "\n"
            val repetitions = ((LyricsRepositoryImpl.MAX_LRC_BYTES + 4096) / line.length).toInt() + 1
            bufferedWriter().use { w ->
                repeat(repetitions) { w.write(line) }
            }
        }
        try {
            val song = sampleSong(
                mediaUri = "file:///nonexistent/song.mp3",
                customLyricsUri = bigLrc.toURI().toString(),
            )
            val result = repository.getLyrics(song)
            assertNull(result.lrcLyrics)
        } finally {
            bigLrc.delete()
        }
    }

    @Test
    fun setCustomLyricsUri_invalidatesCacheForSong() = runTest(testDispatcher) {
        val dir = File(app.cacheDir, "lyrics_inval_${System.nanoTime()}").apply { mkdirs() }
        val audioFile = File(dir, "song.mp3").apply { writeBytes(ByteArray(16)) }
        val lrcFile = File(dir, "song.lrc").apply { writeText("[00:01.00]Original") }
        try {
            coEvery { songDao.updateCustomLyricsUri(any(), any()) } returns Unit
            val song = sampleSong(id = "s1", mediaUri = audioFile.toURI().toString())
            val first = repository.getLyrics(song)
            assertEquals("Original", first.lrcLyrics?.lines?.single()?.text)

            lrcFile.writeText("[00:01.00]Updated sidecar")
            repository.setCustomLyricsUri("s1", "")
            coVerify(exactly = 1) { songDao.updateCustomLyricsUri("s1", "") }

            val afterReset = repository.getLyrics(song)
            assertEquals("Updated sidecar", afterReset.lrcLyrics?.lines?.single()?.text)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun sampleSong(
        id: String = "song_1",
        mediaUri: String,
        customLyricsUri: String = "",
    ) = Song(
        id = id,
        title = "Track",
        artist = "Artist",
        album = "Album",
        albumId = 1L,
        mediaUri = mediaUri,
        artworkUri = "",
        duration = 180_000L,
        dateModified = 1000L,
        customLyricsUri = customLyricsUri,
    )
}
