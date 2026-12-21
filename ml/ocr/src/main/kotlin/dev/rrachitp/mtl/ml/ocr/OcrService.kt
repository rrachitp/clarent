package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.detect.DecodeBudget
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.ModelSession
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface OcrOutcome {
    data class Done(
        val page: PageText,
        val modelId: String,
        val accelerator: Accelerator,
        val loadMs: Long,
    ) : OcrOutcome

    /** No text recognition model is installed (Settings > Storage downloads it). */
    data object ModelMissing : OcrOutcome

    data class Refused(
        val reason: String,
        val refusal: LoadRefusal? = null,
    ) : OcrOutcome

    data class Failed(
        val errors: List<String>,
    ) : OcrOutcome
}

/**
 * The recognition stage as the app uses it: finds the installed OCR model by purpose (so the manifest can swap it for
 * another model with the same interface), loads it, reads one detected page and unloads it again.
 */
@Singleton
class OcrService
@Inject
constructor(
    private val manager: ModelManager,
    private val budget: MemoryBudget,
) {
    /** The OCR model in the manifest (installed or not), or null if the manifest has none. */
    suspend fun model(): ModelSpec? = manager.entries
        .first()
        .filter { it.spec.purpose == ModelPurpose.OCR }
        .maxByOrNull { if (it.installed != null) 1 else 0 }
        ?.spec

    suspend fun read(
        page: PageSource,
        detection: PageDetection,
        hints: ReadingHints = ReadingHints(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): OcrOutcome = withContext(Dispatchers.Default) {
        val entry =
            manager.entries.first().firstOrNull { it.spec.purpose == ModelPurpose.OCR && it.installed != null }
                ?: return@withContext OcrOutcome.ModelMissing
        when (val opened = manager.open(entry.spec.id)) {
            null -> OcrOutcome.ModelMissing

            is OpenResult.Refused -> OcrOutcome.Refused(opened.refusal.toString(), opened.refusal)

            is OpenResult.Failed -> OcrOutcome.Failed(opened.errors)

            is OpenResult.Opened ->
                opened.session.use { session ->
                    try {
                        val text = PageReader(recognizer(session)).read(page, detection, hints, decodeBudget(), onProgress)
                        OcrOutcome.Done(text, entry.spec.id, session.accelerator, session.loadMs)
                    } catch (e: DetectionRefusedException) {
                        OcrOutcome.Refused(e.message ?: "not enough memory")
                    } catch (e: EngineException) {
                        Log.e(TAG, "text recognition failed", e)
                        OcrOutcome.Failed(listOf(e.message ?: "recogniser error"))
                    }
                }
        }
    }

    private fun recognizer(session: ModelSession): CtcRecognizer {
        val input = session.inputNames.singleOrNull() ?: throw EngineException("not a line recogniser: inputs ${session.inputNames.sorted()}")
        val output = session.outputNames.singleOrNull() ?: throw EngineException("not a line recogniser: outputs ${session.outputNames.sorted()}")
        return CtcRecognizer { session.run(mapOf(input to it)).getValue(output) }
    }

    /** A region needs its bitmap, the pixel copy and the grey copy; refuse when that would eat into the reserve. */
    private fun decodeBudget() = DecodeBudget { bytes ->
        val free = budget.snapshot().usableBytes
        val need = bytes * 3 + RESERVE
        if (free < need) "this page needs ${need / MB} MB free, ${free / MB} MB is" else null
    }

    private companion object {
        const val TAG = "Ocr"
        const val MB = 1024L * 1024
        const val RESERVE = 32 * MB
    }
}
