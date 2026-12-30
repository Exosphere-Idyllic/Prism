package com.example.prism.data.preferences

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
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
class SettingsPreferencesTest {

    private lateinit var preferences: SettingsPreferences

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        preferences = SettingsPreferences(context)
    }

    @After
    fun tearDown() = runTest {
        preferences.setThemeMode(ThemeMode.DARK)
        preferences.setDynamicColorEnabled(false)
        preferences.setAccentPreset(AccentPreset.INDIGO)
        preferences.setQuickControlsNotificationEnabled(false)
        preferences.setFloatingMode(FloatingExperienceMode.OVERLAY)
        preferences.setQuickNotificationBehavior(QuickNotificationBehavior.ALWAYS_WITH_SESSION)
        preferences.setMediaNotifPrimaryExtra(MediaNotificationAction.SHUFFLE)
        preferences.setMediaNotifSecondaryExtra(MediaNotificationAction.FAVORITE)
        preferences.setMediaNotifUseSeekButtons(false)
        preferences.setAutoShowFloatingOnBackground(false)
        preferences.setFloatingAutoCollapse(true)
        preferences.setSeekIncrementSeconds(SettingsState.DEFAULT_SEEK_INCREMENT_SECONDS)
        preferences.setPauseOnHeadsetDisconnect(true)
        preferences.setStopOnTaskRemoved(false)
        preferences.setRememberPlaybackState(true)
        preferences.setLockScreenSessionEnabled(true)
    }

    @Test
    fun defaultValues_matchExpectedDefaults() = runTest {
        val state = preferences.getSettings()
        assertEquals(ThemeMode.DARK, state.themeMode)
        assertFalse(state.dynamicColorEnabled)
        assertEquals(AccentPreset.INDIGO, state.accentPreset)
        assertFalse(state.quickControlsNotificationEnabled)
        assertEquals(FloatingExperienceMode.OVERLAY, state.floatingMode)
        assertEquals(QuickNotificationBehavior.ALWAYS_WITH_SESSION, state.quickNotificationBehavior)
        assertEquals(MediaNotificationAction.SHUFFLE, state.mediaNotifPrimaryExtra)
        assertEquals(MediaNotificationAction.FAVORITE, state.mediaNotifSecondaryExtra)
        assertFalse(state.mediaNotifUseSeekButtons)
        assertFalse(state.autoShowFloatingOnBackground)
        assertTrue(state.floatingAutoCollapse)
        assertEquals(10, state.seekIncrementSeconds)
        assertTrue(state.pauseOnHeadsetDisconnect)
        assertFalse(state.stopOnTaskRemoved)
        assertTrue(state.rememberPlaybackState)
        assertTrue(state.lockScreenSessionEnabled)
    }

    @Test
    fun themeAndNotificationSettings_persistCorrectly() = runTest {
        preferences.setThemeMode(ThemeMode.LIGHT)
        preferences.setDynamicColorEnabled(true)
        preferences.setAccentPreset(AccentPreset.EMERALD)
        preferences.setQuickControlsNotificationEnabled(true)
        preferences.setFloatingMode(FloatingExperienceMode.BUBBLE)
        preferences.setQuickNotificationBehavior(QuickNotificationBehavior.ONLY_WHILE_PLAYING)
        preferences.setMediaNotifPrimaryExtra(MediaNotificationAction.REPEAT)
        preferences.setMediaNotifSecondaryExtra(MediaNotificationAction.NONE)
        preferences.setMediaNotifUseSeekButtons(true)
        preferences.setAutoShowFloatingOnBackground(true)
        preferences.setFloatingAutoCollapse(false)
        preferences.setSeekIncrementSeconds(30)
        preferences.setPauseOnHeadsetDisconnect(false)
        preferences.setStopOnTaskRemoved(true)
        preferences.setRememberPlaybackState(false)
        preferences.setLockScreenSessionEnabled(false)

        val updated = preferences.getSettings()
        assertEquals(ThemeMode.LIGHT, updated.themeMode)
        assertTrue(updated.dynamicColorEnabled)
        assertEquals(AccentPreset.EMERALD, updated.accentPreset)
        assertTrue(updated.quickControlsNotificationEnabled)
        assertEquals(FloatingExperienceMode.BUBBLE, updated.floatingMode)
        assertEquals(QuickNotificationBehavior.ONLY_WHILE_PLAYING, updated.quickNotificationBehavior)
        assertEquals(MediaNotificationAction.REPEAT, updated.mediaNotifPrimaryExtra)
        assertEquals(MediaNotificationAction.NONE, updated.mediaNotifSecondaryExtra)
        assertTrue(updated.mediaNotifUseSeekButtons)
        assertTrue(updated.autoShowFloatingOnBackground)
        assertFalse(updated.floatingAutoCollapse)
        assertEquals(30, updated.seekIncrementSeconds)
        assertFalse(updated.pauseOnHeadsetDisconnect)
        assertTrue(updated.stopOnTaskRemoved)
        assertFalse(updated.rememberPlaybackState)
        assertFalse(updated.lockScreenSessionEnabled)
    }

    @Test
    fun setSeekIncrementSeconds_normalizesInvalidValues() = runTest {
        preferences.setSeekIncrementSeconds(99)
        assertEquals(SettingsState.DEFAULT_SEEK_INCREMENT_SECONDS, preferences.getSettings().seekIncrementSeconds)
    }

    @Test
    fun singleNotificationMigration_disablesLegacyTrueOnceAndRespectsFlag() = runTest {
        val migration = createSingleNotificationMigration()
        val legacyPrefs = androidx.datastore.preferences.core.preferencesOf(
            QUICK_CONTROLS_NOTIF_KEY to true,
        )
        assertTrue(migration.shouldMigrate(legacyPrefs))

        val migrated = migration.migrate(legacyPrefs)
        assertEquals(false, migrated[QUICK_CONTROLS_NOTIF_KEY])
        assertEquals(true, migrated[SINGLE_NOTIFICATION_MIGRATED_KEY])
        assertFalse(migration.shouldMigrate(migrated))

        val optedBackIn = migrated.toMutablePreferences().apply {
            this[QUICK_CONTROLS_NOTIF_KEY] = true
        }
        assertFalse(migration.shouldMigrate(optedBackIn))
    }
}
