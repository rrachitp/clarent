package dev.rrachitp.mtl.feature.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Title, summary and icon of each category (Mihon-style list rows). */
internal enum class CategoryInfo(
    val category: SettingsCategory,
    @param:StringRes val title: Int,
    @param:StringRes val subtitle: Int,
    @param:DrawableRes val icon: Int,
) {
    APPEARANCE(SettingsCategory.APPEARANCE, R.string.settings_appearance, R.string.settings_appearance_summary, DsR.drawable.ic_ms_palette),
    LIBRARY(SettingsCategory.LIBRARY, R.string.settings_library, R.string.settings_library_summary, DsR.drawable.ic_ms_folder_open),
    TRANSLATION(SettingsCategory.TRANSLATION, R.string.settings_translation, R.string.settings_translation_summary, DsR.drawable.ic_ms_translate),
    PIPELINE(SettingsCategory.PIPELINE, R.string.settings_pipeline, R.string.settings_pipeline_summary, DsR.drawable.ic_ms_tune),
    BACKGROUND(SettingsCategory.BACKGROUND, R.string.settings_background, R.string.settings_background_summary, DsR.drawable.ic_ms_schedule),
    STORAGE(SettingsCategory.STORAGE, R.string.settings_storage, R.string.settings_storage_summary, DsR.drawable.ic_ms_storage),
    PRIVACY(SettingsCategory.PRIVACY, R.string.settings_privacy, R.string.settings_privacy_summary, DsR.drawable.ic_ms_shield),
    ADVANCED(SettingsCategory.ADVANCED, R.string.settings_advanced, R.string.settings_advanced_summary, DsR.drawable.ic_ms_code),
    ;

    companion object {
        fun of(category: SettingsCategory): CategoryInfo = entries.first { it.category == category }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
    /** The category open in the detail pane (two-pane layouts), highlighted in the list. */
    selected: SettingsCategory? = null,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection).testTag("screen_settings"),
        topBar = { MtlTopAppBar(stringResource(R.string.settings_title), onBack = onBack, scrollBehavior = scroll) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("settings_list")) {
            items(CategoryInfo.entries, key = { it.name }) { info ->
                val isSelected = info.category == selected
                val highlight =
                    if (isSelected) {
                        Modifier
                            .padding(horizontal = Tokens.spacing.s)
                            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraLarge)
                            .semantics { this.selected = true }
                    } else {
                        Modifier
                    }
                SettingsRow(
                    title = stringResource(info.title),
                    subtitle = stringResource(info.subtitle),
                    icon = painterResource(info.icon),
                    iconTint = MaterialTheme.colorScheme.primary,
                    onClick = { onOpenCategory(info.category) },
                    modifier = highlight.testTag("settings_category_${info.category.name.lowercase()}"),
                )
            }
        }
    }
}

/** A category whose options arrive in a later milestone. */
@Composable
fun CategoryPlaceholderScreen(
    category: SettingsCategory,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val info = CategoryInfo.of(category)
    Scaffold(
        modifier = modifier.testTag("screen_settings_${category.name.lowercase()}"),
        topBar = { MtlTopAppBar(stringResource(info.title), onBack = onBack) },
    ) { padding ->
        EmptyState(
            title = stringResource(R.string.settings_placeholder_title),
            hint = stringResource(R.string.settings_placeholder_hint),
            icon = painterResource(info.icon),
            modifier = Modifier.padding(padding),
        )
    }
}

/** Shown in the detail pane on wide screens before a category is chosen. */
@Composable
internal fun SettingsDetailPlaceholder() {
    EmptyState(
        title = stringResource(R.string.settings_choose_title),
        hint = stringResource(R.string.settings_choose_hint),
        icon = painterResource(DsR.drawable.ic_ms_settings),
        modifier = Modifier.testTag("settings_detail_placeholder"),
    )
}
