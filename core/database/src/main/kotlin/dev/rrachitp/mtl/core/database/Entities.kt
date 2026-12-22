package dev.rrachitp.mtl.core.database

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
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
    /** An AutoTranslateChoice name (M11). */
    @ColumnInfo(defaultValue = "DEFAULT")
    val autoTranslate: String = "DEFAULT",
    /** When auto-translate was switched on for this series: only chapters downloaded later are taken. */
    @ColumnInfo(defaultValue = "0")
    val autoSince: Long = 0,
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
    /** When a scan first saw the chapter (M11); 0 for chapters known before that was recorded. */
    @ColumnInfo(defaultValue = "0")
    val firstSeen: Long = 0,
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

/**
 * The translation of a chapter as a job (M11). One row per chapter: translating it again starts the same row anew. A row the user
 * cancelled or cleared stays as DISMISSED, so auto-translate leaves the chapter alone.
 */
@Entity(
    tableName = "jobs",
    foreignKeys = [ForeignKey(entity = ChapterEntity::class, parentColumns = ["id"], childColumns = ["chapterId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["chapterId"], unique = true), Index(value = ["state"])],
)
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chapterId: Long,
    /** A JobState name. */
    val state: String,
    /** A JobOrigin name. */
    val origin: String,
    /** A JobStage name, or null before the first page. */
    val stage: String? = null,
    /** Pages finished in [stage]. */
    val pagesDone: Int = 0,
    val pagesTotal: Int = 0,
    /** A JobProblem name: why it failed, or what a waiting job waits for. */
    val problem: String? = null,
    /** A short technical addition to [problem]; never page text. */
    val detail: String? = null,
    /** A waiting job is not started before this time. */
    val notBefore: Long = 0,
    /** Tries that ended in [problem] since the user last asked for it. */
    val attempts: Int = 0,
    /** Starts that ended with the death of the app, without a page finished in between. */
    val crashes: Int = 0,
    /** Size and time of the original file the saved pages belong to. */
    val source: String = "",
    /** The story so far, for the next request to the translator. */
    val summary: String? = null,
    /** Pages that kept their original text because no engine could translate them. */
    val pagesKept: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * What is done for one page (M11): each stage's result, so a job goes on after the app was killed where it stopped. Kept after the
 * chapter is finished, for the review editor (M12). [read] and [texts] are JSON written by `:pipeline`.
 */
@Entity(
    tableName = "page_work",
    primaryKeys = ["chapterId", "pageIndex"],
    foreignKeys = [ForeignKey(entity = ChapterEntity::class, parentColumns = ["id"], childColumns = ["chapterId"], onDelete = ForeignKey.CASCADE)],
)
data class PageWorkEntity(
    val chapterId: Long,
    val pageIndex: Int,
    /** Bubbles and text found on the page. */
    val read: String? = null,
    /** The English for each text. */
    val texts: String? = null,
    /** Names of the finished pictures in the job's folder, and the settings they were made with. */
    val picture: String? = null,
)

/** A job with the names the Queue shows. */
data class JobRow(
    @Embedded val job: JobEntity,
    val chapterTitle: String,
    val seriesId: Long,
    val seriesTitle: String,
)

/** A page name with its chapter (bulk load for the scan cache). */
data class PageName(
    @ColumnInfo(name = "chapterId") val chapterId: Long,
    @ColumnInfo(name = "entryName") val entryName: String,
)
