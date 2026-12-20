package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.storage.mihon.ChapterKey
import dev.rrachitp.mtl.core.storage.mihon.MihonScanner
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * M03 AC: a 500-chapter fake library scans within budget. The CI budget is generous (shared runners vary a lot);
 * the phone's real number is measured by LibraryDeviceTest and recorded in the WORKLOG.
 */
class LibraryScanBudgetTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun fiveHundredChaptersScanWithinBudget() = runTest {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"), FakeMihonLibrary.BUDGET_500)
        val scanner = MihonScanner(FileDocTree(root))
        scanner.scan() // warm-up (class loading, JIT), as the app's process is warm when it rescans
        val t0 = System.nanoTime()
        val full = scanner.scan()
        val fullMs = (System.nanoTime() - t0) / 1_000_000
        val cache = full.series.flatMap { s -> s.chapters.map { ChapterKey(s.sourceDir, s.seriesDir, it.entryName) to it } }.toMap()
        val t1 = System.nanoTime()
        val rescan = scanner.scan(cache)
        val rescanMs = (System.nanoTime() - t1) / 1_000_000
        println("LibraryScanBudget: full=${fullMs}ms rescan=${rescanMs}ms chapters=${full.stats.chapters} pages=${full.stats.pages}")

        assertThat(full.stats.chapters).isEqualTo(500)
        assertThat(full.stats.pages).isEqualTo(4000)
        assertThat(rescan.stats.chaptersRead).isEqualTo(0)
        assertThat(fullMs).isLessThan(FULL_BUDGET_MS)
        assertThat(rescanMs).isLessThan(RESCAN_BUDGET_MS)
    }

    companion object {
        const val FULL_BUDGET_MS = 10_000L
        const val RESCAN_BUDGET_MS = 3_000L
    }
}
