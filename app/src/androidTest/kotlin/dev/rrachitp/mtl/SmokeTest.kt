package dev.rrachitp.mtl

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.rrachitp.mtl.ui.MainActivity
import dev.rrachitp.mtl.ui.shell.TopLevelDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** M01.smoke: the app launches on a real device and every tab opens. */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    /** Starts past onboarding (M03) and restores the user's own folder settings afterwards. */
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesAndEveryTabOpens() {
        compose.onNodeWithTag("screen_library").assertIsDisplayed()
        TopLevelDestination.entries.forEach { dest ->
            val name = dest.name.lowercase()
            compose.onNodeWithTag("nav_$name").performClick()
            compose.onNodeWithTag("screen_$name").assertIsDisplayed()
        }
    }

    @Test
    fun survivesRotationAndKeepsTab() {
        compose.onNodeWithTag("nav_queue").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("screen_queue").assertIsDisplayed()
    }
}
