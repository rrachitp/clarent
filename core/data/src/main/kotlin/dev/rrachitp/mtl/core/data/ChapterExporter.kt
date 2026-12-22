package dev.rrachitp.mtl.core.data

import android.graphics.Bitmap
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.export.ChapterExport
import dev.rrachitp.mtl.core.storage.export.ChapterWriter
import dev.rrachitp.mtl.core.storage.export.ExportFailure
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.ChapterKind
import dev.rrachitp.mtl.core.storage.mihon.MihonNames
import dev.rrachitp.mtl.core.storage.mihon.PageNames
import dev.rrachitp.mtl.core.storage.tree.DocNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

/** The app's public name as Mihon shows it for the translator of a chapter (from brand.properties). */
data class ExportCredit(
    val translator: String,
)

/**
 * Saves a translated chapter of the library in Mihon's Local source: the right folder, name, details and cover, and the library
 * knows about it afterwards. What the pages look like is the caller's business (`:pipeline`).
 */
@Singleton
class ChapterExporter
@Inject
constructor(
    private val db: MtlDatabase,
    private val library: LibraryRepository,
    private val librarySettings: LibrarySettingsRepository,
    private val pipelineSettings: PipelineSettingsRepository,
    private val folders: FolderAccessProvider,
    private val credit: ExportCredit,
) {
    /** Two chapters of one series must not create its folder at the same time. */
    private val mutex = Mutex()

    /** [pages] gets the original chapter, open, and sends every finished page to the sink. */
    suspend fun export(
        chapterId: Long,
        pages: suspend PageSink.(ChapterArchive) -> Unit,
    ): ExportOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            val uri = librarySettings.folder.first().treeUri
            val dao = db.library()
            val chapter = dao.chapter(chapterId)
            val series = chapter?.let { dao.seriesById(it.seriesId) }
            if (uri == null || chapter == null || series == null) return@withLock ExportOutcome.Failed(ExportFailure.NOT_WRITTEN, "the chapter is not in the library any more")
            if (!folders.canWrite(uri)) return@withLock ExportOutcome.Failed(ExportFailure.NO_WRITE_ACCESS, "no permission to write to Mihon's folder")

            val template = pipelineSettings.nameTemplate.first()
            val dir = TranslatedFolders.assign(dao.allSeries().sortedBy { it.id }.map { TranslatedFolders.Series(it.id, it.title, it.sourceName, it.translatedDir) }, dao.allSeries().mapNotNull { it.translatedDir }, template).getValue(series.id)
            val kind = if (chapter.kind == "FOLDER") ChapterKind.FOLDER else ChapterKind.CBZ
            val tree = folders.open(uri)
            val node = DocNode(chapter.documentId, chapter.entryName, kind == ChapterKind.FOLDER, chapter.size, chapter.lastModified)
            val outcome =
                try {
                    (if (kind == ChapterKind.FOLDER) ChapterArchive.openFolder(tree, node) else ChapterArchive.openCbz(tree, node)).use { archive ->
                        val original = archive.comicInfo ?: ComicInfo()
                        val writer = ChapterWriter(folders.local(uri))
                        writer.export(
                            ChapterExport(
                                seriesDir = dir,
                                baseName = MihonNames.chapterBaseName(chapter.entryName, kind),
                                info =
                                original.copy(
                                    series = dir,
                                    title = original.title ?: chapter.title,
                                    number = original.number ?: chapter.number.takeIf { it >= 0 }?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() },
                                    translator = credit.translator,
                                    languageIso = "en",
                                ),
                                seriesInfo = ComicInfo(series = dir, summary = original.summary, writer = original.writer, penciller = original.penciller, genre = original.genre, languageIso = "en", manga = original.manga),
                                cover = { out -> cover(archive)?.let { b -> b.compress(Bitmap.CompressFormat.JPEG, 88, out).also { b.recycle() } } ?: throw IOException("no cover") },
                            ),
                        ) { pages(archive) }
                    }
                } catch (e: IOException) {
                    // The original can't be read; writing errors come back as an outcome.
                    Log.w(TAG, "chapter not readable", e)
                    ExportOutcome.Failed(ExportFailure.NOT_WRITTEN, "the original chapter could not be read")
                }
            outcome
        }.also { if (it is ExportOutcome.Done) library.scanNow() }
    }

    private fun cover(archive: ChapterArchive): Bitmap? = archive.pages.firstOrNull { PageNames.isImage(it.name) }?.let { runCatching { CoverStore.topOf(archive, it, COVER_WIDTH) }.getOrNull() }

    private companion object {
        const val TAG = "Export"
        const val COVER_WIDTH = 720
    }
}
