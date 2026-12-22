package dev.rrachitp.mtl.feature.queue

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.designsystem.component.ProgressItem
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.JobOrigin
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Where the button of a failed job leads. */
enum class QueueFix { FOLDER, MODELS, TRANSLATION }

@Composable
fun QueueRoute(
    onFix: (QueueFix) -> Unit,
    viewModel: QueueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    QueueScreen(state, viewModel::onEvent, onFix)
}

/** The Queue tab: running, waiting, failed and finished chapters. Every state is said in words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    state: QueueUiState,
    onEvent: (QueueEvent) -> Unit,
    onFix: (QueueFix) -> Unit,
    modifier: Modifier = Modifier,
) {
    var askCancelAll by rememberSaveable { mutableStateOf(false) }
    val active = state.running.size + state.waiting.size
    Scaffold(
        modifier = modifier.testTag("screen_queue"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.queue_title)) },
                actions = {
                    if (active > 1) {
                        IconButton(onClick = { askCancelAll = true }, modifier = Modifier.testTag("queue_cancel_all")) {
                            Icon(painterResource(DsR.drawable.ic_ms_close), stringResource(R.string.queue_cancel_all))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (!state.loaded) return@Scaffold
        if (state.isEmpty) {
            EmptyState(
                stringResource(R.string.queue_empty_title),
                stringResource(R.string.queue_empty_hint),
                Modifier.padding(padding).testTag("queue_empty"),
                painterResource(DsR.drawable.ic_ms_translate),
            )
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("queue_list"), contentPadding = PaddingValues(bottom = Tokens.spacing.xxl)) {
            state.block?.let { block -> item(key = "block") { Blocked(block) } }
            section("running", R.string.queue_running, state.running) { Running(it, onEvent) }
            section("waiting", R.string.queue_waiting, state.waiting) { Waiting(it, onEvent) }
            section("failed", R.string.queue_failed, state.failed) { Failed(it, onEvent, onFix) }
            section("finished", R.string.queue_finished, state.finished, { TextButton(onClick = { onEvent(QueueEvent.ClearFinished) }, modifier = Modifier.testTag("queue_clear")) { Text(stringResource(R.string.queue_clear)) } }) { Finished(it) }
        }
    }
    if (askCancelAll) {
        AlertDialog(
            onDismissRequest = { askCancelAll = false },
            title = { Text(stringResource(R.string.queue_cancel_all_title)) },
            text = { Text(pluralStringResource(R.plurals.queue_cancel_all_text, active, active)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askCancelAll = false
                        onEvent(QueueEvent.CancelAll)
                    },
                    modifier = Modifier.testTag("queue_cancel_all_confirm"),
                ) { Text(stringResource(R.string.queue_cancel_all)) }
            },
            dismissButton = { TextButton(onClick = { askCancelAll = false }) { Text(stringResource(R.string.queue_keep)) } },
        )
    }
}

private fun LazyListScope.section(
    key: String,
    title: Int,
    jobs: List<QueueJob>,
    action: @Composable () -> Unit = {},
    row: @Composable (QueueJob) -> Unit,
) {
    if (jobs.isEmpty()) return
    item(key = key) {
        Row(
            Modifier.fillMaxWidth().padding(start = Tokens.spacing.l, end = Tokens.spacing.s, top = Tokens.spacing.l).testTag("queue_section_$key"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(title, jobs.size),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            action()
        }
    }
    items(jobs, key = { it.id }) { row(it) }
}

@Composable
private fun Blocked(block: QueueBlock) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(Tokens.spacing.l).semantics { liveRegion = LiveRegionMode.Polite }.testTag("queue_block"),
    ) {
        Row(Modifier.padding(Tokens.spacing.l), horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(DsR.drawable.ic_ms_schedule), null)
            Text(
                stringResource(
                    when (block) {
                        QueueBlock.HOT -> R.string.queue_block_hot
                        QueueBlock.BATTERY_LOW -> R.string.queue_block_battery
                        QueueBlock.NOT_CHARGING -> R.string.queue_block_charging
                        QueueBlock.NOT_ON_WIFI -> R.string.queue_block_wifi
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun title(job: QueueJob) = stringResource(R.string.queue_job_title, job.seriesTitle, job.chapterTitle)

@Composable
private fun Running(
    job: QueueJob,
    onEvent: (QueueEvent) -> Unit,
) = ProgressItem(
    title = title(job),
    status =
    when (job.stage) {
        null -> stringResource(R.string.queue_stage_starting)
        JobStage.READ -> stringResource(R.string.queue_stage_read, job.pagesDone, job.pagesTotal)
        JobStage.TRANSLATE -> stringResource(R.string.queue_stage_translate, job.pagesDone, job.pagesTotal)
        JobStage.FINISH -> stringResource(R.string.queue_stage_finish, job.pagesDone, job.pagesTotal)
        JobStage.SAVE -> stringResource(R.string.queue_stage_save)
    },
    progress = job.progress,
    cancelLabel = stringResource(R.string.queue_cancel),
    onCancel = { onEvent(QueueEvent.Cancel(job.id)) },
    modifier = Modifier.testTag("queue_job_${job.id}"),
)

@Composable
private fun Waiting(
    job: QueueJob,
    onEvent: (QueueEvent) -> Unit,
) {
    val waits = job.problem?.let { p ->
        val time = if (job.notBefore > 0) DateUtils.formatDateTime(LocalContext.current, job.notBefore, DateUtils.FORMAT_SHOW_TIME) else null
        val why = stringResource(p.message())
        if (time == null) why else stringResource(R.string.queue_waits_until, why, time)
    }
    val auto = if (job.origin == JobOrigin.AUTO) stringResource(R.string.queue_auto) else null
    JobRow(job, listOfNotNull(waits, auto).joinToString(" ").ifEmpty { stringResource(R.string.queue_pages, job.pagesTotal) }) {
        if (job.problem != null) TextButton(onClick = { onEvent(QueueEvent.Retry(job.id)) }) { Text(stringResource(R.string.queue_now)) }
        TextButton(onClick = { onEvent(QueueEvent.Cancel(job.id)) }, modifier = Modifier.testTag("queue_cancel_${job.id}")) { Text(stringResource(R.string.queue_cancel)) }
    }
}

@Composable
private fun Failed(
    job: QueueJob,
    onEvent: (QueueEvent) -> Unit,
    onFix: (QueueFix) -> Unit,
) {
    val problem = job.problem ?: JobProblem.INTERNAL
    JobRow(job, stringResource(problem.message()), job.detail, error = true) {
        val fix = problem.fix()
        if (fix != null) {
            FilledTonalButton(onClick = { onFix(fix) }, modifier = Modifier.testTag("queue_fix_${job.id}")) {
                Text(
                    stringResource(
                        when (fix) {
                            QueueFix.FOLDER -> R.string.queue_fix_folder
                            QueueFix.MODELS -> R.string.queue_fix_models
                            QueueFix.TRANSLATION -> R.string.queue_fix_translation
                        },
                    ),
                )
            }
        }
        TextButton(onClick = { onEvent(QueueEvent.Retry(job.id)) }, modifier = Modifier.testTag("queue_retry_${job.id}")) { Text(stringResource(R.string.queue_retry)) }
        TextButton(onClick = { onEvent(QueueEvent.Cancel(job.id)) }) { Text(stringResource(R.string.queue_remove)) }
    }
}

@Composable
private fun Finished(job: QueueJob) = JobRow(
    job,
    if (job.pagesKept > 0) pluralStringResource(R.plurals.queue_done_kept, job.pagesKept, job.pagesKept) else stringResource(R.string.queue_done),
)

@Composable
private fun JobRow(
    job: QueueJob,
    status: String,
    detail: String? = null,
    error: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s).testTag("queue_job_${job.id}")) {
        Text(title(job), style = MaterialTheme.typography.titleSmall)
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if (!detail.isNullOrBlank()) Text(stringResource(R.string.queue_detail, detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (actions != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) { actions() }
    }
}

internal fun JobProblem.message(): Int = when (this) {
    JobProblem.NO_CONNECTION -> R.string.queue_problem_connection
    JobProblem.SERVICE_BUSY -> R.string.queue_problem_busy
    JobProblem.NOT_ENOUGH_MEMORY -> R.string.queue_problem_memory
    JobProblem.MODELS_MISSING -> R.string.queue_problem_models
    JobProblem.NO_TRANSLATOR -> R.string.queue_problem_translator
    JobProblem.KEY_REFUSED -> R.string.queue_problem_key
    JobProblem.TRANSLATION_FAILED -> R.string.queue_problem_translation
    JobProblem.NO_WRITE_ACCESS -> R.string.queue_problem_write
    JobProblem.STORAGE_FULL -> R.string.queue_problem_full
    JobProblem.FOLDER_LOST -> R.string.queue_problem_folder
    JobProblem.NOT_SAVED -> R.string.queue_problem_save
    JobProblem.CHAPTER_UNREADABLE -> R.string.queue_problem_chapter
    JobProblem.APP_KILLED -> R.string.queue_problem_killed
    JobProblem.INTERNAL -> R.string.queue_problem_internal
}

internal fun JobProblem.fix(): QueueFix? = when (this) {
    JobProblem.NO_WRITE_ACCESS, JobProblem.FOLDER_LOST -> QueueFix.FOLDER
    JobProblem.MODELS_MISSING -> QueueFix.MODELS
    JobProblem.NO_TRANSLATOR, JobProblem.KEY_REFUSED, JobProblem.TRANSLATION_FAILED -> QueueFix.TRANSLATION
    else -> null
}

@Preview
@Composable
private fun QueuePreview() = MtlTheme { QueueScreen(QueueSamples.busy(), onEvent = {}, onFix = {}) }
