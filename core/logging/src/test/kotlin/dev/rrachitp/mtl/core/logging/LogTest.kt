package dev.rrachitp.mtl.core.logging

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.common.Clock
import org.junit.After
import org.junit.Test
import java.time.Instant

class LogTest {
    private val ring = RingBufferSink(10)
    private val fixed = Clock { Instant.parse("2026-12-20T00:00:00Z") }

    @After
    fun tearDown() = Log.reset()

    @Test
    fun noopBeforeInstall() {
        Log.i("T", "hello")
        assertThat(ring.snapshot()).isEmpty()
    }

    @Test
    fun filtersByLevelAndRedacts() {
        Log.install(Log.LogConfig(minLevel = LogLevel.INFO, sinks = listOf(ring), clock = fixed))
        Log.d("T", "debug hidden")
        Log.i("T", "key=abc123", jobId = "job-1")
        Log.e("T", "boom", IllegalStateException("token=zzz"))
        val entries = ring.snapshot()
        assertThat(entries).hasSize(2)
        assertThat(entries[0].message).isEqualTo("key=${Redactor.SECRET}")
        assertThat(entries[0].jobId).isEqualTo("job-1")
        assertThat(entries[1].throwable).contains("token=${Redactor.SECRET}")
        assertThat(entries[1].throwable).doesNotContain("zzz")
    }

    @Test
    fun lazyMessageNotBuiltWhenDisabled() {
        Log.install(Log.LogConfig(minLevel = LogLevel.WARN, sinks = listOf(ring)))
        var built = false
        Log.d("T") {
            built = true
            "x"
        }
        assertThat(built).isFalse()
    }

    @Test
    fun brokenSinkDoesNotThrow() {
        val broken =
            object : LogSink {
                override fun write(entry: LogEntry) = error("disk full")
            }
        Log.install(Log.LogConfig(sinks = listOf(broken, ring)))
        Log.i("T", "still logged")
        assertThat(ring.snapshot().single().message).isEqualTo("still logged")
    }

    @Test
    fun formatIsStable() {
        val e =
            LogEntry(
                time = Instant.parse("2026-12-20T01:02:03.004Z"),
                level = LogLevel.WARN,
                tag = "Pipe",
                message = "slow page",
                throwable = "java.lang.X\n\tat a.b",
                jobId = "j9",
                thread = "main",
            )
        assertThat(e.format()).isEqualTo("2026-12-20T01:02:03.004Z W/Pipe [job=j9] [main] slow page\n    java.lang.X\n    \tat a.b")
    }

    @Test
    fun ringBufferKeepsNewest() {
        val r = RingBufferSink(3)
        (1..5).forEach { r.write(LogEntry(Instant.EPOCH, LogLevel.INFO, "T", "m$it")) }
        assertThat(r.snapshot().map { it.message }).containsExactly("m3", "m4", "m5").inOrder()
    }
}
