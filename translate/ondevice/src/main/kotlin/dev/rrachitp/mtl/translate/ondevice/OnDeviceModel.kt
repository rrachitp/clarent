package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.manifest.ModelManifestParser
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadDecision
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The language model that is in memory right now. */
data class LoadedLlm(
    val modelId: String,
    val backend: Accelerator,
    val loadMs: Long,
    /** Backends that were tried before this one, with their errors. */
    val fallbacks: List<String>,
)

/** What the last answer cost, for the Test button and the checker. */
data class LlmRun(
    val modelName: String,
    val loaded: LoadedLlm,
    val answer: LlmAnswer,
)

/**
 * The on-device language model as a [TextModel] (DESIGN.md §4.5). One owner for gigabytes: the model is loaded for the first
 * request of a job (after the memory budget agreed), kept for the next ones, and closed by [release]. Backends are tried in
 * the order GPU, NPU, CPU; one that fails to load or to answer is left out from then on.
 */
class OnDeviceModel(
    private val models: suspend () -> List<ModelSpec>,
    private val installed: (String) -> InstalledModel?,
    private val budget: MemoryBudget,
    private val engine: LlmEngine,
    private val settings: OnDeviceSettings,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : TextModel {
    override val id = ID

    private class Open(
        val spec: ModelSpec,
        val key: String,
        val info: LoadedLlm,
        val session: LlmSession,
        var proven: Boolean = false,
    )

    private sealed interface Loading {
        class Ready(
            val open: Open,
        ) : Loading

        class Refused(
            val refusal: LoadRefusal,
        ) : Loading

        class Failed(
            val errors: List<String>,
        ) : Loading

        data object NoModel : Loading
    }

    /** One request at a time: the model has one memory. */
    private val lock = Mutex()
    private var open: Open? = null
    private val _loaded = MutableStateFlow<LoadedLlm?>(null)
    private val _lastRun = MutableStateFlow<LlmRun?>(null)

    /** Null when no language model is in memory. */
    val loaded: StateFlow<LoadedLlm?> = _loaded.asStateFlow()
    val lastRun: StateFlow<LlmRun?> = _lastRun.asStateFlow()

    /** Installed language models in the order of the model list, the recommended one first. */
    suspend fun available(): List<ModelSpec> = withContext(io) {
        models().filter { it.purpose == ModelPurpose.TRANSLATION && it.format == ModelManifestParser.LITERTLM && installed(it.id) != null }
    }

    /** The model that answers now: the user's choice, or the first installed one. */
    suspend fun inUse(): ModelSpec? {
        val all = available()
        val chosen = settings.prefs.first().modelId
        return all.firstOrNull { it.id == chosen } ?: all.firstOrNull()
    }

    override suspend fun generate(prompt: ModelPrompt): Generation = lock.withLock {
        withContext(io) {
            val errors = ArrayList<String>()
            while (true) {
                val o =
                    when (val l = load(errors)) {
                        is Loading.Ready -> l.open
                        is Loading.Refused -> return@withContext failed(Reason.NOT_ENOUGH_MEMORY, l.refusal.words())
                        is Loading.Failed -> return@withContext failed(Reason.MODEL_FAILED, l.errors.lastOrNull())
                        Loading.NoModel -> return@withContext failed(Reason.NO_DEVICE_MODEL, null)
                    }
                val answer =
                    try {
                        o.session.cancelledWithCaller { it.answer(prompt, answerTokens(prompt)) }
                    } catch (e: LlmException) {
                        // Stopped by the caller: says nothing about the backend.
                        currentCoroutineContext().ensureActive()
                        // Some drivers load a model and fail at the first word. After a good answer it is the request's fault.
                        close()
                        if (o.proven) return@withContext failed(Reason.INTERNAL, e.message)
                        settings.failed(o.key)
                        errors += "${o.info.backend}: ${e.message}"
                        Log.w(TAG, "${o.spec.id} loaded on ${o.info.backend} but gave no answer, trying the next backend: ${e.message}")
                        continue
                    }
                currentCoroutineContext().ensureActive()
                if (!o.proven) {
                    o.proven = true
                    settings.worked(o.key)
                }
                _lastRun.value = LlmRun(o.spec.name, o.info, answer)
                Log.i(TAG, "${o.spec.id} on ${o.info.backend}: ${answer.tokensIn} tokens in, ${answer.tokensOut} out, ${"%.1f".format(java.util.Locale.ROOT, answer.tokensPerSecond)} tokens/s${if (answer.cutOff) ", cut off" else ""}")
                return@withContext Generation.Text(answer.text, o.spec.name, TokenUsage(answer.tokensIn.toLong(), answer.tokensOut.toLong(), 1))
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }

    /** Gives the memory back. Waits for a running answer, which a cancelled job has already told to stop. */
    override suspend fun release() = withContext(NonCancellable) { lock.withLock { withContext(io) { close() } } }

    /** "Check" on the Storage screen: can this phone load the file, and on what? Closes a model that is loaded, since two would not fit. */
    suspend fun check(
        spec: ModelSpec,
        file: InstalledModel,
    ): CheckResult = lock.withLock {
        withContext(NonCancellable + io) {
            close()
            when (val l = load(spec, file, cpuOnly = false, before = emptyList())) {
                is Loading.Refused -> CheckResult.Refused(l.refusal)

                is Loading.Failed -> CheckResult.Failed(l.errors)

                Loading.NoModel -> CheckResult.NotInstalled

                is Loading.Ready -> {
                    settings.worked(l.open.key)
                    close()
                    CheckResult.Loaded(l.open.info.backend, l.open.info.loadMs, l.open.info.fallbacks, selftestOk = null)
                }
            }
        }
    }

    /** Android wants memory back while no job uses the model. Never waits. */
    suspend fun releaseIfIdle() {
        if (!lock.tryLock()) return
        try {
            withContext(NonCancellable + io) { close() }
        } finally {
            lock.unlock()
        }
    }

    private suspend fun close() {
        val o = open ?: return
        open = null
        _loaded.value = null
        o.session.close()
        // Closed in good order before its first answer (a cancelled job): the note about a dead app must not stay.
        if (!o.proven) withContext(NonCancellable) { settings.worked(o.key) }
        Log.i(TAG, "closed ${o.spec.id}")
    }

    private suspend fun load(before: List<String>): Loading {
        val spec = inUse() ?: return Loading.NoModel
        val prefs = settings.prefs.first()
        open?.let {
            if (it.spec == spec && !(prefs.cpuOnly && it.info.backend != Accelerator.CPU)) return Loading.Ready(it)
            close()
        }
        val file = installed(spec.id) ?: return Loading.NoModel
        return load(spec, file, prefs.cpuOnly, before)
    }

    private suspend fun load(
        spec: ModelSpec,
        file: InstalledModel,
        cpuOnly: Boolean,
        before: List<String>,
    ): Loading {
        val errors = before.toMutableList()
        for (backend in spec.backends.filter { !cpuOnly || it == Accelerator.CPU }) {
            val key = key(spec, backend, engine)
            if (settings.failedBefore(key)) {
                if (errors.none { it.startsWith("$backend") }) errors += "$backend: did not work on this phone before"
                continue
            }
            // Asked for every backend: a failed try may have left less memory than there was.
            val decision = budget.decide(spec.memoryMb, spec.minRamMb)
            if (decision is LoadDecision.Refused) {
                Log.w(TAG, "not loading ${spec.id}: ${decision.refusal}")
                return Loading.Refused(decision.refusal)
            }
            settings.trying(key)
            val t0 = clockMs()
            try {
                val session = engine.open(file.file, backend, CONTEXT_TOKENS, cacheName(spec))
                val info = LoadedLlm(spec.id, backend, clockMs() - t0, errors.toList())
                Log.i(TAG, "loaded ${spec.id} on $backend in ${info.loadMs} ms")
                _loaded.value = info
                return Loading.Ready(Open(spec, key, info, session).also { open = it })
            } catch (e: LlmException) {
                Log.w(TAG, "${spec.id} does not load on $backend: ${e.message}")
                errors += e.message ?: "$backend"
                settings.failed(key)
            }
        }
        return Loading.Failed(errors)
    }

    private fun failed(
        reason: Reason,
        detail: String?,
    ) = Generation.Failed(ProviderFailure(reason, detail = detail))

    private fun LoadRefusal.words() = when (this) {
        is LoadRefusal.DeviceTooSmall -> "needs a phone with $requiredMb MB, has $totalMb MB"
        is LoadRefusal.NotEnoughFree -> "needs $neededMb MB free, $freeMb MB are"
        is LoadRefusal.SystemPressure -> "Android is short of memory"
    }

    companion object {
        const val ID = "ondevice"
        private const val TAG = "OnDevice"

        /** Prompt and answer together. OnDeviceProvider cuts requests so that they fit, also with a glossary and
         * after a repair request; twice as much as 4096 costs about 100 MB (measured on a PC). */
        const val CONTEXT_TOKENS = 8192
        const val MAX_ANSWER_TOKENS = 1536

        /** What a failed backend is remembered by. */
        internal fun key(
            spec: ModelSpec,
            backend: Accelerator,
            engine: LlmEngine,
        ) = "${spec.id}/${spec.version}/$backend/${engine.version}"

        internal fun cacheName(spec: ModelSpec) = "${spec.id}-${spec.version}"

        /** A small model can get stuck repeating itself; an answer is never much longer than the JSON it answers. */
        internal fun answerTokens(prompt: ModelPrompt) = (300 + prompt.input.length).coerceAtMost(MAX_ANSWER_TOKENS)
    }
}

/** Runs the blocking [block]; cancelling the caller stops the model, which then returns or throws within a few seconds. */
private suspend fun <T> LlmSession.cancelledWithCaller(block: (LlmSession) -> T): T = coroutineScope {
    val watcher =
        // Not on the thread that is blocked in the model.
        launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                cancel()
            }
        }
    try {
        block(this@cancelledWithCaller)
    } finally {
        watcher.cancel()
    }
}
