package com.example.prism.ui.floating

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.example.prism.MainActivity
import com.example.prism.R
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.core.util.formatTime
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.PlaybackManager
import com.example.prism.player.notification.NotificationConstants
import com.example.prism.ui.components.SongArtwork
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.compose.KoinContext

/**
 * Compact optional mini-player Activity. Not presented as a system conversation bubble.
 * Shares the same Koin-managed [PlaybackManager] state without duplicating [androidx.media3.session.MediaSession].
 */
class BubbleActivity : ComponentActivity() {

    private val playbackManager: PlaybackManager by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val settingsPreferences: SettingsPreferences by inject()
    private val dispatchers: DispatcherProvider by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                PrismTheme(
                    themeMode = settings.themeMode,
                    dynamicColor = settings.dynamicColorEnabled,
                    accentPreset = settings.accentPreset,
                    darkTheme = useDarkTheme,
                ) {
                    val colors = PrismTheme.colors
                    val song by playbackManager.currentSong.collectAsStateWithLifecycle()
                    val isPlaying by playbackManager.isPlayingState.collectAsStateWithLifecycle()
                    val progress by playbackManager.progressState.collectAsStateWithLifecycle()
                    val shuffleEnabled by playbackManager.shuffleModeState.collectAsStateWithLifecycle()
                    val repeatMode by playbackManager.repeatModeState.collectAsStateWithLifecycle()
                    val favoriteIds by playlistRepository.getFavoriteSongIds().collectAsState(initial = emptySet())
                    val isFavorite = song?.id in favoriteIds
                    val scope = rememberCoroutineScope()

                    var isDraggingSlider by remember { mutableStateOf(false) }
                    var dragFraction by remember { mutableFloatStateOf(0f) }

                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = colors.bgDeep,
                        contentColor = colors.textPrimary,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.accentSoft,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row {
                                    IconButton(
                                        onClick = {
                                            val eqIntent = Intent(this@BubbleActivity, MainActivity::class.java).apply {
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                                putExtra(
                                                    NotificationConstants.EXTRA_NAV_TARGET,
                                                    NotificationConstants.NAV_TARGET_EQUALIZER,
                                                )
                                            }
                                            startActivity(eqIntent)
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Tune,
                                            contentDescription = stringResource(R.string.overlay_open_eq),
                                            tint = colors.textSecondary,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val openIntent = Intent(this@BubbleActivity, MainActivity::class.java).apply {
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                            }
                                            startActivity(openIntent)
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = stringResource(R.string.settings_open_app),
                                            tint = colors.textSecondary,
                                        )
                                    }
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                SongArtwork(
                                    song = song,
                                    contentDescription = stringResource(R.string.cd_album_art),
                                    size = 512,
                                    modifier = Modifier
                                        .size(160.dp)
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(colors.surface2),
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = song?.title ?: stringResource(R.string.no_song_playing),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = song?.artist ?: stringResource(R.string.unknown_artist),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = colors.textSecondary,
                                )
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val duration = progress.duration.coerceAtLeast(1L)
                                val liveFraction = (progress.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                                val displayFraction = if (isDraggingSlider) dragFraction else liveFraction
                                val displayPositionMs = (displayFraction * duration).toLong()

                                Slider(
                                    value = displayFraction,
                                    onValueChange = { value ->
                                        isDraggingSlider = true
                                        dragFraction = value
                                    },
                                    onValueChangeFinished = {
                                        val targetMs = (dragFraction * duration).toLong()
                                        isDraggingSlider = false
                                        playbackManager.seekTo(targetMs)
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.accentSoft,
                                        activeTrackColor = colors.accent,
                                        inactiveTrackColor = colors.trackBg,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = formatTime(displayPositionMs),
                                        fontSize = 11.sp,
                                        color = colors.textSecondary,
                                    )
                                    Text(
                                        text = formatTime(progress.duration.coerceAtLeast(0L)),
                                        fontSize = 11.sp,
                                        color = colors.textSecondary,
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(onClick = { playbackManager.toggleShuffle() }) {
                                        Icon(
                                            imageVector = Icons.Default.Shuffle,
                                            contentDescription = stringResource(R.string.cd_shuffle),
                                            tint = if (shuffleEnabled) colors.accentSoft else colors.textSecondary,
                                        )
                                    }
                                    IconButton(onClick = { playbackManager.previous() }) {
                                        Icon(
                                            imageVector = Icons.Default.SkipPrevious,
                                            contentDescription = stringResource(R.string.cd_previous),
                                            tint = colors.textPrimary,
                                        )
                                    }
                                    IconButton(
                                        onClick = { playbackManager.togglePlayPause() },
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .background(colors.accent),
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = stringResource(R.string.cd_play_pause),
                                            tint = Color.White,
                                        )
                                    }
                                    IconButton(onClick = { playbackManager.next() }) {
                                        Icon(
                                            imageVector = Icons.Default.SkipNext,
                                            contentDescription = stringResource(R.string.cd_next),
                                            tint = colors.textPrimary,
                                        )
                                    }
                                    val repeatIcon = if (repeatMode == Player.REPEAT_MODE_ONE) {
                                        Icons.Default.RepeatOne
                                    } else {
                                        Icons.Default.Repeat
                                    }
                                    IconButton(onClick = { playbackManager.toggleRepeatMode() }) {
                                        Icon(
                                            imageVector = repeatIcon,
                                            contentDescription = stringResource(R.string.cd_repeat),
                                            tint = if (repeatMode != Player.REPEAT_MODE_OFF) {
                                                colors.accentSoft
                                            } else {
                                                colors.textSecondary
                                            },
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    IconButton(
                                        onClick = {
                                            val current = song ?: return@IconButton
                                            scope.launch(dispatchers.io) {
                                                playlistRepository.toggleFavorite(current)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            contentDescription = stringResource(R.string.cd_favorite),
                                            tint = if (isFavorite) colors.favoriteColor else colors.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
