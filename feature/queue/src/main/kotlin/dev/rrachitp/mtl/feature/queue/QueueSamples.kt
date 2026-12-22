package dev.rrachitp.mtl.feature.queue

import dev.rrachitp.mtl.core.model.JobOrigin
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueJob

/** Fixed states for previews and screenshot tests. */
object QueueSamples {
    private fun job(
        id: Long,
        state: JobState,
        series: String = "The Apothecary Diaries",
        chapter: String = "Chapter $id",
    ) = QueueJob(id, id, 1, series, chapter, state, pagesTotal = 24, updatedAt = id)

    /** Every kind of row at once. */
    fun busy(): QueueUiState = QueueUiState.of(
        listOf(
            job(1, JobState.RUNNING).copy(stage = JobStage.TRANSLATE, pagesDone = 9),
            job(2, JobState.QUEUED),
            job(3, JobState.QUEUED, "葬送のフリーレン", "第3話 とても長い章の名前").copy(origin = JobOrigin.AUTO),
            // 1970-01-02 at noon UTC: the same text in every run.
            job(4, JobState.QUEUED).copy(problem = JobProblem.SERVICE_BUSY, notBefore = 129_600_000),
            job(5, JobState.DONE),
            job(6, JobState.DONE).copy(pagesKept = 2),
        ),
        null,
    )

    fun failed(): QueueUiState = QueueUiState.of(
        listOf(
            job(1, JobState.FAILED).copy(problem = JobProblem.NO_WRITE_ACCESS),
            job(2, JobState.FAILED).copy(problem = JobProblem.TRANSLATION_FAILED, detail = "gemini: MODEL_GONE; device: NO_DEVICE_MODEL"),
            job(3, JobState.FAILED).copy(problem = JobProblem.CHAPTER_UNREADABLE, detail = "page 7"),
        ),
        null,
    )

    fun blocked(): QueueUiState = QueueUiState.of(listOf(job(1, JobState.QUEUED).copy(problem = JobProblem.NO_CONNECTION), job(2, JobState.QUEUED)), QueueBlock.NOT_CHARGING)
}
