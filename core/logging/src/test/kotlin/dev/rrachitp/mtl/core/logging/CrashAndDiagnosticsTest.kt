package dev.rrachitp.mtl.core.logging

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.common.Clock
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.zip.ZipFile

class CrashAndDiagnosticsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "AIza" + "SyAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

    @Test
    fun crashFileIsRedactedAndPruned() {
        val dir = tmp.newFolder()
        var t = Instant.parse("2026-12-20T00:00:00Z")
        val reporter =
            CrashReporter(dir, Redactor(), mapOf("version" to "0.0.1"), clock = { t }, maxCrashFiles = 3)
        repeat(5) {
            t = t.plusSeconds(1)
            reporter.record(Thread.currentThread(), RuntimeException("bad key $key"))
        }
        val crashes = reporter.pendingCrashes()
        assertThat(crashes).hasSize(3)
        val text = crashes.first().readText()
        assertThat(text).contains("version: 0.0.1")
        assertThat(text).contains("RuntimeException")
        assertThat(text).doesNotContain(key)
        reporter.clear()
        assertThat(reporter.pendingCrashes()).isEmpty()
    }

    @Test
    fun sameTimestampGetsUniqueNames() {
        val dir = tmp.newFolder()
        val fixed = Clock { Instant.parse("2026-12-20T00:00:00Z") }
        val reporter = CrashReporter(dir, Redactor(), emptyMap(), clock = fixed)
        reporter.record(Thread.currentThread(), RuntimeException("1"))
        reporter.record(Thread.currentThread(), RuntimeException("2"))
        assertThat(reporter.pendingCrashes()).hasSize(2)
    }

    @Test
    fun diagnosticsZipContainsEverythingRedacted() {
        val dir = tmp.newFolder()
        val log = dir.resolve("app-0.log").apply { writeText("old line with $key\nok line\n") }
        val crash = dir.resolve("crash-1.txt").apply { writeText("crash at /storage/emulated/0/x\n") }
        val out = tmp.root.resolve("out/diag.zip")
        DiagnosticsExporter(Redactor()).export(out, mapOf("device" to "test", "token" to "t=1"), listOf(log), listOf(crash))
        ZipFile(out).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertThat(names).containsExactly("info.txt", "logs/app-0.log", "crashes/crash-1.txt")
            val all = names.joinToString("\n") { zip.getInputStream(zip.getEntry(it)).readBytes().decodeToString() }
            assertThat(all).doesNotContain(key)
            assertThat(all).contains("<storage>/x")
            assertThat(all).contains("ok line")
        }
    }
}
