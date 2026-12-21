package dev.rrachitp.mtl.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.BadgeRow
import dev.rrachitp.mtl.core.designsystem.component.BadgeSpec
import dev.rrachitp.mtl.core.designsystem.component.BadgeTone
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.designsystem.component.MtlSnackbarHost
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.allowTruncation
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.ReadingChoice
import kotlinx.coroutines.launch
import dev.rrachitp.mtl.core.designsystem.R as DsR

@Composable
fun SeriesRoute(
    seriesId: Long,
    onBack: () -> Unit,
    viewModel: SeriesViewModel = hiltViewModel<SeriesViewModel, SeriesViewModel.Factory>(key = "series-$seriesId") { it.create(seriesId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SeriesScreen(
        state = state,
        onBack = onBack,
        onToggle = viewModel::toggle,
        onSelectAll = viewModel::selectAll,
        onInvert = viewModel::invert,
        onClear = viewModel::clear,
        onReading = viewModel::setReading,
    )
}

/**
 * One series: header with source, language and counts, then its chapters. Long-press starts multi-select (as in
 * Mihon); tapping then toggles chapters. The Translate action is wired to the queue in M11.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SeriesScreen(
    state: SeriesUiState,
    onBack: () -> Unit,
    onToggle: (LibraryChapter) -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onClear: () -> Unit,
    onReading: (ReadingChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val laterMessage = stringResource(R.string.series_translate_later, state.selected.size)
    val openLater = stringResource(R.string.series_open_later)
    BackHandler(enabled = state.selecting) { onClear() }
    Scaffold(
        modifier = modifier.testTag("screen_series"),
        snackbarHost = { MtlSnackbarHost(snackbar) },
        topBar = {
            if (state.selecting) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onClear, modifier = Modifier.testTag("series_clear_selection")) {
                            Icon(painterResource(DsR.drawable.ic_ms_close), stringResource(R.string.series_clear_selection))
                        }
                    },
                    title = { Text(stringResource(R.string.series_selected, state.selected.size), modifier = Modifier.testTag("series_selected_count")) },
                    actions = {
                        IconButton(onClick = onSelectAll, modifier = Modifier.testTag("series_select_all")) {
                            Icon(painterResource(DsR.drawable.ic_ms_select_all), stringResource(R.string.series_select_all))
                        }
                        IconButton(onClick = onInvert, modifier = Modifier.testTag("series_invert")) {
                            Icon(painterResource(DsR.drawable.ic_ms_flip), stringResource(R.string.series_invert))
                        }
                    },
                )
            } else {
                MtlTopAppBar(state.series?.title.orEmpty(), onBack = onBack)
            }
        },
        bottomBar = {
            if (state.selecting) {
                BottomAppBar {
                    Button(
                        onClick = { scope.launch { snackbar.showSnackbar(laterMessage) } },
                        modifier = Modifier.padding(horizontal = Tokens.spacing.l).testTag("series_translate"),
                    ) {
                        Icon(painterResource(DsR.drawable.ic_ms_translate), null)
                        Text(stringResource(R.string.series_translate), modifier = Modifier.padding(start = Tokens.spacing.s))
                    }
                }
            }
        },
    ) { padding ->
        val series = state.series
        if (state.loaded && series == null) {
            EmptyState(stringResource(R.string.series_gone), "", Modifier.padding(padding), painterResource(DsR.drawable.ic_ms_info))
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("series_list")) {
            if (series != null) {
                item(key = "header") {
                    Column(Modifier.padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
                        Text(series.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            stringResource(R.string.series_header, series.sourceName, series.language.label()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(stringResource(R.string.series_counts, series.translatedCount, series.untranslatedCount), style = MaterialTheme.typography.bodyMedium)
                    }
                    ReadingRow(series, onReading)
                    HorizontalDivider()
                }
            }
            items(state.chapters, key = { it.id }) { c ->
                ChapterRow(c, state.selecting, c.id in state.selected, onToggle, onOpen = { scope.launch { snackbar.showSnackbar(openLater) } })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    chapter: LibraryChapter,
    selecting: Boolean,
    selected: Boolean,
    onToggle: (LibraryChapter) -> Unit,
    onOpen: () -> Unit,
) {
    val canSelect = chapter.rejection == null
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                enabled = canSelect,
                // Opening a chapter (review screen) arrives in M12; until then a tap explains that and how to select.
                onClick = { if (selecting) onToggle(chapter) else onOpen() },
                onLongClick = { onToggle(chapter) },
            ).semantics {
                if (selecting) {
                    this.selected = selected
                    role = Role.Checkbox
                }
            }.padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s)
            .testTag("chapter_${chapter.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m),
    ) {
        if (selecting) Checkbox(checked = selected, onCheckedChange = null, enabled = canSelect)
        Column(Modifier.weight(1f)) {
            Text(chapter.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.allowTruncation())
            val kind = if (chapter.isFolder) stringResource(R.string.series_folder) else "CBZ"
            val detail =
                if (chapter.rejection != null) {
                    stringResource(R.string.series_rejected, chapter.rejection.orEmpty())
                } else {
                    stringResource(R.string.series_pages, listOfNotNull(chapter.scanlator, kind).joinToString(" · "), chapter.pageCount)
                }
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (chapter.rejection != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val badge =
            when {
                chapter.rejection != null -> null
                chapter.translated -> BadgeSpec("EN", BadgeTone.PRIMARY, stringResource(R.string.series_translated))
                else -> null
            }
        if (badge != null) BadgeRow(listOf(badge))
    }
}
