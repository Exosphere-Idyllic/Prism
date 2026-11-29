package com.example.prism.ui.equalizer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.prism.R
import com.example.prism.domain.model.equalizer.EqBand
import com.example.prism.domain.model.equalizer.EqFilterType
import com.example.prism.domain.model.equalizer.EqualizerMode
import com.example.prism.ui.components.PrismCircleIconButton
import com.example.prism.ui.components.PrismScreenTopBar
import com.example.prism.ui.equalizer.components.ParametricEqCanvas
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppBgBottom
import com.example.prism.ui.theme.AppBgTop
import com.example.prism.ui.theme.AppSurface
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppTextPrimary
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.AppTrackBg
import com.example.prism.ui.theme.PrismTheme
import kotlinx.collections.immutable.ImmutableList
import org.koin.androidx.compose.koinViewModel
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

@Composable
fun EqualizerScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EqualizerViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val onToggleEnabled = remember(viewModel) { { viewModel.toggleEnabled() } }
    val onModeChange = remember(viewModel) { { mode: EqualizerMode -> viewModel.setMode(mode) } }
    val onPreampChange = remember(viewModel) { { db: Float -> viewModel.setPreamp(db) } }
    val onBandGainChange = remember(viewModel) { { id: Int, gain: Float -> viewModel.setBandGain(id, gain) } }
    val onBandFrequencyChange = remember(viewModel) { { id: Int, freq: Float -> viewModel.setBandFrequency(id, freq) } }
    val onBandQChange = remember(viewModel) { { id: Int, q: Float -> viewModel.setBandQ(id, q) } }
    val onBandFilterTypeChange = remember(viewModel) { { id: Int, type: EqFilterType -> viewModel.setBandFilterType(id, type) } }
    val onSelectBand = remember(viewModel) { { id: Int -> viewModel.selectBand(id) } }
    val onBandNodeDrag = remember(viewModel) { { id: Int, freq: Float, gain: Float -> viewModel.updateBandParametric(id, freq, gain) } }
    val onSelectPreset = remember(viewModel) { { preset: String -> viewModel.selectPreset(preset) } }
    val onReset = remember(viewModel) { { viewModel.reset() } }

    EqualizerContent(
        uiState = uiState,
        onBack = onBack,
        onToggleEnabled = onToggleEnabled,
        onModeChange = onModeChange,
        onPreampChange = onPreampChange,
        onBandGainChange = onBandGainChange,
        onBandFrequencyChange = onBandFrequencyChange,
        onBandQChange = onBandQChange,
        onBandFilterTypeChange = onBandFilterTypeChange,
        onSelectBand = onSelectBand,
        onBandNodeDrag = onBandNodeDrag,
        onSelectPreset = onSelectPreset,
        onReset = onReset,
        modifier = modifier,
    )
}

@Composable
fun EqualizerContent(
    uiState: EqualizerUiState,
    onBack: () -> Unit,
    onToggleEnabled: () -> Unit,
    onModeChange: (EqualizerMode) -> Unit,
    onPreampChange: (Float) -> Unit,
    onBandGainChange: (Int, Float) -> Unit,
    onBandFrequencyChange: (Int, Float) -> Unit,
    onBandQChange: (Int, Float) -> Unit,
    onBandFilterTypeChange: (Int, EqFilterType) -> Unit,
    onSelectBand: (Int) -> Unit,
    onBandNodeDrag: (Int, Float, Float) -> Unit,
    onSelectPreset: (String) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val backgroundBrush = remember {
        Brush.verticalGradient(colors = listOf(AppBgTop, AppBgBottom))
    }
    val selectedBand = remember(uiState.bands, uiState.selectedBandId) {
        uiState.bands.find { it.id == uiState.selectedBandId } ?: uiState.bands.firstOrNull()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind { drawRect(brush = backgroundBrush) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PrismScreenTopBar(
                title = stringResource(R.string.equalizer_title).uppercase(Locale.getDefault()),
                onBack = onBack,
                titleSize = 12.sp,
                trailingContent = {
                    PrismCircleIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.eq_reset),
                        onClick = onReset,
                    )
                },
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "master_switch", contentType = "switch_card") {
                    MasterSwitchCard(
                        enabled = uiState.enabled,
                        onToggleEnabled = onToggleEnabled,
                    )
                }

                item(key = "mode_control", contentType = "mode_control") {
                    ModeSegmentedControl(
                        selectedMode = uiState.mode,
                        onModeChange = onModeChange,
                    )
                }

                if (uiState.mode == EqualizerMode.SIMPLE) {
                    item(key = "presets", contentType = "presets_row") {
                        PresetSelectorRow(
                            selectedPreset = uiState.selectedPreset,
                            availablePresets = uiState.availablePresets,
                            enabled = uiState.enabled,
                            onSelectPreset = onSelectPreset,
                        )
                    }

                    item(key = "preamp", contentType = "preamp_card") {
                        PreampCard(
                            preampDb = uiState.preampDb,
                            enabled = uiState.enabled,
                            onPreampChange = onPreampChange,
                        )
                    }

                    item(key = "iso_header", contentType = "section_header") {
                        SectionLabel(text = "ISO 10-BAND (dB)")
                    }

                    item(key = "iso_bands", contentType = "iso_bands_row") {
                        IsoBandsRow(
                            bands = uiState.bands,
                            enabled = uiState.enabled,
                            onBandGainChange = onBandGainChange,
                        )
                    }
                } else {
                    item(key = "parametric_header", contentType = "section_header") {
                        SectionLabel(text = "PARAMETRIC RESPONSE CURVE")
                    }

                    item(key = "parametric_canvas", contentType = "eq_canvas") {
                        ParametricEqCanvas(
                            bands = uiState.bands,
                            preampDb = uiState.preampDb,
                            selectedBandId = uiState.selectedBandId,
                            enabled = uiState.enabled,
                            onSelectBand = onSelectBand,
                            onBandNodeDrag = onBandNodeDrag,
                        )
                    }

                    item(key = "preamp", contentType = "preamp_card") {
                        PreampCard(
                            preampDb = uiState.preampDb,
                            enabled = uiState.enabled,
                            onPreampChange = onPreampChange,
                        )
                    }

                    if (selectedBand != null) {
                        item(key = "band_inspector", contentType = "band_inspector") {
                            BandInspectorCard(
                                band = selectedBand,
                                enabled = uiState.enabled,
                                onFrequencyChange = { onBandFrequencyChange(selectedBand.id, it) },
                                onGainChange = { onBandGainChange(selectedBand.id, it) },
                                onQChange = { onBandQChange(selectedBand.id, it) },
                                onFilterTypeChange = { onBandFilterTypeChange(selectedBand.id, it) },
                            )
                        }
                    }

                    item(key = "band_chips", contentType = "band_chips_row") {
                        BandChipsRow(
                            bands = uiState.bands,
                            selectedBandId = uiState.selectedBandId,
                            onSelectBand = onSelectBand,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MasterSwitchCard(
    enabled: Boolean,
    onToggleEnabled: () -> Unit,
) {
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = AppAccent,
        uncheckedThumbColor = AppTextSecondary,
        uncheckedTrackColor = AppSurface2,
        uncheckedBorderColor = Color.Transparent,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = stringResource(R.string.eq_enable),
                color = AppTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (enabled) "Active (DSP engine running)" else "Disabled (Bypassed)",
                color = if (enabled) AppAccentSoft else AppTextSecondary,
                fontSize = 12.sp,
            )
        }

        Switch(
            checked = enabled,
            onCheckedChange = { onToggleEnabled() },
            colors = switchColors,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = AppTextSecondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp),
    )
}

@Composable
private fun rememberEqSliderColors(): SliderColors {
    return SliderDefaults.colors(
        thumbColor = AppAccent,
        activeTrackColor = AppAccent,
        inactiveTrackColor = AppTrackBg,
        disabledThumbColor = AppSurface2,
        disabledActiveTrackColor = AppSurface2,
        disabledInactiveTrackColor = AppTrackBg.copy(alpha = 0.5f),
    )
}

@Composable
fun ModeSegmentedControl(
    selectedMode: EqualizerMode,
    onModeChange: (EqualizerMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppSurface)
            .padding(4.dp),
    ) {
        EqualizerMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            val bg = if (isSelected) AppAccent else Color.Transparent
            val textCol = if (isSelected) Color.White else AppTextSecondary
            val onClick = remember(mode, onModeChange) { { onModeChange(mode) } }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg)
                    .clickable(onClick = onClick)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (mode) {
                        EqualizerMode.SIMPLE -> stringResource(R.string.eq_mode_simple)
                        EqualizerMode.ADVANCED -> stringResource(R.string.eq_mode_advanced)
                    },
                    color = textCol,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun BandInspectorCard(
    band: EqBand,
    enabled: Boolean,
    onFrequencyChange: (Float) -> Unit,
    onGainChange: (Float) -> Unit,
    onQChange: (Float) -> Unit,
    onFilterTypeChange: (EqFilterType) -> Unit,
) {
    var typeDropdownExpanded by remember { mutableStateOf(false) }
    val sliderColors = rememberEqSliderColors()
    val logFreqValue = remember(band.frequencyHz) { freqToLogSlider(band.frequencyHz) }
    val onLogFreqChange = remember(onFrequencyChange) {
        { value: Float -> onFrequencyChange(logSliderToFreq(value)) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface)
            .padding(16.dp),
    ) {
        // Band Header with Filter Type dropdown
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Band ${band.id + 1} Settings",
                color = AppTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )

            Box {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(AppSurface2)
                        .clickable(enabled = enabled) { typeDropdownExpanded = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = filterTypeName(band.type),
                        color = if (enabled) AppAccentSoft else AppTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (typeDropdownExpanded) {
                    DropdownMenu(
                        expanded = typeDropdownExpanded,
                        onDismissRequest = { typeDropdownExpanded = false },
                        modifier = Modifier.background(AppSurface2),
                    ) {
                        EqFilterType.entries.forEach { type ->
                            DropdownMenuItem(
                                text = { Text(filterTypeName(type), color = AppTextPrimary) },
                                onClick = {
                                    onFilterTypeChange(type)
                                    typeDropdownExpanded = false
                                },
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Frequency Slider
        SliderParameterHeader(
            label = stringResource(R.string.eq_freq_label),
            valueText = formatFrequency(band.frequencyHz),
            valueColor = if (enabled) AppTextPrimary else AppTextSecondary,
        )
        Slider(
            value = logFreqValue,
            onValueChange = onLogFreqChange,
            valueRange = 0f..1f,
            enabled = enabled,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Gain Slider
        SliderParameterHeader(
            label = stringResource(R.string.eq_gain_label),
            valueText = String.format(Locale.getDefault(), "%+.1f dB", band.gainDb),
            valueColor = if (enabled) AppAccentSoft else AppTextSecondary,
        )
        Slider(
            value = band.gainDb,
            onValueChange = onGainChange,
            valueRange = -12f..12f,
            enabled = enabled,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Q Factor Slider
        SliderParameterHeader(
            label = stringResource(R.string.eq_q_label),
            valueText = String.format(Locale.getDefault(), "%.2f", band.q),
            valueColor = if (enabled) AppTextPrimary else AppTextSecondary,
        )
        Slider(
            value = band.q,
            onValueChange = onQChange,
            valueRange = 0.2f..8.0f,
            enabled = enabled,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SliderParameterHeader(
    label: String,
    valueText: String,
    valueColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = AppTextSecondary,
            fontSize = 12.sp,
        )
        Text(
            text = valueText,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun BandChipsRow(
    bands: ImmutableList<EqBand>,
    selectedBandId: Int?,
    onSelectBand: (Int) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = bands,
            key = { it.id },
            contentType = { "band_chip" },
        ) { band ->
            val isSelected = band.id == selectedBandId
            val bg = if (isSelected) AppAccent else AppSurface
            val textCol = if (isSelected) Color.White else AppTextSecondary
            val onClick = remember(band.id, onSelectBand) { { onSelectBand(band.id) } }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "B${band.id + 1} (${formatFrequency(band.frequencyHz)})",
                    color = textCol,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun PresetSelectorRow(
    selectedPreset: String?,
    availablePresets: ImmutableList<String>,
    enabled: Boolean,
    onSelectPreset: (String) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = availablePresets,
            key = { it },
            contentType = { "preset_chip" },
        ) { preset ->
            val isSelected = preset == selectedPreset
            val bg = if (isSelected) AppAccent else AppSurface
            val textCol = if (isSelected) Color.White else AppTextSecondary
            val onClick = remember(preset, onSelectPreset) { { onSelectPreset(preset) } }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(bg)
                    .clickable(enabled = enabled, onClick = onClick)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = preset,
                    color = if (enabled) textCol else textCol.copy(alpha = 0.4f),
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun PreampCard(
    preampDb: Float,
    enabled: Boolean,
    onPreampChange: (Float) -> Unit,
) {
    val sliderColors = rememberEqSliderColors()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.eq_preamp),
                color = AppTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = String.format(Locale.getDefault(), "%+.1f dB", preampDb),
                color = if (enabled) AppAccentSoft else AppTextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Slider(
            value = preampDb,
            onValueChange = onPreampChange,
            valueRange = -12f..12f,
            enabled = enabled,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun IsoBandsRow(
    bands: ImmutableList<EqBand>,
    enabled: Boolean,
    onBandGainChange: (Int, Float) -> Unit,
) {
    val sliderColors = rememberEqSliderColors()

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface),
        contentPadding = PaddingValues(vertical = 16.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = bands,
            key = { it.id },
            contentType = { "iso_band_slider" },
        ) { band ->
            val onGainChange = remember(band.id, onBandGainChange) {
                { gain: Float -> onBandGainChange(band.id, gain) }
            }
            VerticalBandSlider(
                band = band,
                enabled = enabled,
                sliderColors = sliderColors,
                onGainChange = onGainChange,
            )
        }
    }
}

@Composable
fun VerticalBandSlider(
    band: EqBand,
    enabled: Boolean,
    onGainChange: (Float) -> Unit,
    sliderColors: SliderColors = rememberEqSliderColors(),
) {
    val freqLabel = remember(band.frequencyHz) { formatFrequency(band.frequencyHz) }
    val gainLabel = remember(band.gainDb) {
        String.format(Locale.getDefault(), "%+.0f", band.gainDb)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(48.dp),
    ) {
        Text(
            text = "${gainLabel}dB",
            color = if (enabled) AppAccentSoft else AppTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .height(180.dp)
                .width(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AppTextSecondary.copy(alpha = 0.25f)),
            )

            Slider(
                value = band.gainDb,
                onValueChange = onGainChange,
                valueRange = -12f..12f,
                enabled = enabled,
                colors = sliderColors,
                modifier = Modifier
                    .width(180.dp)
                    .rotate(-90f),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = freqLabel,
            color = if (enabled) AppTextPrimary else AppTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun formatFrequency(freqHz: Float): String {
    return if (freqHz >= 1000f) {
        val kHz = freqHz / 1000f
        if (kHz == kHz.toInt().toFloat()) {
            "${kHz.toInt()}k"
        } else {
            String.format(Locale.getDefault(), "%.1fk", kHz)
        }
    } else {
        "${freqHz.toInt()}Hz"
    }
}

private fun filterTypeName(type: EqFilterType): String {
    return when (type) {
        EqFilterType.BELL -> "Bell"
        EqFilterType.LOW_SHELF -> "Low Shelf"
        EqFilterType.HIGH_SHELF -> "High Shelf"
        EqFilterType.LOW_PASS -> "Low Pass"
        EqFilterType.HIGH_PASS -> "High Pass"
        EqFilterType.NOTCH -> "Notch"
    }
}

private fun freqToLogSlider(freq: Float): Float {
    val minL = log10(20f)
    val maxL = log10(20_000f)
    return ((log10(freq.coerceIn(20f, 20_000f)) - minL) / (maxL - minL)).coerceIn(0f, 1f)
}

private fun logSliderToFreq(sliderVal: Float): Float {
    val minL = log10(20f)
    val maxL = log10(20_000f)
    val l = minL + sliderVal.coerceIn(0f, 1f) * (maxL - minL)
    return 10.0.pow(l.toDouble()).toFloat().coerceIn(20f, 20_000f)
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 390, heightDp = 844)
@Composable
private fun EqualizerContentPreview() {
    PrismTheme {
        EqualizerContent(
            uiState = EqualizerUiState(
                enabled = true,
                mode = EqualizerMode.SIMPLE,
                selectedPreset = "Rock",
            ),
            onBack = {},
            onToggleEnabled = {},
            onModeChange = {},
            onPreampChange = {},
            onBandGainChange = { _, _ -> },
            onBandFrequencyChange = { _, _ -> },
            onBandQChange = { _, _ -> },
            onBandFilterTypeChange = { _, _ -> },
            onSelectBand = {},
            onBandNodeDrag = { _, _, _ -> },
            onSelectPreset = {},
            onReset = {},
        )
    }
}
