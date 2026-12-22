package dev.rrachitp.mtl.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M03.db.dao: inserts, ordering, observation and cascading deletes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LibraryDaoTest {
    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private val dao = db.library()

    @After
    fun close() = db.close()

    @Test
    fun chaptersAreOrderedByNumberWithUnnumberedLast() = runBlocking<Unit> {
        val s = dao.insertSeries(series("A"))
        listOf(3.0 to "c3", -1.0 to "extra", 1.5 to "c1.5", 1.0 to "c1").forEach { (n, name) -> dao.insertChapter(chapter(s, name, n)) }
        dao.observeChapters(s).test {
            assertThat(awaitItem().map { it.entryName }).containsExactly("c1", "c1.5", "c3", "extra").inOrder()
        }
    }

    @Test
    fun deletingASeriesDeletesItsChaptersPagesAndJobs() = runBlocking<Unit> {
        val s = dao.insertSeries(series("A"))
        val c = dao.insertChapter(chapter(s, "c1", 1.0))
        dao.insertPages((0 until 5).map { PageEntity(chapterId = c, pageIndex = it, entryName = "%03d.png".format(it)) })
        db.jobs().insert(job(c))
        db.jobs().savePage(PageWorkEntity(c, 0, read = "{}"))
        assertThat(dao.pageCount()).isEqualTo(5)
        dao.deleteSeries(listOf(s))
        assertThat(dao.chapterCount()).isEqualTo(0)
        assertThat(dao.pageCount()).isEqualTo(0)
        assertThat(db.jobs().forChapter(c)).isNull()
        assertThat(db.jobs().pageWork(c)).isEmpty()
    }

    @Test
    fun seriesListUpdatesWhenASeriesChanges() = runBlocking<Unit> {
        val id = dao.insertSeries(series("b title"))
        dao.insertSeries(series("A title"))
        dao.observeSeries().test {
            assertThat(awaitItem().map { it.title }).containsExactly("A title", "b title").inOrder()
            dao.updateSeries(dao.allSeries().first { it.id == id }.copy(title = "0 first"))
            assertThat(awaitItem().map { it.title }).containsExactly("0 first", "A title").inOrder()
        }
    }

    @Test
    fun seriesFolderIsUnique() = runBlocking<Unit> {
        dao.insertSeries(series("A"))
        val failed = runCatching { dao.insertSeries(series("A")) }.isFailure
        assertThat(failed).isTrue()
    }

    /** M11.db: what the user asked for goes before what auto-translate found; dismissed jobs are not shown. */
    @Test
    fun theQueueIsInOrder() = runBlocking<Unit> {
        val s = dao.insertSeries(series("A"))
        val (a, b, c, d) = listOf("c1", "c2", "c3", "c4").mapIndexed { i, n -> dao.insertChapter(chapter(s, n, i + 1.0)) }
        db.jobs().insert(job(a, origin = "AUTO", createdAt = 1))
        db.jobs().insert(job(b, createdAt = 2))
        db.jobs().insert(job(c, createdAt = 3))
        db.jobs().insert(job(d, state = "DISMISSED"))
        assertThat(db.jobs().observe().first().map { it.chapterTitle }).containsExactly("c2", "c3", "c1").inOrder()
        assertThat(db.jobs().queued().map { it.chapterId }).containsExactly(b, c, a).inOrder()
        assertThat(runCatching { db.jobs().insert(job(b)) }.isFailure).isTrue()
    }

    @Test
    fun forgettingATranslationKeepsWhatWasRead() = runBlocking<Unit> {
        val c = dao.insertChapter(chapter(dao.insertSeries(series("A")), "c1", 1.0))
        db.jobs().savePage(PageWorkEntity(c, 0, read = "r", texts = "t", picture = "p"))
        db.jobs().forgetPictures(c)
        assertThat(db.jobs().pageWork(c)).containsExactly(PageWorkEntity(c, 0, read = "r", texts = "t"))
        db.jobs().forgetTranslation(c)
        assertThat(db.jobs().pageWork(c)).containsExactly(PageWorkEntity(c, 0, read = "r"))
    }

    companion object {
        fun job(
            chapterId: Long,
            state: String = "QUEUED",
            origin: String = "USER",
            createdAt: Long = 1,
        ) = JobEntity(chapterId = chapterId, state = state, origin = origin, createdAt = createdAt, updatedAt = createdAt)

        fun series(dir: String) = SeriesEntity(
            sourceDir = "MangaDex (JA)", seriesDir = dir, documentId = dir, sourceName = "MangaDex", lang = "ja", title = dir,
            dirModified = 0, chapterCount = 0, translatedCount = 0, rejectedCount = 0, pageCount = 0, latestChapterModified = 0,
            coverChapterId = null, translatedDir = null, firstSeen = 0, lastScanned = 0,
        )

        fun chapter(seriesId: Long, name: String, number: Double) = ChapterEntity(
            seriesId = seriesId, entryName = name, kind = "CBZ", documentId = name, size = 1, lastModified = 1, title = name,
            number = number, scanlator = null, comicSeries = null, pageCount = 0, rejection = null, translated = false,
        )
    }
}
