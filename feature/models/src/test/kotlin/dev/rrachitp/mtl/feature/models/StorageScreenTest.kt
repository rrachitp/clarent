package dev.rrachitp.mtl.feature.models

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryPressure
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M04.ui.storage: every model state has its words and actions; refusals and failures say why. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class StorageScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val events = mutableListOf<StorageEvent>()

    private fun show(state: StorageUiState) = compose.setContent { MtlTheme { StorageScreen(state, onEvent = { events += it }, onBack = {}) } }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("storage_list").performScrollToNode(hasTestTag(tag))

    @Test
    fun everyStateShowsItsStatusWordAndActions() {
        show(StorageSamples.all())
        val s = StorageSamples
        compose.onNodeWithTag("model_${s.selftest.id}_status").assertTextContains("Installed")
        compose.onNodeWithTag("model_${s.selftest.id}_message").assertTextContains("Loaded on XNNPACK in 34 ms", substring = true)
        compose.onNodeWithTag("model_${s.selftest.id}_message").assertTextContains("Self-test answer correct.", substring = true)
        compose.onNodeWithTag("model_${s.selftest.id}_check").assertIsDisplayed()
        compose.onNodeWithTag("model_${s.detector.id}_status").assertTextContains("Downloading")
        compose.onNodeWithTag("model_${s.detector.id}_cancel").assertIsDisplayed()
        scrollTo("model_${s.ocr.id}")
        compose.onNodeWithTag("model_${s.ocr.id}_message").assertTextContains("Waiting for Wi-Fi", substring = true)
        scrollTo("model_${s.inpaint.id}")
        compose.onNodeWithTag("model_${s.inpaint.id}_status").assertTextContains("Failed")
        compose.onNodeWithTag("model_${s.inpaint.id}_message").assertTextContains("damaged in transfer twice", substring = true)
        compose.onNodeWithText("Try again").assertIsDisplayed()
        scrollTo("model_${s.llm.id}")
        compose.onNodeWithTag("model_${s.llm.id}_status").assertTextContains("Not downloaded")
        compose.onNodeWithTag("model_${s.llm.id}_download").performClick()
        assertThat(events).contains(StorageEvent.Download(s.llm.id))
    }

    @Test
    fun deleteAsksFirst() {
        var state by mutableStateOf(StorageSamples.all())
        compose.setContent { MtlTheme { StorageScreen(state, onEvent = { events += it }, onBack = {}) } }
        compose.onNodeWithTag("model_${StorageSamples.selftest.id}_delete").performClick()
        assertThat(events.last()).isEqualTo(StorageEvent.AskDelete(StorageSamples.selftest.id))
        state = state.copy(confirmDelete = StorageSamples.selftest.id)
        compose.onNodeWithText("Delete Runtime self-test?").assertIsDisplayed()
        compose.onNodeWithTag("delete_confirm").performClick()
        assertThat(events.last()).isEqualTo(StorageEvent.ConfirmDelete)
    }

    @Test
    fun checkingDisablesTheButtonAndSaysSo() {
        show(StorageSamples.all().copy(checking = setOf(StorageSamples.selftest.id)))
        compose.onNodeWithTag("model_${StorageSamples.selftest.id}_check").assertIsNotEnabled()
        compose.onNodeWithTag("model_${StorageSamples.selftest.id}_message").assertTextContains("Loading the model…")
    }

    @Test
    fun settingsAndUsageRows() {
        show(StorageSamples.all())
        scrollTo("storage_wifi_only")
        compose.onNodeWithTag("storage_wifi_only").performClick()
        assertThat(events.last()).isEqualTo(StorageEvent.SetWifiOnly(false))
        compose.onNodeWithTag("storage_acceleration").performClick()
        assertThat(events.last()).isEqualTo(StorageEvent.SetAcceleration(false))
        scrollTo("usage_covers_clear")
        compose.onNodeWithTag("usage_covers_clear").performClick()
        assertThat(events.last()).isEqualTo(StorageEvent.ClearCoverCache)
        scrollTo("usage_partial")
        compose.onNodeWithTag("usage_partial").assertIsDisplayed()
        scrollTo("storage_source")
        compose.onNodeWithTag("storage_source").assertTextContains("Model list: built into the app.")
    }

    @Test
    fun rejectedCustomListSaysWhy() {
        show(StorageSamples.all().copy(source = ManifestSource.OverrideRejected("model x: URL must be https://")))
        scrollTo("storage_source")
        compose.onNodeWithTag("storage_source").assertTextContains("Custom model list ignored: model x: URL must be https://")
    }

    /** ROADMAP M04: a model that won't fit is refused and the user is told why, in words. */
    @Test
    fun refusalsExplainWhy() {
        val mb = 1024L * 1024
        fun text(r: LoadRefusal) = checkText(context, CheckResult.Refused(r))
        val free = text(LoadRefusal.NotEnoughFree(1750, 900))
        assertThat(free.first).contains("needs about ${size(context, 1750 * mb)} of free memory and ${size(context, 900 * mb)} is free")
        assertThat(free.first).contains("Close other apps")
        assertThat(free.second).isTrue()
        assertThat(text(LoadRefusal.DeviceTooSmall(3700, 6000)).first).contains("at least ${size(context, 6000 * mb)}")
        assertThat(text(LoadRefusal.SystemPressure(500, MemoryPressure.BACKGROUND, false)).first).contains("Android asked apps to free memory")
        val fallback = checkText(context, CheckResult.Loaded(Accelerator.CPU, 12, listOf("XNNPACK: boom"), null))
        assertThat(fallback.first).isEqualTo("Loaded on CPU in 12 ms, then closed. XNNPACK did not work on this phone, so the CPU path was used.")
        assertThat(checkText(context, CheckResult.Loaded(Accelerator.CPU, 12, emptyList(), false)).second).isTrue()
        // M08: a language model that could not use the GPU.
        assertThat(checkText(context, CheckResult.Loaded(Accelerator.CPU, 4_000, listOf("GPU: no driver"), null)).first).contains("graphics processor (GPU) did not work on this phone")
    }

    @Test
    fun downloadFailuresExplainWhy() {
        val s = StorageSamples.detector
        show(StorageUiState(loading = false, models = listOf(ModelEntry(s, null, DownloadState.Failed(DownloadFailure.NoSpace(100_000_000, 5_000_000))))))
        compose.onNodeWithTag("model_${s.id}_message").assertTextContains("Not enough free space: ${size(context, 100_000_000)} needed, ${size(context, 5_000_000)} free.")
        compose.onNodeWithTag("model_${s.id}_download").assertTextContains("Try again")
    }
}
