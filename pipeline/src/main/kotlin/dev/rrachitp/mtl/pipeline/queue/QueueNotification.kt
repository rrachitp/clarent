package dev.rrachitp.mtl.pipeline.queue

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.pipeline.R
import javax.inject.Inject
import javax.inject.Singleton

/** The notification while chapters are translated, with progress and a way to stop, and the one at the end. */
@Singleton
class QueueNotification
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) {
    /** Needed before a foreground service may start; shows the job being worked on, or that it is about to begin. */
    fun progress(jobs: List<QueueJob>): Notification {
        channel(CHANNEL_PROGRESS, R.string.queue_channel_progress, NotificationManager.IMPORTANCE_LOW)
        val job = jobs.firstOrNull { it.state == JobState.RUNNING }
        val b =
            NotificationCompat
                .Builder(context, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_stat_queue)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(open())
        if (job == null) {
            return b.setContentTitle(context.getString(R.string.queue_notification_waiting)).setProgress(0, 0, true).build()
        }
        val rest = jobs.count { it.state == JobState.QUEUED }
        if (rest > 0) b.setSubText(context.resources.getQuantityString(R.plurals.queue_notification_more, rest, rest))
        val progress = job.progress
        return b
            .setContentTitle(context.getString(R.string.queue_notification_title, job.seriesTitle, job.chapterTitle))
            .setContentText(status(job))
            .setProgress(100, ((progress ?: 0f) * 100).toInt(), progress == null)
            .addAction(0, context.getString(R.string.queue_notification_cancel), cancel(job.id))
            .build()
    }

    private fun status(job: QueueJob): String = when (job.stage) {
        null -> context.getString(R.string.queue_status_starting)
        JobStage.READ -> context.getString(R.string.queue_status_read, job.pagesDone, job.pagesTotal)
        JobStage.TRANSLATE -> context.getString(R.string.queue_status_translate, job.pagesDone, job.pagesTotal)
        JobStage.FINISH -> context.getString(R.string.queue_status_finish, job.pagesDone, job.pagesTotal)
        JobStage.SAVE -> context.getString(R.string.queue_status_save)
    }

    fun show(jobs: List<QueueJob>) = post(ID_PROGRESS, progress(jobs))

    fun hide() = NotificationManagerCompat.from(context).cancel(ID_PROGRESS)

    /** One line for everything a run did; nothing if it did nothing. */
    fun result(report: RunReport) {
        if (report.done + report.failed == 0) return
        channel(CHANNEL_RESULT, R.string.queue_channel_result, NotificationManager.IMPORTANCE_LOW)
        val done = context.resources.getQuantityString(R.plurals.queue_result_done, report.done, report.done)
        val failed = context.resources.getQuantityString(R.plurals.queue_result_failed, report.failed, report.failed)
        post(
            ID_RESULT,
            NotificationCompat
                .Builder(context, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_stat_queue)
                .setContentTitle(if (report.done > 0) done else failed)
                .setContentText(if (report.done > 0 && report.failed > 0) failed else context.getString(if (report.done > 0) R.string.queue_result_where else R.string.queue_result_look))
                .setAutoCancel(true)
                .setContentIntent(open())
                .build(),
        )
    }

    private fun post(
        id: Int,
        notification: Notification,
    ) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun channel(
        id: String,
        name: Int,
        importance: Int,
    ) = context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, context.getString(name), importance))

    private fun open(): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) }

    private fun cancel(jobId: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        jobId.hashCode(),
        Intent(context, QueueActionReceiver::class.java).setAction(QueueActionReceiver.CANCEL).putExtra(QueueActionReceiver.JOB, jobId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val ID_PROGRESS = 5001
        const val ID_RESULT = 5002
        const val CHANNEL_PROGRESS = "translation-progress"
        const val CHANNEL_RESULT = "translation-result"
    }
}
