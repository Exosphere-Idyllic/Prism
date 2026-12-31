package com.example.prism.player

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.example.prism.core.util.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Observes and controls the device media volume (`AudioManager.STREAM_MUSIC`),
 * keeping the UI slider synchronized with physical hardware volume buttons.
 */
class SystemVolumeController(
    private val context: Context,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _volumeState = MutableStateFlow(readVolumeState())
    val volumeState: StateFlow<VolumeState> = _volumeState.asStateFlow()

    @Volatile
    private var lastNonZeroVolume: Int = readVolumeState().current.takeIf { it > 0 } ?: 1

    @Volatile
    private var isObserverRegistered: Boolean = false

    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    init {
        scope.launch(dispatchers.main) {
            _volumeState.subscriptionCount.collect { count ->
                if (count > 0) {
                    registerObserverIfNeeded()
                    refresh()
                } else {
                    unregisterObserverIfNeeded()
                }
            }
        }
    }

    fun refresh() {
        val state = readVolumeState()
        if (state.current > 0) {
            lastNonZeroVolume = state.current
        }
        _volumeState.value = state
    }

    fun setVolumeFraction(fraction: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        setStreamVolume(target)
    }

    fun toggleMute() {
        val current = readVolumeState().current
        if (current > 0) {
            lastNonZeroVolume = current
            setStreamVolume(0)
        } else {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            setStreamVolume(lastNonZeroVolume.coerceIn(1, max))
        }
    }

    private fun setStreamVolume(volume: Int) {
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        } catch (_: SecurityException) {
            // Device policy / DND may block programmatic stream volume updates.
        }
        refresh()
    }

    private fun readVolumeState(): VolumeState {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return VolumeState(
            current = current,
            max = max,
            isMuted = current == 0,
        )
    }

    private fun registerObserverIfNeeded() {
        if (isObserverRegistered) return
        try {
            context.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeObserver,
            )
            isObserverRegistered = true
        } catch (_: Exception) {
            isObserverRegistered = false
        }
    }

    private fun unregisterObserverIfNeeded() {
        if (!isObserverRegistered) return
        try {
            context.contentResolver.unregisterContentObserver(volumeObserver)
        } catch (_: Exception) {
            // Observer may already be unregistered.
        } finally {
            isObserverRegistered = false
        }
    }
}
