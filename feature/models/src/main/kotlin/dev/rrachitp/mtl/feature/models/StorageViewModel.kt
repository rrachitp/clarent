package dev.rrachitp.mtl.feature.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.AppStorage
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.ModelPrefs
import dev.rrachitp.mtl.ml.runtime.ModelSettingsRepository
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Bytes on disk for the "Storage used" group. */
data class StorageUsage(
    val modelsBytes: Long,
    val partialBytes: Long,
    val coverCacheBytes: Long,
    val logBytes: Long,
    val freeBytes: Long,
    /** Prepared data of the on-device language model. */
    val llmCacheBytes: Long = 0,
)

data class StorageUiState(
    val loading: Boolean = true,
    val models: List<ModelEntry> = emptyList(),
    val prefs: ModelPrefs = ModelPrefs(),
    val usage: StorageUsage? = null,
    val source: ManifestSource = ManifestSource.Bundled,
    /** Models whose "Check" is running. */
    val checking: Set<String> = emptySet(),
    /** The last check result per model (shown under it until the next action). */
    val checks: Map<String, CheckResult> = emptyMap(),
    /** The model the delete confirmation is open for. */
    val confirmDelete: String? = null,
)

sealed interface StorageEvent {
    data class Download(
        val id: String,
    ) : StorageEvent

    data class Cancel(
        val id: String,
    ) : StorageEvent

    data class AskDelete(
        val id: String,
    ) : StorageEvent

    data object ConfirmDelete : StorageEvent

    data object DismissDelete : StorageEvent

    data class Check(
        val id: String,
    ) : StorageEvent

    data class SetWifiOnly(
        val on: Boolean,
    ) : StorageEvent

    data class SetAcceleration(
        val on: Boolean,
    ) : StorageEvent

    data object ClearCoverCache : StorageEvent

    data object ClearLlmCache : StorageEvent
}

@HiltViewModel
class StorageViewModel
@Inject
constructor(
    private val manager: ModelManager,
    private val settings: ModelSettingsRepository,
    private val storage: AppStorage,
) : ViewModel() {
    private data class Local(
        val checking: Set<String> = emptySet(),
        val checks: Map<String, CheckResult> = emptyMap(),
        val confirmDelete: String? = null,
        val usage: StorageUsage? = null,
        val source: ManifestSource = ManifestSource.Bundled,
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<StorageUiState> =
        combine(manager.entries.onStart { emit(emptyList()) }.catch { emit(emptyList()) }, settings.prefs, local) { models, prefs, l ->
            StorageUiState(models.isEmpty() && l.usage == null, models, prefs, l.usage, l.source, l.checking, l.checks, l.confirmDelete)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StorageUiState())

    init {
        viewModelScope.launch {
            manager.manifestSource.catch { }.collect { src -> local.update { it.copy(source = src) } }
        }
        refreshUsage()
        // Installed models change the numbers: refresh when the list changes.
        viewModelScope.launch {
            var last: List<Pair<String, Long?>>? = null
            manager.entries.catch { }.collect { list ->
                val key = list.map { it.spec.id to it.installed?.sizeBytes }
                if (key != last) {
                    last = key
                    refreshUsage()
                }
            }
        }
    }

    fun onEvent(event: StorageEvent) {
        when (event) {
            is StorageEvent.Download -> launch {
                clearCheck(event.id)
                manager.download(event.id)
            }

            is StorageEvent.Cancel -> launch { manager.cancel(event.id) }

            is StorageEvent.AskDelete -> local.update { it.copy(confirmDelete = event.id) }

            StorageEvent.DismissDelete -> local.update { it.copy(confirmDelete = null) }

            StorageEvent.ConfirmDelete -> {
                val id = local.value.confirmDelete ?: return
                local.update { it.copy(confirmDelete = null) }
                launch {
                    clearCheck(id)
                    val llm = state.value.models.firstOrNull { it.spec.id == id }?.spec?.purpose == ModelPurpose.TRANSLATION
                    manager.delete(id)
                    if (llm) withContext(Dispatchers.IO) { storage.clearLlmCache() }
                    refreshUsage()
                }
            }

            is StorageEvent.Check -> {
                if (event.id in local.value.checking) return
                local.update { it.copy(checking = it.checking + event.id, checks = it.checks - event.id) }
                launch {
                    val r = manager.check(event.id)
                    local.update { it.copy(checking = it.checking - event.id, checks = it.checks + (event.id to r)) }
                }
            }

            is StorageEvent.SetWifiOnly -> launch {
                settings.update { it.copy(wifiOnly = event.on) }
                manager.applyWifiOnly(event.on)
            }

            is StorageEvent.SetAcceleration -> launch {
                settings.update { it.copy(accelerator = if (event.on) AcceleratorPreference.AUTO else AcceleratorPreference.CPU_ONLY) }
            }

            StorageEvent.ClearLlmCache -> launch {
                withContext(Dispatchers.IO) { storage.clearLlmCache() }
                refreshUsage()
            }

            StorageEvent.ClearCoverCache -> launch {
                withContext(Dispatchers.IO) { storage.clearCoverCache() }
                refreshUsage()
            }
        }
    }

    private fun clearCheck(id: String) = local.update { it.copy(checks = it.checks - id) }

    private fun refreshUsage() = launch {
        val disk = manager.diskUsage()
        val usage =
            withContext(Dispatchers.IO) {
                StorageUsage(disk.installedBytes, disk.partialBytes, storage.coverCacheBytes(), storage.logBytes(), storage.freeBytes(), storage.llmCacheBytes())
            }
        local.update { it.copy(usage = usage) }
    }

    private fun launch(block: suspend () -> Unit) = viewModelScope.launch { block() }
}
