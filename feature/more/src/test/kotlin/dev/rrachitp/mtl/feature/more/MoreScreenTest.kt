package dev.rrachitp.mtl.feature.more

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import dev.rrachitp.mtl.core.designsystem.R as DsR

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class MoreScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var opened = 0
    private var offline = false
    private val changes = mutableListOf<Boolean>()

    private fun launch() {
        compose.setContent {
            MtlTheme { MoreScreen(AppIdentity("Test app", "9.9.9", DsR.drawable.ic_ms_settings), offline = OfflineControl(offline) { changes += it }, onOpenSettings = { opened++ }) }
        }
    }

    @Test
    fun headerShowsNameAndVersion() {
        launch()
        compose.onNodeWithText("Test app").assertIsDisplayed()
        compose.onNodeWithText("Version 9.9.9").assertIsDisplayed()
    }

    /** M07.ui.offline: the switch works and says what it does in both positions. */
    @Test
    fun offlineSwitchReportsAndExplains() {
        launch()
        compose.onNodeWithText("The app uses the internet for Gemini and model downloads").assertIsDisplayed()
        compose.onNodeWithTag("more_offline").performClick()
        assertThat(changes).containsExactly(true)
    }

    @Test
    fun offlineSwitchOn() {
        offline = true
        launch()
        compose.onNodeWithText("All network use is blocked").assertIsDisplayed()
        compose.onNodeWithTag("more_offline").performClick()
        assertThat(changes).containsExactly(false)
    }

    @Test
    fun settingsRowOpensSettings() {
        launch()
        compose.onNodeWithTag("more_settings").performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun rowsForLaterFeaturesAreNotClickableAndSayWhy() {
        launch()
        compose.onAllNodesCount(hasText("Coming in a later version")).let { assertThat(it).isEqualTo(4) }
        assertThat(compose.onAllNodes(hasText("Statistics") and hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithText("Offline mode").assertIsDisplayed()
        compose.onNodeWithTag("screen_more").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesCount(m: androidx.compose.ui.test.SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().size
}
