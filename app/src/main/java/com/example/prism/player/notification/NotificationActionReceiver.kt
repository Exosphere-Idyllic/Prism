package com.example.prism.player.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.PlaybackManager
import com.example.prism.player.floating.FloatingExperienceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class NotificationActionReceiver : BroadcastReceiver(), KoinComponent {

    companion object {
        const val ACTION_TOGGLE_PILL = "com.example.prism.ACTION_TOGGLE_PILL"
        const val ACTION_TOGGLE_FAVORITE = "com.example.prism.ACTION_TOGGLE_FAVORITE"
        const val ACTION_NEXT_SONG = "com.example.prism.ACTION_NEXT_SONG"
    }

    private val playbackManager: PlaybackManager by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val floatingController: FloatingExperienceController by inject()
    private val settingsPreferences: SettingsPreferences by inject()
    private val appScope: CoroutineScope by inject()
    private val dispatchers: DispatcherProvider by inject()

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TOGGLE_PILL -> {
                val pendingResult = goAsync()
                appScope.launch(dispatchers.main) {
                    try {
                        val settings = settingsPreferences.getSettings()
                        when (settings.floatingMode) {
                            FloatingExperienceMode.OVERLAY -> floatingController.toggle()
                            FloatingExperienceMode.BUBBLE -> floatingController.showCompactWindow()
                            FloatingExperienceMode.OFF -> Unit
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            ACTION_NEXT_SONG -> playbackManager.next()
            ACTION_TOGGLE_FAVORITE -> {
                val song = playbackManager.currentSong.value ?: return
                val pendingResult = goAsync()
                appScope.launch(dispatchers.io) {
                    try {
                        playlistRepository.toggleFavorite(song)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
