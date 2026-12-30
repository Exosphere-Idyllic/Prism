package com.example.prism.player.floating

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.prism.MainActivity
import com.example.prism.R
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.PlaybackManager
import com.example.prism.player.notification.IndependentNotificationManager
import com.example.prism.ui.floating.DynamicIslandOverlay
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.math.roundToInt

/**
 * Overlay service that renders Prism's Dynamic Island pill over other apps
 * without duplicating [androidx.media3.session.MediaSession] state.
 */
class FloatingOverlayService : LifecycleService(), SavedStateRegistryOwner {

    companion object {
        const val EXTRA_START_FOREGROUND = "extra_start_foreground"
        const val CHANNEL_ID = "prism_overlay_channel"
        const val NOTIFICATION_ID = 1003

        private const val INITIAL_TOP_MARGIN_DP = 12f
        private const val MIN_VERTICAL_MARGIN_DP = 8f

        internal fun calculateInitialMarginY(topInsetPx: Int, density: Float): Int {
            return topInsetPx.coerceAtLeast(0) + (INITIAL_TOP_MARGIN_DP * density).roundToInt()
        }

        internal fun calculateMinY(topInsetPx: Int, density: Float): Int {
            return topInsetPx.coerceAtLeast(0) + (MIN_VERTICAL_MARGIN_DP * density).roundToInt()
        }

        internal fun clampOverlayPosition(
            x: Int,
            y: Int,
            screenW: Int,
            screenH: Int,
            viewW: Int,
            viewH: Int,
            topInsetPx: Int,
            density: Float,
        ): Pair<Int, Int> {
            val safeViewW = viewW.coerceAtLeast(1)
            val safeViewH = viewH.coerceAtLeast(1)
            val maxOffsetX = ((screenW - safeViewW) / 2).coerceAtLeast(0)
            val minY = calculateMinY(topInsetPx, density)
            val maxY = (screenH - safeViewH - minY).coerceAtLeast(minY)
            return x.coerceIn(-maxOffsetX, maxOffsetX) to y.coerceIn(minY, maxY)
        }

        internal fun shouldUpdateOverlayLayout(
            currentW: Int,
            currentH: Int,
            lastW: Int,
            lastH: Int,
        ): Boolean = currentW > 0 && currentH > 0 && (currentW != lastW || currentH != lastH)
    }

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val playbackManager: PlaybackManager by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val floatingController: FloatingExperienceController by inject()
    private val settingsPreferences: SettingsPreferences by inject()
    private val dispatchers: DispatcherProvider by inject()

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var globalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var lastMeasuredWidth: Int = 0
    private var lastMeasuredHeight: Int = 0
    private var isForegroundPromoted: Boolean = false

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)

        if (!OverlayPermissionHelper.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val density = resources.displayMetrics.density
        val initialMarginY = calculateInitialMarginY(resolveTopInsetPx(wm), density)
        // Intentionally avoid setting fitInsetsTypes here so topInsetPx is the single source of
        // truth across OEMs without double-subtracting the status bar height.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = initialMarginY
        }
        layoutParams = params

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@FloatingOverlayService)
            setViewTreeSavedStateRegistryOwner(this@FloatingOverlayService)
            setContent {
                val settings by settingsPreferences.settingsFlow.collectAsState(initial = SettingsState())
                val useDarkTheme = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                PrismTheme(
                    themeMode = settings.themeMode,
                    dynamicColor = settings.dynamicColorEnabled,
                    accentPreset = settings.accentPreset,
                    darkTheme = useDarkTheme,
                ) {
                    val song by playbackManager.currentSong.collectAsState()
                    val isPlaying by playbackManager.isPlayingState.collectAsState()
                    val progress by playbackManager.progressState.collectAsState()
                    val favoriteIds by playlistRepository.getFavoriteSongIds().collectAsState(initial = emptySet())
                    val isFavorite = song?.id in favoriteIds

                    DynamicIslandOverlay(
                        song = song,
                        isPlaying = isPlaying,
                        progressState = progress,
                        isFavorite = isFavorite,
                        autoCollapseEnabled = settings.floatingAutoCollapse,
                        onTogglePlayPause = { playbackManager.togglePlayPause() },
                        onNext = { playbackManager.next() },
                        onPrevious = { playbackManager.previous() },
                        onSeek = { positionMs -> playbackManager.seekTo(positionMs) },
                        onToggleFavorite = {
                            val current = song ?: return@DynamicIslandOverlay
                            lifecycleScope.launch(dispatchers.io) {
                                playlistRepository.toggleFavorite(current)
                            }
                        },
                        onOpenApp = { openMainActivity(target = null) },
                        onOpenEqualizer = {
                            openMainActivity(target = IndependentNotificationManager.NAV_TARGET_EQUALIZER)
                        },
                        onClose = { floatingController.hide() },
                        onDrag = { dx, dy ->
                            val currentParams = this@FloatingOverlayService.layoutParams ?: return@DynamicIslandOverlay
                            val currentWm = windowManager ?: return@DynamicIslandOverlay
                            val (screenW, screenH) = getScreenSizePx(currentWm)
                            val topInsetPx = resolveTopInsetPx(currentWm)
                            val (clampedX, clampedY) = clampOverlayPosition(
                                x = currentParams.x + dx.roundToInt(),
                                y = currentParams.y + dy.roundToInt(),
                                screenW = screenW,
                                screenH = screenH,
                                viewW = width,
                                viewH = height,
                                topInsetPx = topInsetPx,
                                density = resources.displayMetrics.density,
                            )
                            currentParams.x = clampedX
                            currentParams.y = clampedY
                            currentWm.updateViewLayout(this, currentParams)
                        },
                    )
                }
            }
        }
        composeView = view
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val currentW = view.width
            val currentH = view.height
            if (!shouldUpdateOverlayLayout(currentW, currentH, lastMeasuredWidth, lastMeasuredHeight)) {
                return@OnGlobalLayoutListener
            }
            lastMeasuredWidth = currentW
            lastMeasuredHeight = currentH
            view.post {
                if (composeView !== view || !view.isAttachedToWindow) return@post
                val currentParams = layoutParams ?: return@post
                val currentWm = windowManager ?: return@post
                val measuredW = view.width
                val measuredH = view.height
                if (measuredW <= 0 || measuredH <= 0) return@post
                val (screenW, screenH) = getScreenSizePx(currentWm)
                val topInsetPx = resolveTopInsetPx(currentWm)
                val (clampedX, clampedY) = clampOverlayPosition(
                    x = currentParams.x,
                    y = currentParams.y,
                    screenW = screenW,
                    screenH = screenH,
                    viewW = measuredW,
                    viewH = measuredH,
                    topInsetPx = topInsetPx,
                    density = resources.displayMetrics.density,
                )
                // Always keep WRAP_CONTENT so the overlay never locks to stale pixel dimensions.
                currentParams.width = WindowManager.LayoutParams.WRAP_CONTENT
                currentParams.height = WindowManager.LayoutParams.WRAP_CONTENT
                currentParams.x = clampedX
                currentParams.y = clampedY
                runCatching { currentWm.updateViewLayout(view, currentParams) }
            }
        }
        globalLayoutListener = listener
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        windowManager?.addView(view, params)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val shouldStartForeground = intent?.getBooleanExtra(EXTRA_START_FOREGROUND, false) == true
        if (shouldStartForeground && !isForegroundPromoted) {
            promoteToForeground()
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground() {
        createOverlayChannel()
        val notification = buildOverlayForegroundNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        isForegroundPromoted = true
    }

    private fun createOverlayChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_overlay),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = getString(R.string.notification_channel_overlay_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildOverlayForegroundNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            20,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_prism)
            .setContentTitle(getString(R.string.overlay_notif_title))
            .setContentText(getString(R.string.overlay_notif_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    private fun openMainActivity(target: String?) {
        val intent = Intent(this@FloatingOverlayService, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (target != null) {
                putExtra(IndependentNotificationManager.EXTRA_NAV_TARGET, target)
            }
        }
        startActivity(intent)
    }

    private fun resolveTopInsetPx(wm: WindowManager): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = wm.currentWindowMetrics.windowInsets
            val statusBarTop = insets.getInsets(WindowInsets.Type.statusBars()).top
            val cutoutTop = insets.displayCutout?.safeInsetTop ?: 0
            maxOf(statusBarTop, cutoutTop)
        } else {
            val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun getScreenSizePx(wm: WindowManager): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    override fun onDestroy() {
        composeView?.let { view ->
            globalLayoutListener?.let { listener ->
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                }
            }
            runCatching { windowManager?.removeView(view) }
        }
        globalLayoutListener = null
        lastMeasuredWidth = 0
        lastMeasuredHeight = 0
        composeView = null
        if (isForegroundPromoted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForegroundPromoted = false
        }
        (floatingController as? OverlayFloatingController)?.markStopped()
        super.onDestroy()
    }
}
