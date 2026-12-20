package dev.rrachitp.mtl.core.storage.mihon

import dev.rrachitp.mtl.core.storage.image.ImageLimits
import dev.rrachitp.mtl.core.storage.image.ImageRejectedException
import dev.rrachitp.mtl.core.storage.tree.DocNode
import dev.rrachitp.mtl.core.storage.tree.DocTree
import dev.rrachitp.mtl.core.storage.zip.ZipLimits
import dev.rrachitp.mtl.core.storage.zip.ZipRejectedException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/** What the folder the user picked looks like. */
enum class FolderKind {
    /** Mihon's storage folder: has `downloads/` (and usually `local/`, `autobackup/`). */
    MIHON_ROOT,

    /** The user picked `downloads/` itself; the app needs its parent (to write to `local/` later). */
    DOWNLOADS_FOLDER,

    /** The user picked `local/` itself. */
    LOCAL_FOLDER,

    /** Neither: probably the wrong folder. */
    NOT_MIHON,
}

data class FolderCheck(
    val kind: FolderKind,
    val downloads: DocNode?,
    val local: DocNode?,
    /** Source folders found in `downloads/` (0 when unknown). */
    val sourceCount: Int,
) {
    val isUsable: Boolean get() = kind == FolderKind.MIHON_ROOT
}

/** A source folder name as Mihon writes it: `"<source name> (<LANG>)"`, e.g. `"MangaDex (JA)"`. */
data class SourceName(
    val name: String,
    /** Lower-case language code ("ja", "zh", "zh-hans", ...), or null if the folder name has none. */
    val lang: String?,
) {
    companion object {
        private val PATTERN = Regex("""^(.*\S)\s*\(([A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*)\)$""")

        fun parse(dirName: String): SourceName {
            val m = PATTERN.matchEntire(dirName.trim()) ?: return SourceName(dirName.trim(), null)
            return SourceName(m.groupValues[1], m.groupValues[2].lowercase())
        }
    }
}

/** Finds a chapter number in a chapter name ("Ch. 12.5", "Chapter 3", "第12話", "Episode 7"). */
object ChapterNumbers {
    private val MARKED = Regex("""(?i)(?:\bch(?:apter|\.)?|\bep(?:isode|\.)?|\bc\.|#)\s*(\d+(?:[.,]\d+)?)""")
    private val CJK = Regex("""第\s*(\d+(?:\.\d+)?)\s*[話话回章集]""")
    private val VOLUME = Regex("""(?i)\b(?:vol(?:ume)?\.?|v\.)\s*\d+(?:\.\d+)?""")
    private val ANY = Regex("""\d+(?:\.\d+)?""")

    /** -1.0 when no number can be found. */
    fun parse(
        name: String,
        comicInfoNumber: String? = null,
    ): Double {
        comicInfoNumber?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { return it }
        val n = name.substringBeforeLast('.').takeIf { PageNames.isArchive(name) } ?: name
        MARKED.find(n)?.let { return it.groupValues[1].replace(',', '.').toDouble() }
        CJK.find(n)?.let { return it.groupValues[1].toDouble() }
        val withoutVolume = VOLUME.replace(n, " ")
        return ANY.findAll(withoutVolume).lastOrNull()?.value?.toDoubleOrNull() ?: -1.0
    }
}

data class ScannedChapter(
    /** File or folder name in the series folder (unique within the series). */
    val entryName: String,
    val kind: ChapterKind,
    val documentId: String,
    val size: Long,
    val lastModified: Long,
    val title: String,
    val number: Double,
    val scanlator: String?,
    val pages: List<String>,
    /** Why the chapter can't be used (malicious or broken archive), or null. Rejected chapters have no pages. */
    val rejection: String? = null,
    /** ComicInfo `<Series>`, kept so a rescan that reuses every chapter still knows the series title. */
    val comicSeries: String? = null,
) {
    val pageCount: Int get() = pages.size
}

data class ScannedSeries(
    val sourceDir: String,
    val seriesDir: String,
    val sourceName: String,
    val lang: String?,
    /** ComicInfo `<Series>` when a chapter has it, otherwise the folder name. */
    val title: String,
    val dirModified: Long,
    val documentId: String,
    val chapters: List<ScannedChapter>,
)

/** A series folder in `local/` and the chapter base names (without extension) it contains. */
data class LocalSeries(
    val dirName: String,
    val chapterNames: Set<String>,
)

data class ScanStats(
    val sources: Int,
    val series: Int,
    val chapters: Int,
    val pages: Int,
    val rejected: Int,
    /** Archives/folders read in this scan (the rest were reused from the previous scan unchanged). */
    val chaptersRead: Int,
    val chaptersReused: Int,
    val foldersListed: Int,
    val durationMs: Long,
)

data class ScanResult(
    val folder: FolderCheck,
    val series: List<ScannedSeries>,
    val local: List<LocalSeries>,
    val stats: ScanStats,
)

/** Key of a chapter between scans. */
data class ChapterKey(
    val sourceDir: String,
    val seriesDir: String,
    val entryName: String,
)

/** Progress callback: series folders done / total. */
fun interface ScanProgress {
    fun onProgress(
        done: Int,
        total: Int,
    )
}

/**
 * Scans Mihon's storage folder: `downloads/<Source (LANG)>/<Series>/<Chapter>.cbz` (or an image folder per chapter),
 * plus the series folders in `local/` (to know which chapters are already translated).
 *
 * Incremental: a chapter whose size and modification time match [previous] is reused without opening it, so a
 * rescan only lists folders and reads new or changed archives. Read-only: [DocTree] can't write.
 */
class MihonScanner(
    private val tree: DocTree,
    private val zipLimits: ZipLimits = ZipLimits(),
    private val imageLimits: ImageLimits = ImageLimits(),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    fun inspect(): FolderCheck {
        val root = tree.root
        val children = tree.children(root)
        fun dir(name: String) = children.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }
        val downloads = dir("downloads")
        val local = dir("local")
        if (downloads != null) {
            return FolderCheck(FolderKind.MIHON_ROOT, downloads, local, tree.children(downloads).count { it.isDirectory && !PageNames.isIgnored(it.name) })
        }
        if (local != null || dir("autobackup") != null) return FolderCheck(FolderKind.MIHON_ROOT, null, local, 0)
        val sourceLike = children.count { it.isDirectory && SourceName.parse(it.name).lang != null }
        return when {
            root.name.equals("downloads", ignoreCase = true) || sourceLike > 0 -> FolderCheck(FolderKind.DOWNLOADS_FOLDER, root, null, sourceLike)
            root.name.equals("local", ignoreCase = true) -> FolderCheck(FolderKind.LOCAL_FOLDER, null, root, 0)
            else -> FolderCheck(FolderKind.NOT_MIHON, null, null, 0)
        }
    }

    suspend fun scan(
        previous: Map<ChapterKey, ScannedChapter> = emptyMap(),
        progress: ScanProgress = ScanProgress { _, _ -> },
    ): ScanResult {
        val started = nowMs()
        val check = inspect()
        var listed = 1 + (if (check.downloads != null) 1 else 0)
        var read = 0
        var reused = 0
        val series = ArrayList<ScannedSeries>()
        val downloads = check.downloads.takeIf { check.isUsable }
        val sourceDirs = downloads?.let { d -> tree.children(d).filter { it.isDirectory && !PageNames.isIgnored(it.name) } }.orEmpty()
        val seriesDirs =
            sourceDirs.flatMap { source ->
                listed++
                tree.children(source).filter { it.isDirectory && !PageNames.isIgnored(it.name) }.map { source to it }
            }
        seriesDirs.forEachIndexed { index, (source, dir) ->
            currentCoroutineContext().ensureActive()
            listed++
            val sourceName = SourceName.parse(source.name)
            val chapters = ArrayList<ScannedChapter>()
            for (entry in tree.children(dir)) {
                if (PageNames.isIgnored(entry.name)) continue
                val isChapter = entry.isDirectory || PageNames.isArchive(entry.name)
                if (!isChapter) continue
                val key = ChapterKey(source.name, dir.name, entry.name)
                val old = previous[key]
                if (old != null && old.size == entry.size && old.lastModified == entry.lastModified && old.lastModified != 0L) {
                    chapters += old.copy(documentId = entry.id)
                    reused++
                    continue
                }
                read++
                if (entry.isDirectory) listed++
                readChapter(entry)?.let { chapters += it }
            }
            inferScanlators(chapters)
            chapters.sortWith(compareBy<ScannedChapter> { if (it.number < 0) Double.MAX_VALUE else it.number }.thenComparator { a, b -> PageNames.naturalOrder.compare(a.entryName, b.entryName) })
            val title = chapters.firstNotNullOfOrNull { it.comicSeries }?.takeIf { it.isNotBlank() } ?: dir.name
            series +=
                ScannedSeries(
                    sourceDir = source.name,
                    seriesDir = dir.name,
                    sourceName = sourceName.name,
                    lang = sourceName.lang,
                    title = title,
                    dirModified = dir.lastModified,
                    documentId = dir.id,
                    chapters = chapters,
                )
            progress.onProgress(index + 1, seriesDirs.size)
        }
        val local = check.local?.takeIf { check.isUsable }?.let { readLocal(it).also { n -> listed += 1 + n.size } }.orEmpty()
        val all = series.flatMap { it.chapters }
        return ScanResult(
            folder = check,
            series = series,
            local = local,
            stats =
            ScanStats(
                sources = sourceDirs.size,
                series = series.size,
                chapters = all.size,
                pages = all.sumOf { it.pageCount },
                rejected = all.count { it.rejection != null },
                chaptersRead = read,
                chaptersReused = reused,
                foldersListed = listed,
                durationMs = nowMs() - started,
            ),
        )
    }

    /** A chapter, or null for a folder with no images (not a chapter). Broken/malicious archives come back rejected. */
    private fun readChapter(entry: DocNode): ScannedChapter? {
        val kind = if (entry.isDirectory) ChapterKind.FOLDER else ChapterKind.CBZ
        val base = if (entry.isDirectory) entry.name else entry.name.substringBeforeLast('.')
        return try {
            val archive =
                if (entry.isDirectory) {
                    ChapterArchive.openFolder(tree, entry, imageLimits)
                } else {
                    ChapterArchive.openCbz(tree, entry, zipLimits, imageLimits)
                }
            archive.use { a ->
                if (entry.isDirectory && a.pages.isEmpty()) return null
                val info = a.comicInfo
                ScannedChapter(
                    entryName = entry.name,
                    kind = kind,
                    documentId = entry.id,
                    size = entry.size,
                    lastModified = entry.lastModified,
                    title = info?.title?.takeIf { it.isNotBlank() } ?: displayTitle(base, info?.translator),
                    number = ChapterNumbers.parse(entry.name, info?.number),
                    scanlator = info?.translator,
                    pages = a.pages.map { it.name },
                    comicSeries = info?.series,
                )
            }
        } catch (e: ZipRejectedException) {
            rejected(entry, kind, base, "unsafe or broken archive: ${e.reason}")
        } catch (e: ImageRejectedException) {
            rejected(entry, kind, base, "page refused: ${e.reason}")
        } catch (e: IOException) {
            rejected(entry, kind, base, "could not read: ${e.javaClass.simpleName}")
        }
    }

    private fun rejected(
        entry: DocNode,
        kind: ChapterKind,
        base: String,
        why: String,
    ) = ScannedChapter(entry.name, kind, entry.id, entry.size, entry.lastModified, displayTitle(base, null), ChapterNumbers.parse(entry.name), null, emptyList(), why)

    /**
     * Image-folder chapters have no ComicInfo, but Mihon names them `<scanlator>_<chapter name>` too: when a sibling
     * chapter names the scanlator, strip that prefix the same way.
     */
    private fun inferScanlators(chapters: MutableList<ScannedChapter>) {
        val known = chapters.mapNotNull { it.scanlator }.distinct().sortedByDescending { it.length }
        if (known.isEmpty()) return
        for (i in chapters.indices) {
            val c = chapters[i]
            if (c.scanlator != null) continue
            val s = known.firstOrNull { c.title.startsWith(it + "_") } ?: continue
            chapters[i] = c.copy(scanlator = s, title = c.title.removePrefix(s + "_"))
        }
    }

    /** Mihon names chapter files `<scanlator>_<chapter name>`; show the chapter name. */
    private fun displayTitle(
        base: String,
        scanlator: String?,
    ): String = if (scanlator != null && base.startsWith(scanlator + "_")) base.removePrefix(scanlator + "_") else base

    private fun readLocal(local: DocNode): List<LocalSeries> = tree.children(local).filter { it.isDirectory && !PageNames.isIgnored(it.name) }.map { dir ->
        val names =
            tree
                .children(dir)
                .filter { !PageNames.isIgnored(it.name) && (it.isDirectory || PageNames.isArchive(it.name)) }
                .map { if (it.isDirectory) it.name else it.name.substringBeforeLast('.') }
                .toSet()
        LocalSeries(dir.name, names)
    }
}
