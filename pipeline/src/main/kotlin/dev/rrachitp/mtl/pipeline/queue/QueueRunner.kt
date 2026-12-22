package dev.rrachitp.mtl.pipeline.queue

import dev.rrachitp.mtl.core.data.BackgroundSettingsRepository
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.StoredJob
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueRules
import dev.rrachitp.mtl.pipeline.JobResult
import dev.rrachitp.mtl.pipeline.JobWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Why [QueueRunner.run] came to an end. */
sealed interface RunEnd {
    data object Empty : RunEnd

    /** Somebody else is running the queue, or has taken it over. */
    data object Busy : RunEnd

    data class Blocked(
        val block: QueueBlock,
    ) : RunEnd

    /** The waiting jobs may start in [after]. */
    data class Later(
        val after: Duration,
        val needsConnection: Boolean,
    ) : RunEnd
}

/** What a run did, for the notification at its end. */
data class RunReport(
    val end: RunEnd,
    val done: Int = 0,
    val failed: Int = 0,
)

/**
 * Works the queue off, one chapter at a time (ROADMAP M11), either for the foreground service or for WorkManager's worker. The service
 * takes over from the worker ([takeOver]), because it may work without a break; the worker never disturbs the service.
 */
@Singleton
class QueueRunner(
    private val store: QueueStore,
    private val work: JobWork,
    private val conditions: DeviceConditions,
    private val background: BackgroundSettingsRepository,
    private val translation: TranslationSettingsRepository,
    private val exits: ExitReasons,
    private val poll: Duration,
) {
    @Inject
    constructor(
        store: QueueStore,
        work: JobWork,
        conditions: DeviceConditions,
        background: BackgroundSettingsRepository,
        translation: TranslationSettingsRepository,
        exits: ExitReasons,
    ) : this(store, work, conditions, background, translation, exits, 15.seconds)

    private class Current(
        val jobId: Long,
        val result: Deferred<JobResult>,
    )

    private val mutex = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var current: Current? = null

    @Volatile private var running: Deferred<RunReport>? = null

    /** The run is waiting for the phone to cool down. */
    @Volatile
    var isCooling = false
        private set

    val isRunning: Boolean get() = mutex.isLocked

    /** New work came in: a run that is waiting or about to end looks again. */
    fun wake() {
        wake.trySend(Unit)
    }

    /** Stops the job if it is the one being worked on. The caller has dismissed it already. */
    fun stop(jobId: Long) {
        current?.takeIf { it.jobId == jobId }?.result?.cancel()
        wake()
    }

    /** [patience]: how long to stay and wait for a hot phone or a waiting job. */
    suspend fun run(patience: Duration = Duration.ZERO): RunReport {
        if (!mutex.tryLock()) return RunReport(RunEnd.Busy)
        return locked(patience)
    }

    /** Like [run], but whoever is running the queue now has to stop; its job goes on here from the last saved page. */
    suspend fun takeOver(patience: Duration): RunReport {
        while (!mutex.tryLock()) {
            running?.cancel()
            delay(TAKE_OVER_POLL)
        }
        return locked(patience)
    }

    private suspend fun locked(patience: Duration): RunReport {
        try {
            val dead = store.recover()
            if (dead > 0) Log.w(TAG, "$dead job(s) were running when the app ended (${exits.last()}); they go on")
            work.cleanUp(store.unfinishedChapters())
            return try {
                supervisorScope { async { loop(patience) }.also { running = it }.await() }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                RunReport(RunEnd.Busy)
            }
        } finally {
            running = null
            mutex.unlock()
        }
    }

    private suspend fun loop(patience: Duration): RunReport {
        var done = 0
        var failed = 0
        var hot = false
        var waited = Duration.ZERO
        while (true) {
            currentCoroutineContext().ensureActive()
            val block = block(hot)
            if (block != null) {
                hot = block == QueueBlock.HOT
                if (store.active().isEmpty()) return RunReport(RunEnd.Empty, done, failed)
                // Only heat passes by itself within minutes.
                if (!hot || waited >= patience) return RunReport(RunEnd.Blocked(block), done, failed)
                if (waited == Duration.ZERO) Log.i(TAG, "the phone is hot, waiting")
                isCooling = true
                try {
                    pause(poll)
                } finally {
                    isCooling = false
                }
                waited += poll
                continue
            }
            hot = false
            val job = store.take()
            if (job == null) {
                if (wake.tryReceive().isSuccess) continue
                val next = store.nextIn() ?: return RunReport(RunEnd.Empty, done, failed)
                val after = next.milliseconds
                if (after > patience) return RunReport(RunEnd.Later(after, store.waitsForConnection()), done, failed)
                pause(after.coerceAtLeast(MIN_PAUSE))
                continue
            }
            when (val r = work(job)) {
                null -> Unit

                is JobResult.Done -> {
                    done++
                    waited = Duration.ZERO
                    store.done(job.id, r.pagesKept)
                }

                is JobResult.Failed -> {
                    failed++
                    Log.w(TAG, "job failed: ${r.problem}${r.detail?.let { ", $it" }.orEmpty()}", jobId = job.id.toString())
                    store.failed(job.id, r.problem, r.detail)
                }

                is JobResult.Wait -> {
                    Log.i(TAG, "job waits ${r.after}: ${r.problem}${r.detail?.let { ", $it" }.orEmpty()}", job.id.toString())
                    store.wait(job.id, r.problem, r.detail, r.after.inWholeMilliseconds)
                }

                is JobResult.Blocked -> {
                    hot = r.block == QueueBlock.HOT
                    store.putBack(job.id)
                }
            }
        }
    }

    /** Null if the user cancelled the job. */
    private suspend fun work(job: StoredJob): JobResult? = try {
        supervisorScope {
            val result = async { work.run(job) { block(false) } }
            current = Current(job.id, result)
            result.await()
        }
    } catch (e: CancellationException) {
        // Stopped from outside (Android, or the time limit): the job keeps its place. Otherwise the user stopped only this job.
        withContext(NonCancellable) { store.putBack(job.id) }
        currentCoroutineContext().ensureActive()
        work.cleanUp(store.unfinishedChapters())
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "job ran out of memory", e, job.id.toString())
        if (job.attempts + 1 < MEMORY_TRIES) JobResult.Wait(JobProblem.NOT_ENOUGH_MEMORY, "out of memory", 5.minutes) else JobResult.Failed(JobProblem.NOT_ENOUGH_MEMORY, "out of memory")
    } catch (e: Exception) {
        Log.e(TAG, "job failed unexpectedly", e, job.id.toString())
        JobResult.Failed(JobProblem.INTERNAL, e.javaClass.simpleName)
    } finally {
        current = null
    }

    private suspend fun block(wasHot: Boolean): QueueBlock? = QueueRules.block(conditions.now(), background.settings.first(), translation.route.first(), wasHot)

    private suspend fun pause(time: Duration) {
        withTimeoutOrNull(time) { wake.receive() }
    }

    private companion object {
        const val TAG = "Queue"
        const val MEMORY_TRIES = 5
        val TAKE_OVER_POLL = 50.milliseconds
        val MIN_PAUSE = 200.milliseconds
    }
}
