package dev.rrachitp.mtl.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.AppearanceRepository
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** User actions on the Appearance screen. */
sealed interface AppearanceEvent {
    data class SetMode(val mode: ThemeMode) : AppearanceEvent

    data object UseDynamic : AppearanceEvent

    data class UsePreset(val id: String) : AppearanceEvent

    data object UseCustom : AppearanceEvent

    data class SetCustomSeed(val seed: Int) : AppearanceEvent

    data class SetPureBlack(val enabled: Boolean) : AppearanceEvent

    data class SetContrast(val level: ContrastLevel) : AppearanceEvent
}

@HiltViewModel
class AppearanceViewModel
@Inject
constructor(
    private val repository: AppearanceRepository,
) : ViewModel() {
    /** null until the stored settings are loaded. */
    val state: StateFlow<ThemeSettings?> =
        repository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun onEvent(event: AppearanceEvent) {
        viewModelScope.launch { repository.update { reduce(it, event) } }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        /** Pure state change, unit-tested. Changing the colour keeps the other choices. */
        fun reduce(
            s: ThemeSettings,
            event: AppearanceEvent,
        ): ThemeSettings = when (event) {
            is AppearanceEvent.SetMode -> s.copy(mode = event.mode)
            AppearanceEvent.UseDynamic -> s.copy(colorSource = ColorSource.DYNAMIC)
            is AppearanceEvent.UsePreset -> s.copy(colorSource = ColorSource.PRESET, presetId = event.id)
            AppearanceEvent.UseCustom -> s.copy(colorSource = ColorSource.CUSTOM)
            is AppearanceEvent.SetCustomSeed -> s.copy(colorSource = ColorSource.CUSTOM, customSeed = event.seed)
            is AppearanceEvent.SetPureBlack -> s.copy(pureBlack = event.enabled)
            is AppearanceEvent.SetContrast -> s.copy(contrast = event.level)
        }
    }
}
