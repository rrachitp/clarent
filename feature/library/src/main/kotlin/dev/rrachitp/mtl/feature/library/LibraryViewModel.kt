package dev.rrachitp.mtl.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.LibrarySettingsRepository
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.LibraryQuery
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.ScanState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class LibraryUiState(
    val loaded: Boolean = false,
    val access: FolderAccess = FolderAccess.NOT_SET,
    val scan: ScanState = ScanState.Idle,
    val prefs: LibraryPrefs = LibraryPrefs(),
    val searching: Boolean = false,
    val query: String = "",
    /** Every series in the library (before search/filter). */
    val total: Int = 0,
    val shown: List<LibrarySeries> = emptyList(),
    /** Series being translated right now, with the chapter's progress (0..1). */
    val progress: Map<Long, Float> = emptyMap(),
) {
    val filtersActive: Boolean get() = query.isNotBlank() || prefs.languages.isNotEmpty() || prefs.translationFilter != LibraryPrefs().translationFilter
}

sealed interface LibraryEvent {
    data class Search(val query: String) : LibraryEvent

    data class SetSearching(val on: Boolean) : LibraryEvent

    data class UpdatePrefs(val transform: (LibraryPrefs) -> LibraryPrefs) : LibraryEvent

    data object ClearFilters : LibraryEvent

    data object Refresh : LibraryEvent
}

@HiltViewModel
class LibraryViewModel
@Inject
constructor(
    private val library: LibraryRepository,
    private val settings: LibrarySettingsRepository,
    queue: TranslationQueue,
) : ViewModel() {
    private val search = MutableStateFlow(false to "")

    val state: StateFlow<LibraryUiState> =
        combine(library.access, library.scanState, settings.prefs, library.series, search) { access, scan, prefs, all, (searching, query) ->
            LibraryUiState(true, access, scan, prefs, searching, query, all.size, LibraryQuery.apply(all, prefs, query))
        }.combine(queue.jobs.map { jobs -> jobs.filter { it.state == JobState.RUNNING }.associate { it.seriesId to (it.progress ?: 0f) } }.distinctUntilChanged()) { state, progress ->
            state.copy(progress = progress)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun onEvent(event: LibraryEvent) {
        when (event) {
            is LibraryEvent.Search -> search.value = search.value.first to event.query

            is LibraryEvent.SetSearching -> search.value = event.on to if (event.on) search.value.second else ""

            is LibraryEvent.UpdatePrefs -> viewModelScope.launch { settings.updatePrefs(event.transform) }

            LibraryEvent.ClearFilters -> {
                search.value = false to ""
                viewModelScope.launch { settings.updatePrefs { it.copy(languages = emptySet(), translationFilter = LibraryPrefs().translationFilter) } }
            }

            LibraryEvent.Refresh -> {
                library.recheckAccess()
                library.requestScan()
            }
        }
    }

    suspend fun cover(series: LibrarySeries): File? = library.cover(series)
}
