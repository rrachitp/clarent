package dev.rrachitp.mtl.core.database

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One series folder in Mihon's downloads (`downloads/<sourceDir>/<seriesDir>`). Chapter counts are kept here, updated
 * by each scan, so the Library grid reads one table.
 */
@Entity(tableName = "series", indices = [Index(value = ["sourceDir", "seriesDir"], unique = true)])
data class SeriesEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceDir: String,
    val seriesDir: String,
    val documentId: String,
    val sourceName: String,
    val lang: String?,
    val title: String,
    val dirModified: Long,
    val chapterCount: Int,
    val translatedCount: Int,
    val rejectedCount: Int,
    val pageCount: Int,
    /** Newest chapter modification time (sort by "latest download"). */
    val latestChapterModified: Long,
    /** Chapter whose first page is the cover (lowest number that has pages), or null. */
    val coverChapterId: Long?,
    /** Folder in Mihon's `local/` with the translations, when it exists. */
    val translatedDir: String?,
    val firstSeen: Long,
    val lastScanned: Long,
)

/**
 * The user's choices for one series (M06). Kept apart from [SeriesEntity], which every scan rewrites, and keyed by the
 * folder names, so the choice is still there when a deleted series is downloaded again.
 */
@Entity(tableName = "series_settings", primaryKeys = ["sourceDir", "seriesDir"])
data class SeriesSettingsEntity(
    val sourceDir: String,
    val seriesDir: String,
    /** A ReadingChoice name. */
    val readingChoice: String,
)

/** One chapter: a CBZ file or an image folder inside its series folder. */
@Entity(
    tableName = "chapters",
    foreignKeys = [ForeignKey(entity = SeriesEntity::class, parentColumns = ["id"], childColumns = ["seriesId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["seriesId", "entryName"], unique = true)],
)
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesId: Long,
    val entryName: String,
    /** "CBZ" or "FOLDER". */
    val kind: String,
    val documentId: String,
    val size: Long,
    val lastModified: Long,
    val title: String,
    /** -1 when the name has no number. */
    val number: Double,
    val scanlator: String?,
    /** ComicInfo `<Series>`, so a rescan that reuses every chapter keeps the series title. */
    val comicSeries: String?,
    val pageCount: Int,
    /** Why the chapter was refused (unsafe or broken archive), or null. */
    val rejection: String?,
    val translated: Boolean,
)

/** One page of a chapter. Width and height are filled in when the pipeline first checks the page (M05+). */
@Entity(
    tableName = "pages",
    foreignKeys = [ForeignKey(entity = ChapterEntity::class, parentColumns = ["id"], childColumns = ["chapterId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["chapterId", "pageIndex"], unique = true)],
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chapterId: Long,
    val pageIndex: Int,
    val entryName: String,
    val width: Int? = null,
    val height: Int? = null,
)

/** Translation job state for a chapter (the queue arrives in M11; the table exists now so its schema is migrated). */
@Entity(
    tableName = "jobs",
    foreignKeys = [ForeignKey(entity = ChapterEntity::class, parentColumns = ["id"], childColumns = ["chapterId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["chapterId"]), Index(value = ["state"])],
)
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chapterId: Long,
    /** QUEUED, RUNNING, PAUSED, DONE, FAILED or CANCELLED. */
    val state: String,
    /** Pipeline stage of the last checkpoint (DESIGN.md §4.2), or null before the first page. */
    val stage: String?,
    val pagesDone: Int,
    val pagesTotal: Int,
    val error: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A page name with its chapter (bulk load for the scan cache). */
data class PageName(
    @ColumnInfo(name = "chapterId") val chapterId: Long,
    @ColumnInfo(name = "entryName") val entryName: String,
)
