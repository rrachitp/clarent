package dev.rrachitp.mtl

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** M02.nav.back: the system back gesture walks up the tab's screens, then returns to Library. */
@RunWith(AndroidJUnit4::class)
class NavigationDeviceTest {
    /** Starts past onboarding (M03) and restores the user's own folder settings afterwards. */
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun systemBack(expect: String) {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitForTag(expect)
        compose.onNodeWithTag(expect).assertIsDisplayed()
    }

    @Test
    fun backWalksUpThenToLibrary() {
        compose.openSettings()
        // Appearance always has its own screen. (Until M02 this opened "library", a placeholder; since M03 that
        // category is the Mihon folder screen, so the wait for screen_settings_library timed out: CI run 50630932194.)
        compose.openCategory("appearance")
        systemBack("screen_settings")
        systemBack("screen_more")
        systemBack("screen_library")
    }
}
