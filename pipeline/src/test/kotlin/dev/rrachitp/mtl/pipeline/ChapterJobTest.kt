package dev.rrachitp.mtl.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.ChapterExporter
import dev.rrachitp.mtl.core.data.ChapterSource
import dev.rrachitp.mtl.core.data.CoverStore
import dev.rrachitp.mtl.core.data.DataStoreLibrarySettingsRepository
import dev.rrachitp.mtl.core.data.DataStorePipelineSettings
import dev.rrachitp.mtl.core.data.DataStoreTranslationSettings
import dev.rrachitp.mtl.core.data.DefaultLibraryRepository
import dev.rrachitp.mtl.core.data.ExportCredit
import dev.rrachitp.mtl.core.data.FolderAccessProvider
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.StoredJob
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.FakeProvider
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import dev.rrachitp.mtl.ml.ocr.ReadingHints
import dev.rrachitp.mtl.translate.ProviderChain
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.URI
import java.time.Duration

/** M11.job: a chapter from the first page to the archive, with every way of being stopped on the way. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ChapterJobTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** The app's process ends: nothing after this line runs any more, no clean-up either. */
    private class Killed : Error()

    /** Pages with two texts each; page 3 has none. Every call can be the one in which the app dies. */
    private inner class Stages : PageStages {
        val reads = ArrayList<Int>()
        val finishes = ArrayList<Pair<Int, Map<Int, String>>>()
        var style = "a"
        var problem: StageResult.Problem? = null
        var killAt = -1
        private var calls = 0

        /** Pages on which the app's own code fails. */
        var unreadable = emptySet<Int>()
        var unfinishable = emptySet<Int>()

        private fun step() {
            if (calls++ == killAt) throw Killed()
        }

        override suspend fun missing(): JobProblem? = null

        override suspend fun read(
            page: File,
            hints: ReadingHints,
        ): StageResult<PageRecord> {
            step()
            problem?.let { return it }
            // The pages of the fixture differ in their last byte only.
            val i = page.readBytes().last().toInt()
            reads += i
            require(i !in unreadable) { "94 x 173 pixels" }
            val blocks = if (i == 3) emptyList() else List(2) { SavedBlock(it, it, null, false, listOf(0f, 0f, 9f, 9f), true, listOf(SavedLine(listOf(0f, 0f, 9f, 9f), "p$i-$it", 1f)), 1f) }
            return StageResult.Done(PageRecord(8, 12, TextLanguage.JAPANESE, blocks = blocks, hint = hints.choice.name))
        }

        override suspend fun finish(
            page: File,
            record: PageRecord,
            texts: Map<Int, String>,
            sink: PageSink,
        ): StageResult<Unit> {
            step()
            val i = page.readBytes().last().toInt()
            // A strip becomes several pictures.
            repeat(if (i == 1) 2 else 1) { part ->
                if (part == 0 && i in unfinishable && texts.isNotEmpty()) {
                    sink.page("png") { it.write("half".toByteArray()) }
                    throw IllegalArgumentException("94 x 173 pixels")
                }
                sink.page("png") { it.write("$i.$part.$style.${texts.toSortedMap()}".toByteArray()) }
            }
            finishes += i to texts
            return StageResult.Done(Unit)
        }

        override suspend fun style() = style
    }

    /** Dies in the n-th request, or answers. */
    private class Translator(
        private val inner: TranslationProvider,
        var killAt: Int = -1,
    ) : TranslationProvider by inner {
        var calls = 0

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            if (calls++ == killAt) throw Killed()
            return inner.translate(request)
        }
    }

    private class Folders : FolderAccessProvider {
        var writable = true
        var lost = false

        override fun hasAccess(uri: String) = !lost

        override fun persist(uri: String) = Unit

        override fun release(uri: String) = Unit

        override fun open(uri: String) = FileDocTree(File(URI(uri)))

        override fun canWrite(uri: String) = writable && !lost

        override fun local(uri: String) = FileLocalFolder(File(URI(uri)))

        override fun displayName(uri: String) = "Mihon"
    }

    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private val store = QueueStore(db)
    private val folders = Folders()
    private val preferences = MemoryPreferences()
    private val librarySettings = DataStoreLibrarySettingsRepository(preferences)
    private val pipeline = DataStorePipelineSettings(preferences)
    private lateinit var root: File
    private lateinit var library: DefaultLibraryRepository
    private val jobs by lazy { JobFolder(tmp.newFolder("jobs")) }

    @Before
    fun setUp() = runBlocking<Unit> {
        root = FakeMihonLibrary.create(tmp.newFolder("Mihon"), FakeMihonLibrary.Spec(sources = listOf("MangaDex (JA)"), seriesPerSource = 1, translatedSeries = emptySet(), folderEvery = 1))
        // Six pages that can be told apart.
        File(root, "downloads/MangaDex (JA)/Series 00/Team Neko_Chapter 1").let { dir ->
            val page = dir.listFiles()!!.first().readBytes()
            dir.listFiles()!!.forEach { it.delete() }
            repeat(PAGES) { File(dir, "%03d.png".format(it)).writeBytes(page + it.toByte()) }
        }
        library = DefaultLibraryRepository(db, librarySettings, folders, CoverStore(tmp.newFolder()), CoroutineScope(Dispatchers.IO), Dispatchers.IO)
        library.setFolder(root.toURI().toString())
        library.scanNow()
        store.add(listOf(chapter()))
        Unit
    }

    @After
    fun close() = db.close()

    private suspend fun chapter() = library.chapters(library.series.first().single().id).first().first().id

    private fun job(
        stages: PageStages,
        provider: TranslationProvider = FakeProvider(),
    ): ChapterJob {
        val source = ChapterSource(db, librarySettings, folders)
        val exporter = ChapterExporter(db, library, librarySettings, pipeline, folders, ExportCredit("App"))
        return ChapterJob(store, source, stages, ProviderChain(listOf(provider)), exporter, pipeline, DataStoreTranslationSettings(preferences), jobs)
    }

    private suspend fun take(): StoredJob = store.take()!!

    private fun result(): List<String>? = File(root, "local/Series 00 [EN]").takeIf { it.isDirectory }?.let { dir ->
        val tree = FileDocTree(dir)
        val file = tree.children(tree.root).firstOrNull { it.name.endsWith(".cbz") } ?: return null
        java.util.zip.ZipFile(File(dir, file.name)).use { z -> z.entries().toList().filter { it.name.endsWith(".png") }.sortedBy { it.name }.map { z.getInputStream(it).readBytes().decodeToString() } }
    }

    private fun english(i: Int) = if (i == 3) "{}" else "{0=EN $i/0, 1=EN $i/1}"

    private val expected = listOf("0.0.a.${english(0)}", "1.0.a.${english(1)}", "1.1.a.${english(1)}", "2.0.a.${english(2)}", "3.0.a.${english(3)}", "4.0.a.${english(4)}", "5.0.a.${english(5)}")

    @Test
    fun aChapterGoesFromThePagesToTheArchive() = runBlocking<Unit> {
        val stages = Stages()
        val provider = FakeProvider()
        val job = take()
        assertThat(job(stages, provider).run(job) { null }).isEqualTo(JobResult.Done(0))
        assertThat(result()).isEqualTo(expected)
        assertThat(stages.reads).isEqualTo((0 until PAGES).toList())
        // All pages with text went into one request, with what is known about the chapter.
        val request = provider.requests.single()
        assertThat(request.pages.map { it.id }).containsExactly("0", "1", "2", "4", "5").inOrder()
        assertThat(request.context.run { seriesTitle to language }).isEqualTo("Series 00" to TextLanguage.JAPANESE)
        assertThat(library.chapters(library.series.first().single().id).first().first().translated).isTrue()
        // The pictures are gone, the texts stay for the review editor.
        assertThat(jobs.of(job.chapterId).exists()).isFalse()
        assertThat(store.pages(job.copy(version = version()), version(), PAGES).map { it.texts != null }).isEqualTo(List(PAGES) { it != 3 })
    }

    private suspend fun version() = ChapterSource(db, librarySettings, folders).facts(chapter()).version

    /** The acceptance test of M11: killed at any point, the chapter goes on there and comes out the same, and no page is done twice. */
    @Test
    fun killedAnywhereItGoesOnWithTheNextPage() = runBlocking<Unit> {
        val points = 2 * PAGES + 1
        for (point in 0 until points) {
            File(root, "local/Series 00 [EN]").deleteRecursively()
            db.jobs().deletePageWork(chapter())
            store.add(listOf(chapter()))
            val stages = Stages()
            val provider = FakeProvider()
            // Reading pages, then the one request, then finishing pages.
            stages.killAt = if (point < PAGES) {
                point
            } else if (point == PAGES) {
                -1
            } else {
                point - 1
            }
            val translator = Translator(provider, if (point == PAGES) 0 else -1)
            assertWithMessage("point $point").that(runCatching { job(stages, translator).run(take()) { null } }.exceptionOrNull()).isInstanceOf(Killed::class.java)
            assertWithMessage("nothing visible in Mihon, point $point").that(result()).isNull()
            val before = stages.reads.size to stages.finishes.size
            assertThat(before).isEqualTo(minOf(point, PAGES) to maxOf(point - PAGES - 1, 0))

            // The app starts again: new objects, the same database and files.
            assertThat(store.recover()).isEqualTo(1)
            stages.killAt = -1
            translator.killAt = -1
            assertWithMessage("point $point").that(job(stages, translator).run(take()) { null }).isEqualTo(JobResult.Done(0))
            assertWithMessage("point $point").that(result()).isEqualTo(expected)
            assertWithMessage("every page read once, point $point").that(stages.reads).isEqualTo((0 until PAGES).toList())
            assertWithMessage("every page finished once, point $point").that(stages.finishes.map { it.first }).isEqualTo((0 until PAGES).toList())
            assertWithMessage("translated once, point $point").that(provider.requests).hasSize(1)
            store.done(store.jobs.first().single().id, 0)
        }
    }

    @Test
    fun aHotPhoneStopsItBetweenPages() = runBlocking<Unit> {
        val stages = Stages()
        var asked = 0
        val stopped = job(stages).run(take()) { if (++asked > 3) QueueBlock.HOT else null }
        assertThat(stopped).isEqualTo(JobResult.Blocked(QueueBlock.HOT))
        assertThat(stages.reads).containsExactly(0, 1, 2)
        store.putBack(store.jobs.first().single().id)
        assertThat(job(stages).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(stages.reads).hasSize(PAGES)
    }

    @Test
    fun withoutAConnectionItWaitsAndKeepsWhatWasRead() = runBlocking<Unit> {
        val stages = Stages()
        val provider = FakeProvider(failures = listOf(ProviderFailure(Reason.NETWORK)))
        val r = job(stages, provider).run(take()) { null } as JobResult.Wait
        assertThat(r.problem).isEqualTo(JobProblem.NO_CONNECTION)
        store.wait(store.jobs.first().single().id, r.problem, r.detail, 0)
        assertThat(job(stages, provider).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(stages.reads).hasSize(PAGES)
        assertThat(result()).isEqualTo(expected)
    }

    /** One page that nobody can translate must not hold up the chapter, nor spoil its neighbours. */
    @Test
    fun aPageThatCantBeTranslatedKeepsItsText() = runBlocking<Unit> {
        val stages = Stages()
        val refusing =
            object : TranslationProvider {
                val good = FakeProvider()
                override val id = "refusing"

                override suspend fun translate(request: TranslationRequest) = if (request.pages.any { it.id == "4" }) TranslationResult.Failed(ProviderFailure(Reason.BLOCKED)) else good.translate(request)
            }
        assertThat(job(stages, refusing).run(take()) { null }).isEqualTo(JobResult.Done(1))
        assertThat(result()).isEqualTo(expected.map { if (it.startsWith("4.")) "4.0.a.{}" else it })
        assertThat(refusing.good.requests.flatMap { it.pages }.map { it.id }).containsExactly("0", "1", "2", "5")
    }

    /** M11.fix.bad-page: the user's first real chapter ended at one page the app could not cope with, again at every retry. */
    @Test
    fun aPageThatBreaksTheAppKeepsItsOriginal() = runBlocking<Unit> {
        val stages = Stages().apply { unfinishable = setOf(1, 4) }
        assertThat(job(stages).run(take()) { null }).isEqualTo(JobResult.Done(2))
        assertThat(result()).isEqualTo(expected.map { if (it.startsWith("1.") || it.startsWith("4.")) it.substringBefore('{') + "{}" else it })
        store.done(store.jobs.first().single().id, 2)
        store.add(listOf(chapter()))
        assertThat(job(Stages().apply { unreadable = setOf(2) }.also { db.jobs().deletePageWork(chapter()) }).run(take()) { null }).isEqualTo(JobResult.Done(1))
        assertThat(result()).isEqualTo(expected.map { if (it.startsWith("2.")) "2.0.a.{}" else it })
    }

    /** Then the pages are not to blame: a chapter of originals would look like a translation. What was done is kept for the next try. */
    @Test
    fun ifMostPagesBreakTheJobFails() = runBlocking<Unit> {
        val stages = Stages().apply { unfinishable = setOf(0, 1, 2, 4) }
        val provider = FakeProvider()
        assertThat(runCatching { job(stages, provider).run(take()) { null } }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(result()).isNull()
        store.putBack(store.jobs.first().single().id)
        stages.finishes.clear()
        stages.unfinishable = emptySet()
        assertThat(job(stages, provider).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(result()).isEqualTo(expected)
        assertThat(stages.finishes.map { it.first }).containsExactly(0, 1, 2, 4).inOrder()
        assertThat(stages.reads).hasSize(PAGES)
        assertThat(provider.requests).hasSize(1)
    }

    @Test
    fun changedSettingsMakeThePicturesAnewAndAnotherReadingOrderTheTexts() = runBlocking<Unit> {
        val stages = Stages().apply { killAt = 2 * PAGES - 1 }
        runCatching { job(stages).run(take()) { null } }
        assertThat(stages.finishes).hasSize(PAGES - 1)
        stages.killAt = -1
        stages.style = "b"
        store.recover()
        assertThat(job(stages).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(result()).isEqualTo(expected.map { it.replace(".a.", ".b.") })
        assertThat(stages.reads).hasSize(PAGES)

        store.done(store.jobs.first().single().id, 0)
        library.setReading(library.series.first().single().id, ReadingChoice.LEFT_TO_RIGHT)
        store.add(listOf(chapter()))
        assertThat(job(stages).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(stages.reads).hasSize(2 * PAGES)
    }

    @Test
    fun problemsAreNamed() = runBlocking<Unit> {
        suspend fun run(
            stages: Stages = Stages(),
            vararg failures: Reason,
        ): JobResult = job(stages, FakeProvider(failures = failures.map { ProviderFailure(it) })).run(take()) { null }.also { store.putBack(store.jobs.first().single().id) }

        folders.writable = false
        assertThat(run()).isEqualTo(JobResult.Failed(JobProblem.NO_WRITE_ACCESS, null))
        folders.writable = true
        assertThat(run(Stages().apply { problem = StageResult.Problem(JobProblem.MODELS_MISSING, null) })).isEqualTo(JobResult.Failed(JobProblem.MODELS_MISSING, null))
        val memory = run(Stages().apply { problem = StageResult.Problem(JobProblem.NOT_ENOUGH_MEMORY, "small") }) as JobResult.Wait
        assertThat(memory.problem).isEqualTo(JobProblem.NOT_ENOUGH_MEMORY)
        assertThat((run(Stages(), Reason.NO_KEY) as JobResult.Failed).problem).isEqualTo(JobProblem.NO_TRANSLATOR)
        assertThat((run(Stages(), Reason.PAYMENT_NEEDED) as JobResult.Failed).problem).isEqualTo(JobProblem.KEY_REFUSED)
        assertThat((run(Stages(), Reason.SERVER) as JobResult.Wait).problem).isEqualTo(JobProblem.SERVICE_BUSY)
        // The original is gone, but the library has not been scanned since.
        File(root, "downloads/MangaDex (JA)/Series 00/Team Neko_Chapter 1").deleteRecursively()
        assertThat((run() as JobResult.Failed).problem).isEqualTo(JobProblem.CHAPTER_UNREADABLE)
        assertThat(store.jobs.first().single().state).isEqualTo(JobState.QUEUED)
        assertThat(result()).isNull()
    }

    /** Pages of a file that was downloaded again are not mixed with those of the old one. */
    @Test
    fun aReplacedFileStartsFromTheBeginning() = runBlocking<Unit> {
        val stages = Stages().apply { killAt = 4 }
        runCatching { job(stages).run(take()) { null } }
        assertThat(stages.reads).hasSize(4)
        val dir = File(root, "downloads/MangaDex (JA)/Series 00/Team Neko_Chapter 1")
        dir.setLastModified(dir.lastModified() + Duration.ofHours(1).toMillis())
        library.scanNow()
        store.recover()
        stages.killAt = -1
        assertThat(job(stages).run(take()) { null }).isEqualTo(JobResult.Done(0))
        assertThat(stages.reads).hasSize(4 + PAGES)
    }

    @Test
    fun onlyNeededPicturesAreKept() = runBlocking<Unit> {
        for (id in 1L..3L) File(jobs.of(id).apply { mkdirs() }, "a.png").writeText("x")
        job(Stages()).cleanUp(setOf(2L))
        assertThat((1L..3L).map { jobs.of(it).exists() }).containsExactly(false, true, false).inOrder()
    }

    private companion object {
        const val PAGES = 6
    }
}
