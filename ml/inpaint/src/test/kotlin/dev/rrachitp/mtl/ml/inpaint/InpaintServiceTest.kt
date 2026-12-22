package dev.rrachitp.mtl.ml.inpaint

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.InferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.ml.runtime.store.ModelDiskUsage
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File

/** M09.service: the setting decides, the model is closed after the page, and a page is cleaned also when the model cannot help. */
class InpaintServiceTest {
    private val gb = 1024L * 1024 * 1024

    private class Budget(
        var free: Long,
    ) : MemoryBudget {
        override fun snapshot() = MemorySnapshot(12L * 1024 * 1024 * 1024, free, 0, false)
    }

    /** Paints white; [fails] throws instead. */
    private class Engine(
        val fails: Boolean = false,
    ) : InferenceEngine {
        override val version = "fake"
        var opened = 0

        override fun open(
            file: File,
            accelerator: Accelerator,
            threads: Int,
        ): EngineSession {
            opened++
            return object : EngineSession {
                override val inputNames = setOf("input")
                override val outputNames = setOf("output")

                override fun runFloat(
                    input: String,
                    shape: LongArray,
                    data: FloatArray,
                ) = data

                override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = if (fails) throw EngineException("op failed") else mapOf("output" to Tensor.Floats(longArrayOf(1, 3, 512, 512), FloatArray(3 * 512 * 512) { 1f }))

                override fun close() = Unit
            }
        }
    }

    private class Manager(
        private val runtime: ModelRuntime,
        installed: Boolean,
    ) : ModelManager {
        private val spec = ModelSpec("lama", "Text removal", ModelPurpose.INPAINTING, "1", "onnx", "https://example.org/l.onnx", 1, "0".repeat(64), "MIT", null, 4096, 850, null)
        private val file = if (installed) InstalledModel("lama", "1", "0".repeat(64), 1, File("l.onnx"), 0) else null
        override val entries = flowOf(listOf(ModelEntry(spec, file, DownloadState.None)))
        override val manifestSource = flowOf(ManifestSource.Bundled)

        override suspend fun open(id: String): OpenResult? = file?.let { runtime.open(spec, it) }

        override suspend fun download(id: String) = Unit

        override suspend fun cancel(id: String) = Unit

        override suspend fun delete(id: String) = Unit

        override suspend fun check(id: String): CheckResult = CheckResult.NotInstalled

        override suspend fun diskUsage() = ModelDiskUsage(0, 0, emptyMap())

        override suspend fun applyWifiOnly(wifiOnly: Boolean) = Unit
    }

    private val page = Canvas(600, 600) { x, y -> (((x / 7) * 73856093 xor (y / 5) * 19349663) ushr 4 and 0xFF).let { rgb(it, it, it) } }.letters(100, 140, 5)
    private val texts = listOf(text(0, line(100, 140, 5)))

    private fun clean(
        engine: Engine,
        quality: TextRemovalQuality = TextRemovalQuality.BEST,
        installed: Boolean = true,
        free: Long = 6 * gb,
    ): InpaintOutcome {
        val budget = Budget(free)
        val runtime = ModelRuntime(engine, budget, threads = 1)
        return runBlocking { InpaintService(Manager(runtime, installed), budget).clean(page, texts, quality) }.also { assertThat(runtime.openSessions.value).isEmpty() }
    }

    @Test
    fun bestUsesTheModelAndClosesIt() {
        val r = clean(Engine()) as InpaintOutcome.Done
        assertThat(r.modelId).isEqualTo("lama")
        assertThat(r.accelerator).isEqualTo(Accelerator.XNNPACK)
        assertThat(r.withoutModel).isNull()
        assertThat(r.page.stats.methods[0]).isEqualTo(FillMethod.MODEL)
    }

    @Test
    fun fastNeverLoadsTheModel() {
        val engine = Engine()
        val r = clean(engine, TextRemovalQuality.FAST) as InpaintOutcome.Done
        assertThat(engine.opened).isEqualTo(0)
        assertThat(r.withoutModel).isNull()
        assertThat(r.page.stats.methods[0]).isEqualTo(FillMethod.PATTERN)
    }

    @Test
    fun aPageIsCleanedAlsoWithoutAWorkingModel() {
        val missing = clean(Engine(), installed = false) as InpaintOutcome.Done
        assertThat(missing.withoutModel).isEqualTo(WithoutModel.NotInstalled)
        val tight = clean(Engine(), free = gb / 2) as InpaintOutcome.Done
        assertThat(tight.withoutModel).isInstanceOf(WithoutModel.NoMemory::class.java)
        val broken = clean(Engine(fails = true)) as InpaintOutcome.Done
        assertThat(broken.withoutModel).isEqualTo(WithoutModel.Broken(listOf("op failed")))
        for (r in listOf(missing, tight, broken)) {
            assertThat(r.modelId).isNull()
            assertThat(r.page.stats.methods[0]).isEqualTo(FillMethod.PATTERN)
        }
        assertThat(clean(Engine(), free = 1024)).isInstanceOf(InpaintOutcome.Refused::class.java)
    }
}
