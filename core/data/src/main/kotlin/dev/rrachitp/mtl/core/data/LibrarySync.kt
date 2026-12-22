package dev.rrachitp.mtl.core.data

import androidx.room3.withWriteTransaction
import dev.rrachitp.mtl.core.database.ChapterEntity
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.database.PageEntity
import dev.rrachitp.mtl.core.database.SeriesEntity
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.storage.mihon.ChapterKey
import dev.rrachitp.mtl.core.storage.mihon.ChapterKind
import dev.rrachitp.mtl.core.storage.mihon.MihonNames
import dev.rrachitp.mtl.core.storage.mihon.ScanResult
import dev.rrachitp.mtl.core.storage.mihon.ScannedChapter

/**
 * Writes a [ScanResult] into the database in one transaction: new series/chapters are added, changed chapters get
 * their pages rewritten, missing ones are deleted (with their pages and jobs), and per-series counts are refreshed.
 * A chapter is "translated" when the series' folder in `local/` ([TranslatedFolders]) has a chapter with the same base name.
 */
class LibrarySync(
    private val db: MtlDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Changes(
        val seriesAdded: Int,
        val seriesRemoved: Int,
        val chaptersAdded: Int,
        val chaptersChanged: Int,
        val chaptersRemoved: Int,
    )

    private val dao = db.library()

    /** The last scan as the scanner's cache: unchanged chapters are not opened again. */
    suspend fun previous(): Map<ChapterKey, ScannedChapter> {
        val series = dao.allSeries().associateBy { it.id }
        val pages = dao.allPageNames().groupBy({ it.chapterId }, { it.entryName })
        return dao.allChapters().mapNotNull { c ->
            val s = series[c.seriesId] ?: return@mapNotNull null
            ChapterKey(s.sourceDir, s.seriesDir, c.entryName) to c.toScanned(pages[c.id].orEmpty())
        }.toMap()
    }

    suspend fun apply(
        result: ScanResult,
        nameTemplate: String = NameTemplate.DEFAULT,
    ): Changes = db.withWriteTransaction {
        val time = now()
        val existingSeries = dao.allSeries().associateBy { it.sourceDir to it.seriesDir }
        val chaptersBySeries = dao.allChapters().groupBy { it.seriesId }
        val local = result.local.associateBy { it.dirName }
        var seriesAdded = 0
        var added = 0
        var changed = 0
        var removed = 0
        val keptSeries = HashSet<Long>()

        // Known series first, by age, then the new ones: an old series never loses its folder to a new one of the same title.
        val order = result.series.sortedBy { existingSeries[it.sourceDir to it.seriesDir]?.id ?: Long.MAX_VALUE }
        val folders =
            TranslatedFolders.assign(
                order.map { s -> (s.sourceDir to s.seriesDir).let { TranslatedFolders.Series(it, s.title, s.sourceName, existingSeries[it]?.translatedDir) } },
                local.keys,
                nameTemplate,
            )

        for (s in result.series) {
            val translatedDir = folders.getValue(s.sourceDir to s.seriesDir).takeIf { it in local }
            val translatedNames = translatedDir?.let { local.getValue(it).chapterNames }.orEmpty()
            val old = existingSeries[s.sourceDir to s.seriesDir]
            val seriesId =
                old?.id ?: dao.insertSeries(seriesRow(0, s, time, time, emptyList(), null, translatedDir)).also { seriesAdded++ }
            keptSeries += seriesId
            val oldChapters = chaptersBySeries[seriesId].orEmpty().associateBy { it.entryName }
            val rows = ArrayList<ChapterEntity>(s.chapters.size)
            for (c in s.chapters) {
                val kind = if (c.kind == ChapterKind.FOLDER) "FOLDER" else "CBZ"
                val translated = MihonNames.chapterBaseName(c.entryName, c.kind) in translatedNames
                val prev = oldChapters[c.entryName]
                val row = ChapterEntity(
                    id = prev?.id ?: 0, seriesId = seriesId, entryName = c.entryName, kind = kind, documentId = c.documentId,
                    size = c.size, lastModified = c.lastModified, title = c.title, number = c.number, scanlator = c.scanlator,
                    comicSeries = c.comicSeries, pageCount = c.pageCount, rejection = c.rejection, translated = translated,
                    firstSeen = prev?.firstSeen ?: time,
                )
                when {
                    prev == null -> {
                        val id = dao.insertChapter(row)
                        dao.insertPages(pages(id, c))
                        rows += row.copy(id = id)
                        added++
                    }

                    prev.size != row.size || prev.lastModified != row.lastModified || prev.pageCount != row.pageCount || prev.rejection != row.rejection -> {
                        dao.updateChapter(row)
                        dao.deletePages(row.id)
                        dao.insertPages(pages(row.id, c))
                        rows += row
                        changed++
                    }

                    else -> {
                        if (prev != row) dao.updateChapter(row)
                        rows += row
                    }
                }
            }
            val gone = oldChapters.values.filter { o -> s.chapters.none { it.entryName == o.entryName } }.map { it.id }
            if (gone.isNotEmpty()) dao.deleteChapters(gone)
            removed += gone.size
            dao.updateSeries(seriesRow(seriesId, s, old?.firstSeen ?: time, time, rows, rows.firstOrNull { it.pageCount > 0 }?.id, translatedDir))
        }
        val goneSeries = existingSeries.values.filter { it.id !in keptSeries }
        if (goneSeries.isNotEmpty()) dao.deleteSeries(goneSeries.map { it.id })
        Changes(seriesAdded, goneSeries.size, added, changed, removed + goneSeries.sumOf { it.chapterCount })
    }

    private fun pages(
        chapterId: Long,
        c: ScannedChapter,
    ) = c.pages.mapIndexed { i, name -> PageEntity(chapterId = chapterId, pageIndex = i, entryName = name) }

    private fun seriesRow(
        id: Long,
        s: dev.rrachitp.mtl.core.storage.mihon.ScannedSeries,
        firstSeen: Long,
        scanned: Long,
        chapters: List<ChapterEntity>,
        coverChapterId: Long?,
        translatedDir: String?,
    ) = SeriesEntity(
        id = id, sourceDir = s.sourceDir, seriesDir = s.seriesDir, documentId = s.documentId, sourceName = s.sourceName,
        lang = s.lang, title = s.title, dirModified = s.dirModified, chapterCount = chapters.size,
        translatedCount = chapters.count { it.translated }, rejectedCount = chapters.count { it.rejection != null },
        pageCount = chapters.sumOf { it.pageCount }, latestChapterModified = chapters.maxOfOrNull { it.lastModified } ?: 0L,
        coverChapterId = coverChapterId, translatedDir = translatedDir, firstSeen = firstSeen, lastScanned = scanned,
    )

    private fun ChapterEntity.toScanned(pages: List<String>) = ScannedChapter(
        entryName = entryName, kind = if (kind == "FOLDER") ChapterKind.FOLDER else ChapterKind.CBZ, documentId = documentId,
        size = size, lastModified = lastModified, title = title, number = number, scanlator = scanlator, pages = pages,
        rejection = rejection, comicSeries = comicSeries,
    )
}
