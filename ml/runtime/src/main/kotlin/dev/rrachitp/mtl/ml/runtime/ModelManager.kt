package dev.rrachitp.mtl.ml.runtime

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.download.DownloadNotes
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.download.DownloadWork
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloadWorker
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.ml.runtime.store.ModelDiskUsage
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** One model in the list: what the manifest says, what is on disk and what its download is doing. */
data class ModelEntry(
    val spec: ModelSpec,
    val installed: InstalledModel?,
    val download: DownloadState,
) {
    /** Installed, but the manifest lists a different version or checksum. */
    val updateAvailable: Boolean get() = installed != null && (installed.version != spec.version || installed.sha256 != spec.sha256)
}

/** The result of "Check" on the Storage screen: load the model, run the self-test if it has one, unload. */
sealed interface CheckResult {
    data class Loaded(
        val accelerator: Accelerator,
        val loadMs: Long,
        val fallbacks: List<String>,
        /** True/false for the self-test model (output correct?), null for models without a self-test. */
        val selftestOk: Boolean?,
    ) : CheckResult

    data class Refused(
        val refusal: LoadRefusal,
    ) : CheckResult

    data class Failed(
        val errors: List<String>,
    ) : CheckResult

    data object NotInstalled : CheckResult
}

/** What the Storage screen (and later the pipeline) uses: the model list, downloads, delete, check, disk use. */
interface ModelManager {
    val entries: Flow<List<ModelEntry>>
    val manifestSource: Flow<ManifestSource>

    suspend fun download(id: String)

    suspend fun cancel(id: String)

    suspend fun delete(id: String)

    suspend fun check(id: String): CheckResult

    /**
     * Loads an installed model for a pipeline stage (M05) with the user's accelerator choice. The caller owns the
     * returned session and must close it (`use {}`). Null when the model is unknown or not installed.
     */
    suspend fun open(id: String): OpenResult?

    suspend fun diskUsage(): ModelDiskUsage

    /** Queued downloads take the new Wi-Fi setting (running ones keep going). */
    suspend fun applyWifiOnly(wifiOnly: Boolean)
}

/** Loads and closes a model that ONNX Runtime can't open (Hilt map, keyed by file format). */
fun interface FormatCheck {
    suspend fun check(
        spec: ModelSpec,
        model: InstalledModel,
    ): CheckResult
}

/** [ModelManager] on WorkManager, the [ModelStore] and the [ModelRuntime]. */
class DefaultModelManager(
    private val context: Context,
    private val catalog: ModelCatalog,
    private val store: ModelStore,
    private val runtime: ModelRuntime,
    private val settings: ModelSettingsRepository,
    private val io: CoroutineDispatcher,
    private val otherFormats: Map<String, FormatCheck> = emptyMap(),
) : ModelManager {
    private val changes = MutableStateFlow(0)
    private val workLock = Mutex()

    @Volatile private var wm: WorkManager? = null

    @Volatile private var recovered = false

    /** WorkManager opens its database on first use, so it is only ever reached from the IO dispatcher. */
    private suspend fun work(): WorkManager = wm ?: workLock.withLock {
        wm ?: withContext(io) { WorkManager.getInstance(context) }.also { wm = it }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val entries: Flow<List<ModelEntry>> =
        flow { emit(prepare()) }
            .flatMapLatest { specs ->
                if (specs.isEmpty()) return@flatMapLatest flowOf(emptyList())
                val w = work()
                val perModel = specs.map { s -> w.getWorkInfosForUniqueWorkFlow(DownloadWork.uniqueName(s.id)).map { infos -> s.id to newest(infos) } }
                combine(combine(perModel) { it.toMap() }, changes, DownloadNotes.lastFailures) { work, _, failures ->
                    specs.map { s ->
                        val state = DownloadWork.state(work[s.id])
                        ModelEntry(s, store.installed(s.id), if (state is DownloadState.Queued) state.copy(lastFailure = failures[s.id]) else state)
                    }
                }
            }.flowOn(io)

    override val manifestSource: Flow<ManifestSource> = flow { emit(catalog.manifest().source) }.flowOn(io)

    private suspend fun prepare(): List<ModelSpec> = withContext(io) {
        if (!recovered) {
            recovered = true
            store.recover()
        }
        catalog.manifest().models
    }

    override suspend fun download(id: String) {
        val spec = catalog.find(id) ?: return
        val wifiOnly = settings.prefs.first().wifiOnly
        enqueue(spec, wifiOnly, ExistingWorkPolicy.REPLACE)
    }

    private suspend fun enqueue(
        spec: ModelSpec,
        wifiOnly: Boolean,
        policy: ExistingWorkPolicy,
    ) {
        val constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .build()
        val request =
            OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setConstraints(constraints)
                .setInputData(DownloadWork.input(spec.id, wifiOnly))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_S, TimeUnit.SECONDS)
                .addTag(DownloadWork.TAG)
                .addTag(DownloadWork.modelTag(spec.id))
                .apply { if (wifiOnly) addTag(DownloadWork.WIFI_TAG) }
                .build()
        work().enqueueUniqueWork(DownloadWork.uniqueName(spec.id), policy, request)
        Log.i(TAG, "queued download ${spec.id} (wifiOnly=$wifiOnly)")
    }

    override suspend fun cancel(id: String) {
        work().cancelUniqueWork(DownloadWork.uniqueName(id))
        Log.i(TAG, "cancelled download $id (partial bytes kept for a later resume)")
    }

    override suspend fun delete(id: String) {
        val spec = catalog.find(id)
        val w = work()
        withContext(io) {
            w.cancelUniqueWork(DownloadWork.uniqueName(id)).result.get()
            // Cancelling leaves a finished job as it is, so a failed download would say "failed" for days after a delete.
            w.pruneWork().result.get()
        }
        DownloadNotes.clear(id)
        withContext(io) {
            store.delete(id)
            if (spec != null) store.deletePartial(spec)
        }
        changes.value++
    }

    override suspend fun check(id: String): CheckResult = withContext(io) {
        val spec = catalog.find(id) ?: return@withContext CheckResult.NotInstalled
        val model = store.installed(id) ?: return@withContext CheckResult.NotInstalled
        otherFormats[spec.format]?.let { return@withContext it.check(spec, model) }
        val pref = settings.prefs.first().accelerator
        when (val r = runtime.open(spec, model, pref)) {
            is OpenResult.Refused -> CheckResult.Refused(r.refusal)

            is OpenResult.Failed -> CheckResult.Failed(r.errors)

            is OpenResult.Opened ->
                r.session.use { s ->
                    val ok = if (spec.purpose == ModelPurpose.SELFTEST) SelfTest.verify(s) else null
                    CheckResult.Loaded(s.accelerator, s.loadMs, s.fallbacks, ok)
                }
        }
    }

    override suspend fun open(id: String): OpenResult? = withContext(io) {
        val spec = catalog.find(id) ?: return@withContext null
        val model = store.installed(id) ?: return@withContext null
        runtime.open(spec, model, settings.prefs.first().accelerator)
    }

    override suspend fun diskUsage(): ModelDiskUsage = withContext(io) { store.usage() }

    override suspend fun applyWifiOnly(wifiOnly: Boolean) {
        val w = work()
        for (spec in catalog.manifest().models) {
            val infos = withContext(io) { w.getWorkInfosForUniqueWork(DownloadWork.uniqueName(spec.id)).get() }
            if (newest(infos)?.state == WorkInfo.State.ENQUEUED) enqueue(spec, wifiOnly, ExistingWorkPolicy.REPLACE)
        }
    }

    private fun newest(infos: List<WorkInfo>): WorkInfo? = infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()

    private companion object {
        const val TAG = "Models"
        const val BACKOFF_S = 30L
    }
}

/** The self-test model's known answer (models/selftest; the same weights as core/fixtures OnnxModels). */
object SelfTest {
    const val N = 256

    fun weight(
        i: Int,
        j: Int,
    ): Float = (((i * 31 + j * 17) % 97) - 48) / 64f

    val expected: FloatArray by lazy { FloatArray(N) { j -> (0 until N).sumOf { i -> weight(i, j).toDouble() }.toFloat() } }

    fun verify(session: dev.rrachitp.mtl.ml.runtime.session.ModelSession): Boolean {
        val out = session.runFloat("x", longArrayOf(1, N.toLong()), FloatArray(N) { 1f })
        return out.size == N && out.indices.all { abs(out[it] - expected[it]) <= 1e-3f * (1 + abs(expected[it])) }
    }
}
