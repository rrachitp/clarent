package dev.rrachitp.mtl.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.component.ThemePreviewCard
import dev.rrachitp.mtl.core.designsystem.theme.SchemeFactory
import dev.rrachitp.mtl.core.designsystem.theme.ThemePresets
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.designsystem.theme.resolveColorScheme
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import kotlin.math.roundToInt
import dev.rrachitp.mtl.core.designsystem.R as DsR

@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AppearanceViewModel = hiltViewModel(),
) {
    val settings by viewModel.state.collectAsStateWithLifecycle()
    AppearanceContent(settings = settings, onEvent = viewModel::onEvent, onBack = onBack, modifier = modifier)
}

/** Stateless Appearance screen (used directly by screenshot tests). Changes apply live; there is no Save button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceContent(
    settings: ThemeSettings?,
    onEvent: (AppearanceEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    systemDark: Boolean = isSystemInDarkTheme(),
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection).testTag("screen_settings_appearance"),
        topBar = { MtlTopAppBar(stringResource(R.string.settings_appearance), onBack = onBack, scrollBehavior = scroll) },
    ) { padding ->
        if (settings == null) {
            Box(Modifier.padding(padding).fillMaxSize())
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).testTag("appearance_list"), contentPadding = PaddingValues(bottom = Tokens.spacing.xxl)) {
            item { ThemeGroup(settings, systemDark, onEvent) }
            item { ColourGroup(settings, systemDark, onEvent) }
            item { ContrastGroup(settings, onEvent) }
        }
    }
}

@Composable
private fun ThemeGroup(
    settings: ThemeSettings,
    systemDark: Boolean,
    onEvent: (AppearanceEvent) -> Unit,
) {
    val modeLabels =
        mapOf(
            ThemeMode.SYSTEM to stringResource(R.string.appearance_mode_system),
            ThemeMode.LIGHT to stringResource(R.string.appearance_mode_light),
            ThemeMode.DARK to stringResource(R.string.appearance_mode_dark),
        )
    SettingsGroup(stringResource(R.string.appearance_group_theme)) {
        item {
            Column(Modifier.padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                Text(stringResource(R.string.appearance_dark_theme), style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(
                    options = ThemeMode.entries,
                    selected = settings.mode,
                    label = { modeLabels.getValue(it) },
                    onSelect = { onEvent(AppearanceEvent.SetMode(it)) },
                    testTagPrefix = "appearance_mode",
                )
                if (settings.mode == ThemeMode.SYSTEM) {
                    Text(
                        stringResource(if (systemDark) R.string.appearance_system_now_dark else R.string.appearance_system_now_light),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            SettingsSwitchRow(
                title = stringResource(R.string.appearance_pure_black),
                subtitle = stringResource(R.string.appearance_pure_black_summary),
                checked = settings.pureBlack,
                onCheckedChange = { onEvent(AppearanceEvent.SetPureBlack(it)) },
                modifier = Modifier.testTag("pure_black_switch"),
            )
        }
    }
}

/** One theme card in the preview strip. */
private data class PreviewOption(
    val tag: String,
    val name: String,
    val settings: ThemeSettings,
    val selected: Boolean,
    val event: AppearanceEvent,
)

@Composable
private fun ColourGroup(
    settings: ThemeSettings,
    systemDark: Boolean,
    onEvent: (AppearanceEvent) -> Unit,
) {
    val context = LocalContext.current
    val dark = settings.isDark(systemDark)
    val options =
        buildList {
            add(
                PreviewOption(
                    "dynamic",
                    stringResource(R.string.appearance_dynamic),
                    settings.copy(colorSource = ColorSource.DYNAMIC),
                    settings.colorSource == ColorSource.DYNAMIC,
                    AppearanceEvent.UseDynamic,
                ),
            )
            ThemePresets.all.forEach { preset ->
                add(
                    PreviewOption(
                        preset.id,
                        stringResource(preset.name),
                        settings.copy(colorSource = ColorSource.PRESET, presetId = preset.id),
                        settings.colorSource == ColorSource.PRESET && settings.presetId == preset.id,
                        AppearanceEvent.UsePreset(preset.id),
                    ),
                )
            }
            add(
                PreviewOption(
                    "custom",
                    stringResource(R.string.appearance_custom),
                    settings.copy(colorSource = ColorSource.CUSTOM),
                    settings.colorSource == ColorSource.CUSTOM,
                    AppearanceEvent.UseCustom,
                ),
            )
        }
    SettingsGroup(stringResource(R.string.appearance_group_colour)) {
        item {
            LazyRow(
                contentPadding = PaddingValues(Tokens.spacing.m),
                horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
                modifier = Modifier.testTag("theme_previews"),
            ) {
                items(options.size, key = { options[it].tag }) { i ->
                    val option = options[i]
                    val scheme = remember(option.settings, dark) { resolveColorScheme(context, option.settings, dark) }
                    ThemePreviewCard(
                        name = option.name,
                        scheme = scheme,
                        selected = option.selected,
                        onClick = { onEvent(option.event) },
                        modifier = Modifier.testTag("theme_preview_${option.tag}"),
                    )
                }
            }
        }
        if (settings.colorSource == ColorSource.CUSTOM) {
            item { CustomColourPicker(settings.customSeed, onEvent) }
        }
    }
}

@Composable
private fun CustomColourPicker(
    seed: Int,
    onEvent: (AppearanceEvent) -> Unit,
) {
    var hue by remember(seed) { mutableFloatStateOf(SchemeFactory.hueOf(seed)) }
    Column(Modifier.padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
        Text(stringResource(R.string.appearance_custom_pick), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
            ThemePresets.customSwatches.forEachIndexed { i, swatch ->
                val selected = swatch == seed
                val label = stringResource(R.string.appearance_swatch, i + 1)
                Box(
                    Modifier
                        .size(Tokens.minTouchTarget)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onEvent(AppearanceEvent.SetCustomSeed(swatch)) })
                        .semantics { contentDescription = label }
                        .testTag("swatch_$i"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(Color(swatch), CircleShape)
                            .border(if (selected) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(painterResource(DsR.drawable.ic_ms_check), null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Text(stringResource(R.string.appearance_hue, hue.roundToInt()), style = MaterialTheme.typography.bodyMedium)
        val hueLabel = stringResource(R.string.appearance_hue, hue.roundToInt())
        Slider(
            value = hue,
            onValueChange = { hue = it },
            onValueChangeFinished = { onEvent(AppearanceEvent.SetCustomSeed(SchemeFactory.seedFromHue(hue))) },
            valueRange = 0f..359f,
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = hueLabel }.testTag("hue_slider"),
        )
    }
}

@Composable
private fun ContrastGroup(
    settings: ThemeSettings,
    onEvent: (AppearanceEvent) -> Unit,
) {
    val labels =
        mapOf(
            ContrastLevel.STANDARD to stringResource(R.string.appearance_contrast_standard),
            ContrastLevel.MEDIUM to stringResource(R.string.appearance_contrast_medium),
            ContrastLevel.HIGH to stringResource(R.string.appearance_contrast_high),
        )
    val dynamic = settings.colorSource == ColorSource.DYNAMIC
    SettingsGroup(stringResource(R.string.appearance_group_contrast)) {
        item {
            Column(Modifier.padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                ChoiceChips(
                    options = ContrastLevel.entries,
                    selected = settings.contrast,
                    label = { labels.getValue(it) },
                    onSelect = { onEvent(AppearanceEvent.SetContrast(it)) },
                    enabled = !dynamic,
                    testTagPrefix = "contrast",
                )
                Text(
                    stringResource(if (dynamic) R.string.appearance_contrast_dynamic else R.string.appearance_contrast_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
