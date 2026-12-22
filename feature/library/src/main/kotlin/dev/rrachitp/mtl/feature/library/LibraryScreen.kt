package dev.rrachitp.mtl.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.component.CoverCard
import dev.rrachitp.mtl.core.designsystem.component.CoverPlaceholder
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.designsystem.component.ErrorState
import dev.rrachitp.mtl.core.designsystem.component.LibraryGrid
import dev.rrachitp.mtl.core.designsystem.component.allowTruncation
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.LibraryLayout
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.LibrarySort
import dev.rrachitp.mtl.core.model.ScanFailure
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TranslationFilter
import java.io.File
import dev.rrachitp.mtl.core.designsystem.R as DsR

@Composable
fun LibraryRoute(
    onOpenSeries: (Long) -> Unit,
    onChooseFolder: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LibraryScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onOpenSeries = onOpenSeries,
        onChooseFolder = onChooseFolder,
        coverLoader = viewModel::cover,
    )
}

/**
 * The Library tab (Mihon style): cover grid or list with translated / not translated badges, search in the top bar,
 * a sheet for filter, sort and layout, and pull to rescan. Every state (no folder, access lost, scanning, empty,
 * nothing matches) has its own message and action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onEvent: (LibraryEvent) -> Unit,
    onOpenSeries: (Long) -> Unit,
    onChooseFolder: () -> Unit,
    modifier: Modifier = Modifier,
    coverLoader: suspend (LibrarySeries) -> File? = { null },
) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection).testTag("screen_library"),
        topBar = {
            Column {
                LibraryTopBar(state, onEvent, onOptions = { sheet = true }, scroll = scroll)
                val scan = state.scan
                if (scan is ScanState.Running) {
                    val label =
                        if (scan.total > 0) stringResource(R.string.lib_scanning_progress, scan.done, scan.total) else stringResource(R.string.lib_scanning)
                    val mod = Modifier.fillMaxWidth().testTag("library_scan_progress").semantics { contentDescription = label }
                    if (scan.total > 0) LinearProgressIndicator(progress = { scan.done.toFloat() / scan.total }, modifier = mod) else LinearProgressIndicator(mod)
                }
            }
        },
    ) { padding ->
        val inner = Modifier.padding(padding).fillMaxSize()
        val scan = state.scan
        when {
            !state.loaded -> Box(inner)

            state.access == FolderAccess.NOT_SET ->
                EmptyState(
                    title = stringResource(R.string.lib_no_folder_title),
                    hint = stringResource(R.string.lib_no_folder_hint),
                    icon = painterResource(DsR.drawable.ic_ms_folder_open),
                    modifier = inner.testTag("library_no_folder"),
                    action = { Button(onClick = onChooseFolder, modifier = Modifier.testTag("library_choose_folder")) { Text(stringResource(R.string.lib_choose_folder)) } },
                )

            state.access == FolderAccess.LOST ->
                ErrorState(stringResource(R.string.lib_lost_title), stringResource(R.string.lib_lost_hint), stringResource(R.string.lib_choose_again), onChooseFolder, inner.testTag("library_access_lost"))

            scan is ScanState.Failed && scan.reason == ScanFailure.NOT_MIHON_FOLDER ->
                ErrorState(stringResource(R.string.lib_not_mihon_title), stringResource(R.string.lib_not_mihon_hint), stringResource(R.string.lib_choose_folder), onChooseFolder, inner.testTag("library_not_mihon"))

            scan is ScanState.Failed && state.total == 0 ->
                ErrorState(stringResource(R.string.lib_read_error_title), stringResource(R.string.lib_read_error_hint), stringResource(R.string.lib_retry), { onEvent(LibraryEvent.Refresh) }, inner.testTag("library_read_error"))

            state.total == 0 && (scan is ScanState.Running || scan is ScanState.Idle) ->
                EmptyState(stringResource(R.string.lib_scanning), "", inner.testTag("library_first_scan"), painterResource(DsR.drawable.ic_ms_refresh))

            state.total == 0 ->
                EmptyState(
                    title = stringResource(R.string.lib_empty_title),
                    hint = stringResource(R.string.lib_empty_hint),
                    icon = painterResource(DsR.drawable.ic_ms_download),
                    modifier = inner.testTag("library_empty"),
                    action = { FilledTonalButton(onClick = { onEvent(LibraryEvent.Refresh) }) { Text(stringResource(R.string.lib_retry)) } },
                )

            else ->
                PullToRefreshBox(isRefreshing = scan is ScanState.Running, onRefresh = { onEvent(LibraryEvent.Refresh) }, modifier = inner) {
                    if (state.shown.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.lib_no_match_title),
                            hint = stringResource(R.string.lib_no_match_hint),
                            icon = painterResource(DsR.drawable.ic_ms_search),
                            modifier = Modifier.testTag("library_no_match"),
                            action = { FilledTonalButton(onClick = { onEvent(LibraryEvent.ClearFilters) }, modifier = Modifier.testTag("library_clear_filters")) { Text(stringResource(R.string.lib_clear_filters)) } },
                        )
                    } else {
                        SeriesGrid(state, onOpenSeries, coverLoader)
                    }
                }
        }
    }
    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }, modifier = Modifier.testTag("library_sheet")) {
            LibraryOptions(state.prefs, onChange = { onEvent(LibraryEvent.UpdatePrefs(it)) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryTopBar(
    state: LibraryUiState,
    onEvent: (LibraryEvent) -> Unit,
    onOptions: () -> Unit,
    scroll: androidx.compose.material3.TopAppBarScrollBehavior,
) {
    val focus = remember { FocusRequester() }
    TopAppBar(
        scrollBehavior = scroll,
        title = {
            if (state.searching) {
                TextField(
                    value = state.query,
                    onValueChange = { onEvent(LibraryEvent.Search(it)) },
                    placeholder = { Text(stringResource(R.string.lib_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.allowTruncation()) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("library_search_field"),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            } else {
                val title = stringResource(R.string.lib_title) + if (state.total > 0) " (${state.total})" else ""
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.allowTruncation())
            }
        },
        actions = {
            if (state.access == FolderAccess.OK && state.total > 0) {
                if (state.searching) {
                    IconButton(onClick = { onEvent(LibraryEvent.SetSearching(false)) }, modifier = Modifier.testTag("library_search_close")) {
                        Icon(painterResource(DsR.drawable.ic_ms_close), stringResource(R.string.lib_close_search))
                    }
                } else {
                    IconButton(onClick = { onEvent(LibraryEvent.SetSearching(true)) }, modifier = Modifier.testTag("library_search_button")) {
                        Icon(painterResource(DsR.drawable.ic_ms_search), stringResource(R.string.lib_search))
                    }
                }
                IconButton(onClick = onOptions, modifier = Modifier.testTag("library_options_button")) {
                    Icon(painterResource(DsR.drawable.ic_ms_filter_list), stringResource(R.string.lib_options))
                }
            }
        },
    )
}

@Composable
private fun SeriesGrid(
    state: LibraryUiState,
    onOpenSeries: (Long) -> Unit,
    coverLoader: suspend (LibrarySeries) -> File?,
) {
    val mode = state.prefs.layout.toDisplayMode()
    LibraryGrid(mode, Modifier.fillMaxSize().testTag("library_grid")) {
        items(state.shown, key = { it.id }) { s ->
            CoverCard(
                title = s.title,
                mode = mode,
                onClick = { onOpenSeries(s.id) },
                subtitle = s.subtitle(),
                badges = s.badges(),
                progress = state.progress[s.id],
                modifier = Modifier.testTag("library_item_${s.id}"),
                cover = { m -> SeriesCover(s, m, coverLoader) },
            )
        }
    }
}

/** The cached thumbnail when there is one, otherwise the tonal placeholder (also shown while it loads). */
@Composable
private fun SeriesCover(
    series: LibrarySeries,
    modifier: Modifier,
    coverLoader: suspend (LibrarySeries) -> File?,
) {
    val file by produceState<File?>(null, series.id, series.coverChapterId) { value = coverLoader(series) }
    val f = file
    if (f == null) {
        CoverPlaceholder(series.title, modifier)
    } else {
        // Decorative: the title is next to the cover and read by TalkBack.
        AsyncImage(model = f, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    }
}

@Composable
fun LibraryOptions(
    prefs: LibraryPrefs,
    onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.m),
    ) {
        Text(stringResource(R.string.sheet_filter), style = MaterialTheme.typography.titleMedium)
        ChoiceChips(TranslationFilter.entries, prefs.translationFilter, { it.label() }, { f -> onChange { it.copy(translationFilter = f) } }, testTagPrefix = "filter")
        Text(stringResource(R.string.sheet_languages), style = MaterialTheme.typography.titleSmall)
        // Multi-select: "All" clears the language filter.
        val langOptions = listOf<SourceLanguage?>(null) + SourceLanguage.entries
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
            langOptions.forEach { lang ->
                val selected = if (lang == null) prefs.languages.isEmpty() else lang in prefs.languages
                androidx.compose.material3.FilterChip(
                    selected = selected,
                    onClick = {
                        onChange {
                            it.copy(
                                languages = if (lang == null) {
                                    emptySet()
                                } else if (lang in it.languages) {
                                    it.languages - lang
                                } else {
                                    it.languages + lang
                                },
                            )
                        }
                    },
                    label = { Text(lang?.label() ?: stringResource(R.string.filter_all)) },
                    modifier = Modifier.testTag("lang_${lang?.name?.lowercase() ?: "all"}"),
                )
            }
        }
        Text(stringResource(R.string.sheet_sort), style = MaterialTheme.typography.titleMedium)
        ChoiceChips(
            LibrarySort.entries,
            prefs.sort,
            { it.label() },
            // Titles read A-Z; the number sorts start with the biggest / newest.
            { s -> onChange { it.copy(sort = s, ascending = s == LibrarySort.TITLE) } },
            testTagPrefix = "sort",
        )
        ChoiceChips(listOf(true, false), prefs.ascending, { stringResource(if (it) R.string.sort_ascending else R.string.sort_descending) }, { a -> onChange { it.copy(ascending = a) } }, testTagPrefix = "sort_ascending")
        Text(stringResource(R.string.sheet_display), style = MaterialTheme.typography.titleMedium)
        ChoiceChips(LibraryLayout.entries, prefs.layout, { it.label() }, { l -> onChange { it.copy(layout = l) } }, testTagPrefix = "layout")
        Box(Modifier.padding(bottom = Tokens.spacing.xl))
    }
}
