package dev.rrachitp.mtl.pipeline.queue

import android.app.ForegroundServiceTypeException
import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dagger.hilt.android.AndroidEntryPoint
import dev.rrachitp.mtl.core.data.ApplicationScope
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes

/**
 * Runs the queue in the foreground, started while the app is on screen. Not a WorkManager worker: since Android 16 those have only
 * about 20 minutes an hour, with a notification or not (ADR 0015). Android allows this service six hours a day in the background; when they
 * are over, or the service can't start, [QueueScheduler] lets WorkManager go on in small pieces.
 */
@AndroidEntryPoint
class TranslationService : Service() {
    @Inject lateinit var runner: QueueRunner

    @Inject lateinit var store: QueueStore

    @Inject lateinit var scheduler: QueueScheduler

    @Inject lateinit var notification: QueueNotification

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null
    private var newest = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        newest = startId
        try {
            goForeground(notification.progress(emptyList()))
        } catch (e: IllegalStateException) {
            // The six hours are used up, or the app left the screen a moment ago.
            if (Build.VERSION.SDK_INT >= 34 && e is ForegroundServiceTypeException) {
                // Our own mistake, not Android's timing: the worker goes on, but far slower.
                Log.e(TAG, "the service's type was refused", e)
            } else {
                Log.w(TAG, "the service may not run now (${e.javaClass.simpleName})")
            }
            scheduler.inBackground()
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive == true) runner.wake() else work = scope.launch { work() }
        // Not restarted by Android: the worker that was scheduled as a safety net goes on, or the next start of the app.
        return START_NOT_STICKY
    }

    private suspend fun work() {
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:queue").apply { setReferenceCounted(false) }
        scheduler.safetyNet()
        while (true) {
            val id = newest
            val shown =
                scope.launch {
                    store.jobs.collect {
                        // Renewed with every page; a page never takes this long, so a job that hangs lets the phone sleep again.
                        wakeLock?.acquire(LOCK.inWholeMilliseconds)
                        notification.show(it)
                    }
                }
            val report = runner.takeOver(PATIENCE)
            // Before the service ends: shown any later, the notification would stay.
            shown.cancelAndJoin()
            notification.result(report)
            // False if another start came in meanwhile: its job may have been added after the queue was found empty.
            if (stopSelfResult(id)) {
                scheduler.after(report.end)
                break
            }
        }
    }

    /** Android 15 and later: the six hours are over. There are only seconds to stop. */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        Log.w(TAG, "the service's time is used up, going on in the background")
        scheduler.inBackground()
        stopSelf()
    }

    override fun onDestroy() {
        // A running job is put back into the queue by the runner.
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "Queue"
        val PATIENCE = 10.minutes
        val LOCK = 10.minutes
    }
}

/**
 * mediaProcessing exists since Android 15; before, dataSync covers "local file processing" and has no time limit. Not ServiceCompat: in
 * core 1.20.0 it removes every type newer than Android 14, and Android 14 and later refuse a service without one (M11.fix.service-type).
 */
internal fun Service.goForeground(notification: Notification) {
    val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    startForeground(QueueNotification.ID_PROGRESS, notification, type)
}

/** "Cancel" on the notification. Not exported: only the app's own notification can send this. */
@AndroidEntryPoint
class QueueActionReceiver : BroadcastReceiver() {
    @Inject lateinit var queue: TranslationQueue

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getLongExtra(JOB, -1)
        if (intent.action != CANCEL || id < 0) return
        val pending = goAsync()
        scope.launch {
            try {
                queue.cancel(id)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val CANCEL = "queue.cancel"
        const val JOB = "job"
    }
}
