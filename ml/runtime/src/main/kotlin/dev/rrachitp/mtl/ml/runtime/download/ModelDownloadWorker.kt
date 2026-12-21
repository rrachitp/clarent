package dev.rrachitp.mtl.ml.runtime.download

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog

/**
 * Downloads one model in the background (WorkManager: survives the app closing and reboots; waits for Wi-Fi when
 * the setting says so). Stopping the work keeps the bytes already written, so the next run resumes. Network and
 * server errors are retried with exponential backoff up to [MAX_RUNS] runs; a checksum that fails twice, too little
 * space or a non-HTTPS URL fail at once with the reason in the output data.
 */
@HiltWorker
class ModelDownloadWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val catalog: ModelCatalog,
    private val downloader: ModelDownloader,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(DownloadWork.KEY_MODEL) ?: return Result.failure()
        val spec = catalog.find(id) ?: return Result.failure(DownloadWork.failure(DownloadFailure.Network("model $id is not in the model list")))
        Log.i(TAG, "download $id v${spec.version} (${spec.sizeBytes} bytes), run ${runAttemptCount + 1}")
        setProgress(DownloadWork.progress(0, spec.sizeBytes))
        DownloadNotes.clear(id)
        val notification = if (spec.sizeBytes >= DownloadNotification.FROM_BYTES) DownloadNotification(applicationContext, spec, this.id) else null
        if (notification != null) {
            try {
                setForeground(notification.foregroundInfo())
            } catch (e: IllegalStateException) {
                // Not allowed when the work starts in the background (after a reboot, say). It then runs in pieces of ten
                // minutes, and every piece continues where the last one ended.
                Log.w(TAG, "download $id runs without a notification (${e.javaClass.simpleName})")
            }
        }
        val result =
            QuickRetries.run {
                downloader.download(spec) { bytes, total ->
                    setProgressAsync(DownloadWork.progress(bytes, total))
                    notification?.update(bytes, total)
                }
            }
        return when (result) {
            is DownloadResult.Installed -> {
                Log.i(TAG, "download $id done: ${result.downloadedBytes} bytes, resumed from ${result.resumedFromBytes}, ${result.attempts} attempt(s)")
                Result.success()
            }

            is DownloadResult.Failed -> {
                val f = result.failure
                if (f.retryable && runAttemptCount + 1 < MAX_RUNS) {
                    Log.w(TAG, "download $id: $f, retrying later")
                    DownloadNotes.failed(id, f)
                    Result.retry()
                } else {
                    Log.e(TAG, "download $id failed: $f")
                    Result.failure(DownloadWork.failure(f))
                }
            }
        }
    }

    companion object {
        private const val TAG = "Models"
        const val MAX_RUNS = 6
    }
}
