package dev.rrachitp.mtl

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/** M03.device.onboarding: first run, the real system folder picker, and the re-ask when access was lost. */
@RunWith(AndroidJUnit4::class)
class OnboardingDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = false)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun firstRunShowsOnboardingAndLaterOpensTheLibrary() {
        compose.waitForTag("screen_onboarding")
        compose.saveScreenshot("M03-onboarding")
        compose.onNodeWithTag("onboarding_later").performScrollTo().performClick()
        compose.waitForTag("screen_library")
        compose.onNodeWithTag("screen_library").assertIsDisplayed()
    }

    /** Taps "Choose Mihon folder", checks that Android's folder picker (DocumentsUI) opens, then backs out of it. */
    @Test
    fun chooseOpensTheSystemFolderPicker() {
        compose.waitForTag("screen_onboarding")
        compose.onNodeWithTag("onboarding_choose").performScrollTo().performClick()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val picker = device.wait(Until.hasObject(By.pkg(Pattern.compile(".*documentsui.*"))), 10_000)
        // When the picker opens inside an existing folder (Mihon's, on a real phone), Back first walks up the folder
        // tree, so press Back until this app is in front again (one press was enough only on emulators).
        val app = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        var presses = 0
        while (device.currentPackageName != app && presses < MAX_BACK_PRESSES) {
            device.pressBack()
            presses++
            device.wait(Until.hasObject(By.pkg(app)), 1_500)
        }
        assertThat(picker).isTrue()
        assertThat(device.currentPackageName).isEqualTo(app)
        compose.waitForTag("screen_onboarding", 10_000)
    }

    private companion object {
        const val MAX_BACK_PRESSES = 8
    }
}

/** M03.device.access-lost: a saved folder without a permission shows the re-ask state and leads to the folder screen. */
@RunWith(AndroidJUnit4::class)
class AccessLostDeviceTest {
    @get:Rule(order = 0)
    val folder =
        DeviceTestSupport.FolderSettingsRule(onboardingDone = true) {
            // A tree this app was never granted (never one of the user's real folders).
            "content://com.android.externalstorage.documents/tree/primary%3A__mtl_test_no_access__"
        }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun lostAccessAsksForTheFolderAgain() {
        compose.waitForTag("library_access_lost", 10_000)
        compose.saveScreenshot("M03-library-access-lost")
        compose.onNodeWithTag("library_access_lost").assertIsDisplayed()
        compose.onNodeWithTag("nav_library").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("Choose folder again")).performClick()
        compose.waitForTag("screen_mihon_folder")
        compose.waitForTag("folder_lost")
    }
}
