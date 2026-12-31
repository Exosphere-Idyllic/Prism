package com.example.prism.player

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process bridge shared between [PlaybackService] and [PlaybackManagerImpl] so that:
 * - External/notification shuffle commands flow through [PlaybackManagerImpl]'s windowing logic
 *   instead of letting ExoPlayer double-shuffle the active queue window.
 * - Background-owned playback features ([ABLoopState], [SleepTimerState]) stay alive in
 *   [PlaybackService] even when UI is closed and are immediately observable by ViewModels.
 */
class PlaybackSessionCoordinator {

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _externalShuffleRequests = MutableSharedFlow<Boolean?>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /**
     * Emits desired shuffle state when requested from `MediaSession` (notification / Bluetooth /
     * Android Auto). `null` means toggle the current state.
     */
    val externalShuffleRequests: SharedFlow<Boolean?> = _externalShuffleRequests.asSharedFlow()

    private val _externalRepeatCycleRequests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val externalRepeatCycleRequests: SharedFlow<Unit> = _externalRepeatCycleRequests.asSharedFlow()

    private val _abLoopState = MutableStateFlow<ABLoopState>(ABLoopState.Off)
    val abLoopState: StateFlow<ABLoopState> = _abLoopState.asStateFlow()

    private val _sleepTimerState = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val sleepTimerState: StateFlow<SleepTimerState> = _sleepTimerState.asStateFlow()

    fun updateShuffleState(enabled: Boolean) {
        _shuffleEnabled.value = enabled
    }

    fun requestSetShuffle(enabled: Boolean) {
        _externalShuffleRequests.tryEmit(enabled)
    }

    fun requestToggleShuffle() {
        _externalShuffleRequests.tryEmit(null)
    }

    fun requestCycleRepeat() {
        _externalRepeatCycleRequests.tryEmit(Unit)
    }

    fun updateABLoopState(state: ABLoopState) {
        _abLoopState.value = state
    }

    fun updateSleepTimerState(state: SleepTimerState) {
        _sleepTimerState.value = state
    }
}
