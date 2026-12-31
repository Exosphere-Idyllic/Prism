package com.example.prism.player.notification

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import com.example.prism.MainActivity
import com.example.prism.R
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.ui.floating.BubbleActivity

/**
 * Builds the collapsed and expanded [RemoteViews] for Prism's custom foreground notification.
 *
 * - Collapsed: artwork, title, artist, Previous, Play/Pause, Next (icons with contentDescription).
 * - Expanded: artwork, title, artist, Favorite, Previous, Play/Pause, Next, EQ, Pill/Window.
 */
object CustomNotificationViewsBuilder {

    private const val REQ_CODE_EQ = 11
    private const val REQ_CODE_PILL_BROADCAST = 12
    private const val REQ_CODE_FAVORITE = 13
    private const val REQ_CODE_COMPACT_WINDOW = 15

    data class Model(
        val title: CharSequence,
        val artist: CharSequence,
        val isPlaying: Boolean,
        val isFavorite: Boolean,
        val isPillVisible: Boolean,
        val floatingMode: FloatingExperienceMode,
        val artwork: Bitmap?,
        val prevPendingIntent: PendingIntent,
        val playPausePendingIntent: PendingIntent,
        val nextPendingIntent: PendingIntent,
    )

    fun buildCollapsed(context: Context, model: Model): RemoteViews {
        val playPauseIcon = if (model.isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val playPauseDesc = context.getString(
            if (model.isPlaying) R.string.overlay_pause else R.string.overlay_play
        )

        return RemoteViews(context.packageName, R.layout.notification_independent_collapsed).apply {
            setTextViewText(R.id.tv_title_collapsed, model.title)
            setTextViewText(R.id.tv_artist_collapsed, model.artist)
            if (model.artwork != null) {
                setImageViewBitmap(R.id.iv_artwork_collapsed, model.artwork)
            } else {
                setImageViewResource(R.id.iv_artwork_collapsed, R.mipmap.ic_launcher)
            }
            setImageViewResource(R.id.btn_play_pause_collapsed, playPauseIcon)
            setContentDescription(R.id.btn_prev_collapsed, context.getString(R.string.cd_previous))
            setContentDescription(R.id.btn_play_pause_collapsed, playPauseDesc)
            setContentDescription(R.id.btn_next_collapsed, context.getString(R.string.cd_next))
            setOnClickPendingIntent(R.id.btn_prev_collapsed, model.prevPendingIntent)
            setOnClickPendingIntent(R.id.btn_play_pause_collapsed, model.playPausePendingIntent)
            setOnClickPendingIntent(R.id.btn_next_collapsed, model.nextPendingIntent)
        }
    }

    fun buildExpanded(context: Context, model: Model): RemoteViews {
        val playPauseIcon = if (model.isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val playPauseDesc = context.getString(
            if (model.isPlaying) R.string.overlay_pause else R.string.overlay_play
        )
        val favIcon = if (model.isFavorite) R.drawable.ic_notif_fav_filled else R.drawable.ic_notif_fav_border
        val favDesc = context.getString(
            if (model.isFavorite) R.string.media_btn_unfavorite else R.string.media_btn_favorite
        )
        val eqPending = buildEqualizerPendingIntent(context)
        val favPending = buildBroadcastPendingIntent(
            context,
            REQ_CODE_FAVORITE,
            NotificationActionReceiver.ACTION_TOGGLE_FAVORITE,
        )
        val pillPending = buildFloatingPendingIntent(context, model.floatingMode)
        val pillDesc = when (model.floatingMode) {
            FloatingExperienceMode.OVERLAY -> context.getString(
                if (model.isPillVisible) R.string.notif_action_hide_pill else R.string.notif_action_pill
            )
            FloatingExperienceMode.BUBBLE -> context.getString(R.string.notif_action_compact_window)
            FloatingExperienceMode.OFF -> ""
        }

        return RemoteViews(context.packageName, R.layout.notification_independent_expanded).apply {
            setTextViewText(R.id.tv_title_expanded, model.title)
            setTextViewText(R.id.tv_artist_expanded, model.artist)
            if (model.artwork != null) {
                setImageViewBitmap(R.id.iv_artwork_expanded, model.artwork)
            } else {
                setImageViewResource(R.id.iv_artwork_expanded, R.mipmap.ic_launcher)
            }
            setImageViewResource(R.id.btn_fav_expanded, favIcon)
            setImageViewResource(R.id.btn_play_pause_expanded, playPauseIcon)
            setContentDescription(R.id.btn_fav_expanded, favDesc)
            setContentDescription(R.id.btn_prev_expanded, context.getString(R.string.cd_previous))
            setContentDescription(R.id.btn_play_pause_expanded, playPauseDesc)
            setContentDescription(R.id.btn_next_expanded, context.getString(R.string.cd_next))
            setContentDescription(R.id.btn_eq_expanded, context.getString(R.string.overlay_open_eq))
            setOnClickPendingIntent(R.id.btn_fav_expanded, favPending)
            setOnClickPendingIntent(R.id.btn_prev_expanded, model.prevPendingIntent)
            setOnClickPendingIntent(R.id.btn_play_pause_expanded, model.playPausePendingIntent)
            setOnClickPendingIntent(R.id.btn_next_expanded, model.nextPendingIntent)
            setOnClickPendingIntent(R.id.btn_eq_expanded, eqPending)

            if (pillPending != null) {
                setViewVisibility(R.id.btn_pill_expanded, View.VISIBLE)
                setContentDescription(R.id.btn_pill_expanded, pillDesc)
                setOnClickPendingIntent(R.id.btn_pill_expanded, pillPending)
            } else {
                setViewVisibility(R.id.btn_pill_expanded, View.GONE)
            }
        }
    }

    /**
     * Builds the [PendingIntent.getActivity] targeting [MainActivity] with
     * [NotificationConstants.NAV_TARGET_EQUALIZER], allowing EQ to open even when the app is closed.
     */
    fun buildEqualizerPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(NotificationConstants.EXTRA_NAV_TARGET, NotificationConstants.NAV_TARGET_EQUALIZER)
        }
        return PendingIntent.getActivity(
            context,
            REQ_CODE_EQ,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun buildFloatingPendingIntent(
        context: Context,
        floatingMode: FloatingExperienceMode,
    ): PendingIntent? = when (floatingMode) {
        FloatingExperienceMode.OVERLAY -> buildBroadcastPendingIntent(
            context,
            REQ_CODE_PILL_BROADCAST,
            NotificationActionReceiver.ACTION_TOGGLE_PILL,
        )
        FloatingExperienceMode.BUBBLE -> {
            val compactIntent = Intent(context, BubbleActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            PendingIntent.getActivity(
                context,
                REQ_CODE_COMPACT_WINDOW,
                compactIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        FloatingExperienceMode.OFF -> null
    }

    private fun buildBroadcastPendingIntent(
        context: Context,
        requestCode: Int,
        action: String,
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
