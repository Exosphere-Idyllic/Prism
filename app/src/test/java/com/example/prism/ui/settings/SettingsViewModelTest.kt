package com.example.prism.ui.settings

import com.example.prism.data.preferences.AccentPreset
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.MediaNotificationAction
import com.example.prism.data.preferences.QuickNotificationBehavior
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.player.floating.FloatingExperienceController
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val settingsFlow = MutableStateFlow(SettingsState())
    private val isVisibleFlow = MutableStateFlow(true)

    private val preferences: SettingsPreferences = mockk(relaxed = true) {
        every { settingsFlow } returns this@SettingsViewModelTest.settingsFlow
    }
    private val floatingController: FloatingExperienceController = mockk(relaxed = true) {
        every { isVisible } returns isVisibleFlow
    }

    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModel = SettingsViewModel(preferences, floatingController)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun setThemeAndAccent_delegateToPreferences() = runTest {
        viewModel.setThemeMode(ThemeMode.SYSTEM)
        viewModel.setDynamicColorEnabled(true)
        viewModel.setAccentPreset(AccentPreset.CYAN)
        viewModel.setQuickControlsNotificationEnabled(false)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { preferences.setThemeMode(ThemeMode.SYSTEM) }
        coVerify(exactly = 1) { preferences.setDynamicColorEnabled(true) }
        coVerify(exactly = 1) { preferences.setAccentPreset(AccentPreset.CYAN) }
        coVerify(exactly = 1) { preferences.setQuickControlsNotificationEnabled(false) }
    }

    @Test
    fun setMediaAndPlaybackSettings_delegateToPreferences() = runTest {
        viewModel.setQuickNotificationBehavior(QuickNotificationBehavior.ONLY_WHILE_PLAYING)
        viewModel.setMediaNotifUseSeekButtons(true)
        viewModel.setAutoShowFloatingOnBackground(true)
        viewModel.setFloatingAutoCollapse(false)
        viewModel.setSeekIncrementSeconds(15)
        viewModel.setPauseOnHeadsetDisconnect(false)
        viewModel.setStopOnTaskRemoved(true)
        viewModel.setRememberPlaybackState(false)
        viewModel.setLockScreenSessionEnabled(false)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { preferences.setQuickNotificationBehavior(QuickNotificationBehavior.ONLY_WHILE_PLAYING) }
        coVerify(exactly = 1) { preferences.setMediaNotifUseSeekButtons(true) }
        coVerify(exactly = 1) { preferences.setAutoShowFloatingOnBackground(true) }
        coVerify(exactly = 1) { preferences.setFloatingAutoCollapse(false) }
        coVerify(exactly = 1) { preferences.setSeekIncrementSeconds(15) }
        coVerify(exactly = 1) { preferences.setPauseOnHeadsetDisconnect(false) }
        coVerify(exactly = 1) { preferences.setStopOnTaskRemoved(true) }
        coVerify(exactly = 1) { preferences.setRememberPlaybackState(false) }
        coVerify(exactly = 1) { preferences.setLockScreenSessionEnabled(false) }
    }

    @Test
    fun setMediaNotifPrimaryExtra_matchingSecondary_clearsSecondary() = runTest {
        settingsFlow.value = SettingsState(
            mediaNotifPrimaryExtra = MediaNotificationAction.SHUFFLE,
            mediaNotifSecondaryExtra = MediaNotificationAction.FAVORITE,
        )
        viewModel.setMediaNotifPrimaryExtra(MediaNotificationAction.FAVORITE)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { preferences.setMediaNotifPrimaryExtra(MediaNotificationAction.FAVORITE) }
        coVerify(exactly = 1) { preferences.setMediaNotifSecondaryExtra(MediaNotificationAction.NONE) }
    }

    @Test
    fun setFloatingModeToBubble_hidesActiveOverlayAndPersists() = runTest {
        viewModel.setFloatingMode(FloatingExperienceMode.BUBBLE)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { preferences.setFloatingMode(FloatingExperienceMode.BUBBLE) }
        verify(exactly = 1) { floatingController.hide() }
    }

    @Test
    fun toggleFloatingPreview_delegatesToController() {
        viewModel.toggleFloatingPreview()
        verify(exactly = 1) { floatingController.toggle() }
    }
}
