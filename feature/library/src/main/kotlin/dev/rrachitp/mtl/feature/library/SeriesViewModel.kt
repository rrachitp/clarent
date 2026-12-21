package dev.rrachitp.mtl.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.ReadingChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SeriesUiState(
    val loaded: Boolean = false,
    val series: LibrarySeries? = null,
    val chapters: List<LibraryChapter> = emptyList(),
    val selected: Set<Long> = emptySet(),
) {
    val selecting: Boolean get() = selected.isNotEmpty()
}

/** Pure selection rules (unit-tested). Refused chapters can't be selected: they can't be translated. */
object Selection {
    fun selectable(chapters: List<LibraryChapter>): Set<Long> = chapters.filter { it.rejection == null }.map { it.id }.toSet()

    fun toggle(
        selected: Set<Long>,
        chapter: LibraryChapter,
    ): Set<Long> = when {
        chapter.rejection != null -> selected
        chapter.id in selected -> selected - chapter.id
        else -> selected + chapter.id
    }

    fun all(chapters: List<LibraryChapter>): Set<Long> = selectable(chapters)

    fun invert(
        selected: Set<Long>,
        chapters: List<LibraryChapter>,
    ): Set<Long> = selectable(chapters) - selected

    /** Drops ids of chapters that disappeared in a rescan. */
    fun prune(
        selected: Set<Long>,
        chapters: List<LibraryChapter>,
    ): Set<Long> = selected intersect selectable(chapters)
}

@HiltViewModel(assistedFactory = SeriesViewModel.Factory::class)
class SeriesViewModel
@AssistedInject
constructor(
    @Assisted private val seriesId: Long,
    private val library: LibraryRepository,
) : ViewModel() {
    private val selected = MutableStateFlow<Set<Long>>(emptySet())

    val state: StateFlow<SeriesUiState> =
        combine(library.series(seriesId), library.chapters(seriesId), selected) { s, chapters, sel ->
            SeriesUiState(true, s, chapters, Selection.prune(sel, chapters))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SeriesUiState())

    private val chapters get() = state.value.chapters

    fun toggle(chapter: LibraryChapter) {
        selected.value = Selection.toggle(Selection.prune(selected.value, chapters), chapter)
    }

    fun selectAll() {
        selected.value = Selection.all(chapters)
    }

    fun invert() {
        selected.value = Selection.invert(Selection.prune(selected.value, chapters), chapters)
    }

    fun setReading(choice: ReadingChoice) {
        viewModelScope.launch { library.setReading(seriesId, choice) }
    }

    fun clear() {
        selected.value = emptySet()
    }

    @AssistedFactory
    interface Factory {
        fun create(seriesId: Long): SeriesViewModel
    }
}
