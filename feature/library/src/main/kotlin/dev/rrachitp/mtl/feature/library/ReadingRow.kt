package dev.rrachitp.mtl.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.AutoTranslateChoice
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.SourceLanguage

/** The series' reading order (M06): what is used now, and a dialog to change it. */
@Composable
internal fun ReadingRow(
    series: LibrarySeries,
    onReading: (ReadingChoice) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val auto = stringResource(if (series.language == SourceLanguage.JAPANESE) R.string.reading_auto_japanese else R.string.reading_auto_pages)
    SettingsRow(
        title = stringResource(R.string.reading_title),
        subtitle = if (series.reading == ReadingChoice.AUTO) auto else stringResource(series.reading.label()),
        onClick = { open = true },
        modifier = Modifier.testTag("series_reading"),
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.reading_title)) },
            text = {
                ReadingChoices(series.reading, auto) {
                    onReading(it)
                    open = false
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.reading_close)) } },
            modifier = Modifier.testTag("reading_dialog"),
        )
    }
}

/** Whether new downloads of this series are translated by themselves (M11). */
@Composable
internal fun AutoTranslateRow(
    current: AutoTranslateChoice,
    onPick: (AutoTranslateChoice) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsRow(
        title = stringResource(R.string.auto_title),
        subtitle = stringResource(current.label()),
        onClick = { open = true },
        modifier = Modifier.testTag("series_auto"),
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.auto_title)) },
            text = {
                Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                    AutoTranslateChoice.entries.forEach { c ->
                        ChoiceRow(stringResource(c.label()), c == current, "auto_${c.name.lowercase()}") {
                            onPick(c)
                            open = false
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.reading_close)) } },
            modifier = Modifier.testTag("auto_dialog"),
        )
    }
}

private fun AutoTranslateChoice.label() = when (this) {
    AutoTranslateChoice.DEFAULT -> R.string.auto_default
    AutoTranslateChoice.ON -> R.string.auto_on
    AutoTranslateChoice.OFF -> R.string.auto_off
}

@Composable
private fun ChoiceRow(
    label: String,
    selected: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onPick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Tokens.spacing.m, top = Tokens.spacing.s, bottom = Tokens.spacing.s))
    }
}

@Composable
internal fun ReadingChoices(
    current: ReadingChoice,
    autoLabel: String,
    onPick: (ReadingChoice) -> Unit,
) {
    Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
        ReadingChoice.entries.forEach { choice ->
            ChoiceRow(if (choice == ReadingChoice.AUTO) autoLabel else stringResource(choice.label()), choice == current, "reading_${choice.name.lowercase()}") { onPick(choice) }
        }
    }
}

private fun ReadingChoice.label() = when (this) {
    ReadingChoice.AUTO -> R.string.reading_auto_pages
    ReadingChoice.RIGHT_TO_LEFT -> R.string.reading_rtl
    ReadingChoice.LEFT_TO_RIGHT -> R.string.reading_ltr
    ReadingChoice.TOP_TO_BOTTOM -> R.string.reading_ttb
}

/** The dialog's choices without the dialog window, for screenshot tests. */
@Composable
fun ReadingOrderPreview() = ReadingChoices(ReadingChoice.RIGHT_TO_LEFT, stringResource(R.string.reading_auto_pages), onPick = {})
