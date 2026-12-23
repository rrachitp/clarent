package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.ml.detect.DecodeBudget
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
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

/** Why artwork was repainted without the model although [TextRemovalQuality.BEST] was asked for. */
sealed interface WithoutModel {
    data object NotInstalled : WithoutModel

    /** The memory budget said no. */
    data class NoMemory(
        val reason: String,
    ) : WithoutModel

    data class Broken(
        val errors: List<String>,
    ) : WithoutModel
}

sealed interface InpaintOutcome {
    data class Done(
        val page: CleanPage,
        /** Null if the model was not used: not needed on this page, not wanted, or see [withoutModel]. */
        val modelId: String?,
        val accelerator: Accelerator?,
        val loadMs: Long,
        val withoutModel: WithoutModel?,
    ) : InpaintOutcome

    /** Not even one region of the page fits in memory now. */
    data class Refused(
        val reason: String,
    ) : InpaintOutcome
}

/**
 * The text removal stage as the app uses it. The inpainting model (found by purpose) is loaded only for pages with text
 * on artwork, and closed after the page. A missing, refused or failing model never stops a page: [PatternFill] does it.
 */
@Singleton
class InpaintService
@Inject
constructor(
    private val manager: ModelManager,
    private val budget: MemoryBudget,
) {
    /** The inpainting model in the manifest (installed or not), or null if the manifest has none. */
    suspend fun model(): ModelSpec? = manager.entries
        .first()
        .filter { it.spec.purpose == ModelPurpose.INPAINTING }
        .maxByOrNull { if (it.installed != null) 1 else 0 }
        ?.spec

    /** Removes [texts]; leave out what should stay (sound effects the user wants to keep, for example). */
    suspend fun clean(
        page: PageSource,
        texts: List<TextBlock>,
        quality: TextRemovalQuality,
        /** Other text of the page, which stays: its letters must not be used as artwork. */
        staying: List<TextBlock> = emptyList(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): InpaintOutcome = withContext(Dispatchers.Default) {
        var session: ModelSession? = null
        var modelId: String? = null
        var without: WithoutModel? = null
        val cleaner = PageCleaner()
        try {
            val result =
                try {
                    cleaner.clean(page, texts, decodeBudget(), onProgress, staying.map { it.box }) {
                        if (quality == TextRemovalQuality.FAST) return@clean null
                        val spec = manager.entries.first().firstOrNull { it.spec.purpose == ModelPurpose.INPAINTING && it.installed != null }?.spec
                        when (val opened = spec?.let { manager.open(it.id) }) {
                            null -> null.also { without = WithoutModel.NotInstalled }

                            is OpenResult.Refused -> null.also { without = WithoutModel.NoMemory(opened.refusal.toString()) }

                            is OpenResult.Failed -> null.also { without = WithoutModel.Broken(opened.errors) }

                            is OpenResult.Opened -> {
                                session = opened.session
                                modelId = spec.id
                                painter(opened.session)
                            }
                        }
                    }
                } catch (e: EngineException) {
                    Log.e(TAG, "inpainting failed, continuing without the model", e)
                    without = WithoutModel.Broken(listOf(e.message ?: "model error"))
                    session?.close()
                    session = null
                    modelId = null
                    cleaner.clean(page, texts, decodeBudget(), onProgress, staying.map { it.box })
                }
            InpaintOutcome.Done(result, modelId, session?.accelerator, session?.loadMs ?: 0, without)
        } catch (e: DetectionRefusedException) {
            InpaintOutcome.Refused(e.message ?: "not enough memory")
        } finally {
            session?.close()
        }
    }

    private fun painter(session: ModelSession): Inpainter {
        val input = session.inputNames.singleOrNull() ?: throw EngineException("not an inpainting model: inputs ${session.inputNames.sorted()}")
        val output = session.outputNames.singleOrNull() ?: throw EngineException("not an inpainting model: outputs ${session.outputNames.sorted()}")
        return LamaInpainter { session.run(mapOf(input to it)).getValue(output) }
    }

    /** A region needs its bitmap, the pixel copy, masks and distances; refuse when that would eat into the reserve. */
    private fun decodeBudget() = DecodeBudget { bytes ->
        val free = budget.snapshot().usableBytes
        val need = bytes * 6 + RESERVE
        if (free < need) "this page needs ${need / MB} MB free, ${free / MB} MB is" else null
    }

    private companion object {
        const val TAG = "Inpaint"
        const val MB = 1024L * 1024
        const val RESERVE = 32 * MB
    }
}
