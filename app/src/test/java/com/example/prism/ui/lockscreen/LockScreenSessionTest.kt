package com.example.prism.ui.lockscreen

import android.content.Intent
import com.example.prism.data.entity.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LockScreenSessionTest {

    private val sampleSong = Song(
        id = "song_99",
        title = "Midnight City",
        artist = "M83",
        album = "Hurry Up, We're Dreaming",
        albumId = 7L,
        mediaUri = "content://media/external/audio/media/99",
        artworkUri = "",
        duration = 244_000L,
        dateModified = 1000L,
    )

    @Test
    fun shouldFinishLockScreen_finishesWhenNoSongOrDisabled() {
        assertTrue(shouldFinishLockScreen(song = null, lockScreenEnabled = true))
        assertTrue(shouldFinishLockScreen(song = sampleSong, lockScreenEnabled = false))
        assertTrue(shouldFinishLockScreen(song = null, lockScreenEnabled = false))
        assertFalse(shouldFinishLockScreen(song = sampleSong, lockScreenEnabled = true))
    }

    @Test
    fun formatLockScreenSubtitle_handlesArtistAndAlbumVariations() {
        assertEquals(
            "M83 · Hurry Up, We're Dreaming",
            formatLockScreenSubtitle("M83", "Hurry Up, We're Dreaming", "Unknown artist"),
        )
        assertEquals(
            "M83",
            formatLockScreenSubtitle("M83", "   ", "Unknown artist"),
        )
        assertEquals(
            "Unknown artist · Hurry Up, We're Dreaming",
            formatLockScreenSubtitle("<unknown>", "Hurry Up, We're Dreaming", "Unknown artist"),
        )
    }

    @Test
    fun createIntent_targetsLockScreenSessionActivityWithSingleTop() {
        val context = RuntimeEnvironment.getApplication()
        val intent = LockScreenSessionActivity.createIntent(context)
        assertEquals(LockScreenSessionActivity::class.java.name, intent.component?.className)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
    }
}
