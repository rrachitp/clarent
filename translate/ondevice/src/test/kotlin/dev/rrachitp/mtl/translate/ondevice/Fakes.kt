package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.translate.ModelPrompt
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal fun llm(
    id: String,
    backends: List<Accelerator> = listOf(Accelerator.GPU, Accelerator.CPU),
    memoryMb: Int = 1800,
) = ModelSpec(id, "Name of $id", ModelPurpose.TRANSLATION, "1", "litertlm", "https://example.org/$id", 10, "0".repeat(64), "Apache-2.0", null, 6144, memoryMb, null, backends = backends)

internal fun installed(id: String) = InstalledModel(id, "1", "0".repeat(64), 10, File("/models/$id/1/model.litertlm"), 0)

internal class FakeBudget(
    var availableMb: Long = 6_000,
    private val totalMb: Long = 11_000,
) : MemoryBudget {
    override fun snapshot() = MemorySnapshot(totalMb shl 20, availableMb shl 20, 300L shl 20, lowMemory = false)
}

/** Loads "models" that answer with [answer]; backends can fail while loading or at the first word. */
internal class FakeLlm(
    var failsToLoad: Set<Accelerator> = emptySet(),
    var failsToAnswer: Set<Accelerator> = emptySet(),
    var answer: (ModelPrompt) -> String = { "ok" },
) : LlmEngine {
    override var version = "1"
    val opened = ArrayList<Accelerator>()
    var open = 0
    var mostOpen = 0
    var blocked: CountDownLatch? = null
    val running = CountDownLatch(1)
    var cancelled = 0

    override fun open(
        model: File,
        backend: Accelerator,
        contextTokens: Int,
        cacheName: String,
    ): LlmSession {
        opened += backend
        if (backend in failsToLoad) throw LlmException("$backend: no driver")
        open++
        mostOpen = maxOf(mostOpen, open)
        return object : LlmSession {
            private var closed = false

            override fun answer(
                prompt: ModelPrompt,
                maxTokens: Int,
            ): LlmAnswer {
                check(!closed) { "closed" }
                running.countDown()
                blocked?.let {
                    check(it.await(10, TimeUnit.SECONDS)) { "never cancelled" }
                    throw LlmException("cancelled")
                }
                if (backend in failsToAnswer) throw LlmException("Can not find OpenCL library")
                return LlmAnswer(answer(prompt), 100, 20, 50.0, 1000.0)
            }

            override fun cancel() {
                cancelled++
                blocked?.countDown()
            }

            override fun close() {
                check(!closed) { "closed twice" }
                closed = true
                open--
            }
        }
    }
}
