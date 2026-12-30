package com.example.prism.ui.lockscreen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.R
import com.example.prism.core.util.formatTime
import com.example.prism.core.util.resolveArtistName
import com.example.prism.data.entity.Song
import com.example.prism.player.ProgressState
import com.example.prism.ui.components.CompactProgressSlider
import com.example.prism.ui.components.SongArtwork
import com.example.prism.ui.theme.PrismTheme

internal fun shouldFinishLockScreen(song: Song?, lockScreenEnabled: Boolean): Boolean =
    song == null || !lockScreenEnabled

internal fun formatLockScreenSubtitle(
    artist: String,
    album: String,
    unknownArtist: String,
): String {
    val resolvedArtist = resolveArtistName(artist, unknownArtist)
    val cleanAlbum = album.trim()
    return if (cleanAlbum.isNotEmpty()) "$resolvedArtist · $cleanAlbum" else resolvedArtist
}

@Composable
fun LockScreenSessionScreen(
    song: Song,
    isPlaying: Boolean,
    progressState: ProgressState,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PrismTheme.colors
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val unknownArtist = stringResource(R.string.unknown_artist)
    val subtitle = remember(song.artist, song.album, unknownArtist) {
        formatLockScreenSubtitle(song.artist, song.album, unknownArtist)
    }

    val sliderColors = SliderDefaults.colors(
        thumbColor = colors.accentSoft,
        activeTrackColor = colors.accent,
        inactiveTrackColor = colors.trackBg,
    )

    Surface(
        modifier = modifier.fillMaxSize(),
        color = colors.bgDarkest,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ── Header ─────────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.lock_screen_session_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentSoft,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.lock_screen_close),
                        tint = colors.textSecondary,
                    )
                }
            }

            // ── Artwork & Metadata ─────────────────────────────────────────
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SongArtwork(
                    song = song,
                    contentDescription = stringResource(R.string.cd_album_art),
                    size = 512,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .sizeIn(maxWidth = 280.dp, maxHeight = 280.dp)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.surface2),
                )

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = song.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // ── Progress, Transport & Actions ──────────────────────────────
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val duration = progressState.duration.coerceAtLeast(1L)
                val liveFraction = (progressState.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                val displayFraction = if (isDraggingSlider) dragFraction else liveFraction
                val displayPositionMs = (displayFraction * duration).toLong()

                Column(modifier = Modifier.fillMaxWidth()) {
                    CompactProgressSlider(
                        value = displayFraction,
                        onValueChange = { value ->
                            isDraggingSlider = true
                            dragFraction = value
                        },
                        onValueChangeFinished = {
                            val targetMs = (dragFraction * duration).toLong()
                            isDraggingSlider = false
                            onSeek(targetMs)
                        },
                        thumbColor = colors.accentSoft,
                        colors = sliderColors,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatTime(displayPositionMs),
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = formatTime(progressState.duration.coerceAtLeast(0L)),
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = stringResource(R.string.cd_favorite),
                            tint = if (isFavorite) colors.favoriteColor else colors.textSecondary,
                        )
                    }
                    IconButton(onClick = onPrevious) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = stringResource(R.string.cd_previous),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause),
                            tint = Color.White,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    IconButton(onClick = onNext) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.cd_next),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(onClick = onOpenEqualizer) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.overlay_open_eq),
                            tint = colors.textSecondary,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onClose,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.lock_screen_close),
                            color = colors.textPrimary,
                        )
                    }
                    Button(
                        onClick = onOpenApp,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.settings_open_app),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
