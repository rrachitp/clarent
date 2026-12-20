package dev.rrachitp.mtl

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.DeviceTestSupport.backToTabs
import dev.rrachitp.mtl.DeviceTestSupport.openAppearance
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.testing.assertNoClippedText
import dev.rrachitp.mtl.ui.MainActivity
import dev.rrachitp.mtl.ui.shell.TopLevelDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M02.a11y.font-200: sets the phone's font size to 200% (Settings > Display > Font size), opens every screen and
 * fails on any text that does not fit. The original font size is always restored.
 */
@RunWith(AndroidJUnit4::class)
class FontScaleDeviceTest {
    /** Starts past onboarding (M03) and restores the user's own folder settings afterwards. */
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }.also { pfd.close() }
    }

    @Test
    fun noClippedTextAt200Percent() {
        val original = shell("settings get system font_scale").trim()
        val saved = DeviceTestSupport.saveAppearance()
        try {
            shell("settings put system font_scale 2.0")
            Thread.sleep(SETTLE_MS)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var scale = 0f
                scenario.onActivity { scale = it.resources.configuration.fontScale }
                assertWithMessage("font scale applied").that(scale).isAtLeast(1.9f)
                TopLevelDestination.entries.forEach { dest ->
                    val tab = dest.name.lowercase()
                    compose.waitForTag("nav_$tab")
                    compose.onNodeWithTag("nav_$tab").performClick()
                    compose.waitForTag("screen_$tab")
                    compose.assertNoClippedText("$tab tab at 200%")
                }
                compose.openSettings()
                compose.assertNoClippedText("Settings at 200%")
                compose.saveScreenshot("M02-settings-font200")
                compose.backToTabs()
                compose.openAppearance()
                compose.assertNoClippedText("Appearance (top) at 200%")
                compose.saveScreenshot("M02-appearance-font200")
                compose.onNodeWithTag("appearance_list").performScrollToIndex(2)
                compose.assertNoClippedText("Appearance (bottom) at 200%")
            }
        } finally {
            shell(if (original.isEmpty() || original == "null") "settings delete system font_scale" else "settings put system font_scale $original")
            DeviceTestSupport.restore(saved)
        }
    }

    private companion object {
        const val SETTLE_MS = 1_500L
    }
}
