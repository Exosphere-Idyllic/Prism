package com.example.prism.player.notification

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import com.example.prism.R
import com.example.prism.data.preferences.MediaNotificationAction
import com.example.prism.data.preferences.SettingsState
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrismMediaButtonConfigTest {

    private fun stubContext(): Context = mockk(relaxed = true) {
        every { getString(R.string.media_btn_favorite) } returns "Add to favorites"
        every { getString(R.string.media_btn_unfavorite) } returns "Remove from favorites"
        every { getString(R.string.media_btn_shuffle_on) } returns "Shuffle on"
        every { getString(R.string.media_btn_shuffle_off) } returns "Shuffle off"
        every { getString(R.string.media_btn_repeat_off) } returns "Repeat off"
        every { getString(R.string.media_btn_repeat_all) } returns "Repeat all"
        every { getString(R.string.media_btn_repeat_one) } returns "Repeat one"
        every { getString(R.string.media_btn_seek_back, 15) } returns "Rewind 15s"
        every { getString(R.string.media_btn_seek_forward, 15) } returns "Forward 15s"
    }

    @Test
    fun resolveExtraActions_deduplicatesAndSkipsNone() {
        assertEquals(
            listOf(MediaNotificationAction.SHUFFLE, MediaNotificationAction.FAVORITE),
            PrismMediaNotificationProvider.resolveExtraActions(
                MediaNotificationAction.SHUFFLE,
                MediaNotificationAction.FAVORITE,
            ),
        )
        assertEquals(
            listOf(MediaNotificationAction.REPEAT),
            PrismMediaNotificationProvider.resolveExtraActions(
                MediaNotificationAction.REPEAT,
                MediaNotificationAction.REPEAT,
            ),
        )
        assertEquals(
            listOf(MediaNotificationAction.FAVORITE),
            PrismMediaNotificationProvider.resolveExtraActions(
                MediaNotificationAction.NONE,
                MediaNotificationAction.FAVORITE,
            ),
        )
        assertTrue(
            PrismMediaNotificationProvider.resolveExtraActions(
                MediaNotificationAction.NONE,
                MediaNotificationAction.NONE,
            ).isEmpty()
        )
    }

    @Test
    fun buildMediaButtonPreferences_default_containsShuffleAndFavoriteInOverflow() {
        val buttons = PrismMediaNotificationProvider.buildMediaButtonPreferences(
            context = stubContext(),
            settings = SettingsState(),
            shuffleEnabled = true,
            repeatMode = Player.REPEAT_MODE_OFF,
            isFavorite = true,
            hasCurrentSong = true,
        )

        assertEquals(2, buttons.size)
        assertEquals(PrismMediaNotificationProvider.COMMAND_TOGGLE_SHUFFLE, buttons[0].sessionCommand?.customAction)
        assertEquals(CommandButton.ICON_SHUFFLE_ON, buttons[0].icon)
        assertEquals("Shuffle on", buttons[0].displayName.toString())
        assertEquals(PrismMediaNotificationProvider.COMMAND_TOGGLE_FAVORITE, buttons[1].sessionCommand?.customAction)
        assertEquals(CommandButton.ICON_HEART_FILLED, buttons[1].icon)
        assertEquals("Remove from favorites", buttons[1].displayName.toString())
    }

    @Test
    fun buildMediaButtonPreferences_withSeekButtons_usesBackAndForwardSlots() {
        val buttons = PrismMediaNotificationProvider.buildMediaButtonPreferences(
            context = stubContext(),
            settings = SettingsState(
                mediaNotifUseSeekButtons = true,
                seekIncrementSeconds = 15,
                mediaNotifPrimaryExtra = MediaNotificationAction.REPEAT,
                mediaNotifSecondaryExtra = MediaNotificationAction.NONE,
            ),
            shuffleEnabled = false,
            repeatMode = Player.REPEAT_MODE_ONE,
            isFavorite = false,
            hasCurrentSong = true,
        )

        assertEquals(3, buttons.size)
        assertEquals(Player.COMMAND_SEEK_BACK, buttons[0].playerCommand)
        assertEquals(CommandButton.ICON_SKIP_BACK_15, buttons[0].icon)
        assertEquals("Rewind 15s", buttons[0].displayName.toString())
        assertEquals(Player.COMMAND_SEEK_FORWARD, buttons[1].playerCommand)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_15, buttons[1].icon)
        assertEquals("Forward 15s", buttons[1].displayName.toString())
        assertEquals(PrismMediaNotificationProvider.COMMAND_CYCLE_REPEAT, buttons[2].sessionCommand?.customAction)
        assertEquals(CommandButton.ICON_REPEAT_ONE, buttons[2].icon)
        assertEquals("Repeat one", buttons[2].displayName.toString())
    }

    @Test
    fun shouldUseCustomNotification_requiresEnabledAndPermission() {
        org.junit.Assert.assertFalse(
            PrismMediaNotificationProvider.shouldUseCustomNotification(
                customEnabled = false,
                hasNotificationPermission = true,
            )
        )
        org.junit.Assert.assertFalse(
            PrismMediaNotificationProvider.shouldUseCustomNotification(
                customEnabled = true,
                hasNotificationPermission = false,
            )
        )
        org.junit.Assert.assertTrue(
            PrismMediaNotificationProvider.shouldUseCustomNotification(
                customEnabled = true,
                hasNotificationPermission = true,
            )
        )
    }
}
