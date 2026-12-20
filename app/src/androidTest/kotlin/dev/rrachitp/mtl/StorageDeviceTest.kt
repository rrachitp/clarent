package dev.rrachitp.mtl

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.data.LibrarySync
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.MaliciousZips
import dev.rrachitp.mtl.core.storage.image.ImageRejectedException
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.ChapterKey
import dev.rrachitp.mtl.core.storage.mihon.MihonScanner
import dev.rrachitp.mtl.core.storage.mihon.ScannedChapter
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.SafeZip
import dev.rrachitp.mtl.core.storage.zip.ZipRejectedException
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream

/** M03 storage on the phone: hostile archives through a real file descriptor, and the 500-chapter speed budget. */
@RunWith(AndroidJUnit4::class)
class StorageDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** M03.device.malicious: the same catalogue as the JVM test, opened the way SAF files are (a file descriptor). */
    @Test
    fun maliciousArchivesAreRefusedOnTheDevice() {
        val dir = File(context.cacheDir, "checker-malicious").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val outcomes =
                MaliciousZips.cases.map { case ->
                    val f = File(dir, "${case.id}.cbz").apply { writeBytes(case.bytes()) }
                    "${case.id}=${refusal(f, dir)}"
                }
            assertThat(outcomes).containsExactlyElementsIn(MaliciousZips.cases.map { "${it.id}=${it.phase}:${it.reason}" }).inOrder()
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * M03.device.scan-500: a 500-chapter fake library (25 series x 20 chapters, 4000 pages) scanned and saved to the
     * database on the phone, then rescanned. Timings go to checker/M03-scan500.json for the response file.
     */
    @Test
    fun fiveHundredChaptersScanWithinBudget() = runBlocking {
        val root = File(context.filesDir, "checker-scan500/Mihon").apply { deleteRecursively() }
        try {
            FakeMihonLibrary.create(root, FakeMihonLibrary.BUDGET_500)
            val scanner = MihonScanner(FileDocTree(root))
            val db = MtlDatabase.build(context, name = null)
            try {
                val sync = LibrarySync(db)
                val t0 = System.nanoTime()
                val full = scanner.scan()
                val t1 = System.nanoTime()
                sync.apply(full)
                val t2 = System.nanoTime()
                val cache: Map<ChapterKey, ScannedChapter> = sync.previous()
                val t3 = System.nanoTime()
                val rescan = scanner.scan(cache)
                sync.apply(rescan)
                val t4 = System.nanoTime()
                val scanMs = (t1 - t0) / 1_000_000
                val syncMs = (t2 - t1) / 1_000_000
                val rescanMs = (t4 - t3) / 1_000_000
                DeviceTestSupport.saveCheckerJson(
                    "M03-scan500.json",
                    """{"chapters":${full.stats.chapters},"pages":${full.stats.pages},"scanMs":$scanMs,"syncMs":$syncMs,"rescanMs":$rescanMs,"rescanRead":${rescan.stats.chaptersRead}}""",
                )
                assertThat(full.stats.chapters).isEqualTo(500)
                assertThat(rescan.stats.chaptersRead).isEqualTo(0)
                // The phone budget; CI emulators are several times slower, so they only get a sanity limit.
                val slack = if (isEmulator()) EMULATOR_FACTOR else 1
                assertThat(scanMs + syncMs).isLessThan(FULL_BUDGET_MS * slack)
                assertThat(rescanMs).isLessThan(RESCAN_BUDGET_MS * slack)
            } finally {
                db.close()
            }
        } finally {
            root.parentFile?.deleteRecursively()
        }
    }

    private fun refusal(
        file: File,
        dir: File,
    ): String {
        val zip =
            try {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                SafeZip.open(FileChannelSource(FileInputStream(pfd.fileDescriptor).channel, pfd))
            } catch (e: ZipRejectedException) {
                return "OPEN:${e.reason}"
            }
        zip.use {
            try {
                for (e in it.entries) it.open(e).use { s -> s.readBytes() }
            } catch (e: ZipRejectedException) {
                return "READ:${e.reason}"
            }
        }
        val tree = FileDocTree(dir)
        val node = tree.children(tree.root).single { it.name == file.name }
        ChapterArchive.openCbz(tree, node).use { a ->
            try {
                for (p in a.pages) a.probe(p)
            } catch (e: ImageRejectedException) {
                return "PAGE:${e.reason}"
            }
        }
        return "accepted"
    }

    private fun isEmulator(): Boolean = android.os.Build.HARDWARE.let { it.contains("ranchu") || it.contains("goldfish") } || android.os.Build.FINGERPRINT.contains("generic")

    companion object {
        const val EMULATOR_FACTOR = 5L

        /** Phone budget for scan + database save of 500 chapters (first measured value goes in the WORKLOG). */
        const val FULL_BUDGET_MS = 6_000L
        const val RESCAN_BUDGET_MS = 1_500L
    }
}
