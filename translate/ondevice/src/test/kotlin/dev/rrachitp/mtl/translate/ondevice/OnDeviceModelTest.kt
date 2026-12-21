package dev.rrachitp.mtl.translate.ondevice

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.session.Accelerator.CPU
import dev.rrachitp.mtl.ml.runtime.session.Accelerator.GPU
import dev.rrachitp.mtl.ml.runtime.session.Accelerator.NPU
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import java.util.concurrent.CountDownLatch

/** M08.backend, M08.memory, M08.unload: one model at a time, backends in order, nothing loaded without memory for it. */
class OnDeviceModelTest {
    private val store = MemoryPreferences()
    private val settings = OnDeviceSettings(store)
    private val engine = FakeLlm()
    private val budget = FakeBudget()
    private val present = mutableSetOf("a")
    private var list = listOf(llm("a"), llm("b"))
    private val prompt = ModelPrompt("i", "{}", JsonObject(emptyMap()))

    private fun model(e: LlmEngine = engine) = OnDeviceModel({ list }, { id -> installed(id).takeIf { id in present } }, budget, e, settings)

    private fun OnDeviceModel.ask() = runBlocking { generate(prompt) }

    private fun Generation.reason() = (this as Generation.Failed).failure.reason

    @Test
    fun theModelIsLoadedOnceForAJobAndClosedAfterIt() = runBlocking {
        val m = model()
        assertThat(m.loaded.value).isNull()
        repeat(3) { assertThat(m.ask()).isInstanceOf(Generation.Text::class.java) }
        assertThat(engine.opened).containsExactly(GPU)
        assertThat(m.loaded.value?.backend).isEqualTo(GPU)
        assertThat(m.lastRun.value?.answer?.tokensPerSecond).isEqualTo(50.0)
        m.release()
        m.release()
        assertThat(engine.open).isEqualTo(0)
        assertThat(m.loaded.value).isNull()
        assertThat(m.ask()).isInstanceOf(Generation.Text::class.java)
        assertThat(engine.opened).hasSize(2)
    }

    @Test
    fun backendsAreTriedInOrderAndAFailureIsRemembered() = runBlocking {
        list = listOf(llm("a", listOf(GPU, NPU, CPU)))
        engine.failsToLoad = setOf(GPU, NPU)
        val m = model()
        m.ask()
        assertThat(engine.opened).containsExactly(GPU, NPU, CPU).inOrder()
        assertThat(m.loaded.value?.backend).isEqualTo(CPU)
        assertThat(m.loaded.value?.fallbacks).hasSize(2)
        m.release()
        engine.opened.clear()
        model().ask()
        assertThat(engine.opened).containsExactly(CPU)
        // A new version of the library may have fixed it.
        engine.version = "2"
        engine.opened.clear()
        model().ask()
        assertThat(engine.opened).containsExactly(GPU, NPU, CPU).inOrder()
    }

    /** Some drivers load the model and fail at the first word. */
    @Test
    fun aBackendThatLoadsButCannotAnswerIsReplacedToo() {
        engine.failsToAnswer = setOf(GPU)
        val m = model()
        assertThat(m.ask()).isInstanceOf(Generation.Text::class.java)
        assertThat(engine.opened).containsExactly(GPU, CPU).inOrder()
        assertThat(engine.mostOpen).isEqualTo(1)
        assertThat(m.loaded.value?.fallbacks?.single()).contains("OpenCL")
    }

    @Test
    fun aFailureAfterAGoodAnswerIsNotTheBackendsFault() {
        val m = model()
        m.ask()
        engine.failsToAnswer = setOf(GPU)
        assertThat(m.ask().reason()).isEqualTo(Reason.INTERNAL)
        assertThat(engine.open).isEqualTo(0)
        engine.failsToAnswer = emptySet()
        m.ask()
        assertThat(engine.opened).containsExactly(GPU, GPU)
    }

    /** The driver took the app down: the note written before the attempt is still there at the next start. */
    @Test
    fun aBackendThatKilledTheAppIsLeftOut() {
        class Killed : Error()
        val deadly =
            object : LlmEngine by engine {
                override fun open(
                    model: java.io.File,
                    backend: dev.rrachitp.mtl.ml.runtime.session.Accelerator,
                    contextTokens: Int,
                    cacheName: String,
                ): LlmSession = if (backend == GPU) throw Killed() else engine.open(model, backend, contextTokens, cacheName)
            }
        try {
            model(deadly).ask()
            error("the app should have died")
        } catch (_: Killed) {
            // The process is gone; the next one starts with the same settings.
        }
        val next = model(deadly)
        assertThat(next.ask()).isInstanceOf(Generation.Text::class.java)
        assertThat(next.loaded.value?.backend).isEqualTo(CPU)
        runBlocking { settings.forgetFailures() }
        assertThat(runBlocking { settings.failedBefore("a/1/GPU/1") }).isFalse()
    }

    @Test
    fun whenNoBackendWorksTheReasonIsGiven() {
        engine.failsToLoad = setOf(GPU, CPU)
        val f = (model().ask() as Generation.Failed).failure
        assertThat(f.reason).isEqualTo(Reason.MODEL_FAILED)
        assertThat(f.detail).contains("no driver")
        assertThat(model().ask().reason()).isEqualTo(Reason.MODEL_FAILED)
        assertThat(engine.opened).hasSize(2)
    }

    @Test
    fun nothingIsLoadedWithoutEnoughMemory() {
        budget.availableMb = 1_500
        val m = model()
        val f = (m.ask() as Generation.Failed).failure
        assertThat(f.reason).isEqualTo(Reason.NOT_ENOUGH_MEMORY)
        assertThat(engine.opened).isEmpty()
        budget.availableMb = 6_000
        assertThat(m.ask()).isInstanceOf(Generation.Text::class.java)
        // Loaded already, so the memory it uses itself must not count against it.
        budget.availableMb = 500
        assertThat(m.ask()).isInstanceOf(Generation.Text::class.java)
    }

    @Test
    fun theUsersChoices() = runBlocking {
        val m = model()
        present.clear()
        assertThat(m.ask().reason()).isEqualTo(Reason.NO_DEVICE_MODEL)
        present += listOf("a", "b")
        settings.choose("b")
        assertThat((m.ask() as Generation.Text).model).isEqualTo("Name of b")
        settings.choose("a")
        assertThat((m.ask() as Generation.Text).model).isEqualTo("Name of a")
        settings.setCpuOnly(true)
        m.ask()
        assertThat(m.loaded.value?.backend).isEqualTo(CPU)
        assertThat(engine.mostOpen).isEqualTo(1)
        // The chosen model was deleted.
        settings.choose("b")
        present -= "b"
        assertThat(m.inUse()?.id).isEqualTo("a")
    }

    @Test(timeout = 20_000)
    fun cancellingStopsTheModelAndReleaseWaitsForIt() = runBlocking<Unit> {
        engine.blocked = CountDownLatch(1)
        val m = model()
        val job = launch(Dispatchers.IO) { m.generate(prompt) }
        engine.running.await()
        m.releaseIfIdle()
        assertThat(engine.open).isEqualTo(1)
        job.cancel()
        m.release()
        assertThat(engine.cancelled).isAtLeast(1)
        assertThat(engine.open).isEqualTo(0)
        job.join()
        assertThat(job.isCancelled).isTrue()
        // A stopped answer says nothing about the backend.
        engine.blocked = null
        m.ask()
        assertThat(m.loaded.value?.backend).isEqualTo(GPU)
    }

    @Test
    fun requestsAtTheSameTimeShareOneModel() = runBlocking {
        val m = model()
        List(8) { async(Dispatchers.IO) { m.generate(prompt) } }.awaitAll().forEach { assertThat(it).isInstanceOf(Generation.Text::class.java) }
        assertThat(engine.mostOpen).isEqualTo(1)
        assertThat(engine.opened).hasSize(1)
        m.releaseIfIdle()
        assertThat(engine.open).isEqualTo(0)
    }

    @Test
    fun theStorageCheckLoadsAndCloses() = runBlocking {
        val m = model()
        val spec: ModelSpec = list.first()
        m.ask()
        engine.failsToLoad = setOf(GPU)
        val r = m.check(spec, installed("a")) as CheckResult.Loaded
        assertThat(r.accelerator).isEqualTo(CPU)
        assertThat(r.fallbacks.single()).startsWith("GPU:")
        assertThat(engine.open).isEqualTo(0)
        assertThat(engine.mostOpen).isEqualTo(1)
        budget.availableMb = 400
        assertThat((m.check(spec, installed("a")) as CheckResult.Refused).refusal).isInstanceOf(LoadRefusal.NotEnoughFree::class.java)
    }
}
