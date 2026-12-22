package dev.rrachitp.mtl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.AppearanceRepository
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.ThemeSettings
import dev.rrachitp.mtl.logging.AppLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MainUiState(
    val showCrashNotice: Boolean = false,
    /** null until the saved appearance is loaded; the activity draws nothing until then (no colour flash). */
    val theme: ThemeSettings? = null,
    /** null until loaded; false shows the first-run onboarding instead of the tabs. */
    val onboardingDone: Boolean? = null,
)

@HiltViewModel
class MainViewModel
@Inject
constructor(
    private val appLogging: AppLogging,
    appearance: AppearanceRepository,
    private val library: LibraryRepository,
    queue: TranslationQueue,
) : ViewModel() {
    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val crashes = appLogging.crashReporter.pendingCrashes()
            if (crashes.isNotEmpty()) {
                Log.w(TAG, "found ${crashes.size} crash report(s) from earlier runs")
                _state.update { it.copy(showCrashNotice = true) }
            }
        }
        viewModelScope.launch {
            appearance.settings.collect { theme -> _state.update { it.copy(theme = theme) } }
        }
        viewModelScope.launch {
            library.folder.collect { f -> _state.update { it.copy(onboardingDone = f.onboardingDone) } }
        }
        // Waiting chapters go on, and new ones that a scan finds are taken if the user wants that (M11).
        queue.attach()
        // One scan per app start once the folder is readable; later scans come from pull-to-refresh and auto-translate's timer.
        viewModelScope.launch {
            library.access.first { it == FolderAccess.OK }
            library.requestScan()
        }
    }

    /** The user may have revoked the folder permission in system settings while the app was away. */
    fun onResume() {
        library.recheckAccess()
    }

    /** Hides the notice. Crash files stay on disk for the checker and for export (M14). */
    fun dismissCrashNotice() {
        _state.update { it.copy(showCrashNotice = false) }
    }

    private companion object {
        const val TAG = "Main"
    }
}
