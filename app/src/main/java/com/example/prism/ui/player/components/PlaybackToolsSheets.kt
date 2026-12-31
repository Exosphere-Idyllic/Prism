package com.example.prism.ui.player.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.R
import com.example.prism.core.util.formatTime
import com.example.prism.player.ABLoopState
import com.example.prism.player.PlaybackSessionCommands
import com.example.prism.player.SleepTimerState
import com.example.prism.player.SongTechnicalDetails
import com.example.prism.player.VolumeState
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppDeleteTint
import com.example.prism.ui.theme.AppSurface
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppTextPrimary
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.AppTrackBg
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact secondary tools row placed under [PlaybackControls] in `PlayerScreen`.
 */
@Composable
fun PlaybackToolsBar(
    abLoopState: ABLoopState,
    playbackSpeed: Float,
    sleepTimerState: SleepTimerState,
    volumeState: VolumeState,
    hasSong: Boolean,
    onOpenABLoop: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenTimer: () -> Unit,
    onOpenVolume: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val abActive = abLoopState !is ABLoopState.Off
    val abLabel = when (abLoopState) {
        is ABLoopState.PointASet -> "A…"
        is ABLoopState.Active -> "A-B"
        ABLoopState.Off -> stringResource(R.string.tool_ab_loop)
    }
    val speedActive = abs(playbackSpeed - 1.0f) > 0.01f
    val speedLabel = formatSpeed(playbackSpeed)
    val timerActive = sleepTimerState !is SleepTimerState.Off
    val timerLabel = when (sleepTimerState) {
        is SleepTimerState.Countdown -> formatTime(sleepTimerState.remainingMs)
        SleepTimerState.EndOfTrack -> stringResource(R.string.timer_end_short)
        SleepTimerState.Off -> stringResource(R.string.tool_timer)
    }
    val volumeIcon = if (volumeState.isMuted) {
        Icons.AutoMirrored.Filled.VolumeOff
    } else {
        Icons.AutoMirrored.Filled.VolumeUp
    }
    val volumeLabel = "${(volumeState.fraction * 100).roundToInt()}%"

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaybackToolButton(
            icon = Icons.Default.Loop,
            label = abLabel,
            isActive = abActive,
            enabled = hasSong,
            onClick = onOpenABLoop,
            modifier = Modifier.weight(1f),
        )
        PlaybackToolButton(
            icon = Icons.Default.Speed,
            label = speedLabel,
            isActive = speedActive,
            enabled = hasSong,
            onClick = onOpenSpeed,
            modifier = Modifier.weight(1f),
        )
        PlaybackToolButton(
            icon = Icons.Default.Timer,
            label = timerLabel,
            isActive = timerActive,
            enabled = true,
            onClick = onOpenTimer,
            modifier = Modifier.weight(1f),
        )
        PlaybackToolButton(
            icon = volumeIcon,
            label = volumeLabel,
            isActive = volumeState.isMuted,
            enabled = true,
            onClick = onOpenVolume,
            modifier = Modifier.weight(1f),
        )
        PlaybackToolButton(
            icon = Icons.Default.Info,
            label = stringResource(R.string.tool_details),
            isActive = false,
            enabled = hasSong,
            onClick = onOpenDetails,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PlaybackToolButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = when {
        !enabled -> AppTextSecondary.copy(alpha = 0.35f)
        isActive -> AppAccentSoft
        else -> AppTextSecondary
    }
    val bgColor = if (isActive) AppAccentSoft.copy(alpha = 0.16f) else Color.Transparent

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 10.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ABLoopSheet(
    abLoopState: ABLoopState,
    onSetA: () -> Unit,
    onSetB: () -> Unit,
    onAdjustA: (Long) -> Unit,
    onAdjustB: (Long) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = AppTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetHeader(
                title = stringResource(R.string.ab_loop_title),
                onDismiss = onDismiss,
            )

            Text(
                text = when (abLoopState) {
                    ABLoopState.Off -> stringResource(R.string.ab_loop_hint_off)
                    is ABLoopState.PointASet -> stringResource(
                        R.string.ab_loop_hint_point_a,
                        formatTime(abLoopState.startMs),
                    )
                    is ABLoopState.Active -> stringResource(
                        R.string.ab_loop_hint_active,
                        formatTime(abLoopState.startMs),
                        formatTime(abLoopState.endMs),
                    )
                },
                color = AppTextSecondary,
                fontSize = 13.sp,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = onSetA,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (abLoopState !is ABLoopState.Off) AppAccent else AppSurface2,
                        contentColor = AppTextPrimary,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.ab_loop_set_a), fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onSetB,
                    enabled = abLoopState !is ABLoopState.Off,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (abLoopState is ABLoopState.Active) AppAccent else AppSurface2,
                        contentColor = AppTextPrimary,
                        disabledContainerColor = AppSurface2.copy(alpha = 0.5f),
                        disabledContentColor = AppTextSecondary,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.ab_loop_set_b), fontWeight = FontWeight.SemiBold)
                }
            }

            if (abLoopState !is ABLoopState.Off) {
                val startMs = when (abLoopState) {
                    is ABLoopState.PointASet -> abLoopState.startMs
                    is ABLoopState.Active -> abLoopState.startMs
                    ABLoopState.Off -> 0L
                }
                LoopFineTuneRow(
                    label = "A: ${formatTime(startMs)}",
                    onMinus = { onAdjustA(-500L) },
                    onPlus = { onAdjustA(500L) },
                )
            }

            if (abLoopState is ABLoopState.Active) {
                LoopFineTuneRow(
                    label = "B: ${formatTime(abLoopState.endMs)}",
                    onMinus = { onAdjustB(-500L) },
                    onPlus = { onAdjustB(500L) },
                )
            }

            if (abLoopState !is ABLoopState.Off) {
                OutlinedButton(
                    onClick = onClear,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.ab_loop_clear),
                        color = AppDeleteTint,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoopFineTuneRow(
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppSurface2)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = AppTextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onMinus) {
                Text("-0.5s", color = AppAccentSoft, fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onPlus) {
                Text("+0.5s", color = AppAccentSoft, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaybackSpeedSheet(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = AppTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetHeader(
                title = stringResource(R.string.speed_title),
                onDismiss = onDismiss,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatSpeed(speed),
                    color = AppAccentSoft,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = { onSpeedChange(PlaybackSessionCommands.DEFAULT_PLAYBACK_SPEED) }) {
                    Text(stringResource(R.string.speed_reset), color = AppTextSecondary)
                }
            }

            Slider(
                value = speed,
                onValueChange = { raw ->
                    val snapped = ((raw / 0.05f).roundToInt() * 0.05f)
                    onSpeedChange(PlaybackSessionCommands.clampSpeed(snapped))
                },
                valueRange = PlaybackSessionCommands.MIN_PLAYBACK_SPEED..PlaybackSessionCommands.MAX_PLAYBACK_SPEED,
                colors = SliderDefaults.colors(
                    thumbColor = AppAccentSoft,
                    activeTrackColor = AppAccent,
                    inactiveTrackColor = AppTrackBg,
                ),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                PlaybackSessionCommands.SPEED_PRESETS.forEach { preset ->
                    val selected = abs(speed - preset) < 0.01f
                    FilterChip(
                        selected = selected,
                        onClick = { onSpeedChange(preset) },
                        label = { Text(formatSpeed(preset)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppAccent.copy(alpha = 0.25f),
                            selectedLabelColor = AppAccentSoft,
                            containerColor = AppSurface2,
                            labelColor = AppTextPrimary,
                        ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepTimerSheet(
    sleepTimerState: SleepTimerState,
    onStartMinutes: (Int) -> Unit,
    onStartEndOfTrack: () -> Unit,
    onAddMinutes: (Int) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = AppTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetHeader(
                title = stringResource(R.string.timer_title),
                onDismiss = onDismiss,
            )

            when (sleepTimerState) {
                is SleepTimerState.Countdown -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppSurface2)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = formatTime(sleepTimerState.remainingMs),
                            color = AppAccentSoft,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.timer_active_subtitle),
                            color = AppTextSecondary,
                            fontSize = 12.sp,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            OutlinedButton(onClick = { onAddMinutes(5) }) {
                                Text(stringResource(R.string.timer_add_5_min), color = AppTextPrimary)
                            }
                            Button(
                                onClick = onCancel,
                                colors = ButtonDefaults.buttonColors(containerColor = AppDeleteTint),
                            ) {
                                Text(stringResource(R.string.cancel), color = Color.White)
                            }
                        }
                    }
                }
                SleepTimerState.EndOfTrack -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppSurface2)
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.timer_end_of_track),
                            color = AppAccentSoft,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = onCancel) {
                            Text(stringResource(R.string.cancel), color = AppDeleteTint)
                        }
                    }
                }
                SleepTimerState.Off -> Unit
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                PlaybackSessionCommands.TIMER_MINUTE_PRESETS.forEach { minutes ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            onStartMinutes(minutes)
                            onDismiss()
                        },
                        label = { Text(stringResource(R.string.timer_minutes_format, minutes)) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = AppSurface2,
                            labelColor = AppTextPrimary,
                        ),
                    )
                }
                FilterChip(
                    selected = sleepTimerState is SleepTimerState.EndOfTrack,
                    onClick = {
                        onStartEndOfTrack()
                        onDismiss()
                    },
                    label = { Text(stringResource(R.string.timer_end_of_track)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AppAccent.copy(alpha = 0.25f),
                        selectedLabelColor = AppAccentSoft,
                        containerColor = AppSurface2,
                        labelColor = AppTextPrimary,
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VolumeControlSheet(
    volumeState: VolumeState,
    onVolumeFractionChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = AppTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetHeader(
                title = stringResource(R.string.volume_title),
                onDismiss = onDismiss,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconButton(onClick = onToggleMute) {
                    Icon(
                        imageVector = if (volumeState.isMuted) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = stringResource(R.string.volume_mute),
                        tint = if (volumeState.isMuted) AppDeleteTint else AppAccentSoft,
                    )
                }
                Slider(
                    value = volumeState.fraction,
                    onValueChange = onVolumeFractionChange,
                    colors = SliderDefaults.colors(
                        thumbColor = AppAccentSoft,
                        activeTrackColor = AppAccent,
                        inactiveTrackColor = AppTrackBg,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(volumeState.fraction * 100).roundToInt()}%",
                    color = AppTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(44.dp),
                )
            }

            Text(
                text = stringResource(R.string.volume_device_sync_hint),
                color = AppTextSecondary,
                fontSize = 12.sp,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongDetailsSheet(
    details: SongTechnicalDetails?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = AppTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(
                title = stringResource(R.string.song_details_title),
                onDismiss = onDismiss,
            )

            if (isLoading || details == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = AppAccent)
                }
            } else {
                DetailInfoRow(stringResource(R.string.detail_title), details.title)
                DetailInfoRow(stringResource(R.string.detail_artist), details.artist.ifBlank { stringResource(R.string.unknown_artist) })
                DetailInfoRow(stringResource(R.string.detail_album), details.album)
                if (details.trackNumber > 0) {
                    DetailInfoRow(stringResource(R.string.detail_track), details.trackNumber.toString())
                }
                DetailInfoRow(stringResource(R.string.detail_duration), formatTime(details.durationMs))

                HorizontalDivider(color = AppTrackBg)

                if (details.mimeType.isNotBlank()) {
                    DetailInfoRow(stringResource(R.string.detail_format), details.mimeType)
                }
                if (details.bitrateBps > 0) {
                    DetailInfoRow(
                        stringResource(R.string.detail_bitrate),
                        "${details.bitrateBps / 1000} kbps",
                    )
                }
                if (details.sampleRateHz > 0) {
                    val khz = String.format(Locale.US, "%.1f kHz", details.sampleRateHz / 1000f)
                    DetailInfoRow(stringResource(R.string.detail_sample_rate), khz)
                }
                if (details.fileSizeBytes > 0L) {
                    DetailInfoRow(
                        stringResource(R.string.detail_file_size),
                        formatFileSize(details.fileSizeBytes),
                    )
                }
                if (details.dateModifiedSec > 0L) {
                    val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(details.dateModifiedSec * 1000L))
                    DetailInfoRow(stringResource(R.string.detail_modified), dateStr)
                }
                if (details.displayPath.isNotBlank()) {
                    DetailInfoRow(stringResource(R.string.detail_path), details.displayPath)
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(
    title: String,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = AppTextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        IconButton(onClick = onDismiss) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.cancel),
                tint = AppTextSecondary,
            )
        }
    }
}

@Composable
private fun DetailInfoRow(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = AppTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = AppTextPrimary,
            fontSize = 14.sp,
        )
    }
}

fun formatSpeed(speed: Float): String {
    val formatted = String.format(Locale.US, "%.2f", speed)
        .trimEnd('0')
        .trimEnd('.')
    return "${formatted}x"
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}
