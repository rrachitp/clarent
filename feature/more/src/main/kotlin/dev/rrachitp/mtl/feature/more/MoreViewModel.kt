package dev.rrachitp.mtl.feature.more

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.network.OfflineMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MoreViewModel
@Inject
constructor(
    private val mode: OfflineMode,
) : ViewModel() {
    val offline: StateFlow<Boolean> = mode.enabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setOffline(on: Boolean) {
        viewModelScope.launch { mode.set(on) }
    }
}
