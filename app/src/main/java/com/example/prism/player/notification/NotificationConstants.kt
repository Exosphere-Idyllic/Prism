package com.example.prism.player.notification

/**
 * Shared intent extras and navigation targets used by notifications,
 * floating overlays, lock-screen controls, and [com.example.prism.MainActivity].
 */
object NotificationConstants {
    const val EXTRA_NAV_TARGET = "extra_nav_target"
    const val NAV_TARGET_EQUALIZER = "equalizer"
    const val LEGACY_QUICK_CONTROLS_CHANNEL_ID = "prism_quick_controls_channel"
    const val LEGACY_QUICK_CONTROLS_NOTIFICATION_ID = 1002
}
