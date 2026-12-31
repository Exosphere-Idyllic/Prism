package com.example.prism.player.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import com.example.prism.R
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.MediaNotificationAction
import com.example.prism.data.preferences.SettingsState
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Configures Media3's [DefaultMediaNotificationProvider] via [DefaultMediaNotificationProvider.Builder]
 * and optionally replaces the notification body with Prism's custom `RemoteViews` layout
 * (same [NOTIFICATION_ID], `DecoratedCustomViewStyle`, `VISIBILITY_PUBLIC`) when enabled in Settings
 * and `POST_NOTIFICATIONS` is granted.
 *
 * When native mode is active (default), Android 13+ surfaces up to 5 buttons:
 * - Slot 1 (central): Play / Pause
 * - Slot 2 ([CommandButton.SLOT_BACK]): Previous or Seek Back (±Ns)
 * - Slot 3 ([CommandButton.SLOT_FORWARD]): Next or Seek Forward (±Ns)
 * - Slots 4 & 5 ([CommandButton.SLOT_OVERFLOW]): up to 2 user-selected extra actions
 *   from [MediaNotificationAction].
 */
object PrismMediaNotificationProvider {
    const val NOTIFICATION_ID = 1001
    const val CHANNEL_ID = "prism_playback_channel"

    const val COMMAND_TOGGLE_SHUFFLE = "com.example.prism.COMMAND_TOGGLE_SHUFFLE"
    const val COMMAND_CYCLE_REPEAT = "com.example.prism.COMMAND_CYCLE_REPEAT"
    const val COMMAND_TOGGLE_FAVORITE = "com.example.prism.COMMAND_TOGGLE_FAVORITE"

    /**
     * Pure decision rule: custom mode is only used when explicitly enabled by the user
     * AND notification permission is granted (otherwise falls back to native Media3).
     */
    fun shouldUseCustomNotification(
        customEnabled: Boolean,
        hasNotificationPermission: Boolean,
    ): Boolean = customEnabled && hasNotificationPermission

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Removes the legacy `prism_quick_controls_channel` previously used by the removed
     * second notification (`1002`).
     */
    fun deleteLegacyChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(NotificationConstants.LEGACY_QUICK_CONTROLS_CHANNEL_ID) != null) {
                manager.deleteNotificationChannel(NotificationConstants.LEGACY_QUICK_CONTROLS_CHANNEL_ID)
            }
            manager.cancel(NotificationConstants.LEGACY_QUICK_CONTROLS_NOTIFICATION_ID)
        }
    }

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        isCustomEnabled: () -> Boolean = { false },
        isFavorite: () -> Boolean = { false },
        isPillVisible: () -> Boolean = { false },
        floatingMode: () -> FloatingExperienceMode = { FloatingExperienceMode.OVERLAY },
        permissionChecker: () -> Boolean = { hasNotificationPermission(context) },
    ): MediaNotification.Provider {
        val defaultProvider = DefaultMediaNotificationProvider.Builder(context)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notification_channel_playback)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_stat_prism)
            }

        return object : MediaNotification.Provider {
            private var pendingArtworkFuture: ListenableFuture<Bitmap>? = null
            private var lastArtworkUri: Uri? = null
            private var lastArtworkBitmap: Bitmap? = null

            override fun createNotification(
                mediaSession: MediaSession,
                customLayout: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback,
            ): MediaNotification {
                if (!shouldUseCustomNotification(isCustomEnabled(), permissionChecker())) {
                    pendingArtworkFuture?.cancel(false)
                    pendingArtworkFuture = null
                    return defaultProvider.createNotification(
                        mediaSession,
                        customLayout,
                        actionFactory,
                        onNotificationChangedCallback,
                    )
                }

                ensureChannel(context)
                val player = mediaSession.player
                val metadata = player.mediaMetadata
                val title = metadata.title?.toString().orEmpty().ifBlank { context.getString(R.string.app_name) }
                val artist = metadata.artist?.toString().orEmpty()
                val artworkUri = metadata.artworkUri

                val initialArtwork = when {
                    artworkUri == null -> {
                        pendingArtworkFuture?.cancel(false)
                        pendingArtworkFuture = null
                        lastArtworkUri = null
                        lastArtworkBitmap = null
                        null
                    }
                    artworkUri == lastArtworkUri -> lastArtworkBitmap
                    else -> null
                }

                val notification = buildCustomNotification(
                    context = context,
                    mediaSession = mediaSession,
                    actionFactory = actionFactory,
                    title = title,
                    artist = artist,
                    isPlaying = player.isPlaying,
                    isFavorite = isFavorite(),
                    isPillVisible = isPillVisible(),
                    floatingMode = floatingMode(),
                    artwork = initialArtwork,
                )

                if (artworkUri != null && artworkUri != lastArtworkUri) {
                    pendingArtworkFuture?.cancel(false)
                    val future = mediaSession.bitmapLoader.loadBitmapFromMetadata(metadata)
                    if (future != null) {
                        pendingArtworkFuture = future
                        val expectedUri = artworkUri
                        Futures.addCallback(
                            future,
                            object : FutureCallback<Bitmap> {
                                override fun onSuccess(result: Bitmap) {
                                    if (pendingArtworkFuture !== future) return
                                    if (!shouldUseCustomNotification(isCustomEnabled(), permissionChecker())) return
                                    lastArtworkUri = expectedUri
                                    lastArtworkBitmap = result
                                    val updated = buildCustomNotification(
                                        context = context,
                                        mediaSession = mediaSession,
                                        actionFactory = actionFactory,
                                        title = title,
                                        artist = artist,
                                        isPlaying = player.isPlaying,
                                        isFavorite = isFavorite(),
                                        isPillVisible = isPillVisible(),
                                        floatingMode = floatingMode(),
                                        artwork = result,
                                    )
                                    onNotificationChangedCallback.onNotificationChanged(
                                        MediaNotification(NOTIFICATION_ID, updated)
                                    )
                                }

                                override fun onFailure(t: Throwable) {
                                    if (pendingArtworkFuture === future) {
                                        pendingArtworkFuture = null
                                    }
                                }
                            },
                            ContextCompat.getMainExecutor(context),
                        )
                    }
                }

                return MediaNotification(NOTIFICATION_ID, notification)
            }

            override fun handleCustomCommand(
                session: MediaSession,
                action: String,
                extras: Bundle,
            ): Boolean {
                return defaultProvider.handleCustomCommand(session, action, extras)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildCustomNotification(
        context: Context,
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        title: CharSequence,
        artist: CharSequence,
        isPlaying: Boolean,
        isFavorite: Boolean,
        isPillVisible: Boolean,
        floatingMode: FloatingExperienceMode,
        artwork: Bitmap?,
    ): android.app.Notification {
        val model = CustomNotificationViewsBuilder.Model(
            title = title,
            artist = artist,
            isPlaying = isPlaying,
            isFavorite = isFavorite,
            isPillVisible = isPillVisible,
            floatingMode = floatingMode,
            artwork = artwork,
            prevPendingIntent = actionFactory.createMediaActionPendingIntent(
                mediaSession,
                Player.COMMAND_SEEK_TO_PREVIOUS.toLong(),
            ),
            playPausePendingIntent = actionFactory.createMediaActionPendingIntent(
                mediaSession,
                Player.COMMAND_PLAY_PAUSE.toLong(),
            ),
            nextPendingIntent = actionFactory.createMediaActionPendingIntent(
                mediaSession,
                Player.COMMAND_SEEK_TO_NEXT.toLong(),
            ),
        )

        val collapsedView = CustomNotificationViewsBuilder.buildCollapsed(context, model)
        val expandedView = CustomNotificationViewsBuilder.buildExpanded(context, model)

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_prism)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(mediaSession.sessionActivity)
            .setDeleteIntent(actionFactory.createNotificationDismissalIntent(mediaSession))
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsedView)
            .setCustomBigContentView(expandedView)
            .build()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_playback),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.notification_channel_playback_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Pure helper returning the ordered list of extra [MediaNotificationAction]s (at most 2,
     * deduplicated, excluding [MediaNotificationAction.NONE]).
     */
    fun resolveExtraActions(
        primary: MediaNotificationAction,
        secondary: MediaNotificationAction,
    ): List<MediaNotificationAction> {
        val result = ArrayList<MediaNotificationAction>(2)
        if (primary != MediaNotificationAction.NONE) {
            result.add(primary)
        }
        if (secondary != MediaNotificationAction.NONE && secondary != primary) {
            result.add(secondary)
        }
        return result
    }

    /**
     * Builds the [CommandButton] list to supply to [MediaSession.setMediaButtonPreferences].
     */
    @OptIn(UnstableApi::class)
    fun buildMediaButtonPreferences(
        context: Context,
        settings: SettingsState,
        shuffleEnabled: Boolean,
        repeatMode: Int,
        isFavorite: Boolean,
        hasCurrentSong: Boolean,
    ): ImmutableList<CommandButton> {
        val builder = ImmutableList.builder<CommandButton>()

        if (settings.mediaNotifUseSeekButtons) {
            val seconds = SettingsState.normalizeSeekIncrement(settings.seekIncrementSeconds)
            val backIcon = when (seconds) {
                5 -> CommandButton.ICON_SKIP_BACK_5
                15 -> CommandButton.ICON_SKIP_BACK_15
                30 -> CommandButton.ICON_SKIP_BACK_30
                else -> CommandButton.ICON_SKIP_BACK_10
            }
            val forwardIcon = when (seconds) {
                5 -> CommandButton.ICON_SKIP_FORWARD_5
                15 -> CommandButton.ICON_SKIP_FORWARD_15
                30 -> CommandButton.ICON_SKIP_FORWARD_30
                else -> CommandButton.ICON_SKIP_FORWARD_10
            }
            builder.add(
                CommandButton.Builder(backIcon)
                    .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                    .setDisplayName(context.getString(R.string.media_btn_seek_back, seconds))
                    .setSlots(CommandButton.SLOT_BACK)
                    .build()
            )
            builder.add(
                CommandButton.Builder(forwardIcon)
                    .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                    .setDisplayName(context.getString(R.string.media_btn_seek_forward, seconds))
                    .setSlots(CommandButton.SLOT_FORWARD)
                    .build()
            )
        }

        val extras = resolveExtraActions(
            primary = settings.mediaNotifPrimaryExtra,
            secondary = settings.mediaNotifSecondaryExtra,
        )
        for (action in extras) {
            when (action) {
                MediaNotificationAction.FAVORITE -> {
                    builder.add(
                        CommandButton.Builder(
                            if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
                        )
                            .setDisplayName(
                                context.getString(
                                    if (isFavorite) R.string.media_btn_unfavorite else R.string.media_btn_favorite
                                )
                            )
                            .setSessionCommand(SessionCommand(COMMAND_TOGGLE_FAVORITE, Bundle.EMPTY))
                            .setSlots(CommandButton.SLOT_OVERFLOW)
                            .setEnabled(hasCurrentSong)
                            .build()
                    )
                }
                MediaNotificationAction.SHUFFLE -> {
                    builder.add(
                        CommandButton.Builder(
                            if (shuffleEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF
                        )
                            .setDisplayName(
                                context.getString(
                                    if (shuffleEnabled) R.string.media_btn_shuffle_on else R.string.media_btn_shuffle_off
                                )
                            )
                            .setSessionCommand(SessionCommand(COMMAND_TOGGLE_SHUFFLE, Bundle.EMPTY))
                            .setSlots(CommandButton.SLOT_OVERFLOW)
                            .setEnabled(true)
                            .build()
                    )
                }
                MediaNotificationAction.REPEAT -> {
                    val (icon, labelRes) = when (repeatMode) {
                        Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE to R.string.media_btn_repeat_one
                        Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL to R.string.media_btn_repeat_all
                        else -> CommandButton.ICON_REPEAT_OFF to R.string.media_btn_repeat_off
                    }
                    builder.add(
                        CommandButton.Builder(icon)
                            .setDisplayName(context.getString(labelRes))
                            .setSessionCommand(SessionCommand(COMMAND_CYCLE_REPEAT, Bundle.EMPTY))
                            .setSlots(CommandButton.SLOT_OVERFLOW)
                            .setEnabled(true)
                            .build()
                    )
                }
                MediaNotificationAction.NONE -> Unit
            }
        }

        return builder.build()
    }
}
