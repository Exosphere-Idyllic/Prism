package com.example.prism.player

import androidx.compose.runtime.Immutable

/**
 * State of the A-B fragment loop for the currently playing song.
 */
@Immutable
sealed interface ABLoopState {
    data object Off : ABLoopState

    data class PointASet(
        val songId: String,
        val startMs: Long,
    ) : ABLoopState

    data class Active(
        val songId: String,
        val startMs: Long,
        val endMs: Long,
    ) : ABLoopState {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }
}

/**
 * State of the playback sleep timer.
 */
@Immutable
sealed interface SleepTimerState {
    data object Off : SleepTimerState

    data class Countdown(
        val remainingMs: Long,
        val totalMs: Long,
    ) : SleepTimerState

    data object EndOfTrack : SleepTimerState
}

/**
 * Reactive snapshot of device media volume (`AudioManager.STREAM_MUSIC`).
 */
@Immutable
data class VolumeState(
    val current: Int = 0,
    val max: Int = 15,
    val isMuted: Boolean = false,
) {
    val fraction: Float
        get() = if (max > 0) (current.toFloat() / max.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * On-demand technical and file metadata for a song (queried outside Room).
 */
@Immutable
data class SongTechnicalDetails(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val trackNumber: Int,
    val fileName: String = "",
    val displayPath: String = "",
    val fileSizeBytes: Long = 0L,
    val mimeType: String = "",
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val dateModifiedSec: Long = 0L,
)

/**
 * MediaSession custom command constants for extended playback controls.
 */
object PlaybackSessionCommands {
    const val COMMAND_SET_AB_LOOP = "com.example.prism.command.SET_AB_LOOP"
    const val COMMAND_CLEAR_AB_LOOP = "com.example.prism.command.CLEAR_AB_LOOP"
    const val COMMAND_START_SLEEP_TIMER = "com.example.prism.command.START_SLEEP_TIMER"
    const val COMMAND_START_SLEEP_TIMER_END_OF_TRACK = "com.example.prism.command.START_SLEEP_TIMER_END_OF_TRACK"
    const val COMMAND_ADD_SLEEP_TIMER_MINUTES = "com.example.prism.command.ADD_SLEEP_TIMER_MINUTES"
    const val COMMAND_CANCEL_SLEEP_TIMER = "com.example.prism.command.CANCEL_SLEEP_TIMER"

    const val EXTRA_AB_SONG_ID = "extra_ab_song_id"
    const val EXTRA_AB_START_MS = "extra_ab_start_ms"
    const val EXTRA_AB_END_MS = "extra_ab_end_ms"
    const val EXTRA_TIMER_DURATION_MS = "extra_timer_duration_ms"
    const val EXTRA_TIMER_ADD_MINUTES = "extra_timer_add_minutes"

    const val MIN_AB_LOOP_DURATION_MS = 500L
    const val MIN_PLAYBACK_SPEED = 0.5f
    const val MAX_PLAYBACK_SPEED = 2.0f
    const val DEFAULT_PLAYBACK_SPEED = 1.0f
    const val SLEEP_TIMER_FADE_OUT_MS = 3_000L

    val SPEED_PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val TIMER_MINUTE_PRESETS = listOf(15, 30, 45, 60)

    fun clampSpeed(speed: Float): Float =
        speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
}
