package com.example.prism.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.prism.data.entity.Song
import com.example.prism.data.media.SongDetailsResolver
import com.example.prism.player.ABLoopState
import com.example.prism.player.PlaybackManager
import com.example.prism.player.PlaybackQueueSource
import com.example.prism.player.ProgressState
import com.example.prism.player.SleepTimerState
import com.example.prism.player.SongTechnicalDetails
import com.example.prism.player.SystemVolumeController
import com.example.prism.player.VolumeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlaybackViewModel(
    private val playbackManager: PlaybackManager,
    private val volumeController: SystemVolumeController? = null,
    private val songDetailsResolver: SongDetailsResolver? = null,
) : ViewModel() {

    val currentSong: StateFlow<Song?> = playbackManager.currentSong
    val isPlayingState: StateFlow<Boolean> = playbackManager.isPlayingState
    val progressState: StateFlow<ProgressState> = playbackManager.progressState
    val shuffleModeState: StateFlow<Boolean> = playbackManager.shuffleModeState
    val repeatModeState: StateFlow<Int> = playbackManager.repeatModeState
    val playbackSpeedState: StateFlow<Float> = playbackManager.playbackSpeedState
    val abLoopState: StateFlow<ABLoopState> = playbackManager.abLoopState
    val sleepTimerState: StateFlow<SleepTimerState> = playbackManager.sleepTimerState
    val volumeState: StateFlow<VolumeState> = volumeController?.volumeState ?: MutableStateFlow(VolumeState())

    private val _selectedSongDetails = MutableStateFlow<SongTechnicalDetails?>(null)
    val selectedSongDetails: StateFlow<SongTechnicalDetails?> = _selectedSongDetails.asStateFlow()

    private val _isLoadingDetails = MutableStateFlow(false)
    val isLoadingDetails: StateFlow<Boolean> = _isLoadingDetails.asStateFlow()

    private var detailsJob: Job? = null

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

    fun setPlaybackSpeed(speed: Float) {
        playbackManager.setPlaybackSpeed(speed)
    }

    fun setLoopPointA(positionMs: Long? = null) {
        playbackManager.setLoopPointA(positionMs)
    }

    fun setLoopPointB(positionMs: Long? = null) {
        playbackManager.setLoopPointB(positionMs)
    }

    fun adjustLoopPointA(deltaMs: Long) {
        playbackManager.adjustLoopPointA(deltaMs)
    }

    fun adjustLoopPointB(deltaMs: Long) {
        playbackManager.adjustLoopPointB(deltaMs)
    }

    fun clearABLoop() {
        playbackManager.clearABLoop()
    }

    fun startSleepTimer(minutes: Int) {
        playbackManager.startSleepTimer(minutes * 60_000L)
    }

    fun startSleepTimerEndOfTrack() {
        playbackManager.startSleepTimerEndOfTrack()
    }

    fun addSleepTimerMinutes(minutes: Int) {
        playbackManager.addSleepTimerMinutes(minutes)
    }

    fun cancelSleepTimer() {
        playbackManager.cancelSleepTimer()
    }

    fun setVolumeFraction(fraction: Float) {
        volumeController?.setVolumeFraction(fraction)
    }

    fun toggleMute() {
        volumeController?.toggleMute()
    }

    fun refreshVolume() {
        volumeController?.refresh()
    }

    fun loadSongDetails(song: Song) {
        detailsJob?.cancel()
        val resolver = songDetailsResolver
        if (resolver == null) {
            _selectedSongDetails.value = SongTechnicalDetails(
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.duration,
                trackNumber = song.track,
                displayPath = song.mediaUri,
                dateModifiedSec = song.dateModified,
            )
            _isLoadingDetails.value = false
            return
        }
        _isLoadingDetails.value = true
        _selectedSongDetails.value = null
        detailsJob = viewModelScope.launch {
            try {
                _selectedSongDetails.value = resolver.resolve(song)
            } finally {
                _isLoadingDetails.value = false
            }
        }
    }

    fun clearSongDetails() {
        detailsJob?.cancel()
        _selectedSongDetails.value = null
        _isLoadingDetails.value = false
    }
}
