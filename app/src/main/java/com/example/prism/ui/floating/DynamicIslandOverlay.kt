package com.example.prism.ui.floating

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.R
import com.example.prism.core.util.formatTime
import com.example.prism.data.entity.Song
import com.example.prism.player.ProgressState
import com.example.prism.ui.components.SongArtwork
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.delay

internal const val AUTO_COLLAPSE_DELAY_MS = 5_000L

internal fun shouldScheduleAutoCollapse(
    expanded: Boolean,
    autoCollapseEnabled: Boolean,
    isInteracting: Boolean,
): Boolean = expanded && autoCollapseEnabled && !isInteracting

@Composable
fun DynamicIslandOverlay(
    song: Song?,
    isPlaying: Boolean,
    progressState: ProgressState,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
    onDrag: (dx: Float, dy: Float) -> Unit,
    modifier: Modifier = Modifier,
    autoCollapseEnabled: Boolean = true,
    onSeek: (Long) -> Unit = {},
    onOpenEqualizer: () -> Unit = onOpenApp,
) {
    val colors = PrismTheme.colors
    var expanded by remember { mutableStateOf(false) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var isDraggingPill by remember { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }

    LaunchedEffect(expanded) {
        if (!expanded) isDraggingSlider = false
    }

    LaunchedEffect(expanded, autoCollapseEnabled, interactionNonce, isDraggingPill, isDraggingSlider) {
        if (shouldScheduleAutoCollapse(expanded, autoCollapseEnabled, isDraggingPill || isDraggingSlider)) {
            delay(AUTO_COLLAPSE_DELAY_MS)
            expanded = false
        }
    }

    val bumpInteraction = { interactionNonce += 1 }

    Surface(
        modifier = modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        isDraggingPill = true
                        bumpInteraction()
                    },
                    onDragEnd = {
                        isDraggingPill = false
                        bumpInteraction()
                    },
                    onDragCancel = {
                        isDraggingPill = false
                        bumpInteraction()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        bumpInteraction()
                        onDrag(dragAmount.x, dragAmount.y)
                    },
                )
            }
            .border(
                width = 1.dp,
                color = colors.accent.copy(alpha = 0.25f),
                shape = RoundedCornerShape(if (expanded) 24.dp else 28.dp),
            ),
        shape = RoundedCornerShape(if (expanded) 24.dp else 28.dp),
        color = colors.surface.copy(alpha = 0.96f),
        contentColor = colors.textPrimary,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
    ) {
        if (!expanded) {
            CollapsedPill(
                song = song,
                isPlaying = isPlaying,
                onExpand = {
                    expanded = true
                    bumpInteraction()
                },
            )
        } else {
            ExpandedIsland(
                song = song,
                isPlaying = isPlaying,
                progressState = progressState,
                isFavorite = isFavorite,
                onCollapse = { expanded = false },
                onInteraction = bumpInteraction,
                onSliderDraggingChanged = { isDraggingSlider = it },
                onTogglePlayPause = {
                    bumpInteraction()
                    onTogglePlayPause()
                },
                onNext = {
                    bumpInteraction()
                    onNext()
                },
                onPrevious = {
                    bumpInteraction()
                    onPrevious()
                },
                onSeek = { pos ->
                    bumpInteraction()
                    onSeek(pos)
                },
                onToggleFavorite = {
                    bumpInteraction()
                    onToggleFavorite()
                },
                onOpenEqualizer = {
                    expanded = false
                    onOpenEqualizer()
                },
                onOpenApp = onOpenApp,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun CollapsedPill(
    song: Song?,
    isPlaying: Boolean,
    onExpand: () -> Unit,
) {
    val colors = PrismTheme.colors
    Row(
        modifier = Modifier
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .widthIn(min = 148.dp, max = 230.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SongArtwork(
            song = song,
            contentDescription = song?.title ?: stringResource(R.string.cd_album_art),
            size = 192,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(colors.surface2),
        )
        Text(
            text = song?.title ?: stringResource(R.string.app_name),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Default.GraphicEq,
            contentDescription = null,
            tint = if (isPlaying) colors.accentSoft else colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedIsland(
    song: Song?,
    isPlaying: Boolean,
    progressState: ProgressState,
    isFavorite: Boolean,
    onCollapse: () -> Unit,
    onInteraction: () -> Unit,
    onSliderDraggingChanged: (Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = PrismTheme.colors
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .width(308.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCollapse),
        ) {
            SongArtwork(
                song = song,
                contentDescription = song?.title ?: stringResource(R.string.cd_album_art),
                size = 192,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface2)
                    .clickable(onClick = onOpenApp),
            )
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenApp),
            ) {
                Text(
                    text = song?.title ?: stringResource(R.string.overlay_no_playback),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song?.artist ?: stringResource(R.string.app_name),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = stringResource(R.string.cd_favorite),
                    tint = if (isFavorite) colors.favoriteColor else colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.overlay_close),
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        val duration = progressState.duration.coerceAtLeast(1L)
        val liveFraction = (progressState.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        val displayFraction = if (isDraggingSlider) dragFraction else liveFraction
        val displayPositionMs = (displayFraction * duration).toLong()

        val sliderColors = SliderDefaults.colors(
            thumbColor = colors.accentSoft,
            activeTrackColor = colors.accent,
            inactiveTrackColor = colors.trackBg,
        )

        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact scrubber overrides material3:1.4.0 expressive SliderTokens defaults
            // (16.dp track, 44.dp handle, 4.dp stop indicator, 6.dp gap) which visually overpower
            // the 308.dp floating pill. Standard M3 touch target height is preserved (no .height(24.dp)).
            Slider(
                value = displayFraction,
                onValueChange = { value ->
                    onInteraction()
                    onSliderDraggingChanged(true)
                    isDraggingSlider = true
                    dragFraction = value
                },
                onValueChangeFinished = {
                    onInteraction()
                    onSliderDraggingChanged(false)
                    val targetMs = (dragFraction * duration).toLong()
                    isDraggingSlider = false
                    onSeek(targetMs)
                },
                colors = sliderColors,
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(colors.accentSoft),
                    )
                },
                track = { sliderState ->
                    SliderDefaults.Track(
                        sliderState = sliderState,
                        modifier = Modifier.height(4.dp),
                        colors = sliderColors,
                        drawStopIndicator = null,
                        thumbTrackGapSize = 0.dp,
                        trackInsideCornerSize = 0.dp,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatTime(displayPositionMs),
                    fontSize = 10.sp,
                    color = colors.textSecondary,
                )
                Text(
                    text = formatTime(progressState.duration.coerceAtLeast(0L)),
                    fontSize = 10.sp,
                    color = colors.textSecondary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onOpenEqualizer, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = stringResource(R.string.overlay_open_eq),
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onPrevious) {
                Icon(
                    imageVector = Icons.Default.SkipPrevious,
                    contentDescription = stringResource(R.string.cd_previous),
                    tint = colors.textPrimary,
                )
            }
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = stringResource(
                        if (isPlaying) R.string.overlay_pause else R.string.overlay_play
                    ),
                    tint = Color.White,
                )
            }
            IconButton(onClick = onNext) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = stringResource(R.string.cd_next),
                    tint = colors.textPrimary,
                )
            }
        }
    }
}
