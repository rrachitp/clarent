package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MaliciousZips
import dev.rrachitp.mtl.core.fixtures.RawZip
import dev.rrachitp.mtl.core.fixtures.TinyImages
import dev.rrachitp.mtl.core.storage.image.ImageRejectedException
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.zip.ByteArraySource
import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.SafeZip
import dev.rrachitp.mtl.core.storage.zip.ZipLimits
import dev.rrachitp.mtl.core.storage.zip.ZipRejectReason
import dev.rrachitp.mtl.core.storage.zip.ZipRejectedException
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.management.ManagementFactory
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** M03.zip.*: the safe CBZ reader reads real archives and refuses every hostile fixture. */
class SafeZipTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun readsStoredAndDeflatedEntriesWrittenByJavaZip() {
        val a = Random(1).nextBytes(50_000)
        val b = "hello ".repeat(1000).toByteArray()
        val file = tmp.newFile("ok.cbz")
        ZipOutputStream(file.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("001.jpg"))
            z.write(a)
            z.closeEntry()
            z.putNextEntry(ZipEntry("sub/ComicInfo.xml"))
            z.write(b)
            z.closeEntry()
        }
        SafeZip.open(FileChannelSource.open(file)).use { zip ->
            assertThat(zip.entries.map { it.name }).containsExactly("001.jpg", "sub/ComicInfo.xml").inOrder()
            assertThat(zip.open(zip.entry("001.jpg")!!).use { it.readBytes() }).isEqualTo(a)
            assertThat(zip.readBytes(zip.entry("sub/ComicInfo.xml")!!, 10_000)).isEqualTo(b)
        }
    }

    @Test
    fun everyMaliciousFixtureIsRefusedInItsPhase() {
        val outcomes = MaliciousZips.cases.map { "${it.id}=${refusal(it)}" }
        assertThat(outcomes).containsExactlyElementsIn(MaliciousZips.cases.map { "${it.id}=${it.phase}:${it.reason}" }).inOrder()
    }

    @Test
    fun totalSizeLimitAppliesAcrossEntries() {
        val bytes = RawZip().apply { repeat(5) { add("%02d.png".format(it), ByteArray(300)) } }.build()
        val e = assertThrows(ZipRejectedException::class.java) { SafeZip.open(ByteArraySource(bytes), ZipLimits(maxTotalBytes = 1_000)) }
        assertThat(e.reason).isEqualTo(ZipRejectReason.TOTAL_TOO_LARGE)
    }

    @Test
    fun aFakeEndRecordInsideTheCommentAreaIsNotUsed() {
        // Random bytes that happen to contain the end-record signature must not be taken for the real one.
        val junk = byteArrayOf(0x50, 0x4b, 0x05, 0x06) + ByteArray(30)
        val e = assertThrows(ZipRejectedException::class.java) { SafeZip.open(ByteArraySource(junk)) }
        assertThat(e.reason).isAnyOf(ZipRejectReason.NOT_A_ZIP, ZipRejectReason.CORRUPT)
    }

    @Test
    fun aRefusedArchiveClosesItsSource() {
        var closed = false
        val source =
            object : dev.rrachitp.mtl.core.storage.zip.RandomAccessSource by ByteArraySource(ByteArray(100)) {
                override fun close() {
                    closed = true
                }
            }
        assertThrows(ZipRejectedException::class.java) { SafeZip.open(source) }
        assertThat(closed).isTrue()
    }

    /**
     * Streaming: reading every page of a 48 MB chapter allocates only buffers, never the chapter (or even one page) at
     * once. Measured with the JVM's per-thread allocation counter.
     */
    @Test
    fun readingAWholeChapterStreamsInsteadOfLoadingIt() {
        val file = tmp.newFile("big.cbz")
        val pageBytes = 4 * 1024 * 1024
        val chunk = Random(7).nextBytes(64 * 1024)
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            repeat(12) { p ->
                z.putNextEntry(ZipEntry("%03d.png".format(p)))
                repeat(pageBytes / chunk.size) { z.write(chunk) }
                z.closeEntry()
            }
        }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val thread = Thread.currentThread().id
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        val before = bean.getThreadAllocatedBytes(thread)
        SafeZip.open(FileChannelSource.open(file)).use { zip ->
            for (e in zip.entries) {
                zip.open(e).use { s ->
                    while (true) {
                        val n = s.read(buffer)
                        if (n < 0) break
                        total += n
                    }
                }
            }
        }
        val allocated = bean.getThreadAllocatedBytes(thread) - before
        assertThat(total).isEqualTo(12L * pageBytes)
        assertThat(allocated).isLessThan(8L * 1024 * 1024)
    }

    @Test
    fun chapterArchiveChecksEachPageHeaderBeforeOpeningIt() {
        val dir = tmp.newFolder("series")
        val bytes = RawZip().add("002.png", TinyImages.png(3, 5)).add("010.png", TinyImages.pngHeaderOnly(100_000, 10)).add("001.png", TinyImages.png(2, 2)).build()
        java.io.File(dir, "c.cbz").writeBytes(bytes)
        val tree = FileDocTree(dir)
        val node = tree.children(tree.root).single()
        ChapterArchive.openCbz(tree, node).use { a ->
            assertThat(a.pages.map { it.name }).containsExactly("001.png", "002.png", "010.png").inOrder()
            assertThat(a.probe(a.pages[1]).width).isEqualTo(3)
            a.open(a.pages[0]).use { assertThat(it.readBytes()).isNotEmpty() }
            assertThrows(ImageRejectedException::class.java) { a.open(a.pages[2]) }
        }
    }

    /** "PHASE:REASON" of the first refusal: open (central directory), read (entry bytes), page (header check). */
    private fun refusal(case: MaliciousZips.Case): String {
        val bytes = case.bytes()
        val zip =
            try {
                SafeZip.open(ByteArraySource(bytes))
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
        val dir = tmp.newFolder(case.id)
        java.io.File(dir, "c.cbz").writeBytes(bytes)
        val tree = FileDocTree(dir)
        ChapterArchive.openCbz(tree, tree.children(tree.root).single()).use { a ->
            try {
                for (p in a.pages) a.probe(p)
            } catch (e: ImageRejectedException) {
                return "PAGE:${e.reason}"
            }
        }
        return "accepted"
    }
}
