package com.example.prism.ui.player

import androidx.media3.common.Player
import com.example.prism.data.entity.Song
import com.example.prism.player.PlaybackManager
import com.example.prism.player.PlaybackQueueSource
import com.example.prism.player.ProgressState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackViewModelTest {

    private val currentSongFlow = MutableStateFlow<Song?>(null)
    private val isPlayingFlow = MutableStateFlow(false)
    private val progressFlow = MutableStateFlow(ProgressState())
    private val shuffleFlow = MutableStateFlow(false)
    private val repeatFlow = MutableStateFlow(Player.REPEAT_MODE_OFF)

    private val playbackManager: PlaybackManager = mockk(relaxed = true) {
        every { currentSong } returns currentSongFlow
        every { isPlayingState } returns isPlayingFlow
        every { progressState } returns progressFlow
        every { shuffleModeState } returns shuffleFlow
        every { repeatModeState } returns repeatFlow
    }

    private val viewModel = PlaybackViewModel(playbackManager)

    private fun createSong(id: String): Song {
        return Song(
            id = id,
            title = "Title $id",
            artist = "Artist",
            album = "Album",
            albumId = 1L,
            mediaUri = "content://media/$id",
            artworkUri = "",
            duration = 180000L,
            dateModified = 1000L
        )
    }

    @Test
    fun playSong_delegatesToPlaybackManager() {
        val song = createSong("1")
        val source = PlaybackQueueSource.CustomSongs(listOf(song))

        viewModel.playSong(song, source)

        verify(exactly = 1) { playbackManager.playSong(song, source) }
    }

    @Test
    fun togglePlayPause_delegatesToPlaybackManager() {
        viewModel.togglePlayPause()

        verify(exactly = 1) { playbackManager.togglePlayPause() }
    }

    @Test
    fun next_delegatesToPlaybackManager() {
        viewModel.next()

        verify(exactly = 1) { playbackManager.next() }
    }

    @Test
    fun previous_delegatesToPlaybackManager() {
        viewModel.previous()

        verify(exactly = 1) { playbackManager.previous() }
    }

    @Test
    fun seekTo_delegatesToPlaybackManager() {
        viewModel.seekTo(15000L)

        verify(exactly = 1) { playbackManager.seekTo(15000L) }
    }

    @Test
    fun toggleShuffle_delegatesToPlaybackManager() {
        viewModel.toggleShuffle()

        verify(exactly = 1) { playbackManager.toggleShuffle() }
    }

    @Test
    fun toggleRepeatMode_delegatesToPlaybackManager() {
        viewModel.toggleRepeatMode()

        verify(exactly = 1) { playbackManager.toggleRepeatMode() }
    }

    @Test
    fun stateFlows_exposePlaybackManagerFlows() {
        val song = createSong("42")
        currentSongFlow.value = song
        isPlayingFlow.value = true
        progressFlow.value = ProgressState(currentPosition = 12000L, duration = 180000L)
        shuffleFlow.value = true
        repeatFlow.value = Player.REPEAT_MODE_ALL

        assertEquals(song, viewModel.currentSong.value)
        assertEquals(true, viewModel.isPlayingState.value)
        assertEquals(ProgressState(12000L, 180000L), viewModel.progressState.value)
        assertEquals(true, viewModel.shuffleModeState.value)
        assertEquals(Player.REPEAT_MODE_ALL, viewModel.repeatModeState.value)
    }
}
