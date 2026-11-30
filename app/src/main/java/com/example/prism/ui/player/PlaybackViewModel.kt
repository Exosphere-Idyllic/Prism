package com.example.prism.ui.player

import androidx.lifecycle.ViewModel
import com.example.prism.data.entity.Song
import com.example.prism.player.PlaybackManager
import com.example.prism.player.PlaybackQueueSource
import com.example.prism.player.ProgressState
import kotlinx.coroutines.flow.StateFlow

class PlaybackViewModel(
    private val playbackManager: PlaybackManager,
) : ViewModel() {

    val currentSong: StateFlow<Song?> = playbackManager.currentSong
    val isPlayingState: StateFlow<Boolean> = playbackManager.isPlayingState
    val progressState: StateFlow<ProgressState> = playbackManager.progressState
    val shuffleModeState: StateFlow<Boolean> = playbackManager.shuffleModeState
    val repeatModeState: StateFlow<Int> = playbackManager.repeatModeState

    fun playSong(
        song: Song,
        queueSource: PlaybackQueueSource = PlaybackQueueSource.AllLibrary,
    ) {
        playbackManager.playSong(song, queueSource)
    }

    fun togglePlayPause() {
        playbackManager.togglePlayPause()
    }

    fun next() {
        playbackManager.next()
    }

    fun previous() {
        playbackManager.previous()
    }

    fun seekTo(positionMs: Long) {
        playbackManager.seekTo(positionMs)
    }

    fun toggleShuffle() {
        playbackManager.toggleShuffle()
    }

    fun toggleRepeatMode() {
        playbackManager.toggleRepeatMode()
    }
}
