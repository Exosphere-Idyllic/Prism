package com.example.prism.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.tooling.preview.Preview
import com.example.prism.R
import com.example.prism.data.entity.Song
import com.example.prism.player.ProgressState
import com.example.prism.ui.theme.*
import kotlinx.coroutines.flow.StateFlow

@Composable
fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    progressStateFlow: StateFlow<ProgressState>,
    onPlayPauseToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Collect the StateFlow as Compose state so the ProgressTracker's subscriptionCount
    // goes above zero and it starts polling. Reading `.value` directly in `drawBehind`
    // (without subscribing) caused subscriptionCount == 0 → no polling → frozen bar.
    val progress by progressStateFlow.collectAsStateWithLifecycle()
    MiniPlayer(
        song = song,
        isPlaying = isPlaying,
        progressFraction = {
            if (progress.duration > 0L) {
                (progress.currentPosition.toFloat() / progress.duration.toFloat()).coerceIn(0f, 1f)
            } else 0f
        },
        onPlayPauseToggle = onPlayPauseToggle,
        onOpenPlayer = onOpenPlayer,
        modifier = modifier,
    )
}

@Composable
fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    progressFraction: () -> Float,
    onPlayPauseToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnOpenPlayer by rememberUpdatedState(onOpenPlayer)
    val currentOnPlayPauseToggle by rememberUpdatedState(onPlayPauseToggle)

    Card(
        onClick = currentOnOpenPlayer,
        modifier = modifier
            .fillMaxWidth()
            .shadow(20.dp, RoundedCornerShape(20.dp)),
        colors = CardDefaults.cardColors(containerColor = AppSurface),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column {
            // Thin progress indicator at the very top of the card (draw phase only)
            MiniPlayerProgressBar(progressFraction = progressFraction)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Artwork
                SongArtwork(
                    song = song,
                    contentDescription = stringResource(R.string.cd_mini_player_art),
                    size = 160,
                    crossfade = false,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppTrackOverlay)
                )

                Spacer(modifier = Modifier.width(12.dp))

                // Title & artist
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = AppTextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = song.artist,
                        color = AppTextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Play / Pause button with tactile ripple
                GradientPlayPauseButton(
                    isPlaying = isPlaying,
                    contentDescription = stringResource(R.string.cd_play_pause),
                    onClick = currentOnPlayPauseToggle,
                    buttonSize = 40.dp,
                    iconSize = 22.dp,
                )
            }
        }
    }
}

@Composable
fun MiniPlayerProgressBar(
    progressFraction: () -> Float,
    modifier: Modifier = Modifier,
) {
    val progressBrush = remember {
        Brush.horizontalGradient(listOf(AppAccentSoft, AppAccent))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp)
            .drawBehind {
                // Track
                drawRect(color = AppTrackOverlay)
                val fraction = progressFraction().coerceIn(0f, 1f)
                // Filled portion
                drawRect(
                    brush = progressBrush,
                    size = androidx.compose.ui.geometry.Size(size.width * fraction, size.height)
                )
            }
    )
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F)
@Composable
private fun MiniPlayerPreview() {
    PrismTheme {
        MiniPlayer(
            song = Song(
                id = "preview_mini",
                title = "Instant Crush",
                artist = "Daft Punk feat. Julian Casablancas",
                album = "Random Access Memories",
                albumId = 2L,
                mediaUri = "",
                artworkUri = "",
                duration = 337_000L,
                dateModified = 0L,
            ),
            isPlaying = true,
            progressFraction = { 0.42f },
            onPlayPauseToggle = {},
            onOpenPlayer = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
