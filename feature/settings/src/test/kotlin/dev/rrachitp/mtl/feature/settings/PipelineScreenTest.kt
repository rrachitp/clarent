package dev.rrachitp.mtl.feature.settings

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M09.ui.pipeline: the quality choice and the way to the model. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class PipelineScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theQualityIsChosenAndStorageIsOneTapAway() {
        val picked = mutableListOf<TextRemovalQuality>()
        var storage = 0
        compose.setContent { MtlTheme { PipelineScreen(TextRemovalQuality.BEST, onTextRemoval = { picked += it }, onOpenStorage = { storage++ }, onBack = {}) } }
        compose.onNodeWithTag("text_removal_best").assertIsSelected()
        compose.onNodeWithTag("text_removal_fast").assertIsNotSelected().performClick()
        compose.onNodeWithTag("pipeline_open_storage").performClick()
        assertThat(picked).containsExactly(TextRemovalQuality.FAST)
        assertThat(storage).isEqualTo(1)
    }
}
