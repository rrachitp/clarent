package dev.rrachitp.mtl.feature.queue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.QueueBlock
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M11.ui.queue: every state in words, and every button does what it says. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class QueueScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = ArrayList<QueueEvent>()
    private val fixes = ArrayList<QueueFix>()
    private var state by mutableStateOf(QueueSamples.busy())

    private fun show() = compose.setContent { MtlTheme { QueueScreen(state, events::add, fixes::add) } }

    @Test
    fun allStatesAreShownInWords() {
        show()
        compose.onNodeWithText("Translating: 9 of 24 pages · 46%").assertIsDisplayed()
        compose.onNodeWithText("Waiting (3)").assertIsDisplayed()
        compose.onNodeWithTag("queue_cancel_2").performClick()
        for (text in listOf("Added by auto-translate.", "Finished (2)", "In Mihon. 2 pages could not be translated completely and keep original text.")) compose.onNodeWithTag("queue_list").performScrollToNode(hasText(text))
        compose.onNodeWithTag("queue_clear").performClick()
        compose.onNodeWithTag("queue_cancel_all").performClick()
        compose.onNodeWithTag("queue_cancel_all_confirm").performClick()
        assertThat(events).containsExactly(QueueEvent.Cancel(2), QueueEvent.ClearFinished, QueueEvent.CancelAll).inOrder()
    }

    @Test
    fun aFailureSaysWhyAndLeadsToTheRemedy() {
        state = QueueSamples.failed()
        show()
        compose.onNodeWithText("The app may not write to the Mihon folder. Choose the folder again and allow access.").assertIsDisplayed()
        compose.onNodeWithTag("queue_list").performScrollToNode(hasTestTag("queue_fix_1"))
        compose.onNodeWithTag("queue_fix_1").performClick()
        compose.onNodeWithTag("queue_retry_1").performClick()
        assertThat(fixes).containsExactly(QueueFix.FOLDER)
        assertThat(events).containsExactly(QueueEvent.Retry(1))
        // Every problem has its own words.
        assertThat(JobProblem.entries.map { it.message() }.toSet()).hasSize(JobProblem.entries.size)
    }

    @Test
    fun aBlockedQueueSaysWhatItWaitsFor() {
        state = QueueSamples.blocked()
        show()
        compose.onNodeWithTag("queue_block").assertIsDisplayed()
        compose.onNodeWithText("Waiting for a charger. You can change this in Settings, Background.").assertIsDisplayed()
        state = state.copy(block = QueueBlock.HOT)
        compose.onNodeWithText("The phone is hot. Translating goes on by itself when it has cooled down.").assertIsDisplayed()
        state = QueueUiState(loaded = true)
        compose.onNodeWithTag("queue_empty").assertIsDisplayed()
    }
}
