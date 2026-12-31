package com.example.prism

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.prism.core.util.StartupMetrics
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.data.preferences.ThemeMode
import com.example.prism.navigation.MainNavigation
import com.example.prism.player.notification.NotificationConstants
import com.example.prism.ui.theme.PrismTheme
import org.koin.compose.KoinContext
import org.koin.compose.koinInject
import timber.log.Timber

class MainActivity : ComponentActivity() {
    private var pendingNavTarget by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        pendingNavTarget = intent?.getStringExtra(NotificationConstants.EXTRA_NAV_TARGET)
        StartupMetrics.mark("MainActivity.onCreate done")  // ← Phase 6

        enableEdgeToEdge()
        setContent {
            StartupMetrics.mark("setContent entry")        // ← Phase 7
            KoinContext {
                val settingsPreferences: SettingsPreferences = koinInject()
                val settings by settingsPreferences.settingsFlow.collectAsStateWithLifecycle(
                    initialValue = SettingsState()
                )
                val useDarkTheme = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                LaunchedEffect(useDarkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = if (useDarkTheme) {
                            androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            androidx.activity.SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT,
                            )
                        }
                    )
                }
                PrismTheme(
                    themeMode = settings.themeMode,
                    dynamicColor = settings.dynamicColorEnabled,
                    accentPreset = settings.accentPreset,
                    darkTheme = useDarkTheme,
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        RequestNotificationPermission()
                        MainNavigation(
                            pendingNavTarget = pendingNavTarget,
                            onNavTargetConsumed = { pendingNavTarget = null },
                        )
                        StartupMetrics.mark("first composition") // ← Phase 8
                        // LaunchedEffect fires after the first frame is committed to the display.
                        LaunchedEffect(Unit) {
                            StartupMetrics.mark("first frame drawn")
                            StartupMetrics.dump()           // ← Final table
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingNavTarget = intent.getStringExtra(NotificationConstants.EXTRA_NAV_TARGET)
        Timber.d("onNewIntent received: %s", intent.action)
    }
}

@Composable
private fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            Timber.w("POST_NOTIFICATIONS denied; custom notification will fall back to native")
        }
    }

    LaunchedEffect(Unit) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
