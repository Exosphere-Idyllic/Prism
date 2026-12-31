package com.example.prism.ui.player.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.core.util.formatTime
import com.example.prism.player.ABLoopState
import com.example.prism.player.ProgressState
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.AppTrackBg
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy

@Composable
fun PlaybackProgress(
    progressStateFlow: StateFlow<ProgressState>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    abLoopState: ABLoopState = ABLoopState.Off,
) {
    if (LocalInspectionMode.current) {
        val snapshot = progressStateFlow.value
        val total = snapshot.duration.coerceAtLeast(1L)
        val fraction = (snapshot.currentPosition.toFloat() / total).coerceIn(0f, 1f)
        PlaybackProgressBar(
            progressFraction = fraction,
            displayPositionMs = snapshot.currentPosition,
            durationMs = snapshot.duration,
            onValueChange = {},
            onValueChangeFinished = {},
            abLoopState = abLoopState,
            modifier = modifier,
        )
        return
    }

    // ── Drag state ─────────────────────────────────────────────────────────
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var optimisticSeekMs by remember { mutableStateOf<Long?>(null) }

    // ── Progress state, split to minimize recompositions ───────────────────
    var durationMs by remember { mutableLongStateOf(progressStateFlow.value.duration) }
    var rawPositionMs by remember { mutableLongStateOf(progressStateFlow.value.currentPosition) }

    LaunchedEffect(progressStateFlow) {
        progressStateFlow
            .distinctUntilChangedBy { it.duration }
            .collectLatest { state ->
                if (state.duration > 0L) durationMs = state.duration
            }
    }

    LaunchedEffect(progressStateFlow) {
        progressStateFlow
            .distinctUntilChangedBy { it.currentPosition }
            .collectLatest { state ->
                if (!isDragging) rawPositionMs = state.currentPosition
            }
    }

    LaunchedEffect(rawPositionMs) {
        optimisticSeekMs?.let { target ->
            if (kotlin.math.abs(rawPositionMs - target) < 1000L) {
                optimisticSeekMs = null
            }
        }
    }

    val totalDuration by remember { derivedStateOf { durationMs.coerceAtLeast(1L) } }

    val progressFraction by remember {
        derivedStateOf {
            when {
                isDragging -> dragFraction
                optimisticSeekMs != null -> (optimisticSeekMs!!.toFloat() / totalDuration).coerceIn(0f, 1f)
                else -> (rawPositionMs.toFloat() / totalDuration).coerceIn(0f, 1f)
            }
        }
    }

    val displayPosition by remember {
        derivedStateOf {
            when {
                isDragging -> (dragFraction * totalDuration).toLong()
                optimisticSeekMs != null -> optimisticSeekMs!!
                else -> rawPositionMs
            }
        }
    }

    val onValueChange = remember {
        { fraction: Float ->
            isDragging = true
            dragFraction = fraction
        }
    }
    val onValueChangeFinished = remember(onSeek) {
        {
            val targetMs = (dragFraction * totalDuration).toLong()
            isDragging = false
            optimisticSeekMs = targetMs
            onSeek(targetMs)
        }
    }

    PlaybackProgressBar(
        progressFraction = progressFraction,
        displayPositionMs = displayPosition,
        durationMs = durationMs,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        abLoopState = abLoopState,
        modifier = modifier,
    )
}

@Composable
fun PlaybackProgressBar(
    progressFraction: Float,
    displayPositionMs: Long,
    durationMs: Long,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    abLoopState: ABLoopState = ABLoopState.Off,
) {
    val sliderColors = SliderDefaults.colors(
        thumbColor = AppAccentSoft,
        activeTrackColor = AppAccent,
        inactiveTrackColor = AppTrackBg,
    )
    val safeDuration = durationMs.coerceAtLeast(1L)

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (abLoopState !is ABLoopState.Off && durationMs > 0L) {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .padding(horizontal = 10.dp)
                        .drawBehind {
                            val barTop = size.height / 2f
                            when (abLoopState) {
                                is ABLoopState.PointASet -> {
                                    val aFrac = (abLoopState.startMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                                    val ax = size.width * aFrac
                                    drawRect(
                                        color = AppAccentSoft,
                                        topLeft = Offset(ax - 1.5.dp.toPx(), barTop - 4.dp.toPx()),
                                        size = Size(3.dp.toPx(), 8.dp.toPx()),
                                    )
                                }
                                is ABLoopState.Active -> {
                                    val aFrac = (abLoopState.startMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                                    val bFrac = (abLoopState.endMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                                    val ax = size.width * aFrac
                                    val bx = size.width * bFrac
                                    drawRect(
                                        color = AppAccentSoft.copy(alpha = 0.4f),
                                        topLeft = Offset(ax, barTop - 2.dp.toPx()),
                                        size = Size((bx - ax).coerceAtLeast(2f), 4.dp.toPx()),
                                    )
                                    drawRect(
                                        color = AppAccentSoft,
                                        topLeft = Offset(ax - 1.5.dp.toPx(), barTop - 4.dp.toPx()),
                                        size = Size(3.dp.toPx(), 8.dp.toPx()),
                                    )
                                    drawRect(
                                        color = AppAccentSoft,
                                        topLeft = Offset(bx - 1.5.dp.toPx(), barTop - 4.dp.toPx()),
                                        size = Size(3.dp.toPx(), 8.dp.toPx()),
                                    )
                                }
                                ABLoopState.Off -> Unit
                            }
                        }
                )
            }
            Slider(
                value = progressFraction,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                colors = sliderColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatTime(displayPositionMs),
                color = AppTextSecondary,
                fontSize = 12.sp,
            )
            when (abLoopState) {
                is ABLoopState.PointASet -> Text(
                    text = "A ${formatTime(abLoopState.startMs)} → …",
                    color = AppAccentSoft,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                is ABLoopState.Active -> Text(
                    text = "A ${formatTime(abLoopState.startMs)} – B ${formatTime(abLoopState.endMs)}",
                    color = AppAccentSoft,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                ABLoopState.Off -> Unit
            }
            Text(
                text = formatTime(durationMs),
                color = AppTextSecondary,
                fontSize = 12.sp,
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 340)
@Composable
private fun PlaybackProgressBarPreview() {
    PrismTheme {
        PlaybackProgressBar(
            progressFraction = 0.42f,
            displayPositionMs = 102_000L,
            durationMs = 243_000L,
            onValueChange = {},
            onValueChangeFinished = {},
            abLoopState = ABLoopState.Active(songId = "1", startMs = 40_000L, endMs = 140_000L),
        )
    }
}
