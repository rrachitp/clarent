package dev.rrachitp.mtl.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.shell.TopLevelDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class AppShellTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyTabOpensItsScreen() {
        compose.setContent { MaterialTheme { AppShell(showCrashNotice = false, onDismissCrashNotice = {}) } }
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
        compose.setContent { MaterialTheme { AppShell(showCrashNotice = true, onDismissCrashNotice = { dismissed = true }) } }
        compose.onNodeWithText("The app closed unexpectedly last time").assertIsDisplayed()
        compose.onNodeWithTag("crash_dismiss").performClick()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun railLayoutOnTabletStillNavigates() {
        // Wide window: NavigationSuiteScaffold switches to a rail; navigation must still work.
        compose.setContent { MaterialTheme { AppShell(showCrashNotice = false, onDismissCrashNotice = {}) } }
        compose.onNodeWithTag("nav_more").performClick()
        compose.onNodeWithTag("screen_more").assertIsDisplayed()
    }
}
