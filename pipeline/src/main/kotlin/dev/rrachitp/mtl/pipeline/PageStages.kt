package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.image.ImageHeader
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.detect.DetectionService
import dev.rrachitp.mtl.ml.ocr.OcrOutcome
import dev.rrachitp.mtl.ml.ocr.OcrService
import dev.rrachitp.mtl.ml.ocr.ReadingHints
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed interface StageResult<out T> {
    data class Done<T>(
        val value: T,
    ) : StageResult<T>

    data class Problem(
        val problem: JobProblem,
        val detail: String?,
    ) : StageResult<Nothing>
}

/** The work on one page that needs models or pictures. An interface, so the job's logic is tested without them. */
interface PageStages {
    /** What is missing before any page can be read, or null. */
    suspend fun missing(): JobProblem?

    suspend fun read(
        page: File,
        hints: ReadingHints,
    ): StageResult<PageRecord>

    suspend fun finish(
        page: File,
        record: PageRecord,
        texts: Map<Int, String>,
        sink: PageSink,
    ): StageResult<Unit>

    /** Changes with every setting that changes the finished picture. */
    suspend fun style(): String
}

@Singleton
class DefaultPageStages
@Inject
constructor(
    private val models: ModelManager,
    private val detection: DetectionService,
    private val ocr: OcrService,
    private val finisher: PageFinisher,
    private val settings: PipelineSettingsRepository,
    private val fonts: LetteringFonts,
) : PageStages {
    override suspend fun missing(): JobProblem? {
        val installed = models.entries.first().filter { it.installed != null }.map { it.spec.purpose }
        return if (ModelPurpose.DETECTION in installed && ModelPurpose.OCR in installed) null else JobProblem.MODELS_MISSING
    }

    override suspend fun read(
        page: File,
        hints: ReadingHints,
    ): StageResult<PageRecord> {
        val source =
            try {
                withContext(Dispatchers.IO) { BitmapPageSource.open(page) }
            } catch (e: IOException) {
                Log.w(TAG, "a page can't be opened, it stays as it is (${e.javaClass.simpleName})")
                val size = withContext(Dispatchers.IO) { page.inputStream().use(ImageHeader::probe) }
                return StageResult.Done(PageRecord(size.width, size.height, hint = hints.choice.name, unreadable = true))
            }
        source.use {
            val found =
                when (val d = detection.detect(it)) {
                    is DetectOutcome.Done -> d.detection
                    DetectOutcome.ModelMissing -> return StageResult.Problem(JobProblem.MODELS_MISSING, null)
                    is DetectOutcome.Refused -> return StageResult.Problem(JobProblem.NOT_ENOUGH_MEMORY, d.reason)
                    is DetectOutcome.Failed -> return StageResult.Problem(JobProblem.INTERNAL, d.errors.firstOrNull())
                }
            if (found.texts.isEmpty() && found.unsure.isEmpty()) return StageResult.Done(PageRecord(it.width, it.height, hint = hints.choice.name))
            return when (val r = ocr.read(it, found, hints)) {
                is OcrOutcome.Done -> StageResult.Done(PageRecord.of(r.page, found.bubbles, hints.choice.name))
                OcrOutcome.ModelMissing -> StageResult.Problem(JobProblem.MODELS_MISSING, null)
                is OcrOutcome.Refused -> StageResult.Problem(JobProblem.NOT_ENOUGH_MEMORY, r.reason)
                is OcrOutcome.Failed -> StageResult.Problem(JobProblem.INTERNAL, r.errors.firstOrNull())
            }
        }
    }

    override suspend fun finish(
        page: File,
        record: PageRecord,
        texts: Map<Int, String>,
        sink: PageSink,
    ): StageResult<Unit> = when (val r = finisher.finish(page, record.bubbles(), record.text(), texts, sink)) {
        is FinishOutcome.Done -> StageResult.Done(Unit)
        is FinishOutcome.Refused -> StageResult.Problem(JobProblem.NOT_ENOUGH_MEMORY, r.reason)
    }

    override suspend fun style(): String {
        val l = settings.lettering.first()
        return listOf(l.font.name, fonts.own.first()?.name.orEmpty(), l.size.name, l.capitals, l.soundEffects.name, settings.textRemoval.first().name).joinToString("/")
    }

    private companion object {
        const val TAG = "Stages"
    }
}
