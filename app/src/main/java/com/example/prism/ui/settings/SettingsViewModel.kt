package com.example.prism.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.prism.data.preferences.AccentPreset
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.MediaNotificationAction
import com.example.prism.data.preferences.QuickNotificationBehavior
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.player.floating.FloatingExperienceController
import com.example.prism.player.floating.OverlayPermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsPreferences: SettingsPreferences,
    private val floatingController: FloatingExperienceController,
) : ViewModel() {

    val settingsState: StateFlow<SettingsState> = settingsPreferences.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = SettingsState(),
        )

    val isFloatingVisible: StateFlow<Boolean> = floatingController.isVisible

    private val _hasOverlayPermission = MutableStateFlow(false)
    val hasOverlayPermission: StateFlow<Boolean> = _hasOverlayPermission.asStateFlow()

    private val _hasNotificationPermission = MutableStateFlow(true)
    val hasNotificationPermission: StateFlow<Boolean> = _hasNotificationPermission.asStateFlow()

    fun refreshPermissions(context: Context) {
        _hasOverlayPermission.value = OverlayPermissionHelper.canDrawOverlays(context)
        _hasNotificationPermission.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsPreferences.setThemeMode(mode)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setDynamicColorEnabled(enabled)
        }
    }

    fun setAccentPreset(preset: AccentPreset) {
        viewModelScope.launch {
            settingsPreferences.setAccentPreset(preset)
        }
    }

    fun setQuickControlsNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setQuickControlsNotificationEnabled(enabled)
        }
    }

    fun setQuickNotificationBehavior(behavior: QuickNotificationBehavior) {
        viewModelScope.launch {
            settingsPreferences.setQuickNotificationBehavior(behavior)
        }
    }

    fun setMediaNotifPrimaryExtra(action: MediaNotificationAction) {
        viewModelScope.launch {
            val currentSecondary = settingsState.value.mediaNotifSecondaryExtra
            settingsPreferences.setMediaNotifPrimaryExtra(action)
            if (action != MediaNotificationAction.NONE && action == currentSecondary) {
                settingsPreferences.setMediaNotifSecondaryExtra(MediaNotificationAction.NONE)
            }
        }
    }

    fun setMediaNotifSecondaryExtra(action: MediaNotificationAction) {
        viewModelScope.launch {
            val currentPrimary = settingsState.value.mediaNotifPrimaryExtra
            settingsPreferences.setMediaNotifSecondaryExtra(action)
            if (action != MediaNotificationAction.NONE && action == currentPrimary) {
                settingsPreferences.setMediaNotifPrimaryExtra(MediaNotificationAction.NONE)
            }
        }
    }

    fun setMediaNotifUseSeekButtons(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setMediaNotifUseSeekButtons(enabled)
        }
    }

    fun setFloatingMode(mode: FloatingExperienceMode) {
        viewModelScope.launch {
            settingsPreferences.setFloatingMode(mode)
            if (mode != FloatingExperienceMode.OVERLAY && floatingController.isVisible.value) {
                floatingController.hide()
            }
        }
    }

    fun setAutoShowFloatingOnBackground(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setAutoShowFloatingOnBackground(enabled)
        }
    }

    fun setFloatingAutoCollapse(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setFloatingAutoCollapse(enabled)
        }
    }

    fun setSeekIncrementSeconds(seconds: Int) {
        viewModelScope.launch {
            settingsPreferences.setSeekIncrementSeconds(seconds)
        }
    }

    fun setPauseOnHeadsetDisconnect(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setPauseOnHeadsetDisconnect(enabled)
        }
    }

    fun setStopOnTaskRemoved(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setStopOnTaskRemoved(enabled)
        }
    }

    fun setRememberPlaybackState(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setRememberPlaybackState(enabled)
        }
    }

    fun setLockScreenSessionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setLockScreenSessionEnabled(enabled)
        }
    }

    fun toggleFloatingPreview() {
        floatingController.toggle()
    }
}
