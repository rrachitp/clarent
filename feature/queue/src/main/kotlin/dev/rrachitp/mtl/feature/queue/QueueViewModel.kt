package dev.rrachitp.mtl.feature.queue

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class QueueUiState(
    val loaded: Boolean = false,
    val running: List<QueueJob> = emptyList(),
    val waiting: List<QueueJob> = emptyList(),
    /** Newest first, like [finished]. */
    val failed: List<QueueJob> = emptyList(),
    val finished: List<QueueJob> = emptyList(),
    /** Why nothing is worked on although chapters wait. */
    val block: QueueBlock? = null,
) {
    val isEmpty: Boolean get() = running.isEmpty() && waiting.isEmpty() && failed.isEmpty() && finished.isEmpty()

    companion object {
        fun of(
            jobs: List<QueueJob>,
            block: QueueBlock?,
        ): QueueUiState {
            val by = jobs.groupBy { it.state }

            fun newest(state: JobState) = by[state].orEmpty().sortedByDescending { it.updatedAt }
            return QueueUiState(true, by[JobState.RUNNING].orEmpty(), by[JobState.QUEUED].orEmpty(), newest(JobState.FAILED), newest(JobState.DONE), block)
        }
    }
}

sealed interface QueueEvent {
    data class Cancel(
        val jobId: Long,
    ) : QueueEvent

    data class Retry(
        val jobId: Long,
    ) : QueueEvent

    data object CancelAll : QueueEvent

    data object ClearFinished : QueueEvent
}

@HiltViewModel
class QueueViewModel
@Inject
constructor(
    private val queue: TranslationQueue,
) : ViewModel() {
    val state: StateFlow<QueueUiState> = combine(queue.jobs, queue.block, QueueUiState::of).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QueueUiState())

    fun onEvent(event: QueueEvent) {
        viewModelScope.launch {
            when (event) {
                is QueueEvent.Cancel -> queue.cancel(event.jobId)
                is QueueEvent.Retry -> queue.retry(event.jobId)
                QueueEvent.CancelAll -> queue.cancelAll()
                QueueEvent.ClearFinished -> queue.clearFinished()
            }
        }
    }
}
