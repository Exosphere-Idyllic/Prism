package com.example.prism.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.media3.common.Player
import com.example.prism.player.PlaybackSessionCommands
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.io.IOException

private val Context.playbackDataStore: DataStore<Preferences> by preferencesDataStore(name = "playback_preferences")

data class LastPlaybackSnapshot(
    val songId: String,
    val positionMs: Long = 0L,
    val queueType: String = QUEUE_TYPE_ALL_LIBRARY,
    val queueArg: String? = null,
) {
    companion object {
        const val QUEUE_TYPE_ALL_LIBRARY = "ALL_LIBRARY"
        const val QUEUE_TYPE_ALBUM = "ALBUM"
        const val QUEUE_TYPE_ARTIST = "ARTIST"
        const val QUEUE_TYPE_PLAYLIST = "PLAYLIST"
    }
}

data class PlaybackPreferencesState(
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val playbackSpeed: Float = PlaybackSessionCommands.DEFAULT_PLAYBACK_SPEED,
)

class PlaybackPreferences(private val context: Context) {

    private val shuffleEnabledKey = booleanPreferencesKey("shuffle_enabled")
    private val repeatModeKey = intPreferencesKey("repeat_mode")
    private val playbackSpeedKey = floatPreferencesKey("playback_speed")
    private val lastSongIdKey = stringPreferencesKey("last_song_id")
    private val lastPositionMsKey = longPreferencesKey("last_position_ms")
    private val lastQueueTypeKey = stringPreferencesKey("last_queue_type")
    private val lastQueueArgKey = stringPreferencesKey("last_queue_arg")

    val playbackStateFlow: Flow<PlaybackPreferencesState> = context.playbackDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                Timber.e(exception, "Error reading playback preferences from DataStore")
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            PlaybackPreferencesState(
                shuffleEnabled = prefs[shuffleEnabledKey] ?: false,
                repeatMode = prefs[repeatModeKey] ?: Player.REPEAT_MODE_OFF,
                playbackSpeed = PlaybackSessionCommands.clampSpeed(
                    prefs[playbackSpeedKey] ?: PlaybackSessionCommands.DEFAULT_PLAYBACK_SPEED
                ),
            )
        }

    val shuffleEnabledFlow: Flow<Boolean> = playbackStateFlow
        .map { it.shuffleEnabled }
        .distinctUntilChanged()

    val repeatModeFlow: Flow<Int> = playbackStateFlow
        .map { it.repeatMode }
        .distinctUntilChanged()

    val playbackSpeedFlow: Flow<Float> = playbackStateFlow
        .map { it.playbackSpeed }
        .distinctUntilChanged()

    suspend fun getShuffleEnabled(): Boolean {
        return try {
            shuffleEnabledFlow.first()
        } catch (_: Exception) {
            false
        }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        try {
            context.playbackDataStore.edit { prefs ->
                prefs[shuffleEnabledKey] = enabled
            }
        } catch (e: Exception) {
            Timber.e(e, "Error saving shuffle state to DataStore")
        }
    }

    suspend fun getRepeatMode(): Int {
        return try {
            repeatModeFlow.first()
        } catch (_: Exception) {
            Player.REPEAT_MODE_OFF
        }
    }

    suspend fun setRepeatMode(repeatMode: Int) {
        try {
            context.playbackDataStore.edit { prefs ->
                prefs[repeatModeKey] = repeatMode
            }
        } catch (e: Exception) {
            Timber.e(e, "Error saving repeat mode to DataStore")
        }
    }

    suspend fun getPlaybackSpeed(): Float {
        return try {
            playbackSpeedFlow.first()
        } catch (_: Exception) {
            PlaybackSessionCommands.DEFAULT_PLAYBACK_SPEED
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        val clamped = PlaybackSessionCommands.clampSpeed(speed)
        try {
            context.playbackDataStore.edit { prefs ->
                prefs[playbackSpeedKey] = clamped
            }
        } catch (e: Exception) {
            Timber.e(e, "Error saving playback speed to DataStore")
        }
    }

    suspend fun getLastPlaybackSnapshot(): LastPlaybackSnapshot? {
        return try {
            val prefs = context.playbackDataStore.data
                .catch { exception ->
                    if (exception is IOException) {
                        Timber.e(exception, "Error reading last playback snapshot from DataStore")
                        emit(emptyPreferences())
                    } else {
                        throw exception
                    }
                }
                .first()
            val songId = prefs[lastSongIdKey]?.takeIf { it.isNotBlank() } ?: return null
            LastPlaybackSnapshot(
                songId = songId,
                positionMs = (prefs[lastPositionMsKey] ?: 0L).coerceAtLeast(0L),
                queueType = prefs[lastQueueTypeKey] ?: LastPlaybackSnapshot.QUEUE_TYPE_ALL_LIBRARY,
                queueArg = prefs[lastQueueArgKey]?.takeIf { it.isNotBlank() },
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun saveLastPlaybackSnapshot(snapshot: LastPlaybackSnapshot) {
        try {
            context.playbackDataStore.edit { prefs ->
                prefs[lastSongIdKey] = snapshot.songId
                prefs[lastPositionMsKey] = snapshot.positionMs.coerceAtLeast(0L)
                prefs[lastQueueTypeKey] = snapshot.queueType
                val arg = snapshot.queueArg
                if (arg.isNullOrBlank()) {
                    prefs.remove(lastQueueArgKey)
                } else {
                    prefs[lastQueueArgKey] = arg
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error saving last playback snapshot to DataStore")
        }
    }

    suspend fun updateLastPlaybackPosition(positionMs: Long) {
        try {
            context.playbackDataStore.edit { prefs ->
                if (!prefs[lastSongIdKey].isNullOrBlank()) {
                    prefs[lastPositionMsKey] = positionMs.coerceAtLeast(0L)
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error updating last playback position in DataStore")
        }
    }
}
