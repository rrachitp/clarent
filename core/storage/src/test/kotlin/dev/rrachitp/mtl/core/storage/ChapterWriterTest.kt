package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.TinyImages
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfoParser
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfoWriter
import dev.rrachitp.mtl.core.storage.export.ChapterExport
import dev.rrachitp.mtl.core.storage.export.ChapterWriter
import dev.rrachitp.mtl.core.storage.export.ExportFailure
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.PageNames
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import dev.rrachitp.mtl.core.storage.tree.LocalFolder
import dev.rrachitp.mtl.core.storage.tree.SeriesFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** M10.export: what ends up in Mihon's `local/` folder, also when something goes wrong halfway. */
class ChapterWriterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val page = TinyImages.png(20, 30)
    private val chapter =
        ChapterExport(
            seriesDir = "Frieren [EN]",
            baseName = "Team Neko_Chapter 1",
            info = ComicInfo(title = "Chapter 1", series = "Frieren [EN]", number = "1", translator = "App (machine translation)", languageIso = "en", manga = "YesAndRightToLeft"),
            seriesInfo = ComicInfo(series = "Frieren [EN]", writer = "Yamada & Abe"),
            cover = { it.write(page) },
        )
    private val series get() = File(tmp.root, "local/Frieren [EN]")
    private val target get() = File(series, "Team Neko_Chapter 1.cbz")

    private fun pages(n: Int): suspend PageSink.() -> Unit = { repeat(n) { page("png") { it.write(page) } } }

    private fun export(
        pages: suspend PageSink.() -> Unit,
        folder: LocalFolder = FileLocalFolder(tmp.root),
        chapter: ChapterExport = this.chapter,
    ) = runBlocking { ChapterWriter(folder).export(chapter, pages) }

    private fun pagesIn(file: File): Int {
        val tree = FileDocTree(file.parentFile!!)
        return ChapterArchive.openCbz(tree, tree.children(tree.root).first { it.name == file.name }).use { a -> a.pages.onEach { a.probe(it) }.size }
    }

    @Test
    fun aChapterArrivesWithDetailsAndCover() {
        val r = export(pages(12)) as ExportOutcome.Done
        assertThat(r.pages).isEqualTo(12)
        assertThat(r.replaced).isFalse()
        assertThat(series.list()!!.toList()).containsExactly("Team Neko_Chapter 1.cbz", "ComicInfo.xml", "cover.jpg", ".nomedia")
        val tree = FileDocTree(series)
        ChapterArchive.openCbz(tree, tree.children(tree.root).first { it.name.endsWith(".cbz") }).use { a ->
            // More than nine pages stay in order.
            assertThat(a.pages.map { it.name }).isEqualTo((1..12).map { "%04d.png".format(it) })
            assertThat(a.comicInfo).isEqualTo(chapter.info.copy(pageCount = 12))
            assertThat(a.open(a.pages[11]).readBytes()).isEqualTo(page)
        }
        assertThat(ComicInfoParser.parse(File(series, "ComicInfo.xml").readBytes())!!.writer).isEqualTo("Yamada & Abe")
    }

    @Test
    fun theUsersOwnDetailsAndCoverStay() {
        export(pages(1))
        File(series, "ComicInfo.xml").writeText("mine")
        File(series, "cover.jpg").delete()
        File(series, "Cover.PNG").writeText("mine")
        export(pages(1), chapter = chapter.copy(baseName = "Chapter 2"))
        assertThat(File(series, "ComicInfo.xml").readText()).isEqualTo("mine")
        assertThat(File(series, "cover.jpg").exists()).isFalse()
    }

    @Test
    fun whileItIsWrittenMihonSeesNothing() {
        export({
            page("png") { it.write(page) }
            val visible = series.list()!!.filter { PageNames.isArchive(it) }
            assertThat(visible).isEmpty()
            assertThat(series.list()!!.toList()).contains("Team Neko_Chapter 1.cbz.new.tmp")
        })
        assertThat(target.isFile).isTrue()
    }

    @Test
    fun aNewVersionReplacesTheOldOne() {
        export(pages(3))
        val r = export(pages(5)) as ExportOutcome.Done
        assertThat(r.replaced).isTrue()
        assertThat(pagesIn(target)).isEqualTo(5)
        assertThat(series.list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    @Test
    fun aFailureOrACancellationKeepsTheOldVersion() {
        export(pages(3))
        val failed =
            export({
                page("png") { it.write(page) }
                page("png") { throw IOException("write failed: ENOSPC (No space left on device)") }
            }) as ExportOutcome.Failed
        assertThat(failed.reason).isEqualTo(ExportFailure.STORAGE_FULL)
        assertThrows(CancellationException::class.java) {
            export({
                page("png") { it.write(page) }
                throw CancellationException("stopped")
            })
        }
        assertThat(pagesIn(target)).isEqualTo(3)
        assertThat(series.list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    @Test
    fun aFailedFirstChapterLeavesNoEmptySeries() {
        val r = export({}) as ExportOutcome.Failed
        assertThat(r.reason).isEqualTo(ExportFailure.NO_PAGES)
        assertThat(series.exists()).isFalse()
    }

    @Test
    fun anAppKilledAtTheWorstMomentLosesNoChapter() {
        export(pages(3))
        // Killed after the old version was moved aside, before the new one got its name.
        assertThat(target.renameTo(File(series, "Team Neko_Chapter 1.cbz.old.tmp"))).isTrue()
        File(series, "Team Neko_Chapter 1.cbz.new.tmp").writeText("half")
        export(pages(2), chapter = chapter.copy(baseName = "Chapter 2"))
        assertThat(pagesIn(target)).isEqualTo(3)
        assertThat(series.list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    /** Passes everything on, except what a test wants to go wrong. */
    private class Trouble(
        private val real: LocalFolder,
        private val refuses: (String, String) -> Boolean = { _, _ -> false },
        private val cut: Boolean = false,
    ) : LocalFolder {
        override fun series(name: String): SeriesFolder = Dir(real.series(name))

        override fun existing(name: String): SeriesFolder? = real.existing(name)?.let { Dir(it) }

        private inner class Dir(
            private val dir: SeriesFolder,
        ) : SeriesFolder by dir {
            override fun rename(
                from: String,
                to: String,
            ): Unit = if (refuses(from, to)) throw IOException("refused") else dir.rename(from, to)

            override fun write(name: String): OutputStream {
                val out = dir.write(name)
                if (!cut || !name.endsWith(".tmp")) return out
                // A card that takes the bytes and loses them.
                return object : OutputStream() {
                    var n = 0

                    override fun write(b: Int) {
                        if (n++ < 200) out.write(b)
                    }

                    override fun close() = out.close()
                }
            }
        }
    }

    @Test
    fun theOldVersionComesBackWhenTheNewOneCantGetItsName() {
        export(pages(3))
        val r = export(pages(5), Trouble(FileLocalFolder(tmp.root), refuses = { from, _ -> from.endsWith(".new.tmp") }))
        assertThat(r).isInstanceOf(ExportOutcome.Failed::class.java)
        assertThat(pagesIn(target)).isEqualTo(3)
        assertThat(series.list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    @Test
    fun aDamagedArchiveNeverReplacesAnything() {
        export(pages(3))
        assertThat(export(pages(5), Trouble(FileLocalFolder(tmp.root), cut = true))).isInstanceOf(ExportOutcome.Failed::class.java)
        assertThat(pagesIn(target)).isEqualTo(3)
    }

    @Test
    fun namesCantLeaveTheLocalFolder() {
        val folder = FileLocalFolder(tmp.root)
        for (name in listOf("../downloads", "a/b", "a\\b", "..", "", "x\u0000y")) {
            assertThrows(IOException::class.java) { folder.series(name) }
            assertThrows(IOException::class.java) { folder.series("ok").write(name) }
        }
        assertThat(File(tmp.root, "downloads").exists()).isFalse()
        assertThat(export(pages(1), chapter = chapter.copy(baseName = "../../x"))).isInstanceOf(ExportOutcome.Failed::class.java)
    }

    @Test
    fun aVeryLongChapterNameStillWorks() {
        val long = "話".repeat(80)
        val r = export(pages(2), chapter = chapter.copy(baseName = long)) as ExportOutcome.Done
        assertThat(r.fileName).isEqualTo("$long.cbz")
        assertThat((export(pages(3), chapter = chapter.copy(baseName = long)) as ExportOutcome.Done).replaced).isTrue()
        // Killed in the middle: another chapter leaves the moved file alone, the chapter itself gets it back.
        val file = File(series, "$long.cbz")
        assertThat(file.renameTo(File(series, "%08x.old.tmp".format("$long.cbz".hashCode())))).isTrue()
        export(pages(1))
        assertThat(series.list()!!.any { it.endsWith(".old.tmp") }).isTrue()
        export({}, chapter = chapter.copy(baseName = long))
        assertThat(pagesIn(file)).isEqualTo(3)
        assertThat(series.list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    @Test
    fun pagesStreamThroughWithoutBeingKept() {
        // 60 pages of 8 MB in a test process that could not hold them: 480 MB.
        val chunk = ByteArray(1024 * 1024) { (it * 31).toByte() }
        val before = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        var most = 0L
        val r =
            export({
                repeat(60) {
                    page("jpg") { out -> repeat(8) { out.write(chunk) } }
                    if (it % 20 == 19) {
                        System.gc()
                        most = maxOf(most, Runtime.getRuntime().let { rt -> rt.totalMemory() - rt.freeMemory() } - before)
                    }
                }
            }) as ExportOutcome.Done
        assertThat(r.bytes).isGreaterThan(480L * 1024 * 1024)
        assertThat(most).isLessThan(24L * 1024 * 1024)
    }

    @Test
    fun comicInfoIsEscapedAndReadBack() {
        val nasty = ComicInfo(title = "A < B & \"C\" > 'D' 😀", series = "S]]>", summary = "Line 1\nLine 2 \u0001\uFFFE</Summary><Series>x", number = "12.5")
        val xml = ComicInfoWriter.write(nasty)
        val back = ComicInfoParser.parse(xml)!!
        assertThat(back.title).isEqualTo(nasty.title)
        assertThat(back.series).isEqualTo("S]]>")
        assertThat(back.summary).isEqualTo("Line 1\nLine 2 </Summary><Series>x")
        // Also for a real XML parser, as Mihon uses one.
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.inputStream())
        assertThat(doc.documentElement.childNodes.length).isAtLeast(4)
        assertThat(doc.getElementsByTagName("Series").length).isEqualTo(1)
    }
}
