package com.example.prism.player

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.entity.Song
import com.example.prism.data.preferences.PlaybackPreferences
import com.example.prism.domain.repository.LibraryRepository
import com.example.prism.domain.repository.PlaylistRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlaybackManagerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val testDispatcherProvider = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
    }

    private val repository: LibraryRepository = mockk(relaxed = true)
    private val playlistRepository: PlaylistRepository = mockk(relaxed = true)
    private val preferences: PlaybackPreferences = mockk(relaxed = true) {
        coEvery { getShuffleEnabled() } returns false
        coEvery { getRepeatMode() } returns Player.REPEAT_MODE_OFF
        coEvery { getPlaybackSpeed() } returns 1.0f
        coEvery { shuffleEnabledFlow } returns flowOf(false)
        coEvery { repeatModeFlow } returns flowOf(Player.REPEAT_MODE_OFF)
        coEvery { playbackSpeedFlow } returns flowOf(1.0f)
    }
    private lateinit var sessionCoordinator: PlaybackSessionCoordinator
    private lateinit var app: Application
    private lateinit var playbackManager: PlaybackManagerImpl

    private fun createSong(id: String, title: String = "Title $id"): Song {
        return Song(
            id = id,
            title = title,
            artist = "Artist",
            album = "Album",
            albumId = 1L,
            mediaUri = "content://media/$id",
            artworkUri = "",
            duration = 180000L,
            dateModified = 1000L
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = RuntimeEnvironment.getApplication()
        sessionCoordinator = PlaybackSessionCoordinator()
        playbackManager = PlaybackManagerImpl(
            app = app,
            repository = repository,
            playlistRepository = playlistRepository,
            preferences = preferences,
            dispatchers = testDispatcherProvider,
            scope = testScope,
            sessionCoordinator = sessionCoordinator,
        )
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun tearDown() {
        if (::playbackManager.isInitialized) {
            playbackManager.release()
        }
        Dispatchers.resetMain()
    }

    @Test
    fun initialState_hasSensibleDefaults() {
        assertNull(playbackManager.currentSong.value)
        assertFalse(playbackManager.isPlayingState.value)
        assertEquals(0L, playbackManager.progressState.value.currentPosition)
        assertEquals(0L, playbackManager.progressState.value.duration)
        assertFalse(playbackManager.shuffleModeState.value)
        assertEquals(Player.REPEAT_MODE_OFF, playbackManager.repeatModeState.value)
    }

    @Test
    fun seekTo_updatesProgressStateImmediately() {
        playbackManager.seekTo(45000L)

        assertEquals(45000L, playbackManager.progressState.value.currentPosition)
    }

    @Test
    fun playSong_whenNotConnected_queuesPendingPlay() = runTest {
        val song = createSong("1")

        playbackManager.playSong(song)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(playbackManager.isPlayingState.value)
    }

    @Test
    fun toggleShuffle_togglesStateAndPersists() = runTest {
        assertFalse(playbackManager.shuffleModeState.value)

        playbackManager.toggleShuffle()
        assertTrue(playbackManager.shuffleModeState.value)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setShuffleEnabled(true) }

        playbackManager.toggleShuffle()
        assertFalse(playbackManager.shuffleModeState.value)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setShuffleEnabled(false) }
    }

    @Test
    fun toggleRepeatMode_cyclesRepeatModesAndPersists() = runTest {
        assertEquals(Player.REPEAT_MODE_OFF, playbackManager.repeatModeState.value)

        playbackManager.toggleRepeatMode()
        assertEquals(Player.REPEAT_MODE_ALL, playbackManager.repeatModeState.value)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setRepeatMode(Player.REPEAT_MODE_ALL) }

        playbackManager.toggleRepeatMode()
        assertEquals(Player.REPEAT_MODE_ONE, playbackManager.repeatModeState.value)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setRepeatMode(Player.REPEAT_MODE_ONE) }

        playbackManager.toggleRepeatMode()
        assertEquals(Player.REPEAT_MODE_OFF, playbackManager.repeatModeState.value)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setRepeatMode(Player.REPEAT_MODE_OFF) }
    }

    @Test
    fun togglePlayPause_whenNotConnected_doesNotCrash() {
        playbackManager.togglePlayPause()
        assertFalse(playbackManager.isPlayingState.value)
    }

    @Test
    fun nextAndPrevious_whenNotConnected_doNotCrash() {
        playbackManager.next()
        playbackManager.previous()
        assertFalse(playbackManager.isPlayingState.value)
    }

    @Test
    fun playbackError_initialStateIsNull() {
        assertNull(playbackManager.playbackError.value)
    }

    @Test
    fun clearPlaybackError_clearsErrorState() {
        playbackManager.clearPlaybackError()
        assertNull(playbackManager.playbackError.value)
    }

    @Test
    fun setPlaybackSpeed_clampsUpdatesAndPersists() = runTest {
        playbackManager.setPlaybackSpeed(1.5f)
        assertEquals(1.5f, playbackManager.playbackSpeedState.value, 0.001f)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { preferences.setPlaybackSpeed(1.5f) }

        playbackManager.setPlaybackSpeed(5.0f)
        assertEquals(PlaybackSessionCommands.MAX_PLAYBACK_SPEED, playbackManager.playbackSpeedState.value, 0.001f)

        playbackManager.setPlaybackSpeed(0.1f)
        assertEquals(PlaybackSessionCommands.MIN_PLAYBACK_SPEED, playbackManager.playbackSpeedState.value, 0.001f)
    }

    @Test
    fun toggleShuffle_mutatesQueueAroundCurrentItemWithoutCallingSetMediaItems() = runTest {
        val songs = (1..5).map { createSong(it.toString()) }
        val songMap = songs.associateBy { it.id }
        coEvery { repository.getAllSongIds() } returns songs.map { it.id }
        coEvery { repository.getSongsByIds(any()) } answers {
            firstArg<List<String>>().mapNotNull { songMap[it] }
        }

        val controller: MediaController = mockk(relaxed = true)
        val item2 = MediaItem.Builder().setMediaId("2").build()
        every { controller.currentMediaItemIndex } returns 1
        every { controller.currentMediaItem } returns item2
        every { controller.mediaItemCount } returns 5
        every { controller.playWhenReady } returns true

        val field = PlaybackManagerImpl::class.java.getDeclaredField("mediaController")
        field.isAccessible = true
        field.set(playbackManager, controller)

        playbackManager.playSong(songs[1])
        testDispatcher.scheduler.advanceUntilIdle()
        verify(exactly = 1) { controller.setMediaItems(any(), any(), any()) }

        playbackManager.toggleShuffle()
        testDispatcher.scheduler.advanceUntilIdle()

        // Must NOT call setMediaItems again or force play() when reordering queue around active track
        verify(exactly = 1) { controller.setMediaItems(any(), any(), any()) }
        verify(exactly = 1) { controller.play() }
        verify { controller.removeMediaItems(2, 5) }
        verify { controller.removeMediaItems(0, 1) }
        verify { controller.addMediaItems(any<Int>(), any<List<MediaItem>>()) }
        assertTrue(sessionCoordinator.shuffleEnabled.value)
    }

    @Test
    fun externalShuffleRequest_updatesManagerAndCoordinator() = runTest {
        assertFalse(playbackManager.shuffleModeState.value)

        sessionCoordinator.requestToggleShuffle()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(playbackManager.shuffleModeState.value)
        assertTrue(sessionCoordinator.shuffleEnabled.value)
        coVerify { preferences.setShuffleEnabled(true) }
    }

    @Test
    fun abLoop_setsPointsAndClears() = runTest {
        val song = createSong("1")
        val currentSongField = PlaybackManagerImpl::class.java.getDeclaredField("_currentSong")
        currentSongField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (currentSongField.get(playbackManager) as kotlinx.coroutines.flow.MutableStateFlow<Song?>).value = song

        playbackManager.setLoopPointA(10_000L)
        assertEquals(ABLoopState.PointASet("1", 10_000L), playbackManager.abLoopState.value)

        playbackManager.setLoopPointB(30_000L)
        assertEquals(ABLoopState.Active("1", 10_000L, 30_000L), playbackManager.abLoopState.value)

        playbackManager.adjustLoopPointA(500L)
        assertEquals(ABLoopState.Active("1", 10_500L, 30_000L), playbackManager.abLoopState.value)

        playbackManager.adjustLoopPointB(-500L)
        assertEquals(ABLoopState.Active("1", 10_500L, 29_500L), playbackManager.abLoopState.value)

        playbackManager.clearABLoop()
        assertEquals(ABLoopState.Off, playbackManager.abLoopState.value)
    }

    @Test
    fun sleepTimer_startsEndOfTrackAndCancels() = runTest {
        playbackManager.startSleepTimerEndOfTrack()
        assertEquals(SleepTimerState.EndOfTrack, playbackManager.sleepTimerState.value)

        playbackManager.cancelSleepTimer()
        assertEquals(SleepTimerState.Off, playbackManager.sleepTimerState.value)

        playbackManager.startSleepTimer(15 * 60_000L)
        assertEquals(
            SleepTimerState.Countdown(15 * 60_000L, 15 * 60_000L),
            playbackManager.sleepTimerState.value,
        )
    }
}
