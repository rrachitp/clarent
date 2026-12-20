package dev.rrachitp.mtl.core.logging

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class RotatingFileSinkTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun entry(i: Int) = LogEntry(Instant.EPOCH, LogLevel.INFO, "T", "line-$i " + "x".repeat(80), thread = "t")

    @Test
    fun writesAndAppendsAcrossInstances() {
        val dir = tmp.newFolder()
        RotatingFileSink(dir, "app").apply {
            write(entry(1))
            close()
        }
        RotatingFileSink(dir, "app").apply {
            write(entry(2))
            close()
        }
        val text = dir.resolve("app-0.log").readText()
        assertThat(text).contains("line-1")
        assertThat(text).contains("line-2")
    }

    @Test
    fun rotatesAndBoundsDiskUse() {
        val dir = tmp.newFolder()
        val sink = RotatingFileSink(dir, "app", maxFileBytes = 2_048, maxFiles = 3)
        repeat(500) { sink.write(entry(it)) }
        sink.close()
        val files = sink.files()
        assertThat(files.map { it.name }).containsExactly("app-0.log", "app-1.log", "app-2.log").inOrder()
        files.forEach { assertThat(it.length()).isAtMost(2_048L) }
        assertThat(files[0].readText()).contains("line-499")
        assertThat(dir.listFiles()!!.size).isEqualTo(3)
    }

    @Test
    fun asyncSinkWritesOffThreadAndFlushes() {
        val dir = tmp.newFolder()
        val file = RotatingFileSink(dir, "app")
        val async = AsyncSink(file)
        repeat(200) { async.write(entry(it)) }
        assertThat(async.flush(5_000)).isTrue()
        assertThat(dir.resolve("app-0.log").readLines().count { it.contains("line-") }).isEqualTo(200)
        assertThat(async.dropped.get()).isEqualTo(0)
        assertThat(async.isAlive).isTrue()
    }

    @Test
    fun asyncSinkDropsWhenFullInsteadOfGrowing() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val slow =
            object : LogSink {
                override fun write(entry: LogEntry) {
                    gate.await()
                }
            }
        val async = AsyncSink(slow, capacity = 4)
        repeat(50) { async.write(entry(it)) }
        assertThat(async.dropped.get()).isAtLeast(40L)
        gate.countDown()
    }

    @Test
    fun directoryIsResolvedOnFirstWriteNotAtConstruction() {
        // M02.fix.strictmode: the sink is built on the main thread, so it must not touch the disk until it writes.
        var calls = 0
        val sink = RotatingFileSink({
            calls++
            tmp.root
        }, "lazy")
        assertThat(calls).isEqualTo(0)
        sink.write(entry(1))
        sink.write(entry(2))
        sink.flush()
        assertThat(calls).isEqualTo(1)
        assertThat(sink.files()).hasSize(1)
    }

    @Test
    fun crashReporterResolvesItsDirectoryLazily() {
        var calls = 0
        val reporter = CrashReporter({
            calls++
            tmp.root.resolve("crashes")
        }, Redactor(), emptyMap())
        reporter.install()
        assertThat(calls).isEqualTo(0)
        assertThat(reporter.pendingCrashes()).isEmpty()
        assertThat(calls).isEqualTo(1)
    }
}
