package dev.rrachitp.mtl.feature.translation

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.data.TokenCount
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroupScope
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.gemini.CheckOutcome
import dev.rrachitp.mtl.translate.gemini.GeminiModel
import dev.rrachitp.mtl.translate.gemini.GeminiState
import dev.rrachitp.mtl.translate.gemini.KeyStatus
import java.text.NumberFormat
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Settings > Translation (Hilt-backed). */
@Composable
fun TranslationRoute(
    onBack: () -> Unit,
    viewModel: TranslationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TranslationScreen(state, onEvent = viewModel::onEvent, onBack = onBack)
}

/** Stateless Translation settings: Gemini key, model and test; honorifics; token use. */
@Composable
fun TranslationScreen(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_settings_translation"),
        topBar = { MtlTopAppBar(stringResource(R.string.translation_title), onBack = onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("translation_list")) {
            if (state.offline) {
                item(key = "offline") {
                    SettingsGroup(null, Modifier.padding(top = Tokens.spacing.l)) {
                        item {
                            SettingsRow(
                                title = stringResource(R.string.translation_offline_title),
                                subtitle = stringResource(R.string.translation_offline_summary),
                                icon = painterResource(DsR.drawable.ic_ms_cloud_off),
                                modifier = Modifier.testTag("translation_offline"),
                            )
                        }
                    }
                }
            }
            item(key = "gemini") { GeminiGroup(state, onEvent) }
            item(key = "style") {
                SettingsGroup(stringResource(R.string.translation_style_group)) {
                    item {
                        Column(Modifier.padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                            Text(stringResource(R.string.translation_honorifics_title), style = MaterialTheme.typography.bodyLarge)
                            ChoiceChips(
                                options = HonorificPolicy.entries,
                                selected = state.honorifics,
                                label = { stringResource(if (it == HonorificPolicy.KEEP) R.string.translation_honorifics_keep else R.string.translation_honorifics_adapt) },
                                onSelect = { onEvent(TranslationEvent.SetHonorifics(it)) },
                                testTagPrefix = "honorifics",
                            )
                            Note(stringResource(if (state.honorifics == HonorificPolicy.KEEP) R.string.translation_honorifics_keep_summary else R.string.translation_honorifics_adapt_summary))
                        }
                    }
                }
            }
            item(key = "use") {
                SettingsGroup(stringResource(R.string.translation_use_group), Modifier.padding(bottom = Tokens.spacing.xl)) {
                    item { SettingsRow(stringResource(R.string.translation_use_today), subtitle = tokens(state.use.today), modifier = Modifier.testTag("use_today")) }
                    item {
                        SettingsRow(
                            stringResource(R.string.translation_use_total),
                            subtitle = tokens(state.use.total),
                            modifier = Modifier.testTag("use_total"),
                            trailing = {
                                TextButton(onClick = { onEvent(TranslationEvent.ResetUse) }, enabled = state.use.total != TokenCount(), modifier = Modifier.testTag("use_reset")) {
                                    Text(stringResource(R.string.translation_use_reset))
                                }
                            },
                        )
                    }
                    item { Note(stringResource(R.string.translation_use_explain), Modifier.padding(Tokens.spacing.l)) }
                }
            }
        }
    }
    if (state.pickerOpen) ModelPicker(state, onEvent)
    if (state.confirmDeleteKey) {
        AlertDialog(
            onDismissRequest = { onEvent(TranslationEvent.DismissDeleteKey) },
            title = { Text(stringResource(R.string.translation_key_delete_title)) },
            text = { Text(stringResource(R.string.translation_key_delete_body)) },
            confirmButton = { TextButton(onClick = { onEvent(TranslationEvent.ConfirmDeleteKey) }, modifier = Modifier.testTag("key_delete_confirm")) { Text(stringResource(R.string.translation_action_delete)) } },
            dismissButton = { TextButton(onClick = { onEvent(TranslationEvent.DismissDeleteKey) }) { Text(stringResource(R.string.translation_action_cancel)) } },
        )
    }
}

@Composable
private fun GeminiGroup(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    val g = state.gemini
    SettingsGroup(stringResource(R.string.translation_gemini_group)) {
        item { Note(stringResource(R.string.translation_gemini_explain), Modifier.padding(Tokens.spacing.l)) }
        when (val k = g.key) {
            is KeyStatus.Saved ->
                item {
                    Column(Modifier.testTag("key_saved")) {
                        SettingsRow(
                            title = stringResource(R.string.translation_key_title),
                            subtitle = if (k.hint.isEmpty()) stringResource(R.string.translation_key_saved) else stringResource(R.string.translation_key_saved_hint, k.hint),
                            icon = painterResource(DsR.drawable.ic_ms_shield),
                        )
                        if (!state.editingKey) {
                            Buttons {
                                OutlinedButton(onClick = { onEvent(TranslationEvent.ReplaceKey) }, modifier = Modifier.testTag("key_replace")) { Text(stringResource(R.string.translation_key_replace)) }
                                OutlinedButton(onClick = { onEvent(TranslationEvent.AskDeleteKey) }, modifier = Modifier.testTag("key_delete")) { Text(stringResource(R.string.translation_action_delete)) }
                            }
                        }
                    }
                }

            KeyStatus.Unreadable -> item { Problem(stringResource(R.string.translation_fail_key_unreadable), Modifier.padding(Tokens.spacing.l).testTag("key_unreadable")) }

            KeyStatus.None -> Unit
        }
        if (g.key !is KeyStatus.Saved || state.editingKey) item { KeyField(state, onEvent) }
        if (g.key is KeyStatus.Saved) {
            modelItem(state, onEvent)
            testItem(state, onEvent)
        }
    }
}

/** The typed key lives only in this field: not in the saved instance state (which Android writes to disk) and not in the UI state. */
@Composable
private fun KeyField(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    // Not rememberTextFieldState(): that one saves its text.
    val typed = remember { TextFieldState() }
    val uri = LocalUriHandler.current
    val saving = state.busy == Busy.SAVING_KEY
    Column(Modifier.fillMaxWidth().padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
        // A password field: hidden, no copying out, and keyboards don't learn or suggest what is typed.
        OutlinedSecureTextField(
            state = typed,
            label = { Text(stringResource(R.string.translation_key_label)) },
            enabled = !saving,
            isError = state.keyFailure != null,
            modifier = Modifier.fillMaxWidth().testTag("key_field"),
        )
        state.keyFailure?.let { Problem(failureText(LocalContext.current, it), Modifier.testTag("key_failure")) }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
            FilledTonalButton(onClick = { onEvent(TranslationEvent.SaveKey(typed.text.toString())) }, enabled = typed.text.isNotBlank() && state.busy == null, modifier = Modifier.testTag("key_save")) {
                Text(stringResource(if (saving) R.string.translation_key_saving else R.string.translation_key_save))
            }
            TextButton(onClick = { uri.openUri(KEY_PAGE) }, modifier = Modifier.testTag("key_get")) { Text(stringResource(R.string.translation_key_get)) }
            if (state.editingKey && state.gemini.key is KeyStatus.Saved) TextButton(onClick = { onEvent(TranslationEvent.CancelReplace) }) { Text(stringResource(R.string.translation_action_cancel)) }
        }
    }
}

private fun SettingsGroupScope.modelItem(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) = item {
    val g = state.gemini
    Column {
        SettingsRow(
            title = stringResource(R.string.translation_model_title),
            subtitle = modelText(g),
            icon = painterResource(DsR.drawable.ic_ms_translate),
            onClick = { onEvent(TranslationEvent.OpenPicker) },
            modifier = Modifier.testTag("model_row"),
        )
        if (g.chosenGone) {
            Problem(stringResource(R.string.translation_model_gone, g.chosen.orEmpty()), Modifier.padding(horizontal = Tokens.spacing.l).testTag("model_gone"))
            Buttons { FilledTonalButton(onClick = { onEvent(TranslationEvent.OpenPicker) }, modifier = Modifier.testTag("model_pick_another")) { Text(stringResource(R.string.translation_model_pick_another)) } }
        }
    }
}

private fun SettingsGroupScope.testItem(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) = item {
    val testing = state.busy == Busy.TESTING
    Column(Modifier.fillMaxWidth().padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
        Note(stringResource(R.string.translation_test_explain))
        FilledTonalButton(onClick = { onEvent(TranslationEvent.Test) }, enabled = state.busy == null && !state.gemini.chosenGone && !state.offline, modifier = Modifier.testTag("test_button")) {
            Text(stringResource(if (testing) R.string.translation_test_running else R.string.translation_test_action))
        }
        if (testing) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (val c = state.check) {
            is CheckOutcome.Works ->
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("test_result"), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
                    Text(c.source, style = MaterialTheme.typography.bodyMedium)
                    Text(c.english, style = MaterialTheme.typography.titleMedium)
                    Note(stringResource(R.string.translation_test_works, c.model, seconds(c.ms), number(c.usage.input + c.usage.output)))
                }

            is CheckOutcome.Fails -> Problem(failureText(LocalContext.current, c.failure), Modifier.testTag("test_failure"))

            null -> Unit
        }
    }
}

@Composable
private fun ModelPicker(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onEvent(TranslationEvent.ClosePicker) },
        title = { Text(stringResource(R.string.translation_model_title)) },
        text = { ModelChoices(state, onEvent) },
        confirmButton = { TextButton(onClick = { onEvent(TranslationEvent.ClosePicker) }) { Text(stringResource(R.string.translation_action_close)) } },
        dismissButton = {
            TextButton(onClick = { onEvent(TranslationEvent.RefreshModels) }, enabled = state.busy == null, modifier = Modifier.testTag("models_refresh")) {
                Text(stringResource(if (state.busy == Busy.LISTING) R.string.translation_models_refreshing else R.string.translation_models_refresh))
            }
        },
        modifier = Modifier.testTag("model_picker"),
    )
}

/** The picker's content: automatic, then Google's list in groups. */
@Composable
internal fun ModelChoices(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    val g = state.gemini
    Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
        state.listFailure?.let { Problem(failureText(LocalContext.current, it), Modifier.padding(bottom = Tokens.spacing.s).testTag("models_failure")) }
        if (g.chosenGone) Problem(stringResource(R.string.translation_model_gone, g.chosen.orEmpty()), Modifier.padding(bottom = Tokens.spacing.s))
        val auto = g.copy(chosen = null, chosenGone = false).inUse
        Choice(
            title = stringResource(R.string.translation_model_auto),
            subtitle = auto?.let { stringResource(R.string.translation_model_auto_subtitle, it.name) },
            selected = g.chosen == null,
            tag = "model_auto",
        ) { onEvent(TranslationEvent.Choose(null)) }
        if (g.models.isEmpty()) Note(stringResource(R.string.translation_models_empty))
        g.models.groupBy { it.group }.forEach { (group, models) ->
            Text(
                stringResource(
                    when (group) {
                        GeminiModel.Group.LATEST -> R.string.translation_group_latest
                        GeminiModel.Group.STABLE -> R.string.translation_group_stable
                        GeminiModel.Group.PREVIEW -> R.string.translation_group_preview
                    },
                ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = Tokens.spacing.m, bottom = Tokens.spacing.xs).semantics { heading() },
            )
            models.forEach { m -> Choice(m.name, m.id.takeIf { it != m.name }, g.chosen == m.id, "model_${m.id}") { onEvent(TranslationEvent.Choose(m.id)) } }
        }
    }
}

@Composable
private fun Choice(
    title: String,
    subtitle: String?,
    selected: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onPick).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = Tokens.spacing.m, top = Tokens.spacing.xs, bottom = Tokens.spacing.xs)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Note(subtitle)
        }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) = FlowRow(
    Modifier.padding(start = Tokens.spacing.l, end = Tokens.spacing.l, bottom = Tokens.spacing.m),
    horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
) { content() }

@Composable
private fun Note(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Problem(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable
private fun modelText(g: GeminiState): String {
    val used = g.inUse
    return when {
        g.chosenGone -> g.chosen.orEmpty()
        used == null -> stringResource(R.string.translation_models_empty)
        g.chosen == null -> stringResource(R.string.translation_model_auto_now, used.name)
        else -> used.name
    }
}

@Composable
private fun tokens(c: TokenCount): String = if (c.requests == 0L) stringResource(R.string.translation_use_none) else stringResource(R.string.translation_use_counts, number(c.requests), number(c.input), number(c.output))

private fun number(n: Long): String = NumberFormat.getIntegerInstance().format(n)

private fun seconds(ms: Long): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(ms / 1000.0)

/** Every reason in words, with what to do about it. */
internal fun failureText(
    c: Context,
    f: ProviderFailure,
): String = when (f.reason) {
    Reason.OFFLINE -> c.getString(R.string.translation_fail_offline)
    Reason.NO_KEY -> c.getString(R.string.translation_fail_no_key)
    Reason.KEY_UNREADABLE -> c.getString(R.string.translation_fail_key_unreadable)
    Reason.BAD_KEY -> c.getString(R.string.translation_fail_bad_key)
    Reason.NOT_ALLOWED -> c.getString(R.string.translation_fail_not_allowed)
    Reason.NO_MODEL -> c.getString(R.string.translation_fail_no_model)
    Reason.MODEL_GONE -> c.getString(R.string.translation_model_gone, f.detail.orEmpty())
    Reason.RATE_LIMITED -> c.getString(R.string.translation_fail_rate)
    Reason.QUOTA_USED_UP -> c.getString(R.string.translation_fail_quota)
    Reason.PAYMENT_NEEDED -> c.getString(R.string.translation_fail_payment)
    Reason.BLOCKED -> c.getString(R.string.translation_fail_blocked)
    Reason.NETWORK -> c.getString(R.string.translation_fail_network)
    Reason.TIMEOUT -> c.getString(R.string.translation_fail_timeout)
    Reason.SERVER -> c.getString(R.string.translation_fail_server, f.detail.orEmpty()).trimEnd()
    Reason.INVALID_OUTPUT -> c.getString(R.string.translation_fail_output)
    Reason.BAD_REQUEST, Reason.INTERNAL -> c.getString(R.string.translation_fail_other, f.detail ?: f.reason.name)
}

private const val KEY_PAGE = "https://aistudio.google.com/apikey"
