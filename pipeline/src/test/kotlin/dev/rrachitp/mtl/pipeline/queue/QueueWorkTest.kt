package dev.rrachitp.mtl.pipeline.queue

import android.app.Application
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.time.Duration.Companion.minutes

/** M11.background: what is declared and asked of Android, and what the notification says. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class QueueWorkTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Read from the manifest itself: Robolectric's package manager knows only what it was told. */
    @Test
    fun theServiceIsDeclaredWithBothTypesAndNothingIsExported() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertThat(manifest).contains("android:foregroundServiceType=\"mediaProcessing|dataSync\"")
        assertThat(manifest).contains("FOREGROUND_SERVICE_MEDIA_PROCESSING")
        assertThat(manifest).doesNotContain("android:exported=\"true\"")
        val info = context.packageManager.getServiceInfo(android.content.ComponentName(context, TranslationService::class.java), PackageManager.GET_META_DATA)
        assertThat(info.foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertThat(info.exported).isFalse()
    }

    class PlainService : Service() {
        override fun onBind(intent: Intent?) = null
    }

    /** M11.fix.service-type: the type has to reach Android. A helper of AndroidX dropped it, and Android 16 refused the service (CI run 51076188472). */
    @Test
    fun theServiceTypeReachesAndroid() {
        val service = Robolectric.buildService(PlainService::class.java).create().get()
        service.goForeground(QueueNotification(context).progress(emptyList()))
        assertThat(service.foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
    }

    @Test
    fun theWorkerWaitsForWhatTheJobNeeds() {
        val r = AndroidQueueScheduler.request(5.minutes, NetworkType.CONNECTED, chargingOnly = true).workSpec
        assertThat(r.initialDelay).isEqualTo(300_000)
        assertThat(r.constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)
        assertThat(r.constraints.requiresCharging()).isTrue()
        assertThat(r.constraints.requiresBatteryNotLow()).isTrue()
        assertThat(AndroidQueueScheduler.request(5.minutes, NetworkType.NOT_REQUIRED, chargingOnly = false).workSpec.constraints.requiresCharging()).isFalse()
        assertThat(AndroidQueueScheduler.downloads().workSpec.intervalDuration).isEqualTo(3_600_000)
    }

    private fun job(
        id: Long,
        state: JobState,
    ) = QueueJob(id, id, 1, "Series", "Chapter $id", state, pagesTotal = 10)

    @Test
    fun theNotificationSaysWhatIsDoneAndCanCancel() {
        val n = QueueNotification(context)
        val running = n.progress(listOf(job(1, JobState.RUNNING).copy(stage = JobStage.TRANSLATE, pagesDone = 4), job(2, JobState.QUEUED), job(3, JobState.DONE)))
        assertThat(running.extras.getCharSequence("android.title").toString()).isEqualTo("Series · Chapter 1")
        assertThat(running.extras.getCharSequence("android.text").toString()).isEqualTo("Translating: 4 of 10 pages")
        assertThat(running.extras.getCharSequence("android.subText").toString()).isEqualTo("1 more waiting")
        assertThat(running.extras.getInt("android.progress")).isEqualTo(46)
        val intent = shadowOf(running.actions.single().actionIntent).savedIntent
        assertThat(intent.component!!.className).isEqualTo(QueueActionReceiver::class.java.name)
        assertThat(intent.getLongExtra(QueueActionReceiver.JOB, 0)).isEqualTo(1)
        assertThat(n.progress(emptyList()).extras.getCharSequence("android.title").toString()).isEqualTo("Getting ready to translate")
    }

    @Test
    fun theResultIsOneLine() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val n = QueueNotification(context)
        n.result(RunReport(RunEnd.Empty))
        assertThat(shadowOf(manager).size()).isEqualTo(0)
        n.result(RunReport(RunEnd.Empty, done = 2, failed = 1))
        val shown = shadowOf(manager).getNotification(QueueNotification.ID_RESULT)
        assertThat(shown.extras.getCharSequence("android.title").toString()).isEqualTo("2 chapters translated")
        assertThat(shown.extras.getCharSequence("android.text").toString()).isEqualTo("1 chapter could not be translated")
    }
}
