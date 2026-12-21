package dev.rrachitp.mtl.feature.devtools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage

/** Text recognition on the overlay (M06): a button, then the page's text in reading order, numbered as on the page. */
@Composable
internal fun ReadingBlock(
    reading: OverlayReading,
    onEvent: (OverlayEvent) -> Unit,
    onOpenStorage: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l)
            .testTag("overlay_reading"),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        val body = MaterialTheme.typography.bodyMedium
        when (reading) {
            OverlayReading.Idle ->
                FilledTonalButton(onClick = { onEvent(OverlayEvent.ReadText) }, modifier = Modifier.testTag("overlay_read")) { Text(stringResource(R.string.overlay_read)) }

            is OverlayReading.Running -> {
                Text(stringResource(R.string.overlay_reading_running, reading.done, reading.total), style = body)
                LinearProgressIndicator(progress = { if (reading.total == 0) 0f else reading.done.toFloat() / reading.total }, modifier = Modifier.fillMaxWidth())
            }

            is OverlayReading.NoModel -> {
                Text(stringResource(R.string.overlay_reading_no_model_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (reading.modelName != null) stringResource(R.string.overlay_no_model, reading.modelName) else stringResource(R.string.overlay_reading_no_model_unknown),
                    style = body,
                )
                FilledTonalButton(onClick = onOpenStorage) { Text(stringResource(R.string.overlay_open_storage)) }
            }

            is OverlayReading.Failed -> {
                Text(stringResource(R.string.overlay_reading_failed_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(reading.message, style = body)
                OutlinedButton(onClick = { onEvent(OverlayEvent.ReadText) }) { Text(stringResource(R.string.overlay_retry)) }
            }

            is OverlayReading.Done -> {
                Text(
                    stringResource(R.string.overlay_reading_result, stringResource(reading.language.label()), stringResource(reading.direction.label())),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("overlay_reading_result"),
                )
                Text(
                    stringResource(R.string.overlay_reading_stats, reading.texts.size, reading.totalMs.toInt(), reading.ranOn),
                    style = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                        reading.texts.forEach { t ->
                            Text(stringResource(R.string.overlay_reading_line, t.number, t.text, t.confidence), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("overlay_text_${t.number}"))
                        }
                    }
                }
            }
        }
    }
}

private fun TextLanguage.label() = when (this) {
    TextLanguage.JAPANESE -> R.string.overlay_lang_japanese
    TextLanguage.CHINESE_SIMPLIFIED -> R.string.overlay_lang_simplified
    TextLanguage.CHINESE_TRADITIONAL -> R.string.overlay_lang_traditional
    TextLanguage.UNKNOWN -> R.string.overlay_lang_unknown
}

private fun ReadingDirection.label() = when (this) {
    ReadingDirection.RIGHT_TO_LEFT -> R.string.overlay_order_rtl
    ReadingDirection.LEFT_TO_RIGHT -> R.string.overlay_order_ltr
    ReadingDirection.TOP_TO_BOTTOM -> R.string.overlay_order_ttb
}

/** The reading part alone, for screenshot tests. */
@Composable
fun ReadingPreview(reading: OverlayReading) = ReadingBlock(reading, onEvent = {}, onOpenStorage = {})
