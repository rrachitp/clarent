package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.data.ChapterExporter
import dev.rrachitp.mtl.core.data.ChapterFacts
import dev.rrachitp.mtl.core.data.ChapterGoneException
import dev.rrachitp.mtl.core.data.ChapterSource
import dev.rrachitp.mtl.core.data.FolderLostException
import dev.rrachitp.mtl.core.data.PageWork
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.StoredJob
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.core.storage.export.ExportFailure
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.PageRef
import dev.rrachitp.mtl.ml.ocr.ReadingHints
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.ChapterTranslator
import dev.rrachitp.mtl.translate.ProviderChain
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TranslationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

sealed interface JobResult {
    /** [pagesKept] pages have their original text, because nobody could translate it. */
    data class Done(
        val pagesKept: Int,
    ) : JobResult

    data class Failed(
        val problem: JobProblem,
        val detail: String?,
    ) : JobResult

    /** Something passes by itself: try again after [after]. */
    data class Wait(
        val problem: JobProblem,
        val detail: String?,
        val after: Duration,
    ) : JobResult

    /** The phone needs a rest, a charger or Wi-Fi first. */
    data class Blocked(
        val block: QueueBlock,
    ) : JobResult
}

/** Does one job of the queue. */
interface JobWork {
    /** [block] is asked between pages; the job ends where it is when it returns something. */
    suspend fun run(
        job: StoredJob,
        block: suspend () -> QueueBlock?,
    ): JobResult

    /** Removes finished pictures that no job needs any more. */
    suspend fun cleanUp(neededChapters: Set<Long>)
}

/**
 * A whole chapter (ROADMAP M11): read every page, translate them together, make every picture, then write the archive. Three passes
 * instead of page after page, because then only one kind of model is in memory at a time, the language model is loaded once, and a
 * request holds several pages. Every page's result is saved before the next one starts ([QueueStore]); a job that is stopped or
 * killed goes on with the first page that is missing something. A page that the app itself can't cope with keeps its original
 * (M11.fix.bad-page); if that happens to most pages, the job fails, because then the pages are not to blame.
 */
@Singleton
class ChapterJob
@Inject
constructor(
    private val store: QueueStore,
    private val source: ChapterSource,
    private val stages: PageStages,
    private val chain: ProviderChain,
    private val exporter: ChapterExporter,
    private val pipeline: PipelineSettingsRepository,
    private val translation: TranslationSettingsRepository,
    private val workDir: JobFolder,
) : JobWork {
    override suspend fun run(
        job: StoredJob,
        block: suspend () -> QueueBlock?,
    ): JobResult = try {
        Run(job, block, source.facts(job.chapterId)).all()
    } catch (e: StopException) {
        e.result
    } catch (_: ChapterGoneException) {
        JobResult.Failed(JobProblem.CHAPTER_UNREADABLE, null)
    } catch (_: FolderLostException) {
        JobResult.Failed(JobProblem.FOLDER_LOST, null)
    } catch (e: IOException) {
        Log.w(TAG, "job ${job.id} stopped", e, job.id.toString())
        if (isFull(e)) JobResult.Failed(JobProblem.STORAGE_FULL, null) else JobResult.Failed(JobProblem.CHAPTER_UNREADABLE, e.javaClass.simpleName)
    }

    override suspend fun cleanUp(neededChapters: Set<Long>) = withContext(Dispatchers.IO) { workDir.keepOnly(neededChapters) }

    /** Ends the job from any depth. Not an IOException, so nothing on the way takes it for a broken file. */
    private class StopException(
        val result: JobResult,
    ) : RuntimeException()

    private fun stop(result: JobResult): Nothing = throw StopException(result)

    private inner class Run(
        private val job: StoredJob,
        private val block: suspend () -> QueueBlock?,
        private val facts: ChapterFacts,
    ) {
        private val log = job.id.toString()
        private val dir = workDir.of(job.chapterId)
        private lateinit var pages: Array<PageWork>
        private lateinit var records: Array<PageRecord?>

        suspend fun all(): JobResult {
            // Known before hours of work are put into it.
            if (!source.canWrite()) return JobResult.Failed(JobProblem.NO_WRITE_ACCESS, null)
            val started = System.nanoTime()
            source.open(job.chapterId).use { archive ->
                val total = archive.pages.size
                if (total == 0) return JobResult.Failed(JobProblem.CHAPTER_UNREADABLE, "no pages")
                val saved = store.pages(job, facts.version, total).associateBy { it.index }
                pages = Array(total) { saved[it] ?: PageWork(it) }
                records = Array(total) { i -> pages[i].read?.let(PageRecord::fromJson)?.takeIf { it.hint == facts.reading.name } }
                Log.i(TAG, "chapter with $total pages: ${records.count { it != null }} read, ${pages.count { it.texts != null }} translated, ${pages.count { it.picture != null }} finished before", log)
                read(archive)
            }
            val t1 = System.nanoTime()
            val effects = pipeline.lettering.first().soundEffects
            translate(effects)
            val t2 = System.nanoTime()
            source.open(job.chapterId).use { finish(it, effects) }
            val t3 = System.nanoTime()
            save()
            withContext(Dispatchers.IO) { dir.deleteRecursively() }
            store.forgetPictures(job.chapterId)
            val kept = pages.indices.count { texts(it)?.gaveUp == true || records[it]?.unreadable == true || isOriginal(it) }
            Log.i(TAG, "chapter done: read ${(t1 - started) / NS} ms, translate ${(t2 - t1) / NS} ms, finish ${(t3 - t2) / NS} ms, save ${(System.nanoTime() - t3) / NS} ms, $kept page(s) kept", log)
            return JobResult.Done(kept)
        }

        private suspend fun rest() {
            currentCoroutineContext().ensureActive()
            block()?.let { stop(JobResult.Blocked(it)) }
        }

        private suspend fun read(archive: ChapterArchive) {
            var done = records.count { it != null }
            store.stage(job, JobStage.READ, done)
            if (done == pages.size) return
            stages.missing()?.let { stop(JobResult.Failed(it, null)) }
            val hints = ReadingHints(facts.reading, facts.language)
            val broken = Broken()
            for (i in pages.indices) {
                if (records[i] != null) continue
                rest()
                val result = withPage(archive, i) { file -> broken.guard(i) { stages.read(file, hints) } }
                if (result == null) {
                    // Not saved: a later version of the app may read it.
                    records[i] = PageRecord(0, 0, hint = hints.choice.name, unreadable = true)
                    store.stage(job, JobStage.READ, ++done)
                    continue
                }
                val r = value(result)
                records[i] = r
                // What was made from an earlier reading no longer fits.
                save(PageWork(i, read = r.toJson()), JobStage.READ, ++done)
            }
            broken.check(of = pages.size)
        }

        private suspend fun translate(effects: SoundEffectMode) {
            var done = 0
            val open = ArrayList<SourcePage>()
            for (i in pages.indices) {
                val r = records[i]!!
                val script = PageScript.of(i.toString(), r.text(), r.bubbles(), effects)
                val saved = texts(i)
                val missing = script.bubbles.filter { saved == null || it.id !in saved.texts }
                if (missing.isEmpty() || saved?.gaveUp == true) done++ else open += script.copy(bubbles = missing)
            }
            store.stage(job, JobStage.TRANSLATE, done)
            if (open.isEmpty()) return
            rest()
            val refused = ArrayList<SourcePage>()
            request(open, onContent = { refused += it }) { page, texts -> keep(page, texts, gaveUp = false, ++done) }
            // Alone, one bad page can't spoil the answer for its neighbours.
            for (page in refused) {
                rest()
                request(listOf(page.copy(bubbles = page.bubbles.filter { it.id !in texts(page.index)?.texts.orEmpty() })), onContent = { keep(it, emptyMap(), gaveUp = true, ++done) }) { p, texts -> keep(p, texts, gaveUp = false, ++done) }
            }
        }

        /** Sends [open] to the translator. A page is handed over once, complete or refused, also when it took several requests. */
        private suspend fun request(
            open: List<SourcePage>,
            onContent: suspend (SourcePage) -> Unit,
            onPage: suspend (SourcePage, Map<Int, String>) -> Unit,
        ) {
            val waiting = open.associateBy { it.id }.toMutableMap()
            val texts = HashMap<String, HashMap<Int, String>>()
            val answered = HashMap<String, Int>()
            val refused = HashSet<String>()
            ChapterTranslator(chain).translate(open, context()) { batch ->
                val success = batch.result.success
                if (success == null) {
                    when (val v = TranslationVerdict.of(batch.result.attempts)) {
                        TranslationVerdict.Content -> batch.pages.forEach { refused += it.id }
                        is TranslationVerdict.Stop -> stop(waitOrFail(v.problem, v.detail, v.retryAfter))
                    }
                } else {
                    success.translation.summary?.let { store.summary(job, it) }
                    for (p in batch.pages) for (b in p.bubbles) success.translation.texts[BubbleRef(p.id, b.id)]?.let { texts.getOrPut(p.id) { HashMap() }[b.id] = it }
                }
                for (part in batch.pages) {
                    val page = waiting[part.id] ?: continue
                    val seen = (answered[part.id] ?: 0) + part.bubbles.size
                    answered[part.id] = seen
                    if (seen < page.bubbles.size) continue
                    waiting -= part.id
                    val got = texts[part.id].orEmpty()
                    if (part.id in refused) {
                        // The parts of a strip that were answered are not asked for again.
                        if (got.isNotEmpty()) savePart(page, got)
                        onContent(page)
                    } else {
                        onPage(page, got)
                    }
                }
                rest()
            }
        }

        private suspend fun context(): TranslationContext {
            val lines = pages.indices.flatMap { i -> texts(i)?.texts.orEmpty().toSortedMap().values }
            val summary = store.summaryOf(job)
            return TranslationContext(
                language = language(),
                seriesTitle = facts.seriesTitle,
                honorifics = translation.honorifics.first(),
                previousSummary = summary,
                previousLines = if (summary == null) emptyList() else lines.takeLast(LINES),
            )
        }

        /** The language most of the chapter's text is in: a page with three words can be misjudged. */
        private fun language(): TextLanguage = records.filterNotNull().filter { it.language != TextLanguage.UNKNOWN }.groupBy { it.language }.maxByOrNull { (_, r) -> r.sumOf { p -> p.blocks.sumOf { b -> b.lines.sumOf { it.text.length } } } }?.key ?: TextLanguage.UNKNOWN

        private suspend fun savePart(
            page: SourcePage,
            texts: Map<Int, String>,
        ) {
            val i = page.index
            pages[i] = pages[i].copy(texts = PageRecord.json(PageTexts(texts(i)?.texts.orEmpty() + texts)), picture = null)
        }

        private suspend fun keep(
            page: SourcePage,
            texts: Map<Int, String>,
            gaveUp: Boolean,
            done: Int,
        ) {
            val i = page.index
            save(pages[i].copy(texts = PageRecord.json(PageTexts(texts(i)?.texts.orEmpty() + texts, gaveUp)), picture = null), JobStage.TRANSLATE, done)
        }

        private suspend fun finish(
            archive: ChapterArchive,
            effects: SoundEffectMode,
        ) {
            if (archive.pages.size != pages.size) throw IOException("the chapter changed")
            val style = stages.style()
            // An original that stands in for a page is tried again.
            val ready = pages.indices.filter { i -> pictures(i, style) != null && !isOriginal(i) }.toHashSet()
            val broken = Broken()
            var tried = 0
            store.stage(job, JobStage.FINISH, ready.size)
            for (i in pages.indices) {
                if (i in ready) continue
                rest()
                val r = records[i]!!
                val wanted = PageScript.of("", r.text(), r.bubbles(), effects).bubbles.mapTo(HashSet()) { it.id }
                val english = texts(i)?.texts.orEmpty().filterKeys { it in wanted }
                if (english.isNotEmpty()) tried++
                val files = ArrayList<String>()
                var kind = ""
                val sink =
                    PageSink { extension, write ->
                        withContext(Dispatchers.IO) {
                            val name = "%04d-%d%s.%s".format(i, files.size, kind, extension)
                            File(dir, name).outputStream().buffered().use(write)
                            files += name
                        }
                    }
                value(
                    withPage(archive, i) { file ->
                        broken.guard(i) { stages.finish(file, r, english, sink) } ?: run {
                            files.clear()
                            kind = ORIGINAL
                            // Without texts the page is copied as it is.
                            stages.finish(file, r, emptyMap(), sink)
                        }
                    },
                )
                ready += i
                save(pages[i].copy(picture = (listOf(style) + files).joinToString("\n")), JobStage.FINISH, ready.size)
            }
            broken.check(of = tried)
        }

        /** Counts the pages of a pass that made the app itself fail. */
        private inner class Broken {
            private var pages = 0
            private var first: Exception? = null

            /** Null if [block] failed in a way nobody expected. */
            suspend fun <T : Any> guard(
                index: Int,
                block: suspend () -> T,
            ): T? = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isFull(e)) throw e
                Log.e(TAG, "page ${index + 1} failed, it keeps its original", e, log)
                pages++
                if (first == null) first = e
                null
            }

            fun check(of: Int) {
                if (pages * 2 > of) first?.let { throw it }
            }
        }

        private fun isOriginal(i: Int) = pages[i].picture?.lines().orEmpty().any { "$ORIGINAL." in it }

        private suspend fun save() {
            rest()
            store.stage(job, JobStage.SAVE, 0)
            val style = stages.style()
            val files = pages.indices.flatMap { pictures(it, style) ?: throw IOException("a finished page is missing") }
            val outcome = exporter.export(job.chapterId) { for (f in files) page(f.extension) { out -> f.inputStream().use { it.copyTo(out) } } }
            if (outcome is ExportOutcome.Failed) {
                val problem =
                    when (outcome.reason) {
                        ExportFailure.NO_WRITE_ACCESS -> JobProblem.NO_WRITE_ACCESS
                        ExportFailure.STORAGE_FULL -> JobProblem.STORAGE_FULL
                        ExportFailure.NO_PAGES, ExportFailure.NOT_WRITTEN -> JobProblem.NOT_SAVED
                    }
                stop(JobResult.Failed(problem, outcome.detail.takeIf { problem == JobProblem.NOT_SAVED }))
            }
        }

        /** The files of a finished page, or null if they are not all there or were made with other settings. */
        private fun pictures(
            i: Int,
            style: String,
        ): List<File>? {
            val lines = pages[i].picture?.split('\n') ?: return null
            if (lines.first() != style || lines.size < 2) return null
            return lines.drop(1).map { File(dir, it) }.takeIf { files -> files.all { it.length() > 0 } }
        }

        private fun texts(i: Int): PageTexts? = pages[i].texts?.let(PageRecord::texts)

        private val SourcePage.index get() = id.toInt()

        private suspend fun save(
            page: PageWork,
            stage: JobStage,
            done: Int,
        ) {
            pages[page.index] = page
            store.savePage(job, page, stage, done)
        }

        /** The page as a file, which Android's region decoder needs; one at a time. */
        private suspend fun <T> withPage(
            archive: ChapterArchive,
            index: Int,
            block: suspend (File) -> T,
        ): T {
            val ref: PageRef = archive.pages[index]
            val file = File(dir, "page.tmp")
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                try {
                    archive.open(ref).use { input -> file.outputStream().use { input.copyTo(it) } }
                } catch (e: IOException) {
                    if (isFull(e)) throw e
                    Log.w(TAG, "page ${index + 1} can't be read", e, log)
                    stop(JobResult.Failed(JobProblem.CHAPTER_UNREADABLE, "page ${index + 1}"))
                }
            }
            return block(file)
        }

        private fun <T> value(r: StageResult<T>): T = when (r) {
            is StageResult.Done -> r.value
            is StageResult.Problem -> stop(waitOrFail(r.problem, r.detail, null))
        }

        private fun waitOrFail(
            problem: JobProblem,
            detail: String?,
            asked: Duration?,
        ): JobResult = when {
            !problem.waits || (problem == JobProblem.NOT_ENOUGH_MEMORY && job.attempts + 1 >= MEMORY_TRIES) -> JobResult.Failed(problem, detail)
            else -> JobResult.Wait(problem, detail, delay(problem, job.attempts, asked))
        }
    }

    internal companion object {
        private const val TAG = "Job"
        private const val NS = 1_000_000L
        private const val LINES = 8

        /** In the name of a picture: the untouched page, because the app failed on it. */
        private const val ORIGINAL = "-original"
        private const val MEMORY_TRIES = 5

        /** Doubles up to an hour; for the connection up to a quarter, because WorkManager waits for it as well. */
        fun delay(
            problem: JobProblem,
            attempts: Int,
            asked: Duration?,
        ): Duration {
            val own = (1L shl attempts.coerceIn(0, 6)).minutes
            if (problem == JobProblem.NO_CONNECTION) return own.coerceAtMost(15.minutes)
            return maxOf(own, asked ?: Duration.ZERO).coerceAtMost(1.hours)
        }

        private fun isFull(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any { t -> t.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } }
    }
}

/** Where finished pictures wait until the chapter is complete: `no_backup/jobs/<chapter>/` in the app's own storage. */
class JobFolder(
    private val root: File,
) {
    fun of(chapterId: Long) = File(root, chapterId.toString())

    fun keepOnly(chapters: Set<Long>) {
        root.listFiles().orEmpty().filter { it.name.toLongOrNull() !in chapters }.forEach { it.deleteRecursively() }
    }

    fun bytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
