package dev.rrachitp.mtl.feature.settings

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey
import dev.rrachitp.mtl.core.navigation.SettingsKey

private const val SETTINGS_SCENE = "settings"

/**
 * Settings screens. On wide screens (unfolded foldable, tablet) the category list and the open category are shown
 * side by side by the list-detail scene strategy; on phones they are separate screens.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
fun EntryProviderScope<NavKey>.settingsEntries(
    navigator: Navigator,
    /** Categories whose screen lives in another feature (e.g. Library & Mihon folder), keyed by category. */
    customCategories: Map<SettingsCategory, @Composable (onBack: () -> Unit) -> Unit> = emptyMap(),
) {
    entry<SettingsKey>(
        metadata = ListDetailSceneStrategy.listPane(sceneKey = SETTINGS_SCENE, detailPlaceholder = { SettingsDetailPlaceholder() }),
    ) {
        SettingsScreen(
            selected = (navigator.currentKey as? SettingsCategoryKey)?.category,
            onBack = { navigator.closeFrom(SettingsKey) },
            onOpenCategory = { navigator.navigate(SettingsCategoryKey(it), replaceSameType = true) },
        )
    }
    entry<SettingsCategoryKey>(metadata = ListDetailSceneStrategy.detailPane(sceneKey = SETTINGS_SCENE)) { key ->
        val close = { navigator.closeFrom(key) }
        val custom = customCategories[key.category]
        when {
            key.category == SettingsCategory.APPEARANCE -> AppearanceScreen(onBack = close)
            custom != null -> custom(close)
            else -> CategoryPlaceholderScreen(key.category, onBack = close)
        }
    }
}
