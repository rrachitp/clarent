package dev.rrachitp.mtl.feature.settings

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.data.FontImport
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M09.ui.pipeline and M10.ui.pipeline: every choice on Settings > Pipeline. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class PipelineScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<PipelineEvent>()
    private var storage = 0
    private var picks = 0

    private fun show(state: PipelineUiState) = compose.setContent {
        MtlTheme { PipelineScreen(state, onEvent = { events += it }, onPickFont = { picks++ }, onOpenStorage = { storage++ }, onBack = {}) }
    }

    private fun at(tag: String) = compose.onNodeWithTag("pipeline_list").performScrollToNode(hasTestTag(tag)).let { compose.onNodeWithTag(tag) }

    @Test
    fun theQualityIsChosenAndStorageIsOneTapAway() {
        show(PipelineUiState(TextRemovalQuality.FAST))
        at("text_removal_fast").assertIsSelected()
        at("text_removal_best").assertIsNotSelected().performClick()
        at("pipeline_open_storage").performClick()
        assertThat(events).containsExactly(PipelineEvent.TextRemoval(TextRemovalQuality.BEST))
        assertThat(storage).isEqualTo(1)
    }

    @Test
    fun fontSizeCapitalsAndSoundEffectsAreChosen() {
        show(PipelineUiState(TextRemovalQuality.FAST))
        at("font_comic_neue").assertIsSelected()
        at("font_patrick_hand").performClick()
        at("font_pick").performClick()
        at("lettering_size_large").performClick()
        at("lettering_capitals").performClick()
        at("sound_effects_note").assertIsSelected()
        at("sound_effects_keep").performClick()
        assertThat(events)
            .containsExactly(PipelineEvent.Font(LetteringFont.PATRICK_HAND), PipelineEvent.Size(LetteringSize.LARGE), PipelineEvent.Capitals(false), PipelineEvent.SoundEffects(SoundEffectMode.KEEP))
            .inOrder()
        assertThat(picks).isEqualTo(1)
    }

    @Test
    fun aRefusedFontIsExplainedAndTheOldOneStays() {
        show(PipelineUiState(TextRemovalQuality.FAST, LetteringSettings(font = LetteringFont.OWN), ownFont = "MyComic.ttf", fontProblem = FontImport.NOT_A_FONT))
        at("font_own").assertIsSelected().assert(hasText("MyComic.ttf"))
        at("font_problem").assert(hasText("not a TTF or OTF font", substring = true))
    }

    @Test
    fun onlyAUsableNameIsSaved() {
        show(PipelineUiState(TextRemovalQuality.FAST))
        at("name_template").performTextReplacement("{title}")
        compose.onNodeWithTag("name_template_hint", useUnmergedTree = true).assert(hasText("add something", substring = true))
        assertThat(events).isEmpty()
        at("name_template").performTextReplacement("{title} (English)")
        compose.onNodeWithTag("name_template_hint", useUnmergedTree = true).assert(hasText("Moonlit Garden (English)", substring = true))
        assertThat(events).containsExactly(PipelineEvent.Template("{title} (English)"))
    }
}
