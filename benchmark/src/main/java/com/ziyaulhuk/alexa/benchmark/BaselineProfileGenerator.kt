package com.ziyaulhuk.alexa.benchmark

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the app's baseline profile: cold start plus the main navigation
 * paths. Run with `gradlew :app:generateBaselineProfile` on a connected device;
 * the resulting profile is packaged into the APK and cuts startup time and
 * first-interaction jank on all devices.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    private val packageName = "com.ziyaulhuk.alexa"

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = packageName,
        profileBlock = {
            pressHome()
            startActivityAndWait(
                Intent(Intent.ACTION_MAIN)
                    .setClassName(packageName, "$packageName.ui.MainActivity")
                    .addCategory(Intent.CATEGORY_LAUNCHER),
            )
            // Best-effort: exercise tab navigation when a session is present so
            // the dashboard and list screens are profiled too. The cold-start
            // path above is the critical part of the profile; a missing tab
            // (no signed-in session) is not an error.
            listOf("Devices", "Settings").forEach { tab ->
                try {
                    val obj = device.findObject(By.text(tab))
                    obj.wait({ it.isClickable() }, 1500)
                    obj.click()
                } catch (e: Exception) {
                    // Tab not present or not ready yet; skip it.
                }
            }
        },
    )
}
