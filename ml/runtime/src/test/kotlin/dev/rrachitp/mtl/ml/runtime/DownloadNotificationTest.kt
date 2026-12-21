package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.download.DownloadNotification
import org.junit.Test
import java.io.File

/** M08.download: big downloads show a notification, which is what lets them run longer than ten minutes. */
class DownloadNotificationTest {
    @Test
    fun percentOfGigabytes() {
        assertThat(DownloadNotification.percent(0, 2_481_831_936)).isEqualTo(0)
        assertThat(DownloadNotification.percent(2_481_831_935, 2_481_831_936)).isEqualTo(99)
        assertThat(DownloadNotification.percent(2_481_831_936, 2_481_831_936)).isEqualTo(100)
        assertThat(DownloadNotification.percent(5, 0)).isEqualTo(0)
    }

    /** Android refuses a foreground service whose type or permission is not declared, and only at run time. */
    @Test
    fun theForegroundServiceIsDeclared() {
        val m = File(System.getProperty("mtl.repoRoot") ?: "../..", "ml/runtime/src/main/AndroidManifest.xml").readText()
        assertThat(m).contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
        assertThat(m).containsMatch("SystemForegroundService\"\\s+android:foregroundServiceType=\"dataSync\"")
    }
}
