package dev.rrachitp.mtl.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.AutoTranslateChoice
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.LibraryLayout
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.core.model.TranslationFilter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M03.ui.library: states, badges, search, options and multi-select. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class LibraryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val series = listOf(
        LibrarySeries(1, "Alpha", "MangaDex", "ja", 10, 4, 1, null, 0, 0),
        LibrarySeries(2, "Beta", "Manhuagui", "zh", 3, 0, 0, null, 0, 0),
    )

    private fun ok(prefs: LibraryPrefs = LibraryPrefs()) = LibraryUiState(true, FolderAccess.OK, ScanState.Idle, prefs, false, "", 2, series)

    @Test
    fun gridShowsSeriesWithWordBadges() {
        val opened = mutableListOf<Long>()
        compose.setContent { MtlTheme { LibraryScreen(ok(), {}, { opened += it }, {}) } }
        compose.onNodeWithText("Alpha").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("4 chapters translated").fetchSemanticsNodes().let { assertThat(it).hasSize(1) }
        compose.onAllNodesWithContentDescription("5 chapters not translated").fetchSemanticsNodes().let { assertThat(it).hasSize(1) }
        compose.onAllNodesWithContentDescription("1 chapter could not be read safely").fetchSemanticsNodes().let { assertThat(it).hasSize(1) }
        compose.onNodeWithTag("library_item_2").performClick()
        assertThat(opened).containsExactly(2L)
    }

    @Test
    fun eachFolderStateHasItsAction() {
        var state by androidx.compose.runtime.mutableStateOf(ok().copy(access = FolderAccess.NOT_SET, total = 0, shown = emptyList()))
        var chooses = 0
        compose.setContent { MtlTheme { LibraryScreen(state, {}, {}, { chooses++ }) } }
        compose.onNodeWithTag("library_choose_folder").performClick()
        state = state.copy(access = FolderAccess.LOST)
        compose.onNodeWithTag("library_access_lost").assertIsDisplayed()
        state = ok().copy(total = 0, shown = emptyList(), scan = ScanState.Done(0, 0, 0, 0, 1, 1))
        compose.onNodeWithTag("library_empty").assertIsDisplayed()
        state = ok().copy(shown = emptyList(), query = "zzz")
        compose.onNodeWithTag("library_no_match").assertIsDisplayed()
        assertThat(chooses).isEqualTo(1)
    }

    @Test
    fun searchAndOptionsSendEvents() {
        val events = mutableListOf<LibraryEvent>()
        compose.setContent { MtlTheme { LibraryScreen(ok(), { events += it }, {}, {}) } }
        compose.onNodeWithTag("library_search_button").performClick()
        assertThat(events.last()).isEqualTo(LibraryEvent.SetSearching(true))
        compose.onNodeWithTag("library_options_button").performClick()
        compose.onNodeWithTag("filter_untranslated").performClick()
        compose.onNodeWithTag("layout_list").performClick()
        val prefs = events.filterIsInstance<LibraryEvent.UpdatePrefs>().fold(LibraryPrefs()) { p, e -> e.transform(p) }
        assertThat(prefs.translationFilter).isEqualTo(TranslationFilter.UNTRANSLATED)
        assertThat(prefs.layout).isEqualTo(LibraryLayout.LIST)
    }

    @Test
    fun seriesMultiSelectRules() {
        fun c(id: Long, bad: Boolean = false) = LibraryChapter(id, 1, "c$id", id.toDouble(), null, 1, false, false, if (bad) "x" else null, "c$id", 0)
        val chapters = listOf(c(1), c(2), c(3, bad = true))
        var sel = Selection.toggle(emptySet(), chapters[0])
        assertThat(sel).containsExactly(1L)
        assertThat(Selection.toggle(sel, chapters[2])).isEqualTo(sel)
        assertThat(Selection.all(chapters)).containsExactly(1L, 2L)
        sel = Selection.invert(sel, chapters)
        assertThat(sel).containsExactly(2L)
        assertThat(Selection.prune(setOf(2L, 9L), chapters)).containsExactly(2L)
    }

    /** M06.ui.reading-order: the row says what is used, the dialog changes it. */
    @Test
    fun readingOrderCanBeOverridden() {
        var state by androidx.compose.runtime.mutableStateOf(SeriesUiState(true, series[0], emptyList()))
        compose.setContent { MtlTheme { SeriesScreen(state, {}, {}, {}, {}, {}, onReading = { state = state.copy(series = state.series!!.copy(reading = it)) }) } }
        compose.onNodeWithText("Automatic (right to left)").assertIsDisplayed()
        compose.onNodeWithTag("series_reading").performClick()
        compose.onNodeWithTag("reading_left_to_right").performClick()
        assertThat(state.series!!.reading).isEqualTo(ReadingChoice.LEFT_TO_RIGHT)
        compose.onNodeWithText("Left to right (manhua)").assertIsDisplayed()
        state = SeriesUiState(true, series[1], emptyList())
        compose.onNodeWithText("Automatic (from the pages)").assertIsDisplayed()
    }

    @Test
    fun seriesScreenSelectionBar() {
        val chapters = (1L..3L).map { LibraryChapter(it, 1, "Chapter $it", it.toDouble(), "Team", 10, false, it == 1L, null, "c$it", 0) }
        var state by androidx.compose.runtime.mutableStateOf(SeriesUiState(true, series[0], chapters))
        val toggled = mutableListOf<Long>()
        compose.setContent { MtlTheme { SeriesScreen(state, {}, { toggled += it.id }, {}, {}, {}, {}) } }
        compose.onNodeWithText("Chapter 2").assertIsDisplayed()
        // Not selecting: a tap explains that opening comes later (and toggles nothing).
        compose.onNodeWithTag("chapter_2").performClick()
        compose.onNodeWithText("Long-press a chapter to select it, then choose Translate. Looking at a chapter here comes in a later update.").assertIsDisplayed()
        assertThat(toggled).isEmpty()
        state = state.copy(selected = setOf(2L, 3L))
        compose.onNodeWithTag("series_selected_count").assertIsDisplayed()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithTag("chapter_1").performClick()
        assertThat(toggled).containsExactly(1L)
        compose.onNodeWithTag("series_translate").assertIsDisplayed()
    }

    /** M11.ui.translate: the button, what became of it, and the way out when something is missing. */
    @Test
    fun translateAnswers() {
        val chapters = (1L..4L).map { LibraryChapter(it, 1, "Chapter $it", it.toDouble(), "Team", 10, false, false, null, "c$it", 0) }
        fun job(
            id: Long,
            state: JobState,
        ) = id to QueueJob(id, id, 1, "Alpha", "Chapter $id", state, stage = JobStage.FINISH, pagesDone = 5, pagesTotal = 10)
        var state by androidx.compose.runtime.mutableStateOf(SeriesUiState(true, series[0], chapters, setOf(4L), mapOf(job(1, JobState.RUNNING), job(2, JobState.QUEUED), job(3, JobState.FAILED))))
        var translated = 0
        var fixed = ""
        compose.setContent {
            MtlTheme {
                SeriesScreen(
                    state, {}, {}, {}, {}, {}, {},
                    onTranslate = { translated++ },
                    onNoticeSeen = { state = state.copy(notice = null) },
                    onChooseFolder = { fixed += "folder" },
                    onOpenStorage = { fixed += "storage" },
                )
            }
        }
        compose.onNodeWithText("Translating, 83%").assertIsDisplayed()
        compose.onNodeWithText("Waiting in the queue").assertIsDisplayed()
        compose.onNodeWithText("Could not be translated, see the Queue").assertIsDisplayed()
        compose.onNodeWithTag("series_translate").performClick()
        assertThat(translated).isEqualTo(1)
        state = state.copy(notice = SeriesNotice.Cant(JobProblem.NO_WRITE_ACCESS))
        compose.onNodeWithTag("series_fix").performClick()
        state = state.copy(notice = SeriesNotice.Cant(JobProblem.MODELS_MISSING))
        compose.onNodeWithTag("series_fix").performClick()
        assertThat(fixed).isEqualTo("folderstorage")
        state = state.copy(selected = emptySet(), notice = SeriesNotice.Added(3))
        compose.onNodeWithText("3 chapters are in the queue.").assertIsDisplayed()
    }

    @Test
    fun autoTranslateIsChosenPerSeries() {
        var picked: AutoTranslateChoice? = null
        compose.setContent { MtlTheme { SeriesScreen(SeriesUiState(true, series[0]), {}, {}, {}, {}, {}, {}, onAutoTranslate = { picked = it }) } }
        compose.onNodeWithText("As in Settings, Background").assertIsDisplayed()
        compose.onNodeWithTag("series_auto").performClick()
        compose.onNodeWithTag("auto_on").performClick()
        assertThat(picked).isEqualTo(AutoTranslateChoice.ON)
    }
}
