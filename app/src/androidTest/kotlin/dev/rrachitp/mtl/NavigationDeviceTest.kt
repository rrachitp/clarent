package dev.rrachitp.mtl

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** M02.nav.back: the system back gesture walks up the tab's screens, then returns to Library. */
@RunWith(AndroidJUnit4::class)
class NavigationDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun systemBack(expect: String) {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitForTag(expect)
        compose.onNodeWithTag(expect).assertIsDisplayed()
    }

    @Test
    fun backWalksUpThenToLibrary() {
        compose.waitForTag("nav_more")
        compose.onNodeWithTag("nav_more").performClick()
        compose.waitForTag("more_settings")
        compose.onNodeWithTag("more_settings").performClick()
        compose.waitForTag("settings_category_library")
        compose.onNodeWithTag("settings_category_library").performClick()
        compose.waitForTag("screen_settings_library")
        systemBack("screen_settings")
        systemBack("screen_more")
        systemBack("screen_library")
    }
}
