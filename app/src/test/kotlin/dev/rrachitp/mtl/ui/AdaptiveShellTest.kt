package dev.rrachitp.mtl.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.SettingsKey
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.shell.rememberAppNavState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Wide screens: rail instead of a bottom bar, and Settings as a list-detail scene (M02.nav.list-detail). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land")
class AdaptiveShellTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun tabletShowsSettingsListAndCategorySideBySide() {
        compose.setContent {
            MtlTheme { AppShell(false, {}, navState = rememberAppNavState(MoreKey, mapOf(MoreKey to listOf(MoreKey, SettingsKey))), screens = TestFeatureScreens()) }
        }
        compose.onNodeWithTag("screen_settings").assertIsDisplayed()
        compose.onNodeWithTag("settings_detail_placeholder").assertIsDisplayed()
        compose.onNodeWithTag("settings_category_storage").performClick()
        compose.onNodeWithTag("screen_settings").assertIsDisplayed()
        compose.onNodeWithTag("screen_settings_storage").assertIsDisplayed()
        compose.onNodeWithTag("settings_category_storage").assertIsSelected()
        // The rail stays visible on deeper screens.
        compose.onNodeWithTag("nav_library").assertIsDisplayed()
        compose.onNodeWithTag("nav_library").performClick()
        compose.onNodeWithTag("screen_library").assertIsDisplayed()
    }
}
