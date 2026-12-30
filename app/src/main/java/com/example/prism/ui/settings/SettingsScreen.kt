package com.example.prism.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.prism.R
import com.example.prism.data.preferences.AccentPreset
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.MediaNotificationAction
import com.example.prism.data.preferences.QuickNotificationBehavior
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.player.floating.OverlayPermissionHelper
import com.example.prism.ui.components.PrismScreenTopBar
import com.example.prism.ui.floating.BubbleActivity
import com.example.prism.ui.theme.PrismTheme
import com.example.prism.ui.theme.toColors
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val isFloatingVisible by viewModel.isFloatingVisible.collectAsStateWithLifecycle()
    val hasOverlayPermission by viewModel.hasOverlayPermission.collectAsStateWithLifecycle()
    val hasNotificationPermission by viewModel.hasNotificationPermission.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions(context)
        onPauseOrDispose { }
    }

    SettingsContent(
        settings = settings,
        isFloatingVisible = isFloatingVisible,
        hasOverlayPermission = hasOverlayPermission,
        hasNotificationPermission = hasNotificationPermission,
        onBack = onBack,
        onThemeModeSelected = viewModel::setThemeMode,
        onDynamicColorChanged = viewModel::setDynamicColorEnabled,
        onAccentPresetSelected = viewModel::setAccentPreset,
        onQuickControlsNotifChanged = viewModel::setQuickControlsNotificationEnabled,
        onQuickNotificationBehaviorSelected = viewModel::setQuickNotificationBehavior,
        onMediaPrimaryExtraSelected = viewModel::setMediaNotifPrimaryExtra,
        onMediaSecondaryExtraSelected = viewModel::setMediaNotifSecondaryExtra,
        onMediaUseSeekButtonsChanged = viewModel::setMediaNotifUseSeekButtons,
        onFloatingModeSelected = viewModel::setFloatingMode,
        onAutoShowFloatingChanged = viewModel::setAutoShowFloatingOnBackground,
        onFloatingAutoCollapseChanged = viewModel::setFloatingAutoCollapse,
        onSeekIncrementSelected = viewModel::setSeekIncrementSeconds,
        onPauseOnDisconnectChanged = viewModel::setPauseOnHeadsetDisconnect,
        onStopOnTaskRemovedChanged = viewModel::setStopOnTaskRemoved,
        onRememberPlaybackChanged = viewModel::setRememberPlaybackState,
        onLockScreenSessionChanged = viewModel::setLockScreenSessionEnabled,
        onRequestOverlayPermission = { OverlayPermissionHelper.openOverlaySettings(context) },
        onOpenNotificationSettings = {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
            }
            context.startActivity(intent)
        },
        onToggleFloatingPreview = {
            when (settings.floatingMode) {
                FloatingExperienceMode.OVERLAY -> viewModel.toggleFloatingPreview()
                FloatingExperienceMode.BUBBLE -> {
                    context.startActivity(Intent(context, BubbleActivity::class.java))
                }
                FloatingExperienceMode.OFF -> Unit
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsContent(
    settings: SettingsState,
    isFloatingVisible: Boolean,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    onBack: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onAccentPresetSelected: (AccentPreset) -> Unit,
    onQuickControlsNotifChanged: (Boolean) -> Unit,
    onQuickNotificationBehaviorSelected: (QuickNotificationBehavior) -> Unit,
    onMediaPrimaryExtraSelected: (MediaNotificationAction) -> Unit,
    onMediaSecondaryExtraSelected: (MediaNotificationAction) -> Unit,
    onMediaUseSeekButtonsChanged: (Boolean) -> Unit,
    onFloatingModeSelected: (FloatingExperienceMode) -> Unit,
    onAutoShowFloatingChanged: (Boolean) -> Unit,
    onFloatingAutoCollapseChanged: (Boolean) -> Unit,
    onSeekIncrementSelected: (Int) -> Unit,
    onPauseOnDisconnectChanged: (Boolean) -> Unit,
    onStopOnTaskRemovedChanged: (Boolean) -> Unit,
    onRememberPlaybackChanged: (Boolean) -> Unit,
    onLockScreenSessionChanged: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onToggleFloatingPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PrismTheme.colors

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(brush = PrismTheme.backgroundBrush),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            PrismScreenTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
                centeredTitle = false,
                letterSpacing = 0.sp,
                titleSize = 20.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // ── Section 1: Appearance & Themes ──────────────────────────
                item(key = "themes_section") {
                    SettingsSectionCard(
                        icon = Icons.Default.Palette,
                        title = stringResource(R.string.settings_section_themes),
                    ) {
                        SettingsLabel(stringResource(R.string.settings_theme_mode))
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                val label = when (mode) {
                                    ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                                    ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                                    ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                                }
                                SettingsFilterChip(
                                    selected = settings.themeMode == mode,
                                    label = label,
                                    onClick = { onThemeModeSelected(mode) },
                                )
                            }
                        }

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            SettingsDivider()
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_dynamic_color),
                                subtitle = stringResource(R.string.settings_dynamic_color_desc),
                                checked = settings.dynamicColorEnabled,
                                onCheckedChange = onDynamicColorChanged,
                            )
                        }

                        if (!settings.dynamicColorEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                            SettingsDivider()
                            SettingsLabel(stringResource(R.string.settings_accent_color))
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AccentPreset.entries.forEach { preset ->
                                    val presetColor = preset.toColors().accent
                                    val selected = settings.accentPreset == preset
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(presetColor)
                                            .then(
                                                if (selected) {
                                                    Modifier.border(2.5.dp, colors.textPrimary, CircleShape)
                                                } else {
                                                    Modifier
                                                }
                                            )
                                            .clickable { onAccentPresetSelected(preset) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = preset.name,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ── Section 2: Notifications & Media3 Controls ──────────────
                item(key = "media_controls_section") {
                    SettingsSectionCard(
                        icon = Icons.Default.Notifications,
                        title = stringResource(R.string.settings_section_media_controls),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    if (hasNotificationPermission) {
                                        R.string.settings_permission_granted
                                    } else {
                                        R.string.settings_permission_missing
                                    }
                                ),
                                color = if (hasNotificationPermission) colors.accentSoft else colors.deleteTint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            OutlinedButton(onClick = onOpenNotificationSettings) {
                                Text(
                                    text = stringResource(R.string.settings_manage_notifications),
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        SettingsDivider()

                        SettingsLabel(stringResource(R.string.settings_media_btn_slot_1))
                        Spacer(modifier = Modifier.height(6.dp))
                        MediaActionChipRow(
                            selected = settings.mediaNotifPrimaryExtra,
                            onSelected = onMediaPrimaryExtraSelected,
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        SettingsLabel(stringResource(R.string.settings_media_btn_slot_2))
                        Spacer(modifier = Modifier.height(6.dp))
                        MediaActionChipRow(
                            selected = settings.mediaNotifSecondaryExtra,
                            onSelected = onMediaSecondaryExtraSelected,
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.settings_media_btn_hint),
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                        )

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_media_use_seek),
                            subtitle = stringResource(R.string.settings_media_use_seek_desc),
                            checked = settings.mediaNotifUseSeekButtons,
                            onCheckedChange = onMediaUseSeekButtonsChanged,
                        )

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_quick_controls_notif),
                            subtitle = stringResource(R.string.settings_quick_controls_notif_desc),
                            checked = settings.quickControlsNotificationEnabled,
                            onCheckedChange = onQuickControlsNotifChanged,
                        )

                        if (settings.quickControlsNotificationEnabled) {
                            Spacer(modifier = Modifier.height(10.dp))
                            SettingsLabel(stringResource(R.string.settings_quick_notif_behavior))
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                QuickNotificationBehavior.entries.forEach { behavior ->
                                    val label = when (behavior) {
                                        QuickNotificationBehavior.ALWAYS_WITH_SESSION ->
                                            stringResource(R.string.settings_quick_notif_always)
                                        QuickNotificationBehavior.ONLY_WHILE_PLAYING ->
                                            stringResource(R.string.settings_quick_notif_playing_only)
                                    }
                                    SettingsFilterChip(
                                        selected = settings.quickNotificationBehavior == behavior,
                                        label = label,
                                        onClick = { onQuickNotificationBehaviorSelected(behavior) },
                                    )
                                }
                            }
                        }
                    }
                }

                // ── Section 3: Floating Experience ──────────────────────────
                item(key = "floating_section") {
                    SettingsSectionCard(
                        icon = Icons.Default.PictureInPictureAlt,
                        title = stringResource(R.string.settings_section_floating),
                    ) {
                        SettingsLabel(stringResource(R.string.settings_floating_mode))
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FloatingExperienceMode.entries.forEach { mode ->
                                val label = when (mode) {
                                    FloatingExperienceMode.OVERLAY -> stringResource(R.string.settings_floating_overlay)
                                    FloatingExperienceMode.BUBBLE -> stringResource(R.string.settings_floating_bubble)
                                    FloatingExperienceMode.OFF -> stringResource(R.string.settings_floating_off)
                                }
                                SettingsFilterChip(
                                    selected = settings.floatingMode == mode,
                                    label = label,
                                    onClick = { onFloatingModeSelected(mode) },
                                )
                            }
                        }

                        if (settings.floatingMode == FloatingExperienceMode.BUBBLE) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.settings_compact_window_note),
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                            )
                        }

                        if (settings.floatingMode == FloatingExperienceMode.OVERLAY && !hasOverlayPermission) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onRequestOverlayPermission,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_grant_overlay_permission),
                                    color = colors.accentSoft,
                                )
                            }
                        }

                        if (settings.floatingMode != FloatingExperienceMode.OFF) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = onToggleFloatingPreview,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = when (settings.floatingMode) {
                                        FloatingExperienceMode.OVERLAY -> stringResource(
                                            if (isFloatingVisible) {
                                                R.string.settings_hide_overlay
                                            } else {
                                                R.string.settings_show_overlay
                                            }
                                        )
                                        FloatingExperienceMode.BUBBLE -> stringResource(R.string.settings_preview_bubble)
                                        FloatingExperienceMode.OFF -> ""
                                    },
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        if (settings.floatingMode == FloatingExperienceMode.OVERLAY) {
                            SettingsDivider()
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_auto_show_floating),
                                subtitle = stringResource(R.string.settings_auto_show_floating_desc),
                                checked = settings.autoShowFloatingOnBackground,
                                onCheckedChange = onAutoShowFloatingChanged,
                            )
                            SettingsDivider()
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_floating_auto_collapse),
                                subtitle = stringResource(R.string.settings_floating_auto_collapse_desc),
                                checked = settings.floatingAutoCollapse,
                                onCheckedChange = onFloatingAutoCollapseChanged,
                            )
                        }
                    }
                }

                // ── Section 4: Audio, Bluetooth & Playback ──────────────────
                item(key = "playback_section") {
                    SettingsSectionCard(
                        icon = Icons.Default.Headphones,
                        title = stringResource(R.string.settings_section_playback),
                    ) {
                        SettingsLabel(stringResource(R.string.settings_seek_increment))
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SettingsState.ALLOWED_SEEK_INCREMENTS.forEach { seconds ->
                                SettingsFilterChip(
                                    selected = settings.seekIncrementSeconds == seconds,
                                    label = stringResource(R.string.settings_seek_seconds_format, seconds),
                                    onClick = { onSeekIncrementSelected(seconds) },
                                )
                            }
                        }

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_pause_on_disconnect),
                            subtitle = stringResource(R.string.settings_pause_on_disconnect_desc),
                            checked = settings.pauseOnHeadsetDisconnect,
                            onCheckedChange = onPauseOnDisconnectChanged,
                        )

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_stop_on_task_removed),
                            subtitle = stringResource(R.string.settings_stop_on_task_removed_desc),
                            checked = settings.stopOnTaskRemoved,
                            onCheckedChange = onStopOnTaskRemovedChanged,
                        )

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_remember_playback),
                            subtitle = stringResource(R.string.settings_remember_playback_desc),
                            checked = settings.rememberPlaybackState,
                            onCheckedChange = onRememberPlaybackChanged,
                        )

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_lock_screen_session),
                            subtitle = stringResource(R.string.settings_lock_screen_session_desc),
                            checked = settings.lockScreenSessionEnabled,
                            onCheckedChange = onLockScreenSessionChanged,
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaActionChipRow(
    selected: MediaNotificationAction,
    onSelected: (MediaNotificationAction) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MediaNotificationAction.entries.forEach { action ->
            val label = when (action) {
                MediaNotificationAction.FAVORITE -> stringResource(R.string.settings_action_favorite)
                MediaNotificationAction.SHUFFLE -> stringResource(R.string.settings_action_shuffle)
                MediaNotificationAction.REPEAT -> stringResource(R.string.settings_action_repeat)
                MediaNotificationAction.NONE -> stringResource(R.string.settings_action_none)
            }
            SettingsFilterChip(
                selected = selected == action,
                label = label,
                onClick = { onSelected(action) },
            )
        }
    }
}

@Composable
private fun SettingsFilterChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    val colors = PrismTheme.colors
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.accentBg,
            selectedLabelColor = colors.accentSoft,
            containerColor = colors.surface2,
            labelColor = colors.textPrimary,
        ),
    )
}

@Composable
private fun SettingsLabel(text: String) {
    Text(
        text = text,
        color = PrismTheme.colors.textSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun SettingsDivider() {
    Spacer(modifier = Modifier.height(12.dp))
    HorizontalDivider(color = PrismTheme.colors.trackBg.copy(alpha = 0.6f))
    Spacer(modifier = Modifier.height(12.dp))
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = PrismTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .padding(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(bottom = 14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentSoft,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = PrismTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surface2,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF08080C, widthDp = 390, heightDp = 844)
@Composable
private fun SettingsContentPreview() {
    PrismTheme {
        SettingsContent(
            settings = SettingsState(),
            isFloatingVisible = false,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            onBack = {},
            onThemeModeSelected = {},
            onDynamicColorChanged = {},
            onAccentPresetSelected = {},
            onQuickControlsNotifChanged = {},
            onQuickNotificationBehaviorSelected = {},
            onMediaPrimaryExtraSelected = {},
            onMediaSecondaryExtraSelected = {},
            onMediaUseSeekButtonsChanged = {},
            onFloatingModeSelected = {},
            onAutoShowFloatingChanged = {},
            onFloatingAutoCollapseChanged = {},
            onSeekIncrementSelected = {},
            onPauseOnDisconnectChanged = {},
            onStopOnTaskRemovedChanged = {},
            onRememberPlaybackChanged = {},
            onLockScreenSessionChanged = {},
            onRequestOverlayPermission = {},
            onOpenNotificationSettings = {},
            onToggleFloatingPreview = {},
        )
    }
}
