package dev.rrachitp.mtl.core.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Query("SELECT * FROM series ORDER BY title COLLATE NOCASE, id")
    fun observeSeries(): Flow<List<SeriesEntity>>

    @Query("SELECT * FROM series WHERE id = :id")
    fun observeSeries(id: Long): Flow<SeriesEntity?>

    @Query("SELECT * FROM chapters WHERE seriesId = :seriesId ORDER BY CASE WHEN number < 0 THEN 1 ELSE 0 END, number, entryName")
    fun observeChapters(seriesId: Long): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM series_settings")
    fun observeSettings(): Flow<List<SeriesSettingsEntity>>

    @Query("SELECT * FROM series_settings WHERE sourceDir = :sourceDir AND seriesDir = :seriesDir")
    suspend fun settings(
        sourceDir: String,
        seriesDir: String,
    ): SeriesSettingsEntity?

    @Query("SELECT * FROM series_settings")
    suspend fun allSettings(): List<SeriesSettingsEntity>

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun seriesById(id: Long): SeriesEntity?

    @Upsert
    suspend fun saveSettings(settings: SeriesSettingsEntity)

    @Query("SELECT * FROM series")
    suspend fun allSeries(): List<SeriesEntity>

    @Query("SELECT * FROM chapters")
    suspend fun allChapters(): List<ChapterEntity>

    @Query("SELECT chapterId, entryName FROM pages ORDER BY chapterId, pageIndex")
    suspend fun allPageNames(): List<PageName>

    @Query("SELECT * FROM pages WHERE chapterId = :chapterId ORDER BY pageIndex")
    suspend fun pages(chapterId: Long): List<PageEntity>

    @Query("SELECT * FROM chapters WHERE id = :id")
    suspend fun chapter(id: Long): ChapterEntity?

    @Insert
    suspend fun insertSeries(series: SeriesEntity): Long

    @Update
    suspend fun updateSeries(series: SeriesEntity)

    @Insert
    suspend fun insertChapter(chapter: ChapterEntity): Long

    @Update
    suspend fun updateChapter(chapter: ChapterEntity)

    @Insert
    suspend fun insertPages(pages: List<PageEntity>)

    @Query("DELETE FROM pages WHERE chapterId = :chapterId")
    suspend fun deletePages(chapterId: Long)

    @Query("DELETE FROM chapters WHERE id IN (:ids)")
    suspend fun deleteChapters(ids: List<Long>)

    @Query("DELETE FROM series WHERE id IN (:ids)")
    suspend fun deleteSeries(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM chapters")
    suspend fun chapterCount(): Int

    @Query("SELECT COUNT(*) FROM pages")
    suspend fun pageCount(): Int
}

@Dao
interface JobDao {
    @Insert
    suspend fun insert(job: JobEntity): Long

    @Update
    suspend fun update(job: JobEntity)

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun byId(id: Long): JobEntity?

    @Query("SELECT * FROM jobs WHERE chapterId = :chapterId")
    suspend fun forChapter(chapterId: Long): JobEntity?

    @Query("SELECT * FROM jobs")
    suspend fun all(): List<JobEntity>

    /** What the Queue shows, in the order in which it is worked off: what the user asked for goes first. */
    @Query(
        "SELECT jobs.*, chapters.title AS chapterTitle, series.id AS seriesId, series.title AS seriesTitle FROM jobs " +
            "JOIN chapters ON chapters.id = jobs.chapterId JOIN series ON series.id = chapters.seriesId WHERE jobs.state != 'DISMISSED' " +
            "ORDER BY CASE jobs.origin WHEN 'USER' THEN 0 ELSE 1 END, jobs.createdAt, jobs.id",
    )
    fun observe(): Flow<List<JobRow>>

    @Query("SELECT * FROM jobs WHERE state = 'QUEUED' ORDER BY CASE origin WHEN 'USER' THEN 0 ELSE 1 END, createdAt, id")
    suspend fun queued(): List<JobEntity>

    @Query("SELECT * FROM page_work WHERE chapterId = :chapterId ORDER BY pageIndex")
    suspend fun pageWork(chapterId: Long): List<PageWorkEntity>

    @Upsert
    suspend fun savePage(page: PageWorkEntity)

    @Query("DELETE FROM page_work WHERE chapterId = :chapterId")
    suspend fun deletePageWork(chapterId: Long)

    @Query("UPDATE page_work SET texts = NULL, picture = NULL WHERE chapterId = :chapterId")
    suspend fun forgetTranslation(chapterId: Long)

    @Query("UPDATE page_work SET picture = NULL WHERE chapterId = :chapterId")
    suspend fun forgetPictures(chapterId: Long)
}
