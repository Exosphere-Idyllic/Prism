package com.example.prism.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import com.example.prism.data.preferences.AccentPreset
import com.example.prism.data.preferences.ThemeMode

val LocalPrismPalette = staticCompositionLocalOf { DarkPrismPalette }

private fun buildDarkColorScheme(accent: AccentColors): ColorScheme = darkColorScheme(
    primary = accent.accent,
    secondary = accent.accentSoft,
    background = AppBgDarkest,
    surface = AppSurface,
    surfaceVariant = AppSurface2,
    onPrimary = AppTextPrimary,
    onSecondary = AppTextPrimary,
    onBackground = AppTextPrimary,
    onSurface = AppTextPrimary,
    onSurfaceVariant = AppTextSecondary,
)

private fun buildLightColorScheme(accent: AccentColors): ColorScheme = lightColorScheme(
    primary = accent.accent,
    secondary = accent.accentSoft,
    background = LightPrismPalette.bgDeep,
    surface = LightPrismPalette.surface,
    surfaceVariant = LightPrismPalette.surface2,
    onPrimary = AppTextPrimary,
    onSecondary = AppTextPrimary,
    onBackground = LightPrismPalette.textPrimary,
    onSurface = LightPrismPalette.textPrimary,
    onSurfaceVariant = LightPrismPalette.textSecondary,
)

val AppBackgroundBrush: Brush = Brush.verticalGradient(
    colors = listOf(AppBgDeep, AppBgDeeper, AppBgDarkest)
)

val PlayerBackgroundBrush: Brush = Brush.verticalGradient(
    colors = listOf(AppBgTop, AppBgBottom)
)

object PrismTheme {
    val colors: PrismPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalPrismPalette.current

    val backgroundBrush: Brush
        @Composable
        @ReadOnlyComposable
        get() = Brush.verticalGradient(
            colors = listOf(colors.bgDeep, colors.bgDeeper, colors.bgDarkest)
        )

    val playerBackgroundBrush: Brush
        @Composable
        @ReadOnlyComposable
        get() = Brush.verticalGradient(
            colors = listOf(colors.bgTop, colors.bgBottom)
        )
}

@Composable
fun PrismTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    accentPreset: AccentPreset = AccentPreset.INDIGO,
    darkTheme: Boolean = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    },
    content: @Composable () -> Unit,
) {
    val accentColors = accentPreset.toColors()
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = if (useDynamic) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) buildDarkColorScheme(accentColors) else buildLightColorScheme(accentColors)
    }

    val basePalette = if (darkTheme) DarkPrismPalette else LightPrismPalette
    val resolvedPalette = if (useDynamic) {
        basePalette.copy(
            accent = colorScheme.primary,
            accentSoft = colorScheme.secondary,
            accentBg = colorScheme.primary.copy(alpha = 0.14f),
            surface = colorScheme.surface,
            surface2 = colorScheme.surfaceVariant,
            textPrimary = colorScheme.onSurface,
            textSecondary = colorScheme.onSurfaceVariant,
            bgDarkest = colorScheme.background,
            bgDeeper = colorScheme.background,
            bgDeep = colorScheme.surface,
            isDark = darkTheme,
        )
    } else {
        basePalette.copy(
            accent = accentColors.accent,
            accentSoft = accentColors.accentSoft,
            accentBg = accentColors.accentBg,
            isDark = darkTheme,
        )
    }

    CompositionLocalProvider(LocalPrismPalette provides resolvedPalette) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
    }
}
