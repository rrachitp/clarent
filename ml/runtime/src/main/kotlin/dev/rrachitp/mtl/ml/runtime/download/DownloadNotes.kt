package dev.rrachitp.mtl.ml.runtime.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Why a waiting download last failed. WorkManager keeps no reason for work it will retry; this lives as long as the app does. */
object DownloadNotes {
    private val notes = MutableStateFlow<Map<String, DownloadFailure>>(emptyMap())
    val lastFailures: StateFlow<Map<String, DownloadFailure>> = notes.asStateFlow()

    fun failed(
        modelId: String,
        failure: DownloadFailure,
    ) = notes.update { it + (modelId to failure) }

    fun clear(modelId: String) = notes.update { it - modelId }
}
