package dev.rrachitp.mtl.ml.runtime.download

import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf

/** A model download as the UI sees it. */
sealed interface DownloadState {
    data object None : DownloadState

    /** Waiting to start: for the network the settings allow (Wi-Fi), or before a retry. */
    data class Queued(
        val wifiOnly: Boolean,
        val retry: Int,
        /** Why the last try failed, if it is known. */
        val lastFailure: DownloadFailure? = null,
    ) : DownloadState

    data class Running(
        val bytes: Long,
        val total: Long,
    ) : DownloadState

    data class Failed(
        val failure: DownloadFailure,
    ) : DownloadState
}

/** WorkManager Data keys and the mapping between work state and [DownloadState]. Pure, so it is unit-tested. */
object DownloadWork {
    const val TAG = "model-download"
    const val KEY_MODEL = "model"
    const val KEY_WIFI = "wifiOnly"
    const val KEY_BYTES = "bytes"
    const val KEY_TOTAL = "total"
    const val KEY_FAILURE = "failure"
    private const val KEY_A = "a"
    private const val KEY_B = "b"
    private const val KEY_MSG = "msg"

    fun uniqueName(modelId: String) = "$TAG-$modelId"

    fun modelTag(modelId: String) = "$TAG:$modelId"

    fun input(
        modelId: String,
        wifiOnly: Boolean,
    ): Data = workDataOf(KEY_MODEL to modelId, KEY_WIFI to wifiOnly)

    fun progress(
        bytes: Long,
        total: Long,
    ): Data = workDataOf(KEY_BYTES to bytes, KEY_TOTAL to total)

    fun failure(f: DownloadFailure): Data = when (f) {
        is DownloadFailure.Http -> workDataOf(KEY_FAILURE to "http", KEY_A to f.code.toLong())
        is DownloadFailure.Network -> workDataOf(KEY_FAILURE to "network", KEY_MSG to f.message.take(200))
        is DownloadFailure.Checksum -> workDataOf(KEY_FAILURE to "checksum", KEY_A to f.attempts.toLong())
        is DownloadFailure.Size -> workDataOf(KEY_FAILURE to "size", KEY_A to f.expected, KEY_B to f.got)
        is DownloadFailure.NoSpace -> workDataOf(KEY_FAILURE to "nospace", KEY_A to f.neededBytes, KEY_B to f.freeBytes)
        DownloadFailure.Offline -> workDataOf(KEY_FAILURE to "offline")
        is DownloadFailure.NotHttps -> workDataOf(KEY_FAILURE to "nothttps", KEY_MSG to f.url.take(200))
    }

    fun readFailure(d: Data): DownloadFailure? {
        val a = d.getLong(KEY_A, 0)
        val b = d.getLong(KEY_B, 0)
        return when (d.getString(KEY_FAILURE)) {
            "http" -> DownloadFailure.Http(a.toInt())
            "network" -> DownloadFailure.Network(d.getString(KEY_MSG).orEmpty())
            "checksum" -> DownloadFailure.Checksum(a.toInt())
            "size" -> DownloadFailure.Size(a, b)
            "nospace" -> DownloadFailure.NoSpace(a, b)
            "offline" -> DownloadFailure.Offline
            "nothttps" -> DownloadFailure.NotHttps(d.getString(KEY_MSG).orEmpty())
            null -> null
            else -> DownloadFailure.Network("unknown failure")
        }
    }

    /** The state of the newest work item for one model (null info = never downloaded). */
    fun state(info: WorkInfo?): DownloadState {
        if (info == null) return DownloadState.None
        return when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
                DownloadState.Queued(wifiOnly = info.tags.contains(WIFI_TAG), retry = info.runAttemptCount)

            WorkInfo.State.RUNNING -> {
                val total = info.progress.getLong(KEY_TOTAL, 0)
                DownloadState.Running(info.progress.getLong(KEY_BYTES, 0), total)
            }

            WorkInfo.State.FAILED -> DownloadState.Failed(readFailure(info.outputData) ?: DownloadFailure.Network("stopped"))

            WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> DownloadState.None
        }
    }

    /** Tag on work that waits for Wi-Fi (the constraint itself is not readable from WorkInfo). */
    const val WIFI_TAG = "$TAG:wifi"
}
