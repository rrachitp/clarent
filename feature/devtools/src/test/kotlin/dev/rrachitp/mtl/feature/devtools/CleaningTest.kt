package dev.rrachitp.mtl.feature.devtools

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.ml.inpaint.WithoutModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M09.ui.overlay: removing text on the overlay, before and after, and why the model was not used. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class CleaningTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<OverlayEvent>()

    private fun show(state: OverlayUiState) = compose.setContent { MtlTheme { DetectionOverlayScreen(state, onEvent = { events += it }, onPickImage = {}, onOpenStorage = {}, onBack = {}) } }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag(tag))

    @Test
    fun textCanBeRemovedOnlyAfterItWasRead() {
        show(OverlaySamples.done())
        assertThat(compose.onAllNodes(hasTestTag("overlay_cleaning")).fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun theButtonStartsIt() {
        show(OverlaySamples.read())
        scrollTo("overlay_cleaning")
        compose.onNodeWithTag("overlay_clean").performClick()
        assertThat(events).containsExactly(OverlayEvent.RemoveText)
    }

    @Test
    fun beforeAndAfterCanBeCompared() {
        val state = OverlaySamples.cleaned()
        assertThat(state.cleanedImage).isNotNull()
        assertThat(state.copy(showCleaned = false).cleanedImage).isNull()
        show(state)
        scrollTo("overlay_cleaning")
        compose.onNodeWithTag("overlay_cleaning_result").assert(hasText("1 by the model", substring = true))
        compose.onNodeWithTag("overlay_show_cleaned_false").performClick()
        assertThat(events).containsExactly(OverlayEvent.ShowCleaned(false))
    }

    @Test
    fun aMissingModelIsExplained() {
        val done = OverlaySamples.cleaningStates().filterIsInstance<OverlayCleaning.Done>().first()
        assertThat(done.withoutModel).isEqualTo(WithoutModel.NotInstalled)
        show(OverlaySamples.read().copy(cleaning = done, showCleaned = true))
        scrollTo("overlay_cleaning")
        compose.onNodeWithTag("overlay_cleaning_why").assert(hasText("not downloaded", substring = true))
    }

    /** M10.ui.overlay. */
    @Test
    fun theEnglishIsSetAfterReadingAndCanBeCompared() {
        show(OverlaySamples.read())
        scrollTo("overlay_lettering")
        compose.onNodeWithTag("overlay_letter").performClick()
        assertThat(events).containsExactly(OverlayEvent.SetEnglish)
    }

    @Test
    fun theFinishedPageGoesBeforeTheCleanedOne() {
        val state = OverlaySamples.lettered()
        assertThat(state.letteredImage).isNotNull()
        assertThat(state.copy(showLettered = false).letteredImage).isNull()
        show(state)
        scrollTo("overlay_lettering")
        compose.onNodeWithTag("overlay_lettering_result").assert(hasText("3 texts", substring = true))
        compose.onNodeWithTag("overlay_show_lettered_false").performClick()
        assertThat(events).containsExactly(OverlayEvent.ShowLettered(false))
    }
}
