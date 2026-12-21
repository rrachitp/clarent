package dev.rrachitp.mtl

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * M06.device.reading-choice: the reading order of a series is changed on its screen and saved. Uses a fake Mihon folder
 * in the app's own storage, like LibraryDeviceTest; the user's own series are not touched.
 */
@RunWith(AndroidJUnit4::class)
class ReadingOrderDeviceTest {
    private val root: File by lazy {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "checker-fixture/Mihon")
        dir.deleteRecursively()
        FakeMihonLibrary.create(dir)
    }

    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true) { root.toURI().toString() }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun fixtureSeries() = runBlocking { DeviceTestSupport.library().scanNow() }.let { DeviceTestSupport.runBlockingFirstSeries() }

    @After
    fun backToAutomatic() {
        val s = DeviceTestSupport.runBlockingFirstSeries()
        if (s.title == "Series 00") runBlocking { DeviceTestSupport.library().setReading(s.id, ReadingChoice.AUTO) }
    }

    private fun waitForText(text: String) = compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun readingOrderIsChosenPerSeries() {
        assertThat(fixtureSeries().title).isEqualTo("Series 00")
        compose.waitForTag("library_grid", 20_000)
        waitForText("Series 00")
        compose.onNodeWithText("Series 00").performClick()
        compose.waitForTag("screen_series")
        waitForText("Automatic (right to left)")
        compose.onNodeWithTag("series_reading").performClick()
        compose.waitForTag("reading_left_to_right")
        compose.onNodeWithTag("reading_left_to_right").performClick()
        waitForText("Left to right (manhua)")
        compose.saveScreenshot("M06-series-reading")
        assertThat(DeviceTestSupport.runBlockingFirstSeries().reading).isEqualTo(ReadingChoice.LEFT_TO_RIGHT)
    }
}
