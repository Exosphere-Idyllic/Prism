package com.example.prism.ui.lockscreen

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.prism.MainActivity
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.PlaybackManager
import com.example.prism.player.notification.IndependentNotificationManager
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.compose.KoinContext

/**
 * Optional full-screen session controller shown over the keyguard without unlocking the device.
 *
 * Reuses the singleton Koin-managed [PlaybackManager] and [PlaylistRepository] (same pattern as
 * [com.example.prism.ui.floating.BubbleActivity]) without duplicating `MediaSession` state.
 * Uses `setShowWhenLocked` / `setTurnScreenOn` on API 27+ with window-flag fallback on API 24–26.
 * Intentionally does NOT set `FLAG_KEEP_SCREEN_ON` so the device respects normal screen timeout.
 */
class LockScreenSessionActivity : ComponentActivity() {

    private val playbackManager: PlaybackManager by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val settingsPreferences: SettingsPreferences by inject()
    private val dispatchers: DispatcherProvider by inject()

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, LockScreenSessionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockScreenWindow()
        enableEdgeToEdge()
        setContent {
            KoinContext {
                val settings by settingsPreferences.settingsFlow.collectAsStateWithLifecycle(
                    initialValue = SettingsState()
                )
                val useDarkTheme = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                val song by playbackManager.currentSong.collectAsStateWithLifecycle()
                val isPlaying by playbackManager.isPlayingState.collectAsStateWithLifecycle()
                val progress by playbackManager.progressState.collectAsStateWithLifecycle()
                val favoriteIds by playlistRepository.getFavoriteSongIds()
                    .collectAsStateWithLifecycle(initialValue = emptySet())
                val scope = rememberCoroutineScope()

                LaunchedEffect(song, settings.lockScreenSessionEnabled) {
                    if (shouldFinishLockScreen(song, settings.lockScreenSessionEnabled)) {
                        finish()
                    }
                }

                PrismTheme(
                    themeMode = settings.themeMode,
                    dynamicColor = settings.dynamicColorEnabled,
                    accentPreset = settings.accentPreset,
                    darkTheme = useDarkTheme,
                ) {
                    val activeSong = song ?: return@PrismTheme
                    LockScreenSessionScreen(
                        song = activeSong,
                        isPlaying = isPlaying,
                        progressState = progress,
                        isFavorite = activeSong.id in favoriteIds,
                        onTogglePlayPause = { playbackManager.togglePlayPause() },
                        onPrevious = { playbackManager.previous() },
                        onNext = { playbackManager.next() },
                        onSeek = { positionMs -> playbackManager.seekTo(positionMs) },
                        onToggleFavorite = {
                            scope.launch(dispatchers.io) {
                                playlistRepository.toggleFavorite(activeSong)
                            }
                        },
                        onOpenEqualizer = {
                            openMainActivityAfterKeyguard(target = IndependentNotificationManager.NAV_TARGET_EQUALIZER)
                        },
                        onOpenApp = { openMainActivityAfterKeyguard(target = null) },
                        onClose = { finish() },
                    )
                }
            }
        }
    }

    /**
     * Requests keyguard dismissal only after an explicit user tap on "Open app" / "EQ" so
     * MainActivity is not launched invisibly behind a locked screen. `FLAG_KEEP_SCREEN_ON` is
     * intentionally omitted to respect the device's normal screen timeout and save battery.
     */
    private fun openMainActivityAfterKeyguard(target: String?) {
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && keyguardManager?.isKeyguardLocked == true) {
            keyguardManager.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        launchMainActivity(target)
                    }
                    // On cancel/error, stay on the lock screen session controls without navigating.
                },
            )
        } else {
            // API 24–25 lacks requestDismissKeyguard; fall back to launching MainActivity directly.
            launchMainActivity(target)
        }
    }

    private fun launchMainActivity(target: String?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (target != null) {
                putExtra(IndependentNotificationManager.EXTRA_NAV_TARGET, target)
            }
        }
        startActivity(intent)
        finish()
    }

    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
    }
}
