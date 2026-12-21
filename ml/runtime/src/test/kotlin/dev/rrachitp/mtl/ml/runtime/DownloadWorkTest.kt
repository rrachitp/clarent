package dev.rrachitp.mtl.ml.runtime

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.work.Data
import androidx.work.WorkInfo
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.download.DownloadWork
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import org.junit.Test
import java.util.UUID

/** M04.download-work: how WorkManager state and failures reach the Storage screen; model settings defaults. */
class DownloadWorkTest {
    @Test
    fun everyFailureSurvivesTheTripThroughWorkData() {
        val all =
            listOf(
                DownloadFailure.Http(404),
                DownloadFailure.Network("SocketTimeoutException: timeout"),
                DownloadFailure.Checksum(2),
                DownloadFailure.Offline,
                DownloadFailure.Size(100, 120),
                DownloadFailure.NoSpace(1_000_000, 5),
                DownloadFailure.NotHttps("http://x"),
            )
        for (f in all) assertThat(DownloadWork.readFailure(DownloadWork.failure(f))).isEqualTo(f)
        assertThat(DownloadWork.readFailure(Data.EMPTY)).isNull()
    }

    private fun info(
        state: WorkInfo.State,
        tags: Set<String> = setOf(DownloadWork.TAG),
        output: Data = Data.EMPTY,
        progress: Data = Data.EMPTY,
        attempts: Int = 0,
    ) = WorkInfo(UUID.randomUUID(), state, tags, output, progress, attempts)

    @Test
    fun workStatesMapToWhatTheUserSees() {
        assertThat(DownloadWork.state(null)).isEqualTo(DownloadState.None)
        assertThat(DownloadWork.state(info(WorkInfo.State.ENQUEUED, setOf(DownloadWork.TAG, DownloadWork.WIFI_TAG)))).isEqualTo(DownloadState.Queued(wifiOnly = true, retry = 0))
        assertThat(DownloadWork.state(info(WorkInfo.State.ENQUEUED, attempts = 2))).isEqualTo(DownloadState.Queued(wifiOnly = false, retry = 2))
        assertThat(DownloadWork.state(info(WorkInfo.State.RUNNING, progress = DownloadWork.progress(50, 200)))).isEqualTo(DownloadState.Running(50, 200))
        assertThat(DownloadWork.state(info(WorkInfo.State.FAILED, output = DownloadWork.failure(DownloadFailure.Checksum(2))))).isEqualTo(DownloadState.Failed(DownloadFailure.Checksum(2)))
        assertThat(DownloadWork.state(info(WorkInfo.State.SUCCEEDED))).isEqualTo(DownloadState.None)
        assertThat(DownloadWork.state(info(WorkInfo.State.CANCELLED))).isEqualTo(DownloadState.None)
    }

    @Test
    fun modelSettingsDefaultToWifiOnlyAndAutomaticAcceleration() {
        val d = DataStoreModelSettings.read(mutablePreferencesOf())
        assertThat(d).isEqualTo(ModelPrefs(wifiOnly = true, accelerator = AcceleratorPreference.AUTO))
        val p = mutablePreferencesOf(DataStoreModelSettings.KEY_WIFI to false, DataStoreModelSettings.KEY_ACCEL to "CPU_ONLY")
        assertThat(DataStoreModelSettings.read(p)).isEqualTo(ModelPrefs(false, AcceleratorPreference.CPU_ONLY))
        assertThat(DataStoreModelSettings.read(mutablePreferencesOf(DataStoreModelSettings.KEY_ACCEL to "NNAPI")).accelerator).isEqualTo(AcceleratorPreference.AUTO)
    }
}
