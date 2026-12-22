package dev.rrachitp.mtl.core.data

import androidx.room3.withWriteTransaction
import dev.rrachitp.mtl.core.database.JobEntity
import dev.rrachitp.mtl.core.database.JobRow
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.database.PageWorkEntity
import dev.rrachitp.mtl.core.model.AutoTranslateChoice
import dev.rrachitp.mtl.core.model.AutoTranslateRules
import dev.rrachitp.mtl.core.model.BackgroundSettings
import dev.rrachitp.mtl.core.model.JobOrigin
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The queue as screens use it (M11). `:pipeline` does the work. */
interface TranslationQueue {
    val jobs: Flow<List<QueueJob>>

    /** Why nothing is worked on although jobs wait, or null. */
    val block: Flow<QueueBlock?>

    /** Adds chapters and starts working. Returns what has to be put right first; then nothing was added. */
    suspend fun translate(chapterIds: Collection<Long>): JobProblem?

    /** Stops the job. What is done of it stays, should the chapter be translated later. */
    suspend fun cancel(jobId: Long)

    suspend fun cancelAll()

    suspend fun retry(jobId: Long)

    /** Takes finished jobs off the list; the translations stay. */
    suspend fun clearFinished()

    /** Goes on with waiting jobs, if there are any (when the app is opened, or a setting changed). */
    fun resume()

    /** Call after the auto-translate choice changed, for all series or one. */
    suspend fun autoTranslateChanged()

    /** Call when the app is opened: goes on with waiting jobs and takes new chapters after every scan. */
    fun attach()
}

/** One page's saved results; [read], [texts] and [picture] are written and understood by `:pipeline`. */
data class PageWork(
    val index: Int,
    val read: String? = null,
    val texts: String? = null,
    val picture: String? = null,
)

/** A job as the worker sees it. */
data class StoredJob(
    val id: Long,
    val chapterId: Long,
    val version: String,
    val attempts: Int,
    val crashes: Int,
    val summary: String?,
)

/** The queue in the database: every change here is one transaction, so a kill leaves it in a state it can go on from. */
@Singleton
class QueueStore(
    private val db: MtlDatabase,
    private val now: () -> Long,
) {
    @Inject
    constructor(db: MtlDatabase) : this(db, System::currentTimeMillis)

    private val dao = db.jobs()

    val jobs: Flow<List<QueueJob>> = dao.observe().map { list -> list.map(::toModel) }.distinctUntilChanged()

    /** Adds chapters in reading order. A chapter that was translated before is translated anew; one that was stopped goes on. */
    suspend fun add(
        chapterIds: Collection<Long>,
        origin: JobOrigin = JobOrigin.USER,
    ): Int = db.withWriteTransaction {
        val time = now()
        val chapters = chapterIds.distinct().mapNotNull { db.library().chapter(it) }.filter { it.rejection == null }
        // Chapters without a number come last, as on the series' screen.
        val ordered = chapters.sortedWith(compareBy({ it.seriesId }, { it.number < 0 }, { it.number }, { it.entryName }))
        ordered.count { c ->
            val old = dao.forChapter(c.id)
            val fresh = JobEntity(chapterId = c.id, state = JobState.QUEUED.name, origin = origin.name, pagesTotal = c.pageCount, createdAt = time, updatedAt = time)
            when {
                old == null -> dao.insert(fresh)

                origin == JobOrigin.AUTO -> return@count false

                old.state == JobState.QUEUED.name || old.state == JobState.RUNNING.name -> dao.update(old.copy(origin = origin.name, notBefore = 0, attempts = 0))

                else -> {
                    val again = c.translated || old.state == JobState.DONE.name
                    if (again) dao.forgetTranslation(c.id)
                    // A new row, so it takes its place at the end of the queue.
                    dao.update(fresh.copy(id = old.id, source = old.source, summary = old.summary.takeUnless { again }))
                }
            }
            true
        }
    }

    /** Chapters that auto-translate should take now: new, not translated, and never in the queue before. */
    suspend fun addNew(settings: BackgroundSettings): Int {
        val library = db.library()
        val choices = library.allSettings().associateBy { it.sourceDir to it.seriesDir }
        val since =
            library.allSeries().mapNotNull { s ->
                val c = choices[s.sourceDir to s.seriesDir]
                AutoTranslateRules.since(settings, AutoTranslateChoice.of(c?.autoTranslate), c?.autoSince ?: 0)?.let { s.id to it }
            }.toMap()
        if (since.isEmpty()) return 0
        val known = dao.all().mapTo(HashSet()) { it.chapterId }
        val new = library.allChapters().filter { c -> !c.translated && c.rejection == null && c.id !in known && since[c.seriesId]?.let { AutoTranslateRules.isNew(it, c.lastModified, c.firstSeen) } == true }
        return if (new.isEmpty()) 0 else add(new.map { it.id }, JobOrigin.AUTO)
    }

    /** True if new downloads of any series are taken. */
    suspend fun autoTranslates(settings: BackgroundSettings): Boolean = settings.autoTranslate || db.library().allSettings().any { it.autoTranslate == AutoTranslateChoice.ON.name }

    /** Jobs that were running when the app died go back into the queue. One that kills the app again and again is given up. */
    suspend fun recover(): Int = db.withWriteTransaction {
        val dead = dao.all().filter { it.state == JobState.RUNNING.name }
        for (j in dead) {
            val crashes = j.crashes + 1
            dao.update(
                if (crashes >= MAX_CRASHES) {
                    j.copy(state = JobState.FAILED.name, problem = JobProblem.APP_KILLED.name, crashes = 0, updatedAt = now())
                } else {
                    j.copy(state = JobState.QUEUED.name, crashes = crashes, updatedAt = now())
                },
            )
        }
        dead.size
    }

    /** The next job that may start now, marked as running. */
    suspend fun take(): StoredJob? = db.withWriteTransaction {
        val time = now()
        dao.queued().firstOrNull { it.notBefore <= time }?.let { j ->
            dao.update(j.copy(state = JobState.RUNNING.name, problem = null, detail = null, notBefore = 0, updatedAt = time))
            StoredJob(j.id, j.chapterId, j.source, j.attempts, j.crashes, j.summary)
        }
    }

    /** Milliseconds until the next waiting job may start: 0 if one could now, null if none waits. */
    suspend fun nextIn(): Long? = dao.queued().minOfOrNull { it.notBefore }?.let { (it - now()).coerceAtLeast(0) }

    /** True if the next jobs wait for a connection and nothing else. */
    suspend fun waitsForConnection(): Boolean = dao.queued().let { q -> q.isNotEmpty() && q.all { it.problem == JobProblem.NO_CONNECTION.name } }

    /** Back into the queue without a mark, because the phone or the system stopped the work. */
    suspend fun putBack(jobId: Long) = change(jobId) { it.copy(state = JobState.QUEUED.name, crashes = 0) }

    /** Tried again after [waitMs]; the attempts are counted. */
    suspend fun wait(
        jobId: Long,
        problem: JobProblem,
        detail: String?,
        waitMs: Long,
    ) = change(jobId) { it.copy(state = JobState.QUEUED.name, problem = problem.name, detail = detail?.take(MAX_DETAIL), notBefore = now() + waitMs, attempts = it.attempts + 1, crashes = 0) }

    suspend fun failed(
        jobId: Long,
        problem: JobProblem,
        detail: String?,
    ) = change(jobId) { it.copy(state = JobState.FAILED.name, problem = problem.name, detail = detail?.take(MAX_DETAIL), notBefore = 0, crashes = 0) }

    suspend fun done(
        jobId: Long,
        pagesKept: Int,
    ) = change(jobId) { it.copy(state = JobState.DONE.name, stage = JobStage.SAVE.name, problem = null, detail = null, pagesKept = pagesKept, attempts = 0, crashes = 0) }

    suspend fun dismiss(jobId: Long) = db.withWriteTransaction {
        dao.byId(jobId)?.let { dao.update(it.copy(state = JobState.DISMISSED.name, updatedAt = now())) }
        Unit
    }

    suspend fun retry(jobId: Long) = db.withWriteTransaction {
        dao.byId(jobId)?.takeIf { it.state == JobState.FAILED.name || it.state == JobState.QUEUED.name }?.let {
            dao.update(it.copy(state = JobState.QUEUED.name, origin = JobOrigin.USER.name, problem = null, detail = null, notBefore = 0, attempts = 0, crashes = 0, updatedAt = now()))
        }
        Unit
    }

    /** The user is here: a connection or memory may be back, so such jobs are tried now. A service that asked for a pause gets it. */
    suspend fun dontWait() = db.withWriteTransaction {
        dao.queued().filter { it.notBefore > 0 && it.problem != JobProblem.SERVICE_BUSY.name }.forEach { dao.update(it.copy(notBefore = 0)) }
    }

    suspend fun clearFinished() = db.withWriteTransaction { dao.all().filter { it.state == JobState.DONE.name }.forEach { dao.update(it.copy(state = JobState.DISMISSED.name)) } }

    suspend fun active(): List<Long> = dao.all().filter { it.state == JobState.QUEUED.name || it.state == JobState.RUNNING.name }.map { it.id }

    /** Chapters whose finished pictures are still needed: waiting, running, or failed and maybe tried again. */
    suspend fun unfinishedChapters(): Set<Long> = dao.all().filter { it.state != JobState.DONE.name && it.state != JobState.DISMISSED.name }.mapTo(HashSet()) { it.chapterId }

    // ---- the pages of a running job ----

    /** The saved pages of a chapter. Pages of an earlier version of the file are thrown away. */
    suspend fun pages(
        job: StoredJob,
        version: String,
        total: Int,
    ): List<PageWork> = db.withWriteTransaction {
        if (job.version != version) dao.deletePageWork(job.chapterId)
        dao.byId(job.id)?.let { dao.update(it.copy(source = version, pagesTotal = total, summary = it.summary.takeIf { job.version == version })) }
        dao.pageWork(job.chapterId).map { PageWork(it.pageIndex, it.read, it.texts, it.picture) }
    }

    /** Saves a page and the job's progress together. A page finished means that the app got further: earlier crashes no longer count. */
    suspend fun savePage(
        job: StoredJob,
        page: PageWork,
        stage: JobStage,
        done: Int,
    ) = db.withWriteTransaction {
        dao.savePage(PageWorkEntity(job.chapterId, page.index, page.read, page.texts, page.picture))
        dao.byId(job.id)?.takeIf { it.state == JobState.RUNNING.name }?.let { dao.update(it.copy(stage = stage.name, pagesDone = done, crashes = 0, updatedAt = now())) }
        Unit
    }

    suspend fun stage(
        job: StoredJob,
        stage: JobStage,
        done: Int,
    ) = change(job.id) { it.copy(stage = stage.name, pagesDone = done) }

    suspend fun summary(
        job: StoredJob,
        summary: String,
    ) = change(job.id) { it.copy(summary = summary) }

    suspend fun summaryOf(job: StoredJob): String? = dao.byId(job.id)?.summary

    suspend fun forgetPictures(chapterId: Long) = dao.forgetPictures(chapterId)

    /** Only while the job runs: one that the user cancelled meanwhile stays cancelled. */
    private suspend fun change(
        jobId: Long,
        change: (JobEntity) -> JobEntity,
    ) = db.withWriteTransaction {
        dao.byId(jobId)?.takeIf { it.state == JobState.RUNNING.name }?.let { dao.update(change(it).copy(updatedAt = now())) }
        Unit
    }

    private fun toModel(r: JobRow): QueueJob {
        val j = r.job
        return QueueJob(
            id = j.id, chapterId = j.chapterId, seriesId = r.seriesId, seriesTitle = r.seriesTitle, chapterTitle = r.chapterTitle,
            state = JobState.entries.firstOrNull { it.name == j.state } ?: JobState.FAILED,
            origin = if (j.origin == JobOrigin.AUTO.name) JobOrigin.AUTO else JobOrigin.USER,
            stage = JobStage.entries.firstOrNull { it.name == j.stage },
            pagesDone = j.pagesDone, pagesTotal = j.pagesTotal, problem = JobProblem.of(j.problem), detail = j.detail,
            notBefore = j.notBefore, pagesKept = j.pagesKept, updatedAt = j.updatedAt,
        )
    }

    companion object {
        const val MAX_CRASHES = 3
        private const val MAX_DETAIL = 200
    }
}
