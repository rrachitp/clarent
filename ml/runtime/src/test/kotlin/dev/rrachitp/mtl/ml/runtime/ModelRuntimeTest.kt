package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.InferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** M04.runtime: accelerator fallback, one owner per session, load/unload bookkeeping (real ONNX Runtime: device tests). */
class ModelRuntimeTest {
    private val bytes = ByteArray(10)
    private val s = spec(bytes)
    private val installed = InstalledModel(s.id, s.version, s.sha256, s.sizeBytes, File("model.onnx"), 0)

    private class FakeEngine(
        val failing: Set<Accelerator> = emptySet(),
        val runLatch: CountDownLatch? = null,
    ) : InferenceEngine {
        var opened = 0
        var closed = 0
        val tried = mutableListOf<Accelerator>()
        val usedThreads = mutableListOf<Int>()
        override val version = "fake"

        override fun open(
            file: File,
            accelerator: Accelerator,
            threads: Int,
        ): EngineSession {
            tried += accelerator
            usedThreads += threads
            if (accelerator in failing) throw EngineException("${accelerator.name}: unsupported op")
            opened++
            return object : EngineSession {
                override val inputNames = setOf("x")
                override val outputNames = setOf("y")

                override fun runFloat(
                    input: String,
                    shape: LongArray,
                    data: FloatArray,
                ): FloatArray {
                    runLatch?.await(5, TimeUnit.SECONDS)
                    return data.map { it * 2 }.toFloatArray()
                }

                override fun close() {
                    closed++
                }
            }
        }
    }

    private class FixedBudget(
        val availMb: Long,
    ) : MemoryBudget {
        override fun snapshot() = MemorySnapshot(11_000L shl 20, availMb shl 20, 500L shl 20, false)
    }

    private val roomy = FixedBudget(6000)

    @Test
    fun usesXnnpackFirst() {
        val engine = FakeEngine()
        val r = ModelRuntime(engine, roomy).open(s, installed) as OpenResult.Opened
        r.session.use { assertThat(it.accelerator).isEqualTo(Accelerator.XNNPACK) }
        assertThat(engine.tried).containsExactly(Accelerator.XNNPACK)
    }

    @Test
    fun fallsBackToCpuWhenXnnpackFails() {
        val engine = FakeEngine(failing = setOf(Accelerator.XNNPACK))
        val r = ModelRuntime(engine, roomy).open(s, installed) as OpenResult.Opened
        r.session.use {
            assertThat(it.accelerator).isEqualTo(Accelerator.CPU)
            assertThat(it.fallbacks.single()).contains("XNNPACK")
            assertThat(it.runFloat("x", longArrayOf(1, 2), floatArrayOf(1f, 2f))).isEqualTo(floatArrayOf(2f, 4f))
        }
    }

    @Test
    fun cpuOnlyPreferenceSkipsXnnpack() {
        val engine = FakeEngine()
        (ModelRuntime(engine, roomy).open(s, installed, AcceleratorPreference.CPU_ONLY) as OpenResult.Opened).session.close()
        assertThat(engine.tried).containsExactly(Accelerator.CPU)
    }

    /** M11.fix.inpaint-threads: the number measured to be best for a model, but never every processor of a small phone. */
    @Test
    fun aModelCanAskForItsNumberOfThreads() {
        val engine = FakeEngine()

        fun open(
            cores: Int,
            wish: Int?,
            forced: Int? = null,
        ) = (ModelRuntime(engine, roomy, threads = 4, cores = cores).open(s.copy(threads = wish), installed, threads = forced) as OpenResult.Opened).session.close()
        open(8, 6)
        open(4, 6)
        open(8, null)
        open(8, 6, forced = 2)
        assertThat(engine.usedThreads).containsExactly(6, 2, 4, 2).inOrder()
    }

    @Test
    fun aModelNoAcceleratorCanLoadFailsCleanly() {
        val engine = FakeEngine(failing = Accelerator.entries.toSet())
        val runtime = ModelRuntime(engine, roomy)
        val r = runtime.open(s, installed) as OpenResult.Failed
        assertThat(r.errors).hasSize(2)
        assertThat(runtime.openSessions.value).isEmpty()
    }

    @Test
    fun budgetRefusalLoadsNothing() {
        val engine = FakeEngine()
        val runtime = ModelRuntime(engine, FixedBudget(availMb = 520))
        val r = runtime.open(s.copy(memoryMb = 200), installed) as OpenResult.Refused
        assertThat(r.refusal).isEqualTo(LoadRefusal.NotEnoughFree(neededMb = 264, freeMb = 20))
        assertThat(engine.tried).isEmpty()
    }

    @Test
    fun everyOpenIsTrackedUntilItsOwnerClosesIt() {
        val engine = FakeEngine()
        val runtime = ModelRuntime(engine, roomy)
        val a = (runtime.open(s, installed) as OpenResult.Opened).session
        val b = (runtime.open(s, installed) as OpenResult.Opened).session
        assertThat(runtime.openSessions.value.map { it.handle }).containsExactly(a.info.handle, b.info.handle)
        a.close()
        assertThat(runtime.openSessions.value.map { it.handle }).containsExactly(b.info.handle)
        b.close()
        assertThat(runtime.openSessions.value).isEmpty()
    }

    @Test
    fun closeIsIdempotentAndAClosedSessionCannotRun() {
        val engine = FakeEngine()
        val session = (ModelRuntime(engine, roomy).open(s, installed) as OpenResult.Opened).session
        session.close()
        session.close()
        assertThat(engine.closed).isEqualTo(1)
        assertThat(session.isClosed).isTrue()
        assertThrows(IllegalStateException::class.java) { session.runFloat("x", longArrayOf(1, 1), floatArrayOf(1f)) }
    }

    @Test
    fun closeWaitsForARunningInference() {
        val latch = CountDownLatch(1)
        val engine = FakeEngine(runLatch = latch)
        val session = (ModelRuntime(engine, roomy).open(s, installed) as OpenResult.Opened).session
        val runner = thread { session.runFloat("x", longArrayOf(1, 1), floatArrayOf(1f)) }
        Thread.sleep(100)
        val closer = thread { session.close() }
        Thread.sleep(100)
        assertThat(engine.closed).isEqualTo(0)
        latch.countDown()
        runner.join(5_000)
        closer.join(5_000)
        assertThat(engine.closed).isEqualTo(1)
    }

    /** The JVM half of the AC "loading/unloading 20 times leaks nothing" (native memory: ModelRuntimeDeviceTest). */
    @Test
    fun twentyLoadsAndUnloadsLeaveNothingOpen() {
        val engine = FakeEngine()
        val runtime = ModelRuntime(engine, roomy)
        repeat(20) { (runtime.open(s, installed) as OpenResult.Opened).session.use { it.runFloat("x", longArrayOf(1, 1), floatArrayOf(1f)) } }
        assertThat(engine.opened).isEqualTo(20)
        assertThat(engine.closed).isEqualTo(20)
        assertThat(runtime.openSessions.value).isEmpty()
    }
}
