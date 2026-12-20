package dev.rrachitp.mtl.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.navigation.GlossaryKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey
import dev.rrachitp.mtl.core.navigation.SettingsKey
import dev.rrachitp.mtl.core.navigation.TopLevelKey
import dev.rrachitp.mtl.core.testing.BeforeRule
import dev.rrachitp.mtl.core.testing.ScreenshotConfig
import dev.rrachitp.mtl.core.testing.ScreenshotFrame
import dev.rrachitp.mtl.core.testing.assertNoClippedText
import dev.rrachitp.mtl.feature.settings.AppearanceContent
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.shell.rememberAppNavState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M02 screenshot matrix: every screen on phone / foldable / tablet × light / dark / pure black × font 100% / 200%.
 * Each render is saved under app/build/outputs/roborazzi/ (CI artifact "screenshots") and must have no clipped text.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreenshotMatrixTest(
    private val config: ScreenshotConfig,
) {
    @get:Rule(order = 0)
    val size = BeforeRule { RuntimeEnvironment.setQualifiers(config.device.qualifiers) }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun shell(
        screen: String,
        tab: TopLevelKey,
        stack: List<NavKey> = listOf(tab),
    ) {
        compose.setContent {
            ScreenshotFrame(config) {
                AppShell(
                    showCrashNotice = false,
                    onDismissCrashNotice = {},
                    navState = rememberAppNavState(initialTab = tab, initialStacks = mapOf(tab to stack)),
                )
            }
        }
        capture(screen)
    }

    private fun capture(screen: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/M02_${screen}_${config.name}.png")
        compose.assertNoClippedText("$screen ($config)")
    }

    @Test fun library() = shell("library", LibraryKey)

    @Test fun queue() = shell("queue", QueueKey)

    @Test fun glossary() = shell("glossary", GlossaryKey)

    @Test fun more() = shell("more", MoreKey)

    @Test fun settings() = shell("settings", MoreKey, listOf(MoreKey, SettingsKey))

    /** Phones: the category alone; foldable and tablet: list and category side by side. */
    @Test fun settingsCategory() = shell("settings_category", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.TRANSLATION)))

    @Test
    fun appearance() {
        compose.setContent { ScreenshotFrame(config) { AppearanceContent(config.theme.settings, onEvent = {}, onBack = {}, systemDark = false) } }
        capture("appearance")
    }

    @Test
    fun appearanceCustomColour() {
        val custom = config.theme.settings.copy(colorSource = ColorSource.CUSTOM)
        compose.setContent { ScreenshotFrame(config) { AppearanceContent(custom, onEvent = {}, onBack = {}, systemDark = false) } }
        capture("appearance_custom")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params(): List<Array<Any>> = ScreenshotConfig.all().map { arrayOf(it) }
    }
}
