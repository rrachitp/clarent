package dev.rrachitp.mtl.feature.settings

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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import dev.rrachitp.mtl.core.designsystem.R as DsR

@HiltViewModel
class PipelineViewModel
@Inject
constructor(
    private val repository: PipelineSettingsRepository,
) : ViewModel() {
    /** null until the stored setting is loaded. */
    val textRemoval: StateFlow<TextRemovalQuality?> = repository.textRemoval.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun setTextRemoval(quality: TextRemovalQuality) {
        viewModelScope.launch { repository.setTextRemoval(quality) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

@Composable
fun PipelineSettingsRoute(
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    viewModel: PipelineViewModel = hiltViewModel(),
) {
    val quality by viewModel.textRemoval.collectAsStateWithLifecycle()
    PipelineScreen(quality, onTextRemoval = viewModel::setTextRemoval, onOpenStorage = onOpenStorage, onBack = onBack)
}

/** Settings > Pipeline (M09): how artwork behind removed text is repainted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PipelineScreen(
    textRemoval: TextRemovalQuality?,
    onTextRemoval: (TextRemovalQuality) -> Unit,
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_settings_pipeline"),
        topBar = { MtlTopAppBar(stringResource(R.string.settings_pipeline), onBack = onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("pipeline_list"), contentPadding = PaddingValues(bottom = Tokens.spacing.xxl)) {
            item {
                Text(
                    stringResource(R.string.pipeline_removal_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l),
                )
            }
            item {
                SettingsGroup(stringResource(R.string.pipeline_group_removal)) {
                    item { Quality(TextRemovalQuality.BEST, R.string.pipeline_removal_best, R.string.pipeline_removal_best_summary, textRemoval, onTextRemoval) }
                    item { Quality(TextRemovalQuality.FAST, R.string.pipeline_removal_fast, R.string.pipeline_removal_fast_summary, textRemoval, onTextRemoval) }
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
            item {
                Text(
                    stringResource(R.string.pipeline_more_later),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l),
                )
            }
        }
    }
}

@Composable
private fun Quality(
    value: TextRemovalQuality,
    title: Int,
    summary: Int,
    selected: TextRemovalQuality?,
    onPick: (TextRemovalQuality) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected == value, role = Role.RadioButton, onClick = { onPick(value) })
            .padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m)
            .testTag("text_removal_${value.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == value, onClick = null)
        Column(Modifier.padding(start = Tokens.spacing.m)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
