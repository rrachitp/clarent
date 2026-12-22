package dev.rrachitp.mtl.core.data

import dev.rrachitp.mtl.core.database.ChapterEntity
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.ChapterKind
import dev.rrachitp.mtl.core.storage.tree.DocNode
import dev.rrachitp.mtl.core.storage.tree.DocTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** What a job has to know about its chapter. */
data class ChapterFacts(
    val chapterId: Long,
    val title: String,
    val seriesTitle: String,
    val language: SourceLanguage,
    val reading: ReadingChoice,
    /** Changes when the original file is replaced. */
    val version: String,
)

/** The chapter is no longer in the library. */
class ChapterGoneException : IOException("the chapter is not in the library any more")

/** The Mihon folder can't be read any more. */
class FolderLostException : IOException("no access to the Mihon folder")

/** Opens the original chapters of the library, read-only (M11). */
@Singleton
class ChapterSource
@Inject
constructor(
    private val db: MtlDatabase,
    private val settings: LibrarySettingsRepository,
    private val folders: FolderAccessProvider,
) {
    suspend fun facts(chapterId: Long): ChapterFacts = withContext(Dispatchers.IO) {
        val dao = db.library()
        val chapter = dao.chapter(chapterId) ?: throw ChapterGoneException()
        val series = dao.seriesById(chapter.seriesId) ?: throw ChapterGoneException()
        val reading = ReadingChoice.of(dao.settings(series.sourceDir, series.seriesDir)?.readingChoice)
        ChapterFacts(chapterId, chapter.title, series.title, SourceLanguage.of(series.lang), reading, "${chapter.size}:${chapter.lastModified}")
    }

    /** Throws [ChapterGoneException], [FolderLostException] or another IOException if the file can't be read. The caller closes it. */
    suspend fun open(chapterId: Long): ChapterArchive = withContext(Dispatchers.IO) {
        val chapter = db.library().chapter(chapterId) ?: throw ChapterGoneException()
        val uri = settings.folder.first().treeUri
        if (uri == null || !folders.hasAccess(uri)) throw FolderLostException()
        try {
            archive(folders.open(uri), chapter)
        } catch (_: SecurityException) {
            throw FolderLostException()
        }
    }

    suspend fun canWrite(): Boolean = withContext(Dispatchers.IO) { settings.folder.first().treeUri?.let(folders::canWrite) ?: false }

    internal companion object {
        fun archive(
            tree: DocTree,
            chapter: ChapterEntity,
        ): ChapterArchive {
            val folder = kindOf(chapter) == ChapterKind.FOLDER
            val node = DocNode(chapter.documentId, chapter.entryName, folder, chapter.size, chapter.lastModified)
            return if (folder) ChapterArchive.openFolder(tree, node) else ChapterArchive.openCbz(tree, node)
        }

        fun kindOf(chapter: ChapterEntity) = if (chapter.kind == "FOLDER") ChapterKind.FOLDER else ChapterKind.CBZ
    }
}
