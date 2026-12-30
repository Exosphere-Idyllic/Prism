package com.example.prism.data.preferences

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.io.IOException

internal val QUICK_CONTROLS_NOTIF_KEY = booleanPreferencesKey("quick_controls_notification_enabled")
internal val SINGLE_NOTIFICATION_MIGRATED_KEY = booleanPreferencesKey("single_notification_migrated")

internal fun createSingleNotificationMigration(): DataMigration<Preferences> =
    object : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences): Boolean {
            return currentData[SINGLE_NOTIFICATION_MIGRATED_KEY] != true
        }

        override suspend fun migrate(currentData: Preferences): Preferences {
            return currentData.toMutablePreferences().apply {
                this[QUICK_CONTROLS_NOTIF_KEY] = false
                this[SINGLE_NOTIFICATION_MIGRATED_KEY] = true
            }
        }

        override suspend fun cleanUp() = Unit
    }

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings_preferences",
    produceMigrations = { listOf(createSingleNotificationMigration()) },
)

enum class ThemeMode {
    DARK,
    LIGHT,
    SYSTEM,
}

enum class AccentPreset {
    INDIGO,
    CYAN,
    EMERALD,
    ROSE,
    AMBER,
}

enum class FloatingExperienceMode {
    OVERLAY,
    BUBBLE,
    OFF,
}

enum class MediaNotificationAction {
    FAVORITE,
    SHUFFLE,
    REPEAT,
    NONE,
}

enum class QuickNotificationBehavior {
    ALWAYS_WITH_SESSION,
    ONLY_WHILE_PLAYING,
}

data class SettingsState(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    val accentPreset: AccentPreset = AccentPreset.INDIGO,
    val quickControlsNotificationEnabled: Boolean = false,
    val floatingMode: FloatingExperienceMode = FloatingExperienceMode.OVERLAY,
    // Notifications & Media3 Controls
    val quickNotificationBehavior: QuickNotificationBehavior = QuickNotificationBehavior.ALWAYS_WITH_SESSION,
    val mediaNotifPrimaryExtra: MediaNotificationAction = MediaNotificationAction.SHUFFLE,
    val mediaNotifSecondaryExtra: MediaNotificationAction = MediaNotificationAction.FAVORITE,
    val mediaNotifUseSeekButtons: Boolean = false,
    // Floating Experience
    val autoShowFloatingOnBackground: Boolean = false,
    val floatingAutoCollapse: Boolean = true,
    // Audio, Bluetooth & Playback
    val seekIncrementSeconds: Int = DEFAULT_SEEK_INCREMENT_SECONDS,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val stopOnTaskRemoved: Boolean = false,
    val rememberPlaybackState: Boolean = true,
    val lockScreenSessionEnabled: Boolean = true,
) {
    companion object {
        const val DEFAULT_SEEK_INCREMENT_SECONDS = 10
        val ALLOWED_SEEK_INCREMENTS = listOf(5, 10, 15, 30)

        fun normalizeSeekIncrement(seconds: Int): Int =
            if (seconds in ALLOWED_SEEK_INCREMENTS) seconds else DEFAULT_SEEK_INCREMENT_SECONDS
    }
}

class SettingsPreferences(private val context: Context) {

    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val dynamicColorKey = booleanPreferencesKey("dynamic_color_enabled")
    private val accentPresetKey = stringPreferencesKey("accent_preset")
    private val floatingModeKey = stringPreferencesKey("floating_mode")

    private val quickNotifBehaviorKey = stringPreferencesKey("quick_notification_behavior")
    private val mediaNotifPrimaryExtraKey = stringPreferencesKey("media_notif_primary_extra")
    private val mediaNotifSecondaryExtraKey = stringPreferencesKey("media_notif_secondary_extra")
    private val mediaNotifUseSeekButtonsKey = booleanPreferencesKey("media_notif_use_seek_buttons")

    private val autoShowFloatingOnBackgroundKey = booleanPreferencesKey("auto_show_floating_on_background")
    private val floatingAutoCollapseKey = booleanPreferencesKey("floating_auto_collapse")

    private val seekIncrementSecondsKey = intPreferencesKey("seek_increment_seconds")
    private val pauseOnHeadsetDisconnectKey = booleanPreferencesKey("pause_on_headset_disconnect")
    private val stopOnTaskRemovedKey = booleanPreferencesKey("stop_on_task_removed")
    private val rememberPlaybackStateKey = booleanPreferencesKey("remember_playback_state")
    private val lockScreenSessionEnabledKey = booleanPreferencesKey("lock_screen_session_enabled")

    val settingsFlow: Flow<SettingsState> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                Timber.e(exception, "Error reading settings preferences from DataStore")
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            SettingsState(
                themeMode = prefs[themeModeKey]?.let { raw ->
                    ThemeMode.entries.firstOrNull { it.name == raw }
                } ?: ThemeMode.DARK,
                dynamicColorEnabled = prefs[dynamicColorKey] ?: false,
                accentPreset = prefs[accentPresetKey]?.let { raw ->
                    AccentPreset.entries.firstOrNull { it.name == raw }
                } ?: AccentPreset.INDIGO,
                quickControlsNotificationEnabled = prefs[QUICK_CONTROLS_NOTIF_KEY] ?: false,
                floatingMode = prefs[floatingModeKey]?.let { raw ->
                    FloatingExperienceMode.entries.firstOrNull { it.name == raw }
                } ?: FloatingExperienceMode.OVERLAY,
                quickNotificationBehavior = prefs[quickNotifBehaviorKey]?.let { raw ->
                    QuickNotificationBehavior.entries.firstOrNull { it.name == raw }
                } ?: QuickNotificationBehavior.ALWAYS_WITH_SESSION,
                mediaNotifPrimaryExtra = prefs[mediaNotifPrimaryExtraKey]?.let { raw ->
                    MediaNotificationAction.entries.firstOrNull { it.name == raw }
                } ?: MediaNotificationAction.SHUFFLE,
                mediaNotifSecondaryExtra = prefs[mediaNotifSecondaryExtraKey]?.let { raw ->
                    MediaNotificationAction.entries.firstOrNull { it.name == raw }
                } ?: MediaNotificationAction.FAVORITE,
                mediaNotifUseSeekButtons = prefs[mediaNotifUseSeekButtonsKey] ?: false,
                autoShowFloatingOnBackground = prefs[autoShowFloatingOnBackgroundKey] ?: false,
                floatingAutoCollapse = prefs[floatingAutoCollapseKey] ?: true,
                seekIncrementSeconds = SettingsState.normalizeSeekIncrement(
                    prefs[seekIncrementSecondsKey] ?: SettingsState.DEFAULT_SEEK_INCREMENT_SECONDS
                ),
                pauseOnHeadsetDisconnect = prefs[pauseOnHeadsetDisconnectKey] ?: true,
                stopOnTaskRemoved = prefs[stopOnTaskRemovedKey] ?: false,
                rememberPlaybackState = prefs[rememberPlaybackStateKey] ?: true,
                lockScreenSessionEnabled = prefs[lockScreenSessionEnabledKey] ?: true,
            )
        }
        .distinctUntilChanged()

    suspend fun getSettings(): SettingsState = try {
        settingsFlow.first()
    } catch (_: Exception) {
        SettingsState()
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        editSafely { it[themeModeKey] = mode.name }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        editSafely { it[dynamicColorKey] = enabled }
    }

    suspend fun setAccentPreset(preset: AccentPreset) {
        editSafely { it[accentPresetKey] = preset.name }
    }

    suspend fun setQuickControlsNotificationEnabled(enabled: Boolean) {
        editSafely { it[QUICK_CONTROLS_NOTIF_KEY] = enabled }
    }

    suspend fun setFloatingMode(mode: FloatingExperienceMode) {
        editSafely { it[floatingModeKey] = mode.name }
    }

    suspend fun setQuickNotificationBehavior(behavior: QuickNotificationBehavior) {
        editSafely { it[quickNotifBehaviorKey] = behavior.name }
    }

    suspend fun setMediaNotifPrimaryExtra(action: MediaNotificationAction) {
        editSafely { it[mediaNotifPrimaryExtraKey] = action.name }
    }

    suspend fun setMediaNotifSecondaryExtra(action: MediaNotificationAction) {
        editSafely { it[mediaNotifSecondaryExtraKey] = action.name }
    }

    suspend fun setMediaNotifUseSeekButtons(enabled: Boolean) {
        editSafely { it[mediaNotifUseSeekButtonsKey] = enabled }
    }

    suspend fun setAutoShowFloatingOnBackground(enabled: Boolean) {
        editSafely { it[autoShowFloatingOnBackgroundKey] = enabled }
    }

    suspend fun setFloatingAutoCollapse(enabled: Boolean) {
        editSafely { it[floatingAutoCollapseKey] = enabled }
    }

    suspend fun setSeekIncrementSeconds(seconds: Int) {
        val normalized = SettingsState.normalizeSeekIncrement(seconds)
        editSafely { it[seekIncrementSecondsKey] = normalized }
    }

    suspend fun setPauseOnHeadsetDisconnect(enabled: Boolean) {
        editSafely { it[pauseOnHeadsetDisconnectKey] = enabled }
    }

    suspend fun setStopOnTaskRemoved(enabled: Boolean) {
        editSafely { it[stopOnTaskRemovedKey] = enabled }
    }

    suspend fun setRememberPlaybackState(enabled: Boolean) {
        editSafely { it[rememberPlaybackStateKey] = enabled }
    }

    suspend fun setLockScreenSessionEnabled(enabled: Boolean) {
        editSafely { it[lockScreenSessionEnabledKey] = enabled }
    }

    private suspend fun editSafely(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        try {
            context.settingsDataStore.edit { prefs -> transform(prefs) }
        } catch (e: Exception) {
            Timber.e(e, "Error saving settings preference to DataStore")
        }
    }
}
