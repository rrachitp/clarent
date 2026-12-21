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

    @Query("SELECT * FROM jobs WHERE state IN ('QUEUED', 'RUNNING', 'PAUSED') ORDER BY createdAt")
    fun observeActive(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE chapterId = :chapterId ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestFor(chapterId: Long): JobEntity?
}
