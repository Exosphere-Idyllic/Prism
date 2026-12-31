package com.example.prism.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.prism.data.preferences.AccentPreset

// ── Prism App Design System ────────────────────────────────────────────────────
// Single source of truth for all recurring colors. Static defaults are kept for
// non-composable callers (e.g. ColorPainter, default brushes), while reactive
// theming flows through `PrismTheme.colors` (`LocalPrismPalette`).

val AppAccent      = Color(0xFF6366F1)   // Primary indigo accent
val AppAccentSoft  = Color(0xFF818CF8)   // Lighter indigo (selected state, playing bars)
val AppAccentBg    = Color(0x1A6366F1)   // Accent at ~10 % alpha (selected row bg)

val AppTextPrimary   = Color(0xFFF1F5F9) // High-emphasis text
val AppTextSecondary = Color(0xFF64748B) // Low-emphasis / muted text

// Surfaces — three close variants used across cards, buttons, and artwork placeholders
val AppSurface      = Color(0xFF131825)  // Card/mini-player surface
val AppSurface2     = Color(0xFF141B2D)  // Search bar / player button surface
val AppSurface3     = Color(0xFF151B26)  // Song-list artwork placeholder

val AppTrackBg      = Color(0xFF1E293B)  // Seek-bar inactive track
val AppTrackOverlay = Color(0x1AFFFFFF)  // MiniPlayer progress bar track (white 10 %)

// Backgrounds (darkest → dark, used in vertical gradient brushes)
val AppBgTop     = Color(0xFF0D1117)     // Player screen top
val AppBgBottom  = Color(0xFF070B10)     // Player screen bottom
val AppBgDeep    = Color(0xFF0F0F1A)     // Library screen gradient step 1
val AppBgDeeper  = Color(0xFF0B0B12)     // Library screen gradient step 2
val AppBgDarkest = Color(0xFF08080C)     // Library screen gradient step 3

val AppDeleteTint    = Color(0xFFEF4444) // Danger / delete actions
val AppFavoriteColor = Color(0xFFEF4444) // Active favorite heart (same hue as delete)
val AppIconInactive  = Color(0x59F1F5F9) // Inactive icon (35 % alpha white)

@Immutable
data class AccentColors(
    val accent: Color,
    val accentSoft: Color,
    val accentBg: Color,
)

fun AccentPreset.toColors(): AccentColors = when (this) {
    AccentPreset.INDIGO -> AccentColors(
        accent = Color(0xFF6366F1),
        accentSoft = Color(0xFF818CF8),
        accentBg = Color(0x1A6366F1),
    )
    AccentPreset.CYAN -> AccentColors(
        accent = Color(0xFF06B6D4),
        accentSoft = Color(0xFF22D3EE),
        accentBg = Color(0x1A06B6D4),
    )
    AccentPreset.EMERALD -> AccentColors(
        accent = Color(0xFF10B981),
        accentSoft = Color(0xFF34D399),
        accentBg = Color(0x1A10B981),
    )
    AccentPreset.ROSE -> AccentColors(
        accent = Color(0xFFF43F5E),
        accentSoft = Color(0xFFFB7185),
        accentBg = Color(0x1AF43F5E),
    )
    AccentPreset.AMBER -> AccentColors(
        accent = Color(0xFFF59E0B),
        accentSoft = Color(0xFFFBBF24),
        accentBg = Color(0x1AF59E0B),
    )
}

@Immutable
data class PrismPalette(
    val accent: Color,
    val accentSoft: Color,
    val accentBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val trackBg: Color,
    val trackOverlay: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val bgDeep: Color,
    val bgDeeper: Color,
    val bgDarkest: Color,
    val deleteTint: Color,
    val favoriteColor: Color,
    val iconInactive: Color,
    val isDark: Boolean,
)

val DarkPrismPalette = PrismPalette(
    accent = AppAccent,
    accentSoft = AppAccentSoft,
    accentBg = AppAccentBg,
    textPrimary = AppTextPrimary,
    textSecondary = AppTextSecondary,
    surface = AppSurface,
    surface2 = AppSurface2,
    surface3 = AppSurface3,
    trackBg = AppTrackBg,
    trackOverlay = AppTrackOverlay,
    bgTop = AppBgTop,
    bgBottom = AppBgBottom,
    bgDeep = AppBgDeep,
    bgDeeper = AppBgDeeper,
    bgDarkest = AppBgDarkest,
    deleteTint = AppDeleteTint,
    favoriteColor = AppFavoriteColor,
    iconInactive = AppIconInactive,
    isDark = true,
)

val LightPrismPalette = PrismPalette(
    accent = AppAccent,
    accentSoft = Color(0xFF4F46E5),
    accentBg = Color(0x1A6366F1),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF1F5F9),
    surface3 = Color(0xFFE2E8F0),
    trackBg = Color(0xFFCBD5E1),
    trackOverlay = Color(0x1A0F172A),
    bgTop = Color(0xFFEEF2FF),
    bgBottom = Color(0xFFF8FAFC),
    bgDeep = Color(0xFFF8FAFC),
    bgDeeper = Color(0xFFF1F5F9),
    bgDarkest = Color(0xFFE2E8F0),
    deleteTint = Color(0xFFDC2626),
    favoriteColor = Color(0xFFDC2626),
    iconInactive = Color(0x590F172A),
    isDark = false,
)
