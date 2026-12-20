package dev.rrachitp.mtl

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.rrachitp.mtl.core.storage.mihon.ChapterKey
import dev.rrachitp.mtl.core.storage.mihon.ChapterKind
import dev.rrachitp.mtl.core.storage.mihon.MihonScanner
import dev.rrachitp.mtl.core.storage.tree.SafDocTree
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M03.device.mihon-real: scans the user's real Mihon folder through SAF, read-only (SafDocTree can't write). Skipped
 * (assumption) until the user has picked the folder in the app; the checker then asks them to. The counts go to
 * checker/M03-mihon.json, and the checker compares them with its own adb listing and checks nothing changed.
 */
@RunWith(AndroidJUnit4::class)
class MihonFolderDeviceTest {
    @Test
    fun scanRealMihonFolderReadOnly() = runBlocking {
        val uri = DeviceTestSupport.librarySettings().folder.first().treeUri
        assumeTrue("no Mihon folder picked in the app yet", uri != null && uri.startsWith("content://") && DeviceTestSupport.folders().hasAccess(uri))
        val tree = SafDocTree(InstrumentationRegistry.getInstrumentation().targetContext.contentResolver, Uri.parse(uri))
        val scanner = MihonScanner(tree)
        val t0 = System.nanoTime()
        val full = scanner.scan()
        val fullMs = (System.nanoTime() - t0) / 1_000_000
        val cache = full.series.flatMap { s -> s.chapters.map { ChapterKey(s.sourceDir, s.seriesDir, it.entryName) to it } }.toMap()
        val t1 = System.nanoTime()
        val rescan = scanner.scan(cache)
        val rescanMs = (System.nanoTime() - t1) / 1_000_000
        val chapters = full.series.flatMap { it.chapters }
        val reasons = chapters.mapNotNull { it.rejection }.groupingBy { it }.eachCount().entries.joinToString(",") { "\"${esc(it.key)}\":${it.value}" }
        val treeId = DocumentsContract.getTreeDocumentId(Uri.parse(uri))
        DeviceTestSupport.saveCheckerJson(
            "M03-mihon.json",
            """{"treeDocId":"${esc(treeId)}","kind":"${full.folder.kind}","sources":${full.stats.sources},"series":${full.stats.series},""" +
                """"chapters":${full.stats.chapters},"cbz":${chapters.count { it.kind == ChapterKind.CBZ }},"folders":${chapters.count { it.kind == ChapterKind.FOLDER }},""" +
                """"pages":${full.stats.pages},"rejected":${full.stats.rejected},"rejectedReasons":{$reasons},"localSeries":${full.local.size},""" +
                """"fullMs":$fullMs,"rescanMs":$rescanMs,"rescanRead":${rescan.stats.chaptersRead}}""",
        )
        org.junit.Assert.assertTrue("picked folder is not Mihon's folder: ${full.folder.kind}", full.folder.isUsable)
        org.junit.Assert.assertEquals("rescan should reuse every chapter", 0, rescan.stats.chaptersRead)
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
