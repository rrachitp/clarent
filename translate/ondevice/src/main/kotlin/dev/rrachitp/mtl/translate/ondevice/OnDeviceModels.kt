package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

data class DeviceModel(
    val id: String,
    val name: String,
)

/** The on-device models as Settings > Translation shows them. */
data class OnDeviceState(
    /** Installed language models, the recommended one first. */
    val models: List<DeviceModel> = emptyList(),
    /** The one that translates now. */
    val inUse: DeviceModel? = null,
    /** One is being downloaded, or waits for Wi-Fi. */
    val downloading: Boolean = false,
    val cpuOnly: Boolean = false,
)

class OnDeviceModels(
    manager: ModelManager,
    private val settings: OnDeviceSettings,
) {
    val state: Flow<OnDeviceState> =
        combine(manager.entries, settings.prefs) { entries, prefs ->
            val llm = entries.filter { it.spec.purpose == ModelPurpose.TRANSLATION }
            val models = llm.filter { it.installed != null }.map { DeviceModel(it.spec.id, it.spec.name) }
            OnDeviceState(
                models = models,
                inUse = models.firstOrNull { it.id == prefs.modelId } ?: models.firstOrNull(),
                downloading = llm.any { it.download is DownloadState.Running || it.download is DownloadState.Queued },
                cpuOnly = prefs.cpuOnly,
            )
        }.distinctUntilChanged()

    suspend fun choose(modelId: String) = settings.choose(modelId)

    suspend fun setCpuOnly(on: Boolean) = settings.setCpuOnly(on)
}
