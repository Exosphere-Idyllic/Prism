package com.example.prism.data.preferences

import androidx.media3.common.Player
import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlaybackPreferencesTest {

    private lateinit var preferences: PlaybackPreferences

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        preferences = PlaybackPreferences(context)
    }

    @Test
    fun defaultValues_areSensible() = runTest {
        assertFalse(preferences.getShuffleEnabled())
        assertEquals(Player.REPEAT_MODE_OFF, preferences.getRepeatMode())
    }

    @Test
    fun setShuffleEnabled_persistsAndUpdates() = runTest {
        preferences.setShuffleEnabled(true)
        assertTrue(preferences.getShuffleEnabled())

        preferences.setShuffleEnabled(false)
        assertFalse(preferences.getShuffleEnabled())
    }

    @Test
    fun setRepeatMode_persistsAndUpdates() = runTest {
        preferences.setRepeatMode(Player.REPEAT_MODE_ALL)
        assertEquals(Player.REPEAT_MODE_ALL, preferences.getRepeatMode())

        preferences.setRepeatMode(Player.REPEAT_MODE_ONE)
        assertEquals(Player.REPEAT_MODE_ONE, preferences.getRepeatMode())

        preferences.setRepeatMode(Player.REPEAT_MODE_OFF)
        assertEquals(Player.REPEAT_MODE_OFF, preferences.getRepeatMode())
    }

    @Test
    fun shuffleEnabledFlow_doesNotReEmitWhenOnlyRepeatModeChanges() = runTest {
        preferences.shuffleEnabledFlow.test {
            assertEquals(false, awaitItem())
            preferences.setRepeatMode(Player.REPEAT_MODE_ALL)
            expectNoEvents()
            preferences.setShuffleEnabled(true)
            assertEquals(true, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun setPlaybackSpeed_persistsAndClamps() = runTest {
        assertEquals(1.0f, preferences.getPlaybackSpeed(), 0.001f)

        preferences.setPlaybackSpeed(1.25f)
        assertEquals(1.25f, preferences.getPlaybackSpeed(), 0.001f)

        preferences.setPlaybackSpeed(4.0f)
        assertEquals(2.0f, preferences.getPlaybackSpeed(), 0.001f)

        preferences.setPlaybackSpeed(0.1f)
        assertEquals(0.5f, preferences.getPlaybackSpeed(), 0.001f)
    }

    @Test
    fun lastPlaybackSnapshot_persistsAndUpdatesPosition() = runTest {
        val snapshot = LastPlaybackSnapshot(
            songId = "song_42",
            positionMs = 12_345L,
            queueType = LastPlaybackSnapshot.QUEUE_TYPE_PLAYLIST,
            queueArg = "7",
        )
        preferences.saveLastPlaybackSnapshot(snapshot)
        assertEquals(snapshot, preferences.getLastPlaybackSnapshot())

        preferences.updateLastPlaybackPosition(55_000L)
        assertEquals(
            snapshot.copy(positionMs = 55_000L),
            preferences.getLastPlaybackSnapshot(),
        )
    }
}
