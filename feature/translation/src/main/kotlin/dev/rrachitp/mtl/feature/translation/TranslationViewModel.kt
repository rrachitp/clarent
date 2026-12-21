package dev.rrachitp.mtl.feature.translation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.TokenUse
import dev.rrachitp.mtl.core.data.TokenUseRepository
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.core.network.OfflineMode
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.gemini.CheckOutcome
import dev.rrachitp.mtl.translate.gemini.GeminiAccount
import dev.rrachitp.mtl.translate.gemini.GeminiCheck
import dev.rrachitp.mtl.translate.gemini.GeminiState
import dev.rrachitp.mtl.translate.ondevice.DeviceCheckOutcome
import dev.rrachitp.mtl.translate.ondevice.OnDeviceCheck
import dev.rrachitp.mtl.translate.ondevice.OnDeviceModels
import dev.rrachitp.mtl.translate.ondevice.OnDeviceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class Busy {
    SAVING_KEY,
    LISTING,
    TESTING,
    TESTING_DEVICE,
}

data class TranslationUiState(
    val loading: Boolean = true,
    val offline: Boolean = false,
    val gemini: GeminiState = GeminiState(),
    val honorifics: HonorificPolicy = HonorificPolicy.KEEP,
    val use: TokenUse = TokenUse(),
    val busy: Busy? = null,
    /** The key field is open for one more key (it is always open without any key). */
    val addingKey: Boolean = false,
    /** Why the last typed key was not saved. */
    val keyFailure: ProviderFailure? = null,
    /** Why the model list could not be fetched. */
    val listFailure: ProviderFailure? = null,
    val check: CheckOutcome? = null,
    val pickerOpen: Boolean = false,
    /** Id of the key the delete question is about. */
    val confirmDeleteKey: String? = null,
    val route: TranslationRoute = TranslationRoute.AUTOMATIC,
    val device: OnDeviceState = OnDeviceState(),
    val deviceCheck: DeviceCheckOutcome? = null,
)

sealed interface TranslationEvent {
    /** Never kept in [TranslationUiState]: the text goes straight to the key check. */
    class SaveKey(
        val typed: String,
    ) : TranslationEvent {
        override fun toString() = "SaveKey(hidden)"
    }

    data object AddKey : TranslationEvent

    data object CancelAdd : TranslationEvent

    /** Use this key first. */
    data class PreferKey(
        val id: String,
    ) : TranslationEvent

    data class AskDeleteKey(
        val id: String,
    ) : TranslationEvent

    data object ConfirmDeleteKey : TranslationEvent

    data object DismissDeleteKey : TranslationEvent

    data object OpenPicker : TranslationEvent

    data object ClosePicker : TranslationEvent

    data object RefreshModels : TranslationEvent

    /** Null = automatic. */
    data class Choose(
        val modelId: String?,
    ) : TranslationEvent

    data object Test : TranslationEvent

    data class SetHonorifics(
        val policy: HonorificPolicy,
    ) : TranslationEvent

    data object ResetUse : TranslationEvent

    data class SetRoute(
        val route: TranslationRoute,
    ) : TranslationEvent

    data class ChooseDevice(
        val modelId: String,
    ) : TranslationEvent

    data class SetCpuOnly(
        val on: Boolean,
    ) : TranslationEvent

    data object TestDevice : TranslationEvent
}

@HiltViewModel
class TranslationViewModel
@Inject
constructor(
    private val account: GeminiAccount,
    private val check: GeminiCheck,
    private val settings: TranslationSettingsRepository,
    private val use: TokenUseRepository,
    private val device: OnDeviceModels,
    private val deviceCheck: OnDeviceCheck,
    offline: OfflineMode,
) : ViewModel() {
    private data class Local(
        val busy: Busy? = null,
        val addingKey: Boolean = false,
        val keyFailure: ProviderFailure? = null,
        val listFailure: ProviderFailure? = null,
        val check: CheckOutcome? = null,
        val pickerOpen: Boolean = false,
        val confirmDeleteKey: String? = null,
        val deviceCheck: DeviceCheckOutcome? = null,
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<TranslationUiState> =
        combine(
            combine(account.state, settings.honorifics, use.use, offline.enabled, local) { g, h, u, off, l ->
                TranslationUiState(false, off, g, h, u, l.busy, l.addingKey, l.keyFailure, l.listFailure, l.check, l.pickerOpen, l.confirmDeleteKey, deviceCheck = l.deviceCheck)
            },
            settings.route,
            // The model list comes from WorkManager; the rest of the screen must not wait for it.
            device.state.onStart { emit(OnDeviceState()) },
        ) { s, r, d -> s.copy(route = r, device = d) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TranslationUiState())

    fun onEvent(event: TranslationEvent) {
        when (event) {
            is TranslationEvent.SaveKey ->
                run(Busy.SAVING_KEY) {
                    local.update { it.copy(keyFailure = null, check = null, listFailure = null) }
                    val failure = account.addKey(event.typed)
                    local.update { it.copy(keyFailure = failure, addingKey = failure != null && it.addingKey) }
                }

            TranslationEvent.AddKey -> local.update { it.copy(addingKey = true, keyFailure = null) }

            TranslationEvent.CancelAdd -> local.update { it.copy(addingKey = false, keyFailure = null) }

            is TranslationEvent.AskDeleteKey -> local.update { it.copy(confirmDeleteKey = event.id) }

            is TranslationEvent.PreferKey -> viewModelScope.launch { account.preferKey(event.id) }

            TranslationEvent.DismissDeleteKey -> local.update { it.copy(confirmDeleteKey = null) }

            TranslationEvent.ConfirmDeleteKey -> {
                val id = local.value.confirmDeleteKey ?: return
                local.update { it.copy(confirmDeleteKey = null, check = null) }
                viewModelScope.launch { account.deleteKey(id) }
            }

            TranslationEvent.OpenPicker -> local.update { it.copy(pickerOpen = true) }

            TranslationEvent.ClosePicker -> local.update { it.copy(pickerOpen = false) }

            TranslationEvent.RefreshModels ->
                run(Busy.LISTING) {
                    val failure = account.refreshModels()
                    local.update { it.copy(listFailure = failure) }
                }

            is TranslationEvent.Choose -> {
                local.update { it.copy(pickerOpen = false, check = null) }
                viewModelScope.launch { account.choose(event.modelId) }
            }

            TranslationEvent.Test ->
                run(Busy.TESTING) {
                    local.update { it.copy(check = null) }
                    val outcome = check.run(settings.honorifics.first())
                    local.update { it.copy(check = outcome) }
                }

            is TranslationEvent.SetHonorifics -> viewModelScope.launch { settings.setHonorifics(event.policy) }

            is TranslationEvent.SetRoute -> viewModelScope.launch { settings.setRoute(event.route) }

            is TranslationEvent.ChooseDevice -> {
                local.update { it.copy(deviceCheck = null) }
                viewModelScope.launch { device.choose(event.modelId) }
            }

            is TranslationEvent.SetCpuOnly -> {
                local.update { it.copy(deviceCheck = null) }
                viewModelScope.launch { device.setCpuOnly(event.on) }
            }

            TranslationEvent.TestDevice ->
                run(Busy.TESTING_DEVICE) {
                    local.update { it.copy(deviceCheck = null) }
                    val outcome = deviceCheck.run(settings.honorifics.first())
                    local.update { it.copy(deviceCheck = outcome) }
                }

            TranslationEvent.ResetUse -> viewModelScope.launch { use.reset() }
        }
    }

    /** One network action at a time; a second tap while one runs does nothing. */
    private fun run(
        what: Busy,
        block: suspend () -> Unit,
    ) {
        if (local.value.busy != null) return
        local.update { it.copy(busy = what) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                local.update { it.copy(busy = null) }
            }
        }
    }
}
