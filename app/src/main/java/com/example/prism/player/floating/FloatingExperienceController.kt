package com.example.prism.player.floating

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.prism.data.preferences.FloatingExperienceMode
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.ui.floating.BubbleActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Abstraction for the optional floating player experience:
 * - [FloatingExperienceMode.OVERLAY]: floating pill overlay (`FloatingOverlayService`)
 * - [FloatingExperienceMode.BUBBLE]: optional compact window Activity (`BubbleActivity`)
 * - [FloatingExperienceMode.OFF]: disabled (no-op)
 */
interface FloatingExperienceController {
    val isVisible: StateFlow<Boolean>
    val isAutoShown: Boolean get() = false
    fun show()
    fun showAuto() = show()
    fun hide()
    fun hideIfAutoShown() = Unit
    fun toggle()
    fun toggleForMode(mode: FloatingExperienceMode) {
        when (mode) {
            FloatingExperienceMode.OVERLAY -> toggle()
            FloatingExperienceMode.BUBBLE -> showCompactWindow()
            FloatingExperienceMode.OFF -> Unit
        }
    }
    fun showCompactWindow() = Unit
}

class OverlayFloatingController(
    private val context: Context,
    private val settingsPreferences: SettingsPreferences? = null,
) : FloatingExperienceController {

    private val _isVisible = MutableStateFlow(false)
    override val isVisible: StateFlow<Boolean> = _isVisible.asStateFlow()

    @Volatile
    private var _isAutoShown: Boolean = false
    override val isAutoShown: Boolean
        get() = _isAutoShown

    override fun show() {
        startOverlay(autoShown = false)
    }

    override fun showAuto() {
        if (_isVisible.value) return
        startOverlay(autoShown = true)
    }

    private fun startOverlay(autoShown: Boolean) {
        if (!OverlayPermissionHelper.canDrawOverlays(context)) {
            if (!autoShown) {
                OverlayPermissionHelper.openOverlaySettings(context)
            }
            return
        }
        val intent = Intent(context, FloatingOverlayService::class.java)
        val appInForeground = try {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        } catch (_: Exception) {
            false
        }

        val started = if (appInForeground || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            try {
                context.startService(intent)
                true
            } catch (e: IllegalStateException) {
                Timber.w(e, "startService blocked; falling back to startForegroundService")
                startOverlayForeground(intent)
            }
        } else {
            startOverlayForeground(intent)
        }

        if (started) {
            _isAutoShown = autoShown
            _isVisible.value = true
        }
    }

    private fun startOverlayForeground(intent: Intent): Boolean {
        return try {
            intent.putExtra(FloatingOverlayService.EXTRA_START_FOREGROUND, true)
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to start FloatingOverlayService in foreground")
            false
        }
    }

    override fun hide() {
        context.stopService(Intent(context, FloatingOverlayService::class.java))
        _isAutoShown = false
        _isVisible.value = false
    }

    override fun hideIfAutoShown() {
        if (_isAutoShown && _isVisible.value) {
            hide()
        }
    }

    override fun toggle() {
        if (_isVisible.value) hide() else show()
    }

    override fun showCompactWindow() {
        val intent = Intent(context, BubbleActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        context.startActivity(intent)
    }

    internal fun markStopped() {
        _isAutoShown = false
        _isVisible.value = false
    }
}
