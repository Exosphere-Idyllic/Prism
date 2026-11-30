package com.example.prism.benchmark

import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

internal const val PACKAGE_NAME = "com.example.prism"

internal fun grantStoragePermissions(device: UiDevice) {
    device.executeShellCommand("pm grant $PACKAGE_NAME android.permission.READ_EXTERNAL_STORAGE")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        device.executeShellCommand("pm grant $PACKAGE_NAME android.permission.READ_MEDIA_AUDIO")
        device.executeShellCommand("pm grant $PACKAGE_NAME android.permission.POST_NOTIFICATIONS")
    }
}

@RunWith(AndroidJUnit4::class)
class ScrollAndSearchBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun scrollLibraryAndAlbums() {
        benchmarkRule.measureRepeated(
            packageName = PACKAGE_NAME,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = 5,
            startupMode = StartupMode.WARM,
            setupBlock = {
                grantStoragePermissions(device)
                pressHome()
                startActivityAndWait()
                device.wait(Until.hasObject(By.scrollable(true)), 5_000)
            },
        ) {
            val scrollable = device.findObject(By.scrollable(true))
            if (scrollable != null) {
                scrollable.setGestureMargin(device.displayWidth / 8)
                scrollable.fling(Direction.DOWN)
                device.waitForIdle()
                scrollable.fling(Direction.UP)
                device.waitForIdle()
            }

            // Switch to Albums tab (localized EN/ES) and fling grid
            val albumsTab = device.findObject(
                By.text(Pattern.compile("Albums|Álbumes|Albumes", Pattern.CASE_INSENSITIVE))
            )
            if (albumsTab != null) {
                albumsTab.click()
                device.waitForIdle()
                val grid = device.findObject(By.scrollable(true))
                if (grid != null) {
                    grid.setGestureMargin(device.displayWidth / 8)
                    grid.fling(Direction.DOWN)
                    device.waitForIdle()
                }
                device.findObject(
                    By.text(Pattern.compile("Library|Biblioteca", Pattern.CASE_INSENSITIVE))
                )?.click()
                device.waitForIdle()
            }
        }
    }

    @Test
    fun searchTyping() {
        benchmarkRule.measureRepeated(
            packageName = PACKAGE_NAME,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = 5,
            startupMode = StartupMode.WARM,
            setupBlock = {
                grantStoragePermissions(device)
                pressHome()
                startActivityAndWait()
                device.wait(Until.hasObject(By.scrollable(true)), 5_000)
            },
        ) {
            val searchBox = device.findObject(By.clazz("android.widget.EditText"))
                ?: device.findObject(
                    By.text(Pattern.compile("Search.*|Buscar.*", Pattern.CASE_INSENSITIVE))
                )
            if (searchBox != null) {
                searchBox.click()
                device.waitForIdle()
                for (ch in listOf("r", "o", "c", "k")) {
                    device.executeShellCommand("input text $ch")
                    Thread.sleep(80)
                }
                device.waitForIdle()
                repeat(4) {
                    device.executeShellCommand("input keyevent 67") // KEYCODE_DEL
                }
                device.waitForIdle()
            }
        }
    }
}
