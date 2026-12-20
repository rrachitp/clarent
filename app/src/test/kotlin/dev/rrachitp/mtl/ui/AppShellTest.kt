package dev.rrachitp.mtl.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey
import dev.rrachitp.mtl.core.navigation.SettingsKey
import dev.rrachitp.mtl.ui.shell.AppNavState
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.shell.TopLevelDestination
import dev.rrachitp.mtl.ui.shell.rememberAppNavState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class AppShellTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: AppNavState

    private fun launch(
        tab: dev.rrachitp.mtl.core.navigation.TopLevelKey = LibraryKey,
        stack: List<androidx.navigation3.runtime.NavKey>? = null,
        crash: Boolean = false,
        onDismiss: () -> Unit = {},
    ) {
        compose.setContent {
            nav = rememberAppNavState(tab, if (stack != null) mapOf(tab to stack) else emptyMap())
            MtlTheme { AppShell(showCrashNotice = crash, onDismissCrashNotice = onDismiss, navState = nav, screens = TestFeatureScreens()) }
        }
    }

    @Test
    fun everyTabOpensItsScreen() {
        launch()
        compose.onNodeWithTag("screen_library").assertIsDisplayed()
        TopLevelDestination.entries.forEach { dest ->
            val name = dest.name.lowercase()
            compose.onNodeWithTag("nav_$name").performClick()
            compose.onNodeWithTag("screen_$name").assertIsDisplayed()
        }
    }

    @Test
    fun crashNoticeShowsAndDismisses() {
        var dismissed = false
        launch(crash = true, onDismiss = { dismissed = true })
        compose.onNodeWithText("The app closed unexpectedly last time").assertIsDisplayed()
        compose.onNodeWithTag("crash_dismiss").performClick()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun moreOpensSettingsAndCategoriesThenBackWalksUp() {
        launch(MoreKey)
        compose.onNodeWithTag("more_settings").performClick()
        compose.onNodeWithTag("screen_settings").assertIsDisplayed()
        compose.onNodeWithTag("settings_category_library").performClick()
        // M03: Library & Mihon folder has real content (the folder screen from :feature:onboarding).
        compose.onNodeWithTag("screen_mihon_folder").assertIsDisplayed()
        // Phone: the bar hides on deeper screens.
        assertThat(compose.onAllNodesWithTagCount("nav_library")).isEqualTo(0)
        compose.onNodeWithTag("top_bar_back").performClick()
        compose.onNodeWithTag("screen_settings").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_back").performClick()
        compose.onNodeWithTag("screen_more").assertIsDisplayed()
        compose.onNodeWithTag("nav_library").assertIsDisplayed()
    }

    @Test
    fun backFromAnotherTabRootGoesToLibraryThenLeaves() {
        launch(QueueKey)
        compose.runOnIdle { assertThat(nav.handleBack()).isTrue() }
        compose.onNodeWithTag("screen_library").assertIsDisplayed()
        compose.runOnIdle { assertThat(nav.handleBack()).isFalse() }
    }

    @Test
    fun eachTabKeepsItsOwnBackStack() {
        launch(MoreKey, listOf(MoreKey, SettingsKey))
        compose.runOnIdle { nav.selectTab(QueueKey) }
        compose.onNodeWithTag("screen_queue").assertIsDisplayed()
        compose.runOnIdle { nav.selectTab(MoreKey) }
        compose.onNodeWithTag("screen_settings").assertIsDisplayed()
        // Selecting the current tab again returns to its first screen.
        compose.runOnIdle { nav.selectTab(MoreKey) }
        compose.onNodeWithTag("screen_more").assertIsDisplayed()
    }

    @Test
    fun switchingCategoryReplacesTheDetailInsteadOfStacking() {
        launch(MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.LIBRARY)))
        compose.runOnIdle {
            nav.navigate(SettingsCategoryKey(SettingsCategory.STORAGE), replaceSameType = true)
            assertThat(nav.currentStack).containsExactly(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.STORAGE)).inOrder()
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int = onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    /** M03: the Library tab opens a series, and the no-folder state leads to the folder screen. */
    @Test
    fun libraryOpensSeriesAndFolderScreen() {
        compose.setContent {
            nav = rememberAppNavState(LibraryKey)
            MtlTheme { AppShell(false, {}, navState = nav, screens = TestFeatureScreens()) }
        }
        compose.onNodeWithTag("library_item_1").performClick()
        compose.onNodeWithTag("screen_series").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_back").performClick()
        compose.onNodeWithTag("library_grid").assertIsDisplayed()
    }

    @Test
    fun noFolderStateOpensTheFolderScreen() {
        compose.setContent {
            nav = rememberAppNavState(LibraryKey)
            val screens = TestFeatureScreens(library = SampleLibrary.library(access = dev.rrachitp.mtl.core.model.FolderAccess.NOT_SET))
            MtlTheme { AppShell(false, {}, navState = nav, screens = screens) }
        }
        compose.onNodeWithTag("library_choose_folder").performClick()
        compose.onNodeWithTag("screen_mihon_folder").assertIsDisplayed()
    }
}
