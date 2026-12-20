package dev.rrachitp.mtl.core.fixtures

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a folder laid out like Mihon's storage folder, for scanner tests, the 500-chapter speed budget and the
 * device tests:
 * ```
 * <root>/downloads/<Source (LANG)>/<Series>/<Scanlator>_Chapter N.cbz   (with ComicInfo.xml, Mihon style)
 * <root>/downloads/<Source (LANG)>/<Series>/Chapter N/001.png ...        (image-folder chapters)
 * <root>/downloads/<Source (LANG)>/<Series>/<Scanlator>_Chapter X_tmp/   (download in progress: ignored)
 * <root>/local/<Series> [EN]/<Scanlator>_Chapter 1.cbz                 (already translated)
 * <root>/autobackup/
 * ```
 */
object FakeMihonLibrary {
    data class Spec(
        val sources: List<String> = listOf("MangaDex (JA)", "Manhuagui (ZH)"),
        val seriesPerSource: Int = 2,
        val chaptersPerSeries: Int = 3,
        val pagesPerChapter: Int = 4,
        /** Every n-th chapter is an image folder instead of a CBZ (0 = none). */
        val folderEvery: Int = 3,
        /** Series (by global index) whose first chapter is also in local/<title> [EN]. */
        val translatedSeries: Set<Int> = setOf(0),
        val withTmpDownload: Boolean = true,
        val pageWidth: Int = 8,
        val pageHeight: Int = 12,
    ) {
        val seriesCount: Int get() = sources.size * seriesPerSource
        val chapterCount: Int get() = seriesCount * chaptersPerSeries
    }

    /** The spec used for the M03 speed budget: 25 series x 20 chapters = 500 chapters, 8 pages each. */
    val BUDGET_500 = Spec(sources = listOf("MangaDex (JA)", "Manhuagui (ZH)", "Bilibili (ZH-HANT)", "Comic Walker (JA)", "Kakuyomu (JA)"), seriesPerSource = 5, chaptersPerSeries = 20, pagesPerChapter = 8, folderEvery = 10)

    const val SCANLATOR = "Team Neko"

    fun seriesTitle(index: Int) = "Series %02d".format(index)

    fun create(
        root: File,
        spec: Spec = Spec(),
    ): File {
        val downloads = File(root, "downloads").apply { mkdirs() }
        val local = File(root, "local").apply { mkdirs() }
        File(root, "autobackup").mkdirs()
        val page = TinyImages.png(spec.pageWidth, spec.pageHeight)
        var seriesIndex = 0
        for (source in spec.sources) {
            repeat(spec.seriesPerSource) {
                val title = seriesTitle(seriesIndex)
                val dir = File(File(downloads, source), title).apply { mkdirs() }
                for (c in 1..spec.chaptersPerSeries) {
                    val base = "${SCANLATOR}_Chapter $c"
                    if (spec.folderEvery > 0 && c % spec.folderEvery == 0) {
                        val chapterDir = File(dir, base).apply { mkdirs() }
                        for (p in 1..spec.pagesPerChapter) File(chapterDir, "%03d.png".format(p)).writeBytes(page)
                    } else {
                        writeCbz(File(dir, "$base.cbz"), title, c, spec.pagesPerChapter, page)
                    }
                }
                if (spec.withTmpDownload) File(dir, "${SCANLATOR}_Chapter ${spec.chaptersPerSeries + 1}_tmp").mkdirs()
                if (seriesIndex in spec.translatedSeries) {
                    val out = File(local, "$title [EN]").apply { mkdirs() }
                    writeCbz(File(out, "${SCANLATOR}_Chapter 1.cbz"), "$title [EN]", 1, spec.pagesPerChapter, page)
                }
                seriesIndex++
            }
        }
        File(downloads, ".nomedia").writeText("")
        return root
    }

    fun comicInfo(
        series: String,
        number: Int,
    ): String = """<?xml version="1.0" encoding="UTF-8"?>
        |<ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
        |  <Title>Chapter $number</Title>
        |  <Series>$series</Series>
        |  <Number>$number</Number>
        |  <Translator>$SCANLATOR</Translator>
        |  <Manga>YesAndRightToLeft</Manga>
        |</ComicInfo>
    """.trimMargin()

    fun writeCbz(
        file: File,
        series: String,
        number: Int,
        pages: Int,
        page: ByteArray,
    ) {
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            z.setLevel(0)
            for (p in 1..pages) {
                z.putNextEntry(ZipEntry("%03d.png".format(p)))
                z.write(page)
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry("ComicInfo.xml"))
            z.write(comicInfo(series, number).toByteArray())
            z.closeEntry()
        }
    }
}
