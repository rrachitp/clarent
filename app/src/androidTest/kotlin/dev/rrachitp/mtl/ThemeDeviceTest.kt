package dev.rrachitp.mtl

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.DeviceTestSupport.backToTabs
import dev.rrachitp.mtl.DeviceTestSupport.backgroundPixel
import dev.rrachitp.mtl.DeviceTestSupport.openAppearance
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import dev.rrachitp.mtl.ui.MainActivity
import dev.rrachitp.mtl.ui.shell.TopLevelDestination
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M02 on a real phone: the theme is changed through the Appearance screen (not by code), then every tab is opened
 * and the window background colour is measured. The user's own settings are restored afterwards.
 */
@RunWith(AndroidJUnit4::class)
class ThemeDeviceTest {
    /** Starts past onboarding (M03) and restores the user's own folder settings afterwards. */
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var saved: ThemeSettings

    @Before
    fun save() {
        saved = DeviceTestSupport.saveAppearance()
        // Start from a fixed preset so the test is the same on every phone (Material You depends on the wallpaper).
        DeviceTestSupport.restore(ThemeSettings(colorSource = ColorSource.PRESET))
    }

    @After
    fun restore() = DeviceTestSupport.restore(saved)

    private fun chooseMode(tag: String) {
        compose.openAppearance()
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
        compose.backToTabs()
    }

    private fun visitEveryTab(
        theme: String,
        check: (tab: String, pixel: Int) -> Unit,
    ) {
        TopLevelDestination.entries.forEach { dest ->
            val tab = dest.name.lowercase()
            compose.onNodeWithTag("nav_$tab").performClick()
            compose.waitForTag("screen_$tab")
            compose.onNodeWithTag("screen_$tab").assertIsDisplayed()
            check(tab, compose.backgroundPixel())
            compose.saveScreenshot("M02-$tab-$theme")
        }
    }

    @Test
    fun everyTabOpensInLightAndDark() {
        chooseMode("appearance_mode_light")
        visitEveryTab("light") { tab, px ->
            assertWithMessage("light background of $tab (#%08X)".format(px)).that(DeviceTestSupport.luminance(px)).isGreaterThan(0.6)
        }
        chooseMode("appearance_mode_dark")
        visitEveryTab("dark") { tab, px ->
            assertWithMessage("dark background of $tab (#%08X)".format(px)).that(DeviceTestSupport.luminance(px)).isLessThan(0.05)
            assertWithMessage("dark (not pure black) background of $tab").that(px).isNotEqualTo(BLACK)
        }
    }

    @Test
    fun pureBlackMakesEveryTabBlack() {
        compose.openAppearance()
        compose.onNodeWithTag("appearance_mode_dark").performClick()
        compose.onNodeWithTag("pure_black_switch").performClick()
        compose.waitForIdle()
        compose.saveScreenshot("M02-appearance-pure-black")
        compose.backToTabs()
        visitEveryTab("pure-black") { tab, px ->
            assertWithMessage("pure black background of $tab (#%08X)".format(px)).that(px).isEqualTo(BLACK)
        }
    }

    @Test
    fun themeChoiceSurvivesRecreate() {
        compose.openAppearance()
        compose.onNodeWithTag("appearance_mode_dark").performClick()
        // The previews are a lazy row: scroll it to the card first, so the card exists.
        compose.onNodeWithTag("theme_previews").performScrollToKey("shu")
        compose.onNodeWithTag("theme_preview_shu").performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        // The back stack is restored too, so Appearance is still open.
        compose.waitForTag("screen_settings_appearance")
        compose.onNodeWithTag("appearance_mode_dark").assertIsSelected()
        compose.onNodeWithTag("theme_previews").performScrollToKey("shu")
        compose.onNodeWithTag("theme_preview_shu").assertIsSelected()
        val stored = runBlocking { DeviceTestSupport.appearance().settings.first() }
        assertThat(stored.mode).isEqualTo(ThemeMode.DARK)
        assertThat(stored.colorSource).isEqualTo(ColorSource.PRESET)
        assertThat(stored.presetId).isEqualTo("shu")
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
    }
}
