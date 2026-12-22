package dev.rrachitp.mtl.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.data.FontImport
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.designsystem.R as DsR

@Composable
fun PipelineSettingsRoute(
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    viewModel: PipelineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.onEvent(PipelineEvent.FontPicked(it.toString())) } }
    // Many file managers know no type for fonts; the file itself is checked.
    PipelineScreen(state, onEvent = viewModel::onEvent, onPickFont = { picker.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream")) }, onOpenStorage = onOpenStorage, onBack = onBack)
}

/** Settings > Pipeline: lettering, sound effects and folder names (M10), and how artwork behind removed text is repainted (M09). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PipelineScreen(
    state: PipelineUiState?,
    onEvent: (PipelineEvent) -> Unit,
    onPickFont: () -> Unit,
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_settings_pipeline"),
        topBar = { MtlTopAppBar(stringResource(R.string.settings_pipeline), onBack = onBack) },
    ) { padding ->
        if (state == null) return@Scaffold
        LazyColumn(Modifier.padding(padding).testTag("pipeline_list"), contentPadding = PaddingValues(bottom = Tokens.spacing.xxl)) {
            item(key = "font") { FontGroup(state, onEvent, onPickFont) }
            item(key = "lettering") {
                SettingsGroup(stringResource(R.string.pipeline_group_lettering)) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m)) {
                            Text(stringResource(R.string.pipeline_size), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.pipeline_size_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ChoiceChips(
                                options = LetteringSize.entries,
                                selected = state.lettering.size,
                                label = { stringResource(it.label()) },
                                onSelect = { onEvent(PipelineEvent.Size(it)) },
                                testTagPrefix = "lettering_size",
                            )
                        }
                    }
                    item {
                        SettingsSwitchRow(
                            title = stringResource(R.string.pipeline_capitals),
                            subtitle = stringResource(R.string.pipeline_capitals_summary),
                            checked = state.lettering.capitals,
                            onCheckedChange = { onEvent(PipelineEvent.Capitals(it)) },
                            modifier = Modifier.testTag("lettering_capitals"),
                        )
                    }
                }
            }
            item(key = "effects") {
                SettingsGroup(stringResource(R.string.pipeline_group_effects)) {
                    for (mode in SoundEffectMode.entries) {
                        item { Choice(stringResource(mode.label()), stringResource(mode.summary()), state.lettering.soundEffects == mode, "sound_effects_${mode.name.lowercase()}") { onEvent(PipelineEvent.SoundEffects(mode)) } }
                    }
                }
            }
            item(key = "name") { NameGroup(state.nameTemplate, onEvent) }
            item(key = "removal") {
                SettingsGroup(stringResource(R.string.pipeline_group_removal)) {
                    item { Removal(TextRemovalQuality.FAST, R.string.pipeline_removal_fast, R.string.pipeline_removal_fast_summary, state, onEvent) }
                    item { Removal(TextRemovalQuality.BEST, R.string.pipeline_removal_best, R.string.pipeline_removal_best_summary, state, onEvent) }
                    item {
                        SettingsRow(
                            title = stringResource(R.string.pipeline_removal_model),
                            subtitle = stringResource(R.string.pipeline_removal_model_summary),
                            icon = painterResource(DsR.drawable.ic_ms_download),
                            onClick = onOpenStorage,
                            modifier = Modifier.testTag("pipeline_open_storage"),
                        )
                    }
                }
            }
            item(key = "removal_note") {
                Text(
                    stringResource(R.string.pipeline_removal_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l),
                )
            }
        }
    }
}

@Composable
private fun FontGroup(
    state: PipelineUiState,
    onEvent: (PipelineEvent) -> Unit,
    onPickFont: () -> Unit,
) {
    val sample = stringResource(R.string.pipeline_font_sample)
    SettingsGroup(stringResource(R.string.pipeline_group_font)) {
        for (font in LetteringFont.entries) {
            if (font == LetteringFont.OWN && state.ownFont == null) continue
            item {
                Choice(
                    title = if (font == LetteringFont.OWN) state.ownFont.orEmpty() else stringResource(font.label()),
                    summary = if (state.lettering.capitals) sample.uppercase() else sample,
                    selected = state.lettering.font == font || (state.lettering.font == LetteringFont.OWN && state.ownFont == null && font == LetteringFont.COMIC_NEUE),
                    tag = "font_${font.name.lowercase()}",
                    face = state.typefaces[font]?.let { remember(it) { FontFamily(it) } },
                ) { onEvent(PipelineEvent.Font(font)) }
            }
        }
        item {
            SettingsRow(
                title = stringResource(if (state.ownFont == null) R.string.pipeline_font_pick else R.string.pipeline_font_replace),
                subtitle = stringResource(R.string.pipeline_font_pick_summary),
                icon = painterResource(DsR.drawable.ic_ms_folder_open),
                onClick = onPickFont,
                modifier = Modifier.testTag("font_pick"),
            )
        }
    }
    val problem =
        when (state.fontProblem) {
            null, FontImport.DONE -> null
            FontImport.UNREADABLE -> R.string.pipeline_font_unreadable
            FontImport.TOO_LARGE -> R.string.pipeline_font_too_large
            FontImport.NOT_A_FONT -> R.string.pipeline_font_not_a_font
            FontImport.NO_LATIN_LETTERS -> R.string.pipeline_font_no_latin
        }
    if (problem != null) {
        Text(
            stringResource(problem),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier =
            Modifier
                .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.s)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("font_problem"),
        )
    }
}

/** Saved as soon as it is usable; until then the last usable name stays and the field says what is missing. */
@Composable
private fun NameGroup(
    template: String,
    onEvent: (PipelineEvent) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(template) }
    val valid = NameTemplate.isValid(text.trim())
    SettingsGroup(stringResource(R.string.pipeline_group_name)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        if (NameTemplate.isValid(it.trim())) onEvent(PipelineEvent.Template(it.trim()))
                    },
                    label = { Text(stringResource(R.string.pipeline_name_label)) },
                    supportingText = {
                        Text(
                            if (valid) stringResource(R.string.pipeline_name_preview, NameTemplate.apply(text, stringResource(R.string.pipeline_name_example))) else stringResource(R.string.pipeline_name_invalid, NameTemplate.TITLE),
                            modifier = Modifier.testTag("name_template_hint"),
                        )
                    },
                    isError = !valid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("name_template"),
                )
                Text(stringResource(R.string.pipeline_name_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Tokens.spacing.s))
            }
        }
    }
}

@Composable
private fun Removal(
    value: TextRemovalQuality,
    title: Int,
    summary: Int,
    state: PipelineUiState,
    onEvent: (PipelineEvent) -> Unit,
) = Choice(stringResource(title), stringResource(summary), state.textRemoval == value, "text_removal_${value.name.lowercase()}") { onEvent(PipelineEvent.TextRemoval(value)) }

@Composable
private fun Choice(
    title: String,
    summary: String,
    selected: Boolean,
    tag: String,
    face: FontFamily? = null,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = Tokens.spacing.m)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = if (face == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium.copy(fontFamily = face), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun LetteringFont.label() = when (this) {
    LetteringFont.COMIC_NEUE -> R.string.pipeline_font_comic_neue
    LetteringFont.COMIC_RELIEF -> R.string.pipeline_font_comic_relief
    LetteringFont.BALSAMIQ -> R.string.pipeline_font_balsamiq
    LetteringFont.PATRICK_HAND -> R.string.pipeline_font_patrick_hand
    LetteringFont.OWN -> R.string.pipeline_font_own
}

private fun LetteringSize.label() = when (this) {
    LetteringSize.SMALL -> R.string.pipeline_size_small
    LetteringSize.NORMAL -> R.string.pipeline_size_normal
    LetteringSize.LARGE -> R.string.pipeline_size_large
}

private fun SoundEffectMode.label() = when (this) {
    SoundEffectMode.NOTE -> R.string.pipeline_effects_note
    SoundEffectMode.TRANSLATE -> R.string.pipeline_effects_translate
    SoundEffectMode.KEEP -> R.string.pipeline_effects_keep
}

private fun SoundEffectMode.summary() = when (this) {
    SoundEffectMode.NOTE -> R.string.pipeline_effects_note_summary
    SoundEffectMode.TRANSLATE -> R.string.pipeline_effects_translate_summary
    SoundEffectMode.KEEP -> R.string.pipeline_effects_keep_summary
}
