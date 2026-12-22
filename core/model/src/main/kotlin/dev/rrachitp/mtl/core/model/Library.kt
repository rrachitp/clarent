package dev.rrachitp.mtl.core.model

/** A series in the Library (one folder in Mihon's downloads). */
data class LibrarySeries(
    val id: Long,
    val title: String,
    val sourceName: String,
    /** Lower-case language code from the source folder name ("ja", "zh", "zh-hant"), or null. */
    val lang: String?,
    val chapterCount: Int,
    val translatedCount: Int,
    /** Chapters refused by the safe reader (unsafe or broken archives). */
    val rejectedCount: Int,
    val coverChapterId: Long?,
    val latestChapterModified: Long,
    val firstSeen: Long,
    /** The user's reading order for this series (M06). */
    val reading: ReadingChoice = ReadingChoice.AUTO,
    /** The user's auto-translate choice for this series (M11). */
    val autoTranslate: AutoTranslateChoice = AutoTranslateChoice.DEFAULT,
) {
    val untranslatedCount: Int get() = (chapterCount - translatedCount - rejectedCount).coerceAtLeast(0)
    val language: SourceLanguage get() = SourceLanguage.of(lang)
}

/** One chapter of a series. */
data class LibraryChapter(
    val id: Long,
    val seriesId: Long,
    val title: String,
    /** -1 when unknown. */
    val number: Double,
    val scanlator: String?,
    val pageCount: Int,
    val isFolder: Boolean,
    val translated: Boolean,
    /** Why the chapter can't be used, or null. */
    val rejection: String?,
    val entryName: String,
    val lastModified: Long,
)

/** Source languages the app groups by (DESIGN.md: Japanese and Chinese first). */
enum class SourceLanguage {
    JAPANESE,
    CHINESE,
    OTHER,
    ;

    companion object {
        fun of(lang: String?): SourceLanguage = when {
            lang == null -> OTHER
            lang == "ja" || lang.startsWith("ja-") -> JAPANESE
            lang == "zh" || lang.startsWith("zh-") -> CHINESE
            else -> OTHER
        }
    }
}

enum class LibraryLayout { COMPACT_GRID, COMFORTABLE_GRID, LIST }

enum class LibrarySort { TITLE, LATEST, CHAPTERS, UNTRANSLATED }

enum class TranslationFilter { ALL, UNTRANSLATED, TRANSLATED }

/** How the Library is shown. Stored with the other settings; unknown values fall back to these defaults. */
data class LibraryPrefs(
    val layout: LibraryLayout = LibraryLayout.COMFORTABLE_GRID,
    val sort: LibrarySort = LibrarySort.TITLE,
    val ascending: Boolean = true,
    val translationFilter: TranslationFilter = TranslationFilter.ALL,
    /** Empty = every language. */
    val languages: Set<SourceLanguage> = emptySet(),
)

/** The Mihon folder choice and first-run state. */
data class MihonFolderSettings(
    /** The SAF tree URI the user picked (a `file://` URI only in debug builds, for fixtures). */
    val treeUri: String? = null,
    /** True once the user finished or skipped onboarding. */
    val onboardingDone: Boolean = false,
)

/** Whether the app can read the Mihon folder right now. */
enum class FolderAccess {
    /** No folder picked yet. */
    NOT_SET,

    /** Picked and the permission is still held. */
    OK,

    /** Picked, but the permission was revoked (or the folder is gone): ask again. */
    LOST,
}

/** Progress and result of the last library scan. */
sealed interface ScanState {
    data object Idle : ScanState

    data class Running(
        val done: Int,
        val total: Int,
    ) : ScanState

    data class Done(
        val series: Int,
        val chapters: Int,
        val rejected: Int,
        val chaptersRead: Int,
        val durationMs: Long,
        val finishedAt: Long,
    ) : ScanState

    data class Failed(
        val reason: ScanFailure,
    ) : ScanState
}

enum class ScanFailure { NO_FOLDER, ACCESS_LOST, NOT_MIHON_FOLDER, READ_ERROR }

/** Pure filtering and sorting of the Library (unit-tested; the ViewModel only wires it up). */
object LibraryQuery {
    fun apply(
        all: List<LibrarySeries>,
        prefs: LibraryPrefs,
        search: String,
    ): List<LibrarySeries> {
        val q = search.trim()
        val filtered =
            all.filter { s ->
                (q.isEmpty() || s.title.contains(q, ignoreCase = true) || s.sourceName.contains(q, ignoreCase = true)) &&
                    (prefs.languages.isEmpty() || s.language in prefs.languages) &&
                    when (prefs.translationFilter) {
                        TranslationFilter.ALL -> true
                        TranslationFilter.UNTRANSLATED -> s.untranslatedCount > 0
                        TranslationFilter.TRANSLATED -> s.translatedCount > 0
                    }
            }
        val byTitle = compareBy<LibrarySeries, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
        val comparator =
            when (prefs.sort) {
                LibrarySort.TITLE -> byTitle
                LibrarySort.LATEST -> compareBy<LibrarySeries> { it.latestChapterModified }.then(byTitle)
                LibrarySort.CHAPTERS -> compareBy<LibrarySeries> { it.chapterCount }.then(byTitle)
                LibrarySort.UNTRANSLATED -> compareBy<LibrarySeries> { it.untranslatedCount }.then(byTitle)
            }
        // Title sorts A-Z when ascending; the numeric sorts show the biggest/newest first when "descending" is chosen.
        return filtered.sortedWith(if (prefs.ascending) comparator else comparator.reversed())
    }
}

/** What the picked folder turned out to be (mirrors the scanner's result, so features don't depend on storage). */
enum class MihonFolderKind { MIHON_ROOT, DOWNLOADS_FOLDER, LOCAL_FOLDER, NOT_MIHON, UNREADABLE }

data class FolderInspection(
    val kind: MihonFolderKind,
    val sourceCount: Int,
    val hasDownloads: Boolean,
    val hasLocal: Boolean,
    /** Display name of the picked folder, e.g. "Mihon". */
    val name: String,
)
