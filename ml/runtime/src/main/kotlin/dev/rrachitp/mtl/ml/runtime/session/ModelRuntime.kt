package dev.rrachitp.mtl.ml.runtime.session

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadDecision
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** One open session, as listed by [ModelRuntime.open] owners (diagnostics, tests, the leak check). */
data class SessionInfo(
    val handle: Long,
    val modelId: String,
    val accelerator: Accelerator,
    val reservedBytes: Long,
)

sealed interface OpenResult {
    data class Opened(
        val session: ModelSession,
    ) : OpenResult

    /** The memory budget said no; nothing was loaded. */
    data class Refused(
        val refusal: LoadRefusal,
    ) : OpenResult

    /** Every accelerator in the chain failed to load the file (corrupt or unsupported model). */
    data class Failed(
        val errors: List<String>,
    ) : OpenResult
}

/**
 * A loaded model with exactly one owner (DESIGN.md §6): whoever called [ModelRuntime.open] must [close] it, normally
 * with `use {}`. Closing is idempotent and waits for a running inference; after closing, [runFloat] and [run] throw.
 */
class ModelSession internal constructor(
    val info: SessionInfo,
    /** Accelerators that were tried before this one worked, with their errors. */
    val fallbacks: List<String>,
    val loadMs: Long,
    private val engine: EngineSession,
    private val onClosed: (SessionInfo) -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val lock = Any()

    val accelerator: Accelerator get() = info.accelerator
    val isClosed: Boolean get() = closed.get()
    val inputNames: Set<String> get() = engine.inputNames

    fun runFloat(
        input: String,
        shape: LongArray,
        data: FloatArray,
    ): FloatArray = synchronized(lock) {
        check(!closed.get()) { "session ${info.handle} (${info.modelId}) is closed" }
        engine.runFloat(input, shape, data)
    }

    /** Runs the model on named inputs and returns all outputs (M05). Same locking and closed check as [runFloat]. */
    fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = synchronized(lock) {
        check(!closed.get()) { "session ${info.handle} (${info.modelId}) is closed" }
        engine.run(inputs)
    }

    val outputNames: Set<String> get() = engine.outputNames

    override fun close() {
        synchronized(lock) {
            if (!closed.compareAndSet(false, true)) return
            try {
                engine.close()
            } finally {
                onClosed(info)
            }
        }
    }
}

/**
 * Loads models (ROADMAP M04, `:ml:runtime`): asks the [MemoryBudget] first, then tries each accelerator of the
 * preference chain (XNNPACK → CPU) and falls back when one fails. Keeps a registry of open sessions so the app and
 * the checker can see that every load was matched by an unload.
 */
class ModelRuntime(
    private val engine: InferenceEngine,
    private val budget: MemoryBudget,
    private val threads: Int = defaultThreads(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val cores: Int = Runtime.getRuntime().availableProcessors(),
) {
    private val nextHandle = AtomicLong(1)
    private val _openSessions = MutableStateFlow<List<SessionInfo>>(emptyList())

    /** Sessions that are open right now. Empty when nothing is loaded. */
    val openSessions: StateFlow<List<SessionInfo>> = _openSessions.asStateFlow()

    val engineVersion: String get() = engine.version

    fun open(
        spec: ModelSpec,
        model: InstalledModel,
        preference: AcceleratorPreference = AcceleratorPreference.AUTO,
        /** Null: the model's own number, else the runtime's. The phone checker compares several (M10). */
        threads: Int? = null,
    ): OpenResult {
        require(spec.id == model.id) { "spec ${spec.id} != model ${model.id}" }
        val decision = budget.decide(spec.memoryMb, spec.minRamMb)
        if (decision is LoadDecision.Refused) {
            Log.w(TAG, "not loading ${spec.id}: ${decision.refusal}")
            return OpenResult.Refused(decision.refusal)
        }
        val reserved = (decision as LoadDecision.Allowed).neededBytes
        val errors = mutableListOf<String>()
        // Two processors stay free for the app and the system, whatever a model likes best.
        val number = threads ?: spec.threads?.coerceAtMost((cores - 2).coerceAtLeast(1)) ?: this.threads
        for (acc in if (spec.fasterOnCpu) AcceleratorPreference.CPU_ONLY.chain else preference.chain) {
            val start = clock()
            val session =
                try {
                    engine.open(model.file, acc, number)
                } catch (e: EngineException) {
                    Log.w(TAG, "${spec.id}: ${acc.name} failed, trying the next accelerator: ${e.message}")
                    errors += e.message ?: acc.name
                    continue
                }
            val info = SessionInfo(nextHandle.getAndIncrement(), spec.id, acc, reserved)
            _openSessions.update { it + info }
            val ms = clock() - start
            Log.i(TAG, "opened ${spec.id} on ${acc.name} in $ms ms (handle ${info.handle}, ${_openSessions.value.size} open)")
            return OpenResult.Opened(ModelSession(info, errors.toList(), ms, session, ::onClosed))
        }
        Log.e(TAG, "could not load ${spec.id} on any accelerator: $errors")
        return OpenResult.Failed(errors)
    }

    private fun onClosed(info: SessionInfo) {
        _openSessions.update { list -> list.filterNot { it.handle == info.handle } }
        Log.d(TAG) { "closed ${info.modelId} (handle ${info.handle}, ${_openSessions.value.size} open)" }
    }

    companion object {
        private const val TAG = "Runtime"

        /** Half the cores, 1–4: leaves room for the UI and for the other pipeline stages. */
        fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    }
}
