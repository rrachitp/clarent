package dev.rrachitp.mtl.ml.runtime.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import dev.rrachitp.mtl.ml.runtime.R
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import java.util.UUID

/**
 * The notification of a big download. Android stops ordinary background work after ten minutes; work with a notification
 * (a foreground service of the type dataSync) may go on. The download itself also works when notifications are not allowed.
 */
internal class DownloadNotification(
    private val context: Context,
    private val spec: ModelSpec,
    private val work: UUID,
) {
    private val id = BASE_ID + spec.id.hashCode().mod(1000)
    private var shown = -1

    fun foregroundInfo(percent: Int = 0): ForegroundInfo {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.download_channel), NotificationManager.IMPORTANCE_LOW)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        shown = percent
        return ForegroundInfo(id, build(percent), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    /** Called for every progress report; shows whole percents only. */
    fun update(
        bytes: Long,
        total: Long,
    ) {
        val percent = percent(bytes, total)
        if (percent == shown) return
        shown = percent
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33) return
        NotificationManagerCompat.from(context).notify(id, build(percent))
    }

    private fun build(percent: Int): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        return NotificationCompat
            .Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.download_notification_title, spec.name))
            .setContentText(context.getString(R.string.download_notification_text, percent))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) })
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, context.getString(R.string.download_notification_cancel), WorkManager.getInstance(context).createCancelPendingIntent(work))
            .build()
    }

    companion object {
        private const val CHANNEL = "model-downloads"
        private const val BASE_ID = 4000

        /** Smaller models are done long before the ten minutes are over. */
        const val FROM_BYTES = 100L * 1024 * 1024

        fun percent(
            bytes: Long,
            total: Long,
        ): Int = if (total <= 0) 0 else (bytes * 100 / total).toInt().coerceIn(0, 100)
    }
}
