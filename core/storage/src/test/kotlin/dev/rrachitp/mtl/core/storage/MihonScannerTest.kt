package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.MaliciousZips
import dev.rrachitp.mtl.core.storage.mihon.ChapterKey
import dev.rrachitp.mtl.core.storage.mihon.ChapterKind
import dev.rrachitp.mtl.core.storage.mihon.ChapterNumbers
import dev.rrachitp.mtl.core.storage.mihon.FolderKind
import dev.rrachitp.mtl.core.storage.mihon.MihonScanner
import dev.rrachitp.mtl.core.storage.mihon.PageNames
import dev.rrachitp.mtl.core.storage.mihon.ScanResult
import dev.rrachitp.mtl.core.storage.mihon.SourceName
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M03.scan.layout + M03.scan.incremental: Mihon's folder layout is understood and rescans reuse unchanged chapters. */
class MihonScannerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun scansMihonLayoutWithCbzAndFolderChapters() = runTest {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val result = MihonScanner(FileDocTree(root)).scan()

        assertThat(result.folder.kind).isEqualTo(FolderKind.MIHON_ROOT)
        assertThat(result.folder.sourceCount).isEqualTo(2)
        assertThat(result.stats.series).isEqualTo(4)
        assertThat(result.stats.chapters).isEqualTo(12) // the *_tmp download in progress is ignored
        assertThat(result.stats.pages).isEqualTo(48)
        assertThat(result.stats.rejected).isEqualTo(0)

        val s = result.series.first { it.sourceDir == "MangaDex (JA)" && it.seriesDir == "Series 00" }
        assertThat(s.sourceName).isEqualTo("MangaDex")
        assertThat(s.lang).isEqualTo("ja")
        assertThat(s.title).isEqualTo("Series 00")
        assertThat(s.chapters.map { it.number }).containsExactly(1.0, 2.0, 3.0).inOrder()
        assertThat(s.chapters.map { it.kind }).containsExactly(ChapterKind.CBZ, ChapterKind.CBZ, ChapterKind.FOLDER).inOrder()
        assertThat(s.chapters[0].title).isEqualTo("Chapter 1")
        assertThat(s.chapters[0].scanlator).isEqualTo(FakeMihonLibrary.SCANLATOR)
        assertThat(s.chapters[2].title).isEqualTo("Chapter 3") // folder chapter: scanlator inferred from its siblings
        assertThat(s.chapters[2].scanlator).isEqualTo(FakeMihonLibrary.SCANLATOR)
        assertThat(s.chapters[0].pages).containsExactly("001.png", "002.png", "003.png", "004.png").inOrder()

        assertThat(result.local.map { it.dirName }).containsExactly("Series 00 [EN]")
        assertThat(result.local.single().chapterNames).containsExactly("${FakeMihonLibrary.SCANLATOR}_Chapter 1")
    }

    @Test
    fun rescanReusesUnchangedChaptersAndRereadsChangedOnes() = runTest {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val scanner = MihonScanner(FileDocTree(root))
        val first = scanner.scan()
        assertThat(first.stats.chaptersRead).isEqualTo(12)

        val second = scanner.scan(previous = first.cache())
        assertThat(second.stats.chaptersRead).isEqualTo(0)
        assertThat(second.stats.chaptersReused).isEqualTo(12)
        assertThat(second.series).isEqualTo(first.series)

        // One chapter re-downloaded with 2 more pages, one deleted, one new: only the changed/new ones are read.
        val dir = File(root, "downloads/MangaDex (JA)/Series 00")
        val changed = File(dir, "${FakeMihonLibrary.SCANLATOR}_Chapter 1.cbz")
        FakeMihonLibrary.writeCbz(changed, "Series 00", 1, 6, dev.rrachitp.mtl.core.fixtures.TinyImages.png(8, 12))
        changed.setLastModified(changed.lastModified() + 5_000)
        File(dir, "${FakeMihonLibrary.SCANLATOR}_Chapter 2.cbz").delete()
        FakeMihonLibrary.writeCbz(File(dir, "${FakeMihonLibrary.SCANLATOR}_Chapter 9.cbz"), "Series 00", 9, 2, dev.rrachitp.mtl.core.fixtures.TinyImages.png(8, 12))

        val third = scanner.scan(previous = second.cache())
        assertThat(third.stats.chaptersRead).isEqualTo(2)
        assertThat(third.stats.chaptersReused).isEqualTo(10)
        val s = third.series.first { it.seriesDir == "Series 00" && it.sourceDir == "MangaDex (JA)" }
        assertThat(s.chapters.map { it.number }).containsExactly(1.0, 3.0, 9.0).inOrder()
        assertThat(s.chapters.first().pageCount).isEqualTo(6)
    }

    @Test
    fun hostileArchivesAreReportedAsRejectedChaptersNotCrashes() = runTest {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val dir = File(root, "downloads/MangaDex (JA)/Series 01")
        MaliciousZips.cases.filter { it.phase == MaliciousZips.Phase.OPEN }.forEachIndexed { i, case ->
            File(dir, "Bad_Chapter ${100 + i}.cbz").writeBytes(case.bytes())
        }
        val result = MihonScanner(FileDocTree(root)).scan()
        val bad = result.series.first { it.seriesDir == "Series 01" && it.sourceDir == "MangaDex (JA)" }.chapters.filter { it.rejection != null }
        assertThat(bad).hasSize(MaliciousZips.cases.count { it.phase == MaliciousZips.Phase.OPEN })
        assertThat(bad.all { it.pages.isEmpty() }).isTrue()
        assertThat(bad.first().rejection).contains("UNSAFE_PATH")
        assertThat(result.stats.rejected).isEqualTo(bad.size)
    }

    @Test
    fun recognisesWrongFolderChoices() {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        assertThat(MihonScanner(FileDocTree(File(root, "downloads"))).inspect().kind).isEqualTo(FolderKind.DOWNLOADS_FOLDER)
        assertThat(MihonScanner(FileDocTree(File(root, "local"))).inspect().kind).isEqualTo(FolderKind.LOCAL_FOLDER)
        assertThat(MihonScanner(FileDocTree(tmp.newFolder("Pictures"))).inspect().kind).isEqualTo(FolderKind.NOT_MIHON)
        // A fresh Mihon folder with no downloads yet is still Mihon's folder.
        val fresh = tmp.newFolder("Fresh").also {
            File(it, "autobackup").mkdirs()
            File(it, "local").mkdirs()
        }
        assertThat(MihonScanner(FileDocTree(fresh)).inspect().kind).isEqualTo(FolderKind.MIHON_ROOT)
    }

    @Test
    fun sourceNamesAndChapterNumbers() {
        assertThat(SourceName.parse("MangaDex (JA)")).isEqualTo(SourceName("MangaDex", "ja"))
        assertThat(SourceName.parse("Bilibili Comics (ZH-HANT)")).isEqualTo(SourceName("Bilibili Comics", "zh-hant"))
        assertThat(SourceName.parse("Local folder")).isEqualTo(SourceName("Local folder", null))

        assertThat(ChapterNumbers.parse("Team_Ch. 12.5 - The Return.cbz")).isEqualTo(12.5)
        assertThat(ChapterNumbers.parse("Vol.3 Chapter 21")).isEqualTo(21.0)
        assertThat(ChapterNumbers.parse("第12話 再会")).isEqualTo(12.0)
        assertThat(ChapterNumbers.parse("第105话")).isEqualTo(105.0)
        assertThat(ChapterNumbers.parse("Episode 7")).isEqualTo(7.0)
        assertThat(ChapterNumbers.parse("Vol.2 Extra 4")).isEqualTo(4.0)
        assertThat(ChapterNumbers.parse("Oneshot")).isEqualTo(-1.0)
        assertThat(ChapterNumbers.parse("anything", comicInfoNumber = "33")).isEqualTo(33.0)
    }

    @Test
    fun naturalPageOrder() {
        val names = listOf("p10.jpg", "p2.jpg", "P1.jpg", "p02b.jpg", "cover.jpg")
        assertThat(names.sortedWith(PageNames.naturalOrder)).containsExactly("cover.jpg", "P1.jpg", "p2.jpg", "p02b.jpg", "p10.jpg").inOrder()
        assertThat(PageNames.isPageEntry("__MACOSX/._001.jpg")).isFalse()
        assertThat(PageNames.isPageEntry("sub/001.webp")).isTrue()
        assertThat(PageNames.isPageEntry("ComicInfo.xml")).isFalse()
    }

    private fun ScanResult.cache(): Map<ChapterKey, dev.rrachitp.mtl.core.storage.mihon.ScannedChapter> = series.flatMap { s -> s.chapters.map { ChapterKey(s.sourceDir, s.seriesDir, it.entryName) to it } }.toMap()
}
