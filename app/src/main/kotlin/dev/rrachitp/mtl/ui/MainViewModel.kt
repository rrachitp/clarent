package dev.rrachitp.mtl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.logging.AppLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MainUiState(
    val showCrashNotice: Boolean = false,
)

@HiltViewModel
class MainViewModel
@Inject
constructor(
    private val appLogging: AppLogging,
) : ViewModel() {
    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val crashes = appLogging.crashReporter.pendingCrashes()
            if (crashes.isNotEmpty()) {
                Log.w(TAG, "found ${crashes.size} crash report(s) from earlier runs")
                _state.value = MainUiState(showCrashNotice = true)
            }
        }
    }

    /** Hides the notice. Crash files stay on disk for the checker and for export (M14). */
    fun dismissCrashNotice() {
        _state.value = _state.value.copy(showCrashNotice = false)
    }

    private companion object {
        const val TAG = "Main"
    }
}
