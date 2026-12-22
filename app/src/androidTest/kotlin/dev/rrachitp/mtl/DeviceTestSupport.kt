package dev.rrachitp.mtl

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.core.data.AppearanceRepository
import dev.rrachitp.mtl.core.data.FolderAccessProvider
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.LibrarySettingsRepository
import dev.rrachitp.mtl.core.model.ThemeSettings
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

/** Shared steps for device tests (the checker runs them on the phone; CI runs them on emulators). */
object DeviceTestSupport {
    private val targetContext get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val entry get() = EntryPointAccessors.fromApplication(targetContext.applicationContext, AppEntryPoint::class.java)

    fun appearance(): AppearanceRepository = entry.appearance()

    fun library(): LibraryRepository = entry.library()

    fun librarySettings(): LibrarySettingsRepository = entry.librarySettings()

    fun folders(): FolderAccessProvider = entry.folders()

    /**
     * Sets the Mihon folder settings for a test (before the activity starts) and restores the user's own values after
     * it. Only the saved values change: the user's folder permission is never released. With another folder the library is kept
     * aside too ([UserState]): the queue and the saved pages in it can't be made again by a scan (M11).
     */
    class FolderSettingsRule(
        private val onboardingDone: Boolean,
        /** The folder to use; null keeps the user's own. */
        private val treeUri: (() -> String?)? = null,
    ) : TestRule {
        override fun apply(
            base: Statement,
            description: Description,
        ): Statement = object : Statement() {
            override fun evaluate() {
                val settings = librarySettings()
                val replace = treeUri
                UserState.restore()
                if (replace != null) UserState.save()
                val saved = runBlocking { settings.folder.first() }
                runBlocking { settings.updateFolder { it.copy(onboardingDone = onboardingDone, treeUri = if (replace == null) it.treeUri else replace()) } }
                try {
                    base.evaluate()
                } finally {
                    runBlocking { settings.updateFolder { saved } }
                    if (replace != null) UserState.restore()
                }
            }
        }
    }

    /** Saves the user's appearance settings; restore them with [restore] in a finally/After. */
    fun saveAppearance(): ThemeSettings = runBlocking { appearance().settings.first() }

    fun restore(saved: ThemeSettings) = runBlocking { appearance().update { saved } }

    /**
     * Long tests outlast the phone's screen timeout, and with the screen off no later test finds the app's window
     * (M08.fix.screen-on). Call it first; it ends with the test's own window and changes no setting of the phone.
     */
    fun <A : ComponentActivity> AndroidComposeTestRule<ActivityScenarioRule<A>, A>.keepScreenOn() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val on = c.getSystemService(PowerManager::class.java).isInteractive
        val locked = c.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        check(on && !locked) { "the phone's screen is ${if (on) "locked" else "off"}: unlock it and run the checker again" }
        activityRule.scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    fun ComposeTestRule.waitForTag(
        tag: String,
        timeoutMs: Long = 5_000,
    ) {
        waitUntil(timeoutMs) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * From any tab: More, then Settings. The lists only compose visible rows, and at 200% font the Settings row can
     * be below the fold on small screens (CI run 50606717128, API 36), so the list is scrolled to it first.
     */
    fun ComposeTestRule.openSettings() {
        waitForTag("nav_more")
        onNodeWithTag("nav_more").performClick()
        waitForTag("more_list")
        onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_settings"))
        onNodeWithTag("more_settings").performClick()
        waitForTag("screen_settings")
    }

    /** Opens one settings category, scrolling the category list to it first. */
    fun ComposeTestRule.openCategory(name: String) {
        val tag = "settings_category_$name"
        waitForTag("settings_list")
        onNodeWithTag("settings_list").performScrollToNode(hasTestTag(tag))
        onNodeWithTag(tag).performClick()
        waitForTag("screen_settings_$name")
    }

    /** From any tab: More, Settings, Appearance. */
    fun ComposeTestRule.openAppearance() {
        openSettings()
        openCategory("appearance")
    }

    /** Back arrows until the navigation bar is visible again. */
    fun ComposeTestRule.backToTabs() {
        repeat(4) {
            if (onAllNodes(hasTestTag("nav_library")).fetchSemanticsNodes().isNotEmpty()) return
            onNodeWithTag("top_bar_back").performClick()
            waitForIdle()
        }
    }

    /** The colour of the window background: a pixel at the right edge, a third of the way down. */
    fun ComposeTestRule.backgroundPixel(): Int {
        waitForIdle()
        val bitmap = onRoot().captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width - 3, bitmap.height / 3)
    }

    fun luminance(argb: Int): Double {
        fun ch(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }

    /**
     * Saves the app's current screen as a PNG in the app's external files folder (checker/), which the PowerShell
     * checker pulls into its evidence zip with adb pull and then deletes.
     */
    fun ComposeTestRule.saveScreenshot(name: String) {
        waitForIdle()
        val dir = File(targetContext.getExternalFilesDir(null), "checker").apply { mkdirs() }
        val bitmap = onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** The first series in the library (for assertions on the counts). */
fun DeviceTestSupport.runBlockingFirstSeries() = kotlinx.coroutines.runBlocking { library().series.first { it.isNotEmpty() }.first() }

/** Writes a small JSON result next to the screenshots (checker/ in the app's external files), for the checker. */
fun DeviceTestSupport.saveCheckerJson(
    name: String,
    json: String,
) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val dir = File(context.getExternalFilesDir(null), "checker").apply { mkdirs() }
    File(dir, name).writeText(json)
}
