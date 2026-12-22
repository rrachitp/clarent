package dev.rrachitp.mtl.pipeline.queue

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.data.ApplicationScope
import dev.rrachitp.mtl.core.data.BackgroundSettingsRepository
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.ScanState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Decides who works the queue off: the foreground service while the app is on screen, WorkManager's worker otherwise. */
interface QueueScheduler {
    /** Starts now, in the best way that Android allows. */
    fun start()

    /** The worker, as soon as its conditions are met. */
    fun inBackground()

    /** While the service runs: a worker in a quarter of an hour, should the app be killed. */
    fun safetyNet()

    /** The run is over; schedules what is left. */
    fun after(
        end: RunEnd,
        inWorker: Boolean = false,
    )

    /** Looks for new downloads from time to time, or stops doing so. */
    fun lookForDownloads(on: Boolean)
}

@Singleton
class AndroidQueueScheduler
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val runner: QueueRunner,
    private val background: BackgroundSettingsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) : QueueScheduler {
    override fun start() {
        runner.wake()
        // Also if the queue is being worked on: the service takes over from a worker, and a running service looks again.
        try {
            ContextCompat.startForegroundService(context, Intent(context, TranslationService::class.java))
        } catch (e: IllegalStateException) {
            // Android 12 and later: not from the background.
            Log.i(TAG, "no service from the background (${e.javaClass.simpleName}), using a worker")
            inBackground()
        }
    }

    override fun inBackground() = later(Duration.ZERO)

    override fun safetyNet() = later(SAFETY_NET)

    override fun after(
        end: RunEnd,
        inWorker: Boolean,
    ) = when (end) {
        // The worker is finished by itself.
        RunEnd.Empty -> if (inWorker) Unit else enqueue { it.cancelUniqueWork(QUEUE) }

        RunEnd.Busy -> Unit

        is RunEnd.Later -> later(end.after, if (end.needsConnection) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED, append = inWorker)

        is RunEnd.Blocked ->
            when (end.block) {
                // Never at once: where Android's idea of the condition differs from ours, the worker would start in a loop.
                QueueBlock.NOT_ON_WIFI -> later(LOOK_AGAIN, NetworkType.UNMETERED, append = inWorker)

                QueueBlock.HOT, QueueBlock.BATTERY_LOW, QueueBlock.NOT_CHARGING -> later(LOOK_AGAIN, append = inWorker)
            }
    }

    private fun later(
        delay: Duration,
        network: NetworkType = NetworkType.NOT_REQUIRED,
        /** From inside the worker: replacing it would stop it, so the next one is put behind it. */
        append: Boolean = false,
    ) = enqueue {
        val request = request(delay, network, background.settings.first().chargingOnly)
        it.enqueueUniqueWork(QUEUE, if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
    }

    override fun lookForDownloads(on: Boolean) = enqueue {
        if (on) it.enqueueUniquePeriodicWork(DOWNLOADS, ExistingPeriodicWorkPolicy.KEEP, downloads()) else it.cancelUniqueWork(DOWNLOADS)
    }

    /** WorkManager opens its database on first use, so never on the main thread. */
    private fun enqueue(block: suspend (WorkManager) -> Unit) {
        scope.launch(Dispatchers.IO) { block(WorkManager.getInstance(context)) }
    }

    companion object {
        private const val TAG = "Queue"
        const val QUEUE = "translation-queue"
        const val DOWNLOADS = "translation-new-downloads"
        private val SAFETY_NET = 15.minutes
        private val LOOK_AGAIN = 5.minutes

        internal fun request(
            delay: Duration,
            network: NetworkType,
            chargingOnly: Boolean,
        ): OneTimeWorkRequest = OneTimeWorkRequestBuilder<QueueWorker>()
            .setInitialDelay(delay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints
                    .Builder()
                    .setRequiredNetworkType(network)
                    .setRequiresCharging(chargingOnly)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            ).setBackoffCriteria(BackoffPolicy.LINEAR, SAFETY_NET.inWholeMinutes, TimeUnit.MINUTES)
            .build()

        internal fun downloads() = PeriodicWorkRequestBuilder<NewDownloadsWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
    }
}

/**
 * The queue without the foreground service: after a reboot, a kill, or for chapters that auto-translate found. Android gives it ten
 * minutes at a time and a budget per hour; the saved pages make sure that nothing is done twice.
 */
@HiltWorker
class QueueWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val runner: QueueRunner,
    private val store: QueueStore,
    private val scheduler: QueueScheduler,
    private val notification: QueueNotification,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = coroutineScope {
        // The service is at work; this is its safety net and stays in place.
        if (runner.isRunning) return@coroutineScope Result.retry()
        val shown = launch { store.jobs.collect(notification::show) }
        val report =
            try {
                runner.run()
            } finally {
                shown.cancel()
                // Not if the service took over: the notification is its own then.
                if (!runner.isRunning) notification.hide()
            }
        if (report.end == RunEnd.Busy) return@coroutineScope Result.retry()
        notification.result(report)
        scheduler.after(report.end, inWorker = true)
        Result.success()
    }
}

/** Scans the Mihon folder about once an hour and puts new chapters into the queue (auto-translate). */
@HiltWorker
class NewDownloadsWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val library: LibraryRepository,
    private val store: QueueStore,
    private val background: BackgroundSettingsRepository,
    private val scheduler: QueueScheduler,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = background.settings.first()
        if (!store.autoTranslates(settings)) {
            scheduler.lookForDownloads(false)
            return Result.success()
        }
        if (library.scanNow() !is ScanState.Done) return Result.success()
        val added = store.addNew(settings)
        if (added > 0) {
            Log.i("Queue", "auto-translate: $added new chapter(s)")
            scheduler.start()
        }
        return Result.success()
    }
}
