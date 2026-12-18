// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.benchmark

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class UiBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    // The self-instrumenting APK is packaged as <selected benchmark application ID>.test.
    private val targetPackage =
        InstrumentationRegistry
            .getInstrumentation()
            .context.packageName
            .removeSuffix(".test")
    private val host = targetPackage.substringAfterLast('.')

    @Test
    fun coldStartup() {
        benchmark.measureRepeated(
            packageName = targetPackage,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Full(),
            startupMode = StartupMode.COLD,
            iterations = 5,
        ) {
            launchEntry()
        }
    }

    @Test
    fun homeInteraction() {
        benchmark.measureRepeated(
            packageName = targetPackage,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Full(),
            iterations = 5,
            setupBlock = {
                killProcess()
                launchEntry()
                when (host) {
                    "mobile" -> {
                        // A server named "Try demo" can expose its description on the card or a child.
                        fun button() = By.clickable(true).desc("")

                        await(
                            button().hasDescendant(By.text("Try demo").pkg(packageName)),
                            button().text("Try demo"),
                            excludeDescendant = By.desc(Pattern.compile(".+", Pattern.DOTALL)),
                        ) { swipeUp() }.click()
                        await(By.descStartsWith("Featured title "))
                        check(!device.hasObject(By.pkg(packageName).desc("View all Favorites"))) { "Favorites already visible" }
                    }
                    "tv" -> {
                        // Discovery can initially focus a server instead of Validate.
                        awaitFocused("Try demo") { check(device.pressDPadUp()) }
                        check(device.pressDPadCenter())
                        await(By.text("Continue Watching"))
                        awaitFocused("The Untold Want")
                    }
                    "launcher" -> {
                        awaitFocused("Home") { check(device.pressDPadLeft()) }
                    }
                }
            },
        ) {
            when (host) {
                "mobile" -> {
                    swipeUp()
                    await(By.desc("View all Favorites")) { swipeUp() }
                }
                "tv" -> {
                    for (title in listOf("The Journey's End", "Street Fighter", "Clayface")) {
                        check(device.pressDPadRight())
                        awaitFocused(title)
                    }
                }
                "launcher" -> {
                    check(device.pressDPadDown())
                    awaitFocused("Requests")
                    check(device.pressDPadDown())
                    awaitFocused("Settings")
                    await(By.text("Demo library"))
                }
            }
        }
    }

    private fun MacrobenchmarkScope.launchEntry() {
        val namespace = if (host == "mobile") "android" else host
        val category = if (host == "mobile") Intent.CATEGORY_LAUNCHER else Intent.CATEGORY_LEANBACK_LAUNCHER
        startActivityAndWait(
            Intent(Intent.ACTION_MAIN)
                .addCategory(category)
                .setClassName(packageName, "com.jellyscope.$namespace.MainActivity"),
        )
        await(By.text("Connect to Jellyfin"))
        if (host == "launcher") await(By.text("Apps"))
    }

    private fun MacrobenchmarkScope.swipeUp() {
        val x = device.displayWidth / 2
        val quarter = device.displayHeight / 4
        check(device.swipe(x, 3 * quarter, x, quarter, 30))
    }

    private fun MacrobenchmarkScope.awaitFocused(
        label: String,
        advance: (() -> Unit)? = null,
    ) {
        // Compose can expose the label on a child of the focused control.
        fun control() = By.focused(true).clickable(true)

        await(
            control().hasDescendant(By.desc(label).pkg(packageName)),
            control().desc(label),
            advance = advance,
        )
    }

    private fun MacrobenchmarkScope.await(
        vararg selectors: BySelector,
        excludeDescendant: BySelector? = null,
        advance: (() -> Unit)? = null,
    ): UiObject2 {
        val expected = selectors.map { it.pkg(packageName) }
        val condition =
            Condition<UiDevice, UiObject2?> { ui ->
                if (ui.currentPackageName != packageName) return@Condition null
                val match =
                    expected.firstNotNullOfOrNull { selector ->
                        if (excludeDescendant == null) return@firstNotNullOfOrNull ui.findObject(selector)
                        try {
                            ui.findObjects(selector).firstOrNull { !it.hasObject(excludeDescendant) }
                        } catch (_: StaleObjectException) {
                            return@Condition null
                        }
                    }
                if (match == null) advance?.invoke()
                match
            }
        return checkNotNull(device.wait(condition, 10_000L)) { "Expected $expected" }
    }
}
