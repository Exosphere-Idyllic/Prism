package com.example.prism.ui.equalizer

import androidx.compose.runtime.Immutable
import com.example.prism.domain.model.equalizer.EqBand
import com.example.prism.domain.model.equalizer.EqualizerConfig
import com.example.prism.domain.model.equalizer.EqualizerMode
import com.example.prism.domain.model.equalizer.EqualizerPresets
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Immutable
data class EqualizerUiState(
    val enabled: Boolean = false,
    val mode: EqualizerMode = EqualizerMode.SIMPLE,
    val preampDb: Float = 0f,
    val selectedPreset: String? = "Flat",
    val availablePresets: ImmutableList<String> = EqualizerPresets.presetNames.toImmutableList(),
    val bands: ImmutableList<EqBand> = EqualizerConfig.defaultBands().toImmutableList(),
    val limiterEnabled: Boolean = true,
    val selectedBandId: Int? = null,
)
