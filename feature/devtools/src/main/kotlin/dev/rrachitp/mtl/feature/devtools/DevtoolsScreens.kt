package dev.rrachitp.mtl.feature.devtools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Settings > Advanced (M05): developer tools. Logs and diagnostics join it later (M14). */
@Composable
fun AdvancedSettingsScreen(
    onOpenOverlay: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_settings_advanced"),
        topBar = { MtlTopAppBar(stringResource(R.string.advanced_title), onBack = onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("advanced_list")) {
            item {
                SettingsGroup(stringResource(R.string.advanced_devtools_group)) {
                    item {
                        SettingsRow(
                            title = stringResource(R.string.advanced_overlay),
                            subtitle = stringResource(R.string.advanced_overlay_summary),
                            icon = painterResource(DsR.drawable.ic_ms_search),
                            onClick = onOpenOverlay,
                            modifier = Modifier.testTag("advanced_overlay"),
                        )
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.advanced_more_later),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l),
                )
            }
        }
    }
}

/** The detection overlay with its ViewModel (Hilt). */
@Composable
fun DetectionOverlayRoute(
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    viewModel: DetectionOverlayViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { viewModel.onEvent(OverlayEvent.OpenPicked(it.toString())) } }
    DetectionOverlayScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onPickImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onOpenStorage = onOpenStorage,
        onBack = onBack,
    )
}

/** Stateless overlay screen: page choice, status, class toggles with a text legend, and the page with its boxes. */
@Composable
fun DetectionOverlayScreen(
    state: OverlayUiState,
    onEvent: (OverlayEvent) -> Unit,
    onPickImage: () -> Unit,
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_detection_overlay"),
        topBar = { MtlTopAppBar(stringResource(R.string.overlay_title), onBack = onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("overlay_list")) {
            item(key = "page") {
                SettingsGroup(stringResource(R.string.overlay_page_group)) {
                    SamplePage.entries.forEach { sample ->
                        item {
                            SettingsRow(
                                title = stringResource(sample.label()),
                                onClick = { onEvent(OverlayEvent.OpenSample(sample)) },
                                trailing =
                                if (state.sample == sample) {
                                    { Icon(painterResource(DsR.drawable.ic_ms_check), contentDescription = stringResource(R.string.overlay_selected)) }
                                } else {
                                    null
                                },
                                modifier = Modifier.testTag("overlay_sample_${sample.name.lowercase()}"),
                            )
                        }
                    }
                    item {
                        SettingsRow(
                            title = stringResource(R.string.overlay_pick),
                            subtitle = state.pickedName ?: stringResource(R.string.overlay_pick_hint),
                            icon = painterResource(DsR.drawable.ic_ms_folder_open),
                            onClick = onPickImage,
                            modifier = Modifier.testTag("overlay_pick"),
                        )
                    }
                }
            }
            item(key = "status") { StatusBlock(state, onEvent, onOpenStorage) }
            val result = (state.status as? OverlayStatus.Done)?.result
            if (result != null) {
                item(key = "toggles") { Toggles(state, onEvent) }
            }
            // The result goes above the page: a long strip would push it far down.
            if (result != null) {
                item(key = "reading") { ReadingBlock(state.reading, onEvent, onOpenStorage) }
            }
            if (state.reading is OverlayReading.Done) {
                item(key = "cleaning") { CleaningBlock(state.cleaning, state.showCleaned, onEvent) }
                item(key = "lettering") { LetteringBlock(state.lettering, state.showLettered, onEvent) }
            }
            if (state.image != null) {
                item(key = "image") { PageWithBoxes(state, result) }
            }
        }
    }
}

private fun SamplePage.label() = when (this) {
    SamplePage.MANGA -> R.string.overlay_sample_manga
    SamplePage.MANHUA -> R.string.overlay_sample_manhua
    SamplePage.STRIP -> R.string.overlay_sample_strip
}

@Composable
private fun StatusBlock(
    state: OverlayUiState,
    onEvent: (OverlayEvent) -> Unit,
    onOpenStorage: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("overlay_status"),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        val body = MaterialTheme.typography.bodyMedium
        when (val s = state.status) {
            OverlayStatus.Idle -> Text(stringResource(R.string.overlay_idle), style = body)

            OverlayStatus.Loading -> {
                Text(stringResource(R.string.overlay_loading), style = body)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            is OverlayStatus.Running -> {
                Text(stringResource(R.string.overlay_running, s.done, s.total), style = body)
                LinearProgressIndicator(progress = { if (s.total == 0) 0f else s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
            }

            is OverlayStatus.NoModel -> {
                Text(stringResource(R.string.overlay_no_model_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (s.modelName != null) stringResource(R.string.overlay_no_model, s.modelName) else stringResource(R.string.overlay_no_model_unknown),
                    style = body,
                )
                FilledTonalButton(onClick = onOpenStorage, modifier = Modifier.testTag("overlay_open_storage")) { Text(stringResource(R.string.overlay_open_storage)) }
            }

            is OverlayStatus.Failed -> {
                Text(stringResource(R.string.overlay_failed_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(s.message, style = body)
                OutlinedButton(onClick = { onEvent(OverlayEvent.RunAgain) }, enabled = state.hasPage) { Text(stringResource(R.string.overlay_retry)) }
            }

            is OverlayStatus.Done -> {
                val r = s.result
                Text(
                    stringResource(R.string.overlay_result, r.count(OverlayKind.BUBBLE), r.count(OverlayKind.DIALOGUE), r.count(OverlayKind.FREE)),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("overlay_result"),
                )
                Text(
                    stringResource(R.string.overlay_stats, r.width, r.height, r.tiles, r.totalMs.toInt(), r.ranOn),
                    style = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { onEvent(OverlayEvent.RunAgain) }, modifier = Modifier.testTag("overlay_run_again")) { Text(stringResource(R.string.overlay_run_again)) }
            }
        }
    }
}

@Composable
private fun Toggles(
    state: OverlayUiState,
    onEvent: (OverlayEvent) -> Unit,
) {
    Column(Modifier.padding(horizontal = Tokens.spacing.xl)) {
        Text(stringResource(R.string.overlay_show_group), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
            OverlayKind.entries.forEach { kind ->
                FilterChip(
                    selected = kind in state.shown,
                    onClick = { onEvent(OverlayEvent.Toggle(kind)) },
                    label = { Text(stringResource(kind.label())) },
                    leadingIcon = { Box(Modifier.size(FilterChipDefaults.IconSize).drawWithContent { drawRect(kindColor(kind), style = Stroke(3.dp.toPx())) }) },
                    modifier = Modifier.testTag("overlay_toggle_${kind.name.lowercase()}"),
                )
            }
        }
    }
}

private fun OverlayKind.label() = when (this) {
    OverlayKind.BUBBLE -> R.string.overlay_kind_bubble
    OverlayKind.DIALOGUE -> R.string.overlay_kind_dialogue
    OverlayKind.FREE -> R.string.overlay_kind_free
}

/** Fixed, high-contrast colours (not theme roles): they sit on the page image, which has its own colours. */
private fun kindColor(kind: OverlayKind) = when (kind) {
    OverlayKind.BUBBLE -> Color(0xFF1B8A3A)
    OverlayKind.DIALOGUE -> Color(0xFF1A4FD8)
    OverlayKind.FREE -> Color(0xFFD32F2F)
}

@Composable
private fun PageWithBoxes(
    state: OverlayUiState,
    result: OverlayResult?,
) {
    val image = state.letteredImage ?: state.cleanedImage ?: state.image ?: return
    val lettered = state.letteredImage != null
    val cleaned = lettered || state.cleanedImage != null
    val measurer = rememberTextMeasurer()
    val desc =
        if (lettered) {
            stringResource(R.string.overlay_lettered_desc)
        } else if (cleaned) {
            stringResource(R.string.overlay_cleaned_desc)
        } else if (result == null) {
            null
        } else {
            stringResource(R.string.overlay_image_desc, result.count(OverlayKind.BUBBLE), result.count(OverlayKind.DIALOGUE), result.count(OverlayKind.FREE))
        }
    val orderStyle = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    val labelStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        modifier =
        Modifier
            .padding(Tokens.spacing.l)
            .fillMaxWidth()
            .aspectRatio(image.width.toFloat() / image.height)
            .semantics { desc?.let { contentDescription = it } }
            .testTag("overlay_page")
            .drawWithContent {
                drawContent()
                if (result == null || cleaned) return@drawWithContent
                val scale = size.width / result.width
                for (b in result.boxes) {
                    if (b.kind !in state.shown) continue
                    val c = kindColor(b.kind)
                    val topLeft = Offset(b.box.left * scale, b.box.top * scale)
                    drawRect(c, topLeft, Size(b.box.width * scale, b.box.height * scale), style = Stroke(2.dp.toPx()))
                    val text = measurer.measure(b.label, labelStyle)
                    drawRect(c, topLeft, Size(text.size.width + 6f, text.size.height.toFloat()))
                    drawText(text, topLeft = topLeft + Offset(3f, 0f))
                }
                // Reading order: a numbered dark tag in the middle of each block, clear of the box labels.
                (state.reading as? OverlayReading.Done)?.texts?.forEach { t ->
                    val text = measurer.measure(t.number.toString(), orderStyle)
                    val pad = 4.dp.toPx()
                    val at = Offset(t.box.centerX * scale - text.size.width / 2f, t.box.centerY * scale - text.size.height / 2f)
                    drawRoundRect(Color(0xE6000000), at - Offset(pad, pad / 2), Size(text.size.width + 2 * pad, text.size.height + pad), CornerRadius(pad))
                    drawText(text, topLeft = at)
                }
            },
    )
}
