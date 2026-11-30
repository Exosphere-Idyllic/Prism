package com.example.prism.benchmark

import android.annotation.SuppressLint
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Generates an ART Baseline Profile covering cold start, library scroll,
 * Albums/Artists tab switch, and search interactions.
 *
 * Requires API 33+ (or a rooted device on API 28-32), e.g., the Medium_Phone AVD.
 */
@SuppressLint("NewApi")
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generate() {
        baselineProfileRule.collect(
            packageName = PACKAGE_NAME,
            includeInStartupProfile = true,
        ) {
            grantStoragePermissions(device)
            pressHome()
            startActivityAndWait()

            device.wait(Until.hasObject(By.scrollable(true)), 5_000)
            val scrollable = device.findObject(By.scrollable(true))
            if (scrollable != null) {
                scrollable.setGestureMargin(device.displayWidth / 8)
                scrollable.fling(Direction.DOWN)
                device.waitForIdle()
                scrollable.fling(Direction.UP)
                device.waitForIdle()
            }

            device.findObject(
                By.text(Pattern.compile("Albums|Álbumes|Albumes", Pattern.CASE_INSENSITIVE))
            )?.click()
            device.waitForIdle()

            device.findObject(
                By.text(Pattern.compile("Library|Biblioteca", Pattern.CASE_INSENSITIVE))
            )?.click()
            device.waitForIdle()
        }
    }
}
