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

/** The last step on the overlay (M10): translate the text that was read, set it on the cleaned page, and show the result. */
@Composable
internal fun LetteringBlock(
    lettering: OverlayLettering,
    showLettered: Boolean,
    onEvent: (OverlayEvent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l)
            .testTag("overlay_lettering"),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        val body = MaterialTheme.typography.bodyMedium
        when (lettering) {
            OverlayLettering.Idle ->
                FilledTonalButton(onClick = { onEvent(OverlayEvent.SetEnglish) }, modifier = Modifier.testTag("overlay_letter")) { Text(stringResource(R.string.overlay_letter)) }

            is OverlayLettering.Running -> {
                Text(stringResource(if (lettering.translated) R.string.overlay_lettering_setting else R.string.overlay_lettering_translating), style = body)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            is OverlayLettering.Failed -> {
                Text(stringResource(R.string.overlay_lettering_failed_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(lettering.message, style = body, modifier = Modifier.testTag("overlay_lettering_failure"))
                OutlinedButton(onClick = { onEvent(OverlayEvent.SetEnglish) }) { Text(stringResource(R.string.overlay_retry)) }
            }

            is OverlayLettering.Done -> {
                Text(
                    stringResource(R.string.overlay_lettering_result, lettering.texts, lettering.small, lettering.overflowing),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("overlay_lettering_result"),
                )
                Text(
                    stringResource(R.string.overlay_lettering_stats, lettering.translateMs.toInt(), lettering.translator, lettering.finishMs.toInt()),
                    style = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val labels = mapOf(false to stringResource(R.string.overlay_show_original), true to stringResource(R.string.overlay_show_lettered))
                ChoiceChips(
                    options = listOf(false, true),
                    selected = showLettered,
                    label = { labels.getValue(it) },
                    onSelect = { onEvent(OverlayEvent.ShowLettered(it)) },
                    testTagPrefix = "overlay_show_lettered",
                )
            }
        }
    }
}

/** This part alone, for screenshot tests. */
@Composable
fun LetteringPreview(lettering: OverlayLettering) = LetteringBlock(lettering, showLettered = true, onEvent = {})
