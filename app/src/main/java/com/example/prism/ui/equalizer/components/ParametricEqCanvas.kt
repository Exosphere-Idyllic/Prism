package com.example.prism.ui.equalizer.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.domain.model.equalizer.EqBand
import com.example.prism.domain.model.equalizer.EqualizerConfig
import com.example.prism.player.effects.BiquadCoefficients
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppSurface
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.PrismTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.math.log10
import kotlin.math.pow

private const val MIN_FREQ = 20f
private const val MAX_FREQ = 20_000f
private const val MIN_DB = -15f
private const val MAX_DB = 15f
private const val SAMPLE_RATE = 44_100

/**
 * Converts frequency in Hz to normalized X (0f..1f) along logarithmic scale.
 */
fun freqToNormalizedX(freqHz: Float): Float {
    val logMin = log10(MIN_FREQ)
    val logMax = log10(MAX_FREQ)
    val clamped = freqHz.coerceIn(MIN_FREQ, MAX_FREQ)
    return ((log10(clamped) - logMin) / (logMax - logMin)).coerceIn(0f, 1f)
}

/**
 * Converts normalized X (0f..1f) to frequency in Hz along logarithmic scale.
 */
fun normalizedXToFreq(normX: Float): Float {
    val logMin = log10(MIN_FREQ)
    val logMax = log10(MAX_FREQ)
    val clamped = normX.coerceIn(0f, 1f)
    val logVal = logMin + clamped * (logMax - logMin)
    return 10.0.pow(logVal.toDouble()).toFloat().coerceIn(MIN_FREQ, MAX_FREQ)
}

/**
 * Convierte ganancia en dB a una coordenada normalizada Y (0f..1f),
 * donde 0f representa el tope superior (+15 dB) y 1f la base inferior (-15 dB).
 */
fun dbToNormalizedY(gainDb: Float): Float {
    val clamped = gainDb.coerceIn(MIN_DB, MAX_DB)
    return (1f - (clamped - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
}

/**
 * Convierte una coordenada normalizada Y (0f..1f) a ganancia en dB (-15 dB a +15 dB).
 */
fun normalizedYToDb(normY: Float): Float {
    val clamped = normY.coerceIn(0f, 1f)
    return (MAX_DB - clamped * (MAX_DB - MIN_DB)).coerceIn(MIN_DB, MAX_DB)
}

private const val CURVE_STEPS = 120
private val FREQUENCY_SAMPLES = FloatArray(CURVE_STEPS + 1) { i ->
    normalizedXToFreq(i.toFloat() / CURVE_STEPS.toFloat())
}
private val GUIDE_FREQS = floatArrayOf(100f, 1_000f, 10_000f)

/**
 * Lienzo gráfico interactivo con tecnología Compose Canvas que visualiza la curva de respuesta
 * en frecuencia acumulada (|H(f)| en dB) y provee nodos interactivos manipulables con gestos táctiles.
 *
 * @param bands Lista inmutable de bandas paramétricas del ecualizador.
 * @param preampDb Ganancia de preamplificación en dB que desplaza verticalmente la curva base.
 * @param selectedBandId ID de la banda actualmente seleccionada para resaltar su nodo e iluminar su aureola.
 * @param enabled Si el ecualizador está activo (si es false, los gestos táctiles se deshabilitan y la curva se dibuja plana).
 * @param onSelectBand Callback invocado al pulsar sobre un nodo de banda en el Canvas.
 * @param onBandNodeDrag Callback invocado durante el arrastre continuo de un nodo con las nuevas coordenadas en Hz y dB.
 * @param modifier Modificador de diseño Compose.
 */
@Composable
fun ParametricEqCanvas(
    bands: ImmutableList<EqBand>,
    preampDb: Float,
    selectedBandId: Int?,
    enabled: Boolean,
    onSelectBand: (Int) -> Unit,
    onBandNodeDrag: (bandId: Int, newFreqHz: Float, newGainDb: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentBands by rememberUpdatedState(bands)
    val currentSelectedBandId by rememberUpdatedState(selectedBandId)
    val currentOnSelectBand by rememberUpdatedState(onSelectBand)
    val currentOnBandNodeDrag by rememberUpdatedState(onBandNodeDrag)

    // Precalculate biquad coefficients for enabled bands
    val biquads = remember(bands) {
        bands.filter { it.enabled }.map { band ->
            BiquadCoefficients.calculate(
                type = band.type,
                frequencyHz = band.frequencyHz,
                sampleRate = SAMPLE_RATE,
                gainDb = band.gainDb,
                q = band.q,
            )
        }
    }

    // Precalculate normalized Y points of the response curve whenever bands, preampDb or enabled state changes.
    // This removes 121 x N_bands complex trigonometric / log10 / pow calculations from each frame during drag/draw.
    val normalizedGainYPoints = remember(biquads, preampDb, enabled) {
        FloatArray(CURVE_STEPS + 1) { i ->
            if (!enabled) {
                dbToNormalizedY(0f)
            } else {
                val freq = FREQUENCY_SAMPLES[i]
                var totalGainDb = preampDb
                for (biquad in biquads) {
                    totalGainDb += biquad.magnitudeDb(freq, SAMPLE_RATE)
                }
                dbToNormalizedY(totalGainDb)
            }
        }
    }

    // Reusable draw allocations to prevent GC pressure during continuous drag gestures
    val curvePath = remember { Path() }
    val fillPath = remember { Path() }
    val fillBrush = remember(enabled) {
        Brush.verticalGradient(
            colors = listOf(
                (if (enabled) AppAccent else AppTextSecondary).copy(alpha = 0.25f),
                Color.Transparent,
            )
        )
    }
    val density = LocalDensity.current
    val curveStroke = remember(density) {
        with(density) {
            Stroke(
                width = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
        }
    }
    val zeroLineStrokePx = remember(density) { with(density) { 1.5.dp.toPx() } }
    val gridLineStrokePx = remember(density) { with(density) { 1.dp.toPx() } }
    val selectedNodeRadiusPx = remember(density) { with(density) { 10.dp.toPx() } }
    val defaultNodeRadiusPx = remember(density) { with(density) { 7.dp.toPx() } }
    val haloExpandPx = remember(density) { with(density) { 5.dp.toPx() } }
    val tapHitRadiusSq = remember(density) {
        with(density) {
            val r = 40.dp.toPx()
            r * r
        }
    }
    val dragHitRadiusSq = remember(density) {
        with(density) {
            val r = 44.dp.toPx()
            r * r
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { tapOffset ->
                        val width = size.width.toFloat()
                        val height = size.height.toFloat()
                        if (width <= 0 || height <= 0) return@detectTapGestures

                        var closestBand: EqBand? = null
                        var minDistanceSq = Float.MAX_VALUE

                        currentBands.forEach { band ->
                            val nodeX = freqToNormalizedX(band.frequencyHz) * width
                            val nodeY = dbToNormalizedY(band.gainDb) * height
                            val dx = tapOffset.x - nodeX
                            val dy = tapOffset.y - nodeY
                            val distSq = dx * dx + dy * dy
                            if (distSq < tapHitRadiusSq && distSq < minDistanceSq) {
                                minDistanceSq = distSq
                                closestBand = band
                            }
                        }

                        closestBand?.let { currentOnSelectBand(it.id) }
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    var draggedBandId: Int? = null

                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val width = size.width.toFloat()
                            val height = size.height.toFloat()
                            if (width <= 0 || height <= 0) return@detectDragGestures

                            val bandsSnapshot = currentBands
                            val activeId = currentSelectedBandId
                            val currentSelected = bandsSnapshot.find { it.id == activeId }
                            if (currentSelected != null) {
                                val nodeX = freqToNormalizedX(currentSelected.frequencyHz) * width
                                val nodeY = dbToNormalizedY(currentSelected.gainDb) * height
                                val dx = startOffset.x - nodeX
                                val dy = startOffset.y - nodeY
                                if (dx * dx + dy * dy < tapHitRadiusSq) {
                                    draggedBandId = currentSelected.id
                                    return@detectDragGestures
                                }
                            }

                            var closestBand: EqBand? = null
                            var minDistanceSq = Float.MAX_VALUE

                            bandsSnapshot.forEach { band ->
                                val nodeX = freqToNormalizedX(band.frequencyHz) * width
                                val nodeY = dbToNormalizedY(band.gainDb) * height
                                val dx = startOffset.x - nodeX
                                val dy = startOffset.y - nodeY
                                val distSq = dx * dx + dy * dy
                                if (distSq < dragHitRadiusSq && distSq < minDistanceSq) {
                                    minDistanceSq = distSq
                                    closestBand = band
                                }
                            }

                            draggedBandId = closestBand?.id
                            draggedBandId?.let { currentOnSelectBand(it) }
                        },
                        onDrag = { change, _ ->
                            val id = draggedBandId ?: return@detectDragGestures
                            change.consume()
                            val width = size.width.toFloat()
                            val height = size.height.toFloat()
                            if (width <= 0 || height <= 0) return@detectDragGestures

                            val normX = (change.position.x / width).coerceIn(0f, 1f)
                            val normY = (change.position.y / height).coerceIn(0f, 1f)

                            val newFreq = normalizedXToFreq(normX)
                            val newGain = normalizedYToDb(normY)
                            currentOnBandNodeDrag(id, newFreq, newGain)
                        },
                        onDragEnd = { draggedBandId = null },
                        onDragCancel = { draggedBandId = null },
                    )
                }
        ) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas

            // ── Grid Lines ──────────────────────────────────────────────────
            val zeroY = dbToNormalizedY(0f) * height
            drawLine(
                color = Color.White.copy(alpha = 0.15f),
                start = Offset(0f, zeroY),
                end = Offset(width, zeroY),
                strokeWidth = zeroLineStrokePx,
            )

            val plus10Y = dbToNormalizedY(10f) * height
            val minus10Y = dbToNormalizedY(-10f) * height
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(0f, plus10Y),
                end = Offset(width, plus10Y),
                strokeWidth = gridLineStrokePx,
            )
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(0f, minus10Y),
                end = Offset(width, minus10Y),
                strokeWidth = gridLineStrokePx,
            )

            GUIDE_FREQS.forEach { freq ->
                val x = freqToNormalizedX(freq) * width
                drawLine(
                    color = Color.White.copy(alpha = 0.06f),
                    start = Offset(x, 0f),
                    end = Offset(x, height),
                    strokeWidth = gridLineStrokePx,
                )
            }

            // ── Frequency Response Curve ────────────────────────────────────
            curvePath.reset()
            fillPath.reset()

            for (i in 0..CURVE_STEPS) {
                val normX = i.toFloat() / CURVE_STEPS.toFloat()
                val x = normX * width
                val y = normalizedGainYPoints[i] * height

                if (i == 0) {
                    curvePath.moveTo(x, y)
                    fillPath.moveTo(x, zeroY)
                    fillPath.lineTo(x, y)
                } else {
                    curvePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(width, zeroY)
            fillPath.close()

            drawPath(path = fillPath, brush = fillBrush)

            val curveColor = if (enabled) AppAccentSoft else AppTextSecondary.copy(alpha = 0.5f)
            drawPath(
                path = curvePath,
                color = curveColor,
                style = curveStroke,
            )

            // ── Interactive Band Nodes ──────────────────────────────────────
            bands.forEach { band ->
                val isSelected = band.id == selectedBandId
                val nodeX = freqToNormalizedX(band.frequencyHz) * width
                val nodeY = dbToNormalizedY(band.gainDb) * height

                val nodeCenter = Offset(nodeX, nodeY)
                val nodeRadius = if (isSelected) selectedNodeRadiusPx else defaultNodeRadiusPx

                if (isSelected) {
                    drawLine(
                        color = AppAccent.copy(alpha = 0.4f),
                        start = Offset(nodeX, zeroY),
                        end = nodeCenter,
                        strokeWidth = zeroLineStrokePx,
                    )
                    drawCircle(
                        color = AppAccent.copy(alpha = 0.35f),
                        radius = nodeRadius + haloExpandPx,
                        center = nodeCenter,
                    )
                }

                drawCircle(
                    color = when {
                        !enabled -> AppSurface2
                        isSelected -> AppAccent
                        else -> Color.White
                    },
                    radius = nodeRadius,
                    center = nodeCenter,
                )

                drawCircle(
                    color = if (isSelected) Color.White else AppSurface,
                    radius = nodeRadius * 0.45f,
                    center = nodeCenter,
                )
            }
        }

        // dB labels on left edge
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "+15",
                color = AppTextSecondary.copy(alpha = 0.5f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Text(
                text = "0 dB",
                color = AppTextSecondary.copy(alpha = 0.5f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = "-15",
                color = AppTextSecondary.copy(alpha = 0.5f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }

        // Frequency guides labels on bottom edge
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Text(
                text = "100Hz",
                color = AppTextSecondary.copy(alpha = 0.4f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 40.dp),
            )
            Text(
                text = "1kHz",
                color = AppTextSecondary.copy(alpha = 0.4f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            Text(
                text = "10kHz",
                color = AppTextSecondary.copy(alpha = 0.4f),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 40.dp),
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 360)
@Composable
private fun ParametricEqCanvasPreview() {
    PrismTheme {
        val sampleBands = remember {
            EqualizerConfig.defaultAdvancedBands().mapIndexed { i, band ->
                when (i) {
                    1 -> band.copy(gainDb = 4.5f)
                    4 -> band.copy(gainDb = -3.0f)
                    6 -> band.copy(gainDb = 5.5f)
                    else -> band
                }
            }.toImmutableList()
        }
        ParametricEqCanvas(
            bands = sampleBands,
            preampDb = 0f,
            selectedBandId = 1,
            enabled = true,
            onSelectBand = {},
            onBandNodeDrag = { _, _, _ -> },
            modifier = Modifier.padding(12.dp),
        )
    }
}
