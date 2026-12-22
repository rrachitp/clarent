package dev.rrachitp.mtl.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.AutoTranslateChoice
import dev.rrachitp.mtl.core.model.BackgroundSettings
import dev.rrachitp.mtl.core.model.JobOrigin
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.ReadingChoice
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
import java.io.File

/** M11.store and M11.auto: the queue in the database, and what auto-translate takes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class QueueStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private var time = 1_000L
    private val store = QueueStore(db) { time }
    private lateinit var root: File
    private lateinit var library: DefaultLibraryRepository

    @Before
    fun setUp() = runBlocking<Unit> {
        root = FakeMihonLibrary.create(tmp.newFolder("Mihon"), FakeMihonLibrary.Spec(translatedSeries = setOf(0)))
        library = DefaultLibraryRepository(db, LibraryRepositoryTest.FakeSettings(), LibraryRepositoryTest.FakeFolders(), CoverStore(tmp.newFolder()), CoroutineScope(Dispatchers.IO), Dispatchers.IO, now = { time })
        // Older than every "since" in these tests.
        root.walkTopDown().forEach { it.setLastModified(1_000) }
        library.setFolder(root.toURI().toString())
        library.scanNow()
        Unit
    }

    @After
    fun close() = db.close()

    private suspend fun chapters(series: Int) = library.chapters(library.series.first()[series].id).first()

    private suspend fun jobs() = store.jobs.first()

    @Test
    fun chaptersAreWorkedOffInReadingOrder() = runBlocking<Unit> {
        val c = chapters(1)
        assertThat(store.add(listOf(c[2].id, c[0].id, c[1].id, -5))).isEqualTo(3)
        assertThat(jobs().map { it.chapterTitle }).containsExactly("Chapter 1", "Chapter 2", "Chapter 3").inOrder()
        assertThat(store.take()!!.chapterId).isEqualTo(c[0].id)
        // Asked for twice: still one job, and the running one goes on.
        store.add(listOf(c[0].id))
        assertThat(jobs().first { it.chapterId == c[0].id }.state).isEqualTo(JobState.RUNNING)
        assertThat(jobs()).hasSize(3)
    }

    @Test
    fun aWaitingJobLetsTheNextOneGoFirst() = runBlocking<Unit> {
        val c = chapters(1)
        store.add(c.map { it.id })
        val first = store.take()!!
        store.wait(first.id, JobProblem.NO_CONNECTION, "gemini: NETWORK", 5_000)
        val second = store.take()!!
        assertThat(second.chapterId).isEqualTo(c[1].id)
        store.done(second.id, pagesKept = 1)
        store.failed(store.take()!!.id, JobProblem.STORAGE_FULL, null)
        assertThat(store.take()).isNull()
        assertThat(store.nextIn()).isEqualTo(5_000)
        assertThat(store.waitsForConnection()).isTrue()
        time += 5_000
        assertThat(store.take()!!.attempts).isEqualTo(1)
        assertThat(jobs().first { it.id == second.id }.pagesKept).isEqualTo(1)
    }

    @Test
    fun aJobThatKillsTheAppIsGivenUpUnlessItGetsFurther() = runBlocking<Unit> {
        store.add(listOf(chapters(1)[0].id))
        fun die() = runBlocking {
            store.take()
            store.recover()
            jobs().single()
        }
        assertThat(die().state).isEqualTo(JobState.QUEUED)
        assertThat(die().state).isEqualTo(JobState.QUEUED)
        // A page got done: the count starts again.
        store.savePage(store.take()!!, PageWork(0, read = "{}"), JobStage.READ, 1)
        store.recover()
        assertThat(die().state).isEqualTo(JobState.QUEUED)
        assertThat(die().run { state to problem }).isEqualTo(JobState.FAILED to JobProblem.APP_KILLED)
        store.retry(jobs().single().id)
        assertThat(jobs().single().run { state to problem }).isEqualTo(JobState.QUEUED to null)
    }

    @Test
    fun savedPagesStayUntilTheFileOrTheWishChanges() = runBlocking<Unit> {
        val c = chapters(1)[0]
        store.add(listOf(c.id))
        var job = store.take()!!
        assertThat(store.pages(job, "v1", 4)).isEmpty()
        job = job.copy(version = "v1")
        store.savePage(job, PageWork(2, read = "r", texts = "t", picture = "p"), JobStage.FINISH, 1)
        // Cancelled and asked for again: goes on.
        store.dismiss(job.id)
        assertThat(jobs()).isEmpty()
        // A result that arrives late does not bring a cancelled job back.
        store.done(job.id, 0)
        assertThat(jobs()).isEmpty()
        store.add(listOf(c.id))
        job = store.take()!!
        assertThat(store.pages(job, "v1", 4)).containsExactly(PageWork(2, "r", "t", "p"))
        // Finished and asked for again: translated anew, but not read again.
        store.done(job.id, 0)
        store.add(listOf(c.id))
        job = store.take()!!
        assertThat(store.pages(job, "v1", 4)).containsExactly(PageWork(2, "r"))
        // The file was replaced.
        assertThat(store.pages(job, "v2", 4)).isEmpty()
    }

    @Test
    fun autoTranslateTakesNewChaptersOnce() = runBlocking<Unit> {
        time = 1_000_000
        val global = BackgroundSettings(autoTranslate = true, autoSince = time)
        // What was there before stays as it is.
        assertThat(store.addNew(global)).isEqualTo(0)
        fun download(
            series: String,
            source: String,
            n: Int,
            at: Long,
        ) = File(root, "downloads/$source/$series/Team Neko_Chapter $n.cbz").let {
            FakeMihonLibrary.writeCbz(it, series, n, 2, dev.rrachitp.mtl.core.fixtures.TinyImages.png(8, 12))
            it.setLastModified(at)
            it.parentFile!!.setLastModified(at)
        }
        time += 60_000
        download("Series 00", "MangaDex (JA)", 9, time)
        // Copied from another phone: new to the app, but an old file.
        download("Series 01", "MangaDex (JA)", 9, 5_000)
        library.scanNow()
        assertThat(store.addNew(global)).isEqualTo(1)
        assertThat(jobs().single().run { Triple(seriesTitle, chapterTitle, origin) }).isEqualTo(Triple("Series 00", "Chapter 9", JobOrigin.AUTO))
        assertThat(store.addNew(global)).isEqualTo(0)
        // Cancelled by the user: not taken again.
        store.dismiss(jobs().single().id)
        assertThat(store.addNew(global)).isEqualTo(0)
    }

    @Test
    fun aSeriesCanBeSwitchedOnAndOffByItself() = runBlocking<Unit> {
        time = 1_000_000
        val s = library.series.first()
        library.setReading(s[0].id, ReadingChoice.LEFT_TO_RIGHT)
        library.setAutoTranslate(s[0].id, AutoTranslateChoice.ON)
        library.setAutoTranslate(s[1].id, AutoTranslateChoice.OFF)
        // One choice does not overwrite the other.
        assertThat(library.series.first()[0].run { reading to autoTranslate }).isEqualTo(ReadingChoice.LEFT_TO_RIGHT to AutoTranslateChoice.ON)
        assertThat(store.autoTranslates(BackgroundSettings())).isTrue()
        time += 60_000
        for (i in 0..1) {
            val f = File(root, "downloads/MangaDex (JA)/Series 0$i/Team Neko_Chapter 9.cbz")
            FakeMihonLibrary.writeCbz(f, "Series 0$i", 9, 2, dev.rrachitp.mtl.core.fixtures.TinyImages.png(8, 12))
            f.setLastModified(time)
        }
        library.scanNow()
        // Off everywhere but in the first series, then on everywhere but in the second.
        assertThat(store.addNew(BackgroundSettings())).isEqualTo(1)
        assertThat(store.addNew(BackgroundSettings(autoTranslate = true, autoSince = 1_000_000))).isEqualTo(0)
        assertThat(jobs().single().seriesTitle).isEqualTo("Series 00")
        // What the user asks for goes first.
        store.add(listOf(chapters(3)[0].id))
        assertThat(jobs().map { it.origin }).containsExactly(JobOrigin.USER, JobOrigin.AUTO).inOrder()
    }

    @Test
    fun switchingAutoTranslateOnStartsFromNow() = runBlocking<Unit> {
        var now = 100L
        val settings = DataStoreBackgroundSettings(MemoryPreferences()) { now }
        assertThat(settings.settings.first()).isEqualTo(BackgroundSettings())
        settings.setAutoTranslate(true)
        now = 200
        settings.setAutoTranslate(true)
        assertThat(settings.settings.first().autoSince).isEqualTo(100)
        settings.setAutoTranslate(false)
        settings.setAutoTranslate(true)
        settings.setChargingOnly(true)
        settings.setWifiOnly(true)
        assertThat(settings.settings.first()).isEqualTo(BackgroundSettings(autoTranslate = true, autoSince = 200, chargingOnly = true, wifiOnly = true))
    }
}
