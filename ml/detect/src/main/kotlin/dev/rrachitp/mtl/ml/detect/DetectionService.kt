package dev.rrachitp.mtl.ml.detect

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface DetectOutcome {
    data class Done(
        val detection: PageDetection,
        val modelId: String,
        val accelerator: Accelerator,
        val loadMs: Long,
    ) : DetectOutcome

    /** No detection model is installed (Settings > Storage downloads it). */
    data object ModelMissing : DetectOutcome

    /** The memory budget said no (model load or a tile decode). */
    data class Refused(
        val reason: String,
        val refusal: LoadRefusal? = null,
    ) : DetectOutcome

    data class Failed(
        val errors: List<String>,
    ) : DetectOutcome
}

/**
 * The detection stage as the app uses it (debug overlay now, the pipeline from M11): finds the installed detection
 * model through the [ModelManager] (by purpose, so the manifest can swap models without a code change), loads it,
 * detects one page and unloads it again (DESIGN.md §4.2: models live only for their stage).
 */
@Singleton
class DetectionService
@Inject
constructor(
    private val manager: ModelManager,
    private val budget: MemoryBudget,
) {
    /** The detection model in the manifest (installed or not), or null if the manifest has none. */
    suspend fun model(): ModelSpec? = manager.entries.first().let { list -> list.firstOrNull { it.spec.purpose == ModelPurpose.DETECTION && it.installed != null } ?: list.firstOrNull { it.spec.purpose == ModelPurpose.DETECTION } }?.spec

    suspend fun detect(
        page: PageSource,
        config: DetectorConfig = DetectorConfig(),
        onProgress: (TileProgress) -> Unit = {},
    ): DetectOutcome = withContext(Dispatchers.Default) {
        val entry =
            manager.entries.first().firstOrNull { it.spec.purpose == ModelPurpose.DETECTION && it.installed != null }
                ?: return@withContext DetectOutcome.ModelMissing
        when (val opened = manager.open(entry.spec.id)) {
            null -> DetectOutcome.ModelMissing

            is OpenResult.Refused -> DetectOutcome.Refused(opened.refusal.toString(), opened.refusal)

            is OpenResult.Failed -> DetectOutcome.Failed(opened.errors)

            is OpenResult.Opened ->
                opened.session.use { session ->
                    try {
                        val detection = TextDetector(config).detect(page, RtDetrDetector(session, config.inputSize), decodeBudget(), onProgress)
                        DetectOutcome.Done(detection, entry.spec.id, session.accelerator, session.loadMs)
                    } catch (e: DetectionRefusedException) {
                        DetectOutcome.Refused(e.message ?: "not enough memory")
                    } catch (e: EngineException) {
                        Log.e(TAG, "detection failed", e)
                        DetectOutcome.Failed(listOf(e.message ?: "detector error"))
                    }
                }
        }
    }

    /** A tile needs its bitmap, the pixel copy and the model input; refuse when that would eat into the reserve. */
    private fun decodeBudget() = DecodeBudget { bytes ->
        val snap = budget.snapshot()
        val need = bytes * 3 + RESERVE
        if (snap.usableBytes < need) "a ${bytes / MB} MB tile needs ${need / MB} MB free, ${snap.usableBytes / MB} MB is" else null
    }

    private companion object {
        const val TAG = "Detect"
        const val MB = 1024L * 1024
        const val RESERVE = 32 * MB
    }
}
