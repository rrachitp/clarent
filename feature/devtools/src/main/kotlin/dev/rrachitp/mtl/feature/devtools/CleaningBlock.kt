package dev.rrachitp.mtl.feature.devtools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.ml.inpaint.WithoutModel

/** Text removal on the overlay (M09): a button, then what was done and a before/after switch for the page below. */
@Composable
internal fun CleaningBlock(
    cleaning: OverlayCleaning,
    showCleaned: Boolean,
    onEvent: (OverlayEvent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l)
            .testTag("overlay_cleaning"),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        val body = MaterialTheme.typography.bodyMedium
        when (cleaning) {
            OverlayCleaning.Idle ->
                FilledTonalButton(onClick = { onEvent(OverlayEvent.RemoveText) }, modifier = Modifier.testTag("overlay_clean")) { Text(stringResource(R.string.overlay_clean)) }

            is OverlayCleaning.Running -> {
                Text(stringResource(R.string.overlay_cleaning_running, cleaning.done, cleaning.total), style = body)
                LinearProgressIndicator(progress = { if (cleaning.total == 0) 0f else cleaning.done.toFloat() / cleaning.total }, modifier = Modifier.fillMaxWidth())
            }

            is OverlayCleaning.Failed -> {
                Text(stringResource(R.string.overlay_cleaning_failed_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(cleaning.message, style = body)
                OutlinedButton(onClick = { onEvent(OverlayEvent.RemoveText) }) { Text(stringResource(R.string.overlay_retry)) }
            }

            is OverlayCleaning.Done -> {
                Text(
                    stringResource(R.string.overlay_cleaning_result, cleaning.plain, cleaning.pattern, cleaning.model),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("overlay_cleaning_result"),
                )
                Text(
                    if (cleaning.ranOn != null) stringResource(R.string.overlay_cleaning_stats_model, cleaning.totalMs.toInt(), cleaning.ranOn) else stringResource(R.string.overlay_cleaning_stats, cleaning.totalMs.toInt()),
                    style = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cleaning.skipped > 0) Text(stringResource(R.string.overlay_cleaning_skipped, cleaning.skipped), style = body)
                val why =
                    when (val w = cleaning.withoutModel) {
                        null -> null
                        WithoutModel.NotInstalled -> stringResource(R.string.overlay_cleaning_no_model)
                        is WithoutModel.NoMemory -> stringResource(R.string.overlay_cleaning_no_memory)
                        is WithoutModel.Broken -> stringResource(R.string.overlay_cleaning_broken, w.errors.firstOrNull().orEmpty())
                    }
                if (why != null) Text(why, style = body, modifier = Modifier.testTag("overlay_cleaning_why"))
                val labels = mapOf(false to stringResource(R.string.overlay_show_original), true to stringResource(R.string.overlay_show_cleaned))
                ChoiceChips(
                    options = listOf(false, true),
                    selected = showCleaned,
                    label = { labels.getValue(it) },
                    onSelect = { onEvent(OverlayEvent.ShowCleaned(it)) },
                    testTagPrefix = "overlay_show_cleaned",
                )
            }
        }
    }
}

/** The text removal part alone, for screenshot tests. */
@Composable
fun CleaningPreview(cleaning: OverlayCleaning) = CleaningBlock(cleaning, showCleaned = true, onEvent = {})
