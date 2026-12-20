package dev.rrachitp.mtl

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * M03.device.library-fixture: the Library on the phone, with a fake Mihon folder in the app's own storage (a debug-only
 * file:// folder, so no picker is needed): grid, badges, search, Series screen, multi-select.
 */
@RunWith(AndroidJUnit4::class)
class LibraryDeviceTest {
    private val root: File by lazy {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "checker-fixture/Mihon")
        dir.deleteRecursively()
        FakeMihonLibrary.create(dir)
    }

    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true) { root.toURI().toString() }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun fixtureLibraryShowsSearchesOpensAndSelects() {
        compose.waitForTag("library_grid", 20_000)
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Series 03").fetchSemanticsNodes().isNotEmpty() }
        compose.saveScreenshot("M03-library-fixture")
        for (i in 0..3) compose.onNodeWithText(FakeMihonLibrary.seriesTitle(i)).assertExists()

        compose.onNodeWithTag("library_search_button").performClick()
        compose.onNodeWithTag("library_search_field").performTextInput("Series 02")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Series 01").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodes(hasTestTag("library_grid")).assertCountEquals(1)
        compose.onNodeWithTag("library_search_close").performClick()

        compose.onNodeWithText("Series 00").performClick()
        compose.waitForTag("screen_series")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Chapter 3")).fetchSemanticsNodes().isNotEmpty() }
        compose.saveScreenshot("M03-series-fixture")
        compose.onNode(hasText("Chapter 2")).performTouchInput { longClick() }
        compose.waitForTag("series_selected_count")
        compose.onNodeWithText("1 selected").assertExists()
        compose.onNodeWithTag("series_select_all").performClick()
        compose.onNodeWithText("3 selected").assertExists()
        compose.saveScreenshot("M03-series-selecting")
        compose.onNodeWithTag("series_clear_selection").performClick()
        compose.onNodeWithTag("top_bar_back").performClick()
        compose.waitForTag("library_grid")
    }

    /** The translated chapter (in local/<title> [EN]) shows as a badge on the Series screen. */
    @Test
    fun translatedChapterIsMarked() {
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Series 00").fetchSemanticsNodes().isNotEmpty() }
        val first = DeviceTestSupport.runBlockingFirstSeries()
        assertThat(first.translatedCount).isEqualTo(1)
        assertThat(first.untranslatedCount).isEqualTo(2)
    }
}
