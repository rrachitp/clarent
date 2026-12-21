package dev.rrachitp.mtl

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.ml.runtime.ModelPrefs
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M04 Settings > Storage on the phone. The first test needs no network (CI emulators run it too). The second downloads
 * the real self-test model from the repo through WorkManager, checks it and deletes it: it only runs when the
 * instrumentation argument `mtlNetwork=true` is given (the phone checker does; CI emulators don't).
 */
@RunWith(AndroidJUnit4::class)
class StorageScreenDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val entry get() = EntryPointAccessors.fromApplication(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext, AppEntryPoint::class.java)

    private fun openStorage() {
        compose.openSettings()
        compose.openCategory("storage")
        compose.waitForTag("model_$SELFTEST", timeoutMs = 15_000)
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag("storage_list").performScrollToNode(hasTestTag(tag))
    }

    private fun waitForStatus(
        word: String,
        timeoutMs: Long,
    ) {
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasTestTag("model_${SELFTEST}_status") and hasText(word, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** M04.device.storage-screen: the model list, the download settings and the storage numbers on the phone. */
    @Test
    fun storageScreenShowsModelsSettingsAndUsage() {
        openStorage()
        compose.onNodeWithTag("model_${SELFTEST}_status").assertExists()
        scrollTo("storage_wifi_only")
        compose.onNodeWithTag("storage_acceleration").assertExists()
        scrollTo("usage_free")
        compose.waitForTag("usage_models", timeoutMs = 10_000)
        compose.saveScreenshot("M04-storage")
        scrollTo("storage_source")
        compose.onNodeWithTag("storage_source").assertExists()
    }

    /** M04.device.e2e-download: download (WorkManager, real network), check (load + self-test answer), delete. */
    @Test
    fun downloadCheckAndDeleteTheSelftestModel() {
        assumeTrue("needs the network: run with -e mtlNetwork true (the phone checker does)", InstrumentationRegistry.getArguments().getString("mtlNetwork") == "true")
        val settings = entry.modelSettings()
        val manager = entry.models()
        val saved: ModelPrefs = runBlocking { settings.prefs.first() }
        val wasInstalled = entry.modelStore().installed(SELFTEST) != null
        try {
            // Mobile data is fine for 256 KB; the user's own Wi-Fi choice is restored afterwards.
            runBlocking {
                settings.update { it.copy(wifiOnly = false) }
                // Also without an install: an earlier run may have left a failed or waiting download behind.
                manager.delete(SELFTEST)
            }
            openStorage()
            waitForStatus("Not downloaded", 10_000)
            val t0 = System.nanoTime()
            compose.onNodeWithTag("model_${SELFTEST}_download").performClick()
            waitForStatus("Installed", DOWNLOAD_TIMEOUT_MS)
            val downloadMs = (System.nanoTime() - t0) / 1_000_000

            compose.onNodeWithTag("model_${SELFTEST}_check").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("model_${SELFTEST}_message") and hasText("Self-test answer", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            val message =
                compose
                    .onNodeWithTag("model_${SELFTEST}_message")
                    .fetchSemanticsNode()
                    .config
                    .getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }
                    ?.joinToString(" ")
                    .orEmpty()
            compose.saveScreenshot("M04-storage-checked")
            assertThat(message).contains("Self-test answer correct.")
            val accelerator = if (message.contains("on XNNPACK")) "XNNPACK" else "CPU"
            val model = entry.modelStore().installed(SELFTEST)
            assertThat(model).isNotNull()

            compose.onNodeWithTag("model_${SELFTEST}_delete").performClick()
            compose.waitForTag("delete_confirm")
            compose.onNodeWithTag("delete_confirm").performClick()
            waitForStatus("Not downloaded", 10_000)
            assertThat(entry.modelStore().installed(SELFTEST)).isNull()
            DeviceTestSupport.saveCheckerJson("M04-e2e.json", """{"downloadMs":$downloadMs,"bytes":${model!!.sizeBytes},"accelerator":"$accelerator","selftestOk":true}""")
        } finally {
            runBlocking {
                settings.update { saved }
                if (wasInstalled && entry.modelStore().installed(SELFTEST) == null) manager.download(SELFTEST)
            }
        }
    }

    private companion object {
        const val SELFTEST = "selftest-matmul"
        const val DOWNLOAD_TIMEOUT_MS = 120_000L
    }
}
