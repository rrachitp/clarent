package dev.rrachitp.mtl.ui.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.rrachitp.mtl.BuildConfig
import dev.rrachitp.mtl.R
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.navigation.DetectionOverlayKey
import dev.rrachitp.mtl.core.navigation.GlossaryKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey
import dev.rrachitp.mtl.core.navigation.TopLevelKey
import dev.rrachitp.mtl.feature.more.AppIdentity
import dev.rrachitp.mtl.feature.more.moreEntries
import dev.rrachitp.mtl.feature.settings.settingsEntries

/** Tabs: label, icon and (for tabs without content yet) the empty-state text. Test tags use the lowercase name. */
enum class TopLevelDestination(
    val key: TopLevelKey,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    @param:StringRes val emptyTitle: Int,
    @param:StringRes val emptyHint: Int,
) {
    LIBRARY(LibraryKey, R.string.tab_library, R.drawable.ic_nav_library, R.string.empty_library_title, R.string.empty_library_hint),
    QUEUE(QueueKey, R.string.tab_queue, R.drawable.ic_nav_queue, R.string.empty_queue_title, R.string.empty_queue_hint),
    GLOSSARY(GlossaryKey, R.string.tab_glossary, R.drawable.ic_nav_glossary, R.string.empty_glossary_title, R.string.empty_glossary_hint),
    MORE(MoreKey, R.string.tab_more, R.drawable.ic_nav_more, R.string.empty_more_title, R.string.empty_more_hint),
    ;

    companion object {
        fun of(key: TopLevelKey): TopLevelDestination = entries.first { it.key == key }
    }
}

/**
 * The app frame: [NavigationSuiteScaffold] (bottom bar on phones, rail on tablets and unfolded foldables) around a
 * Navigation 3 [NavDisplay]. Each tab keeps its own back stack. On phones the bar hides on deeper screens (as in
 * Mihon); on wide screens Settings shows the category list and the open category side by side.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AppShell(
    showCrashNotice: Boolean,
    onDismissCrashNotice: () -> Unit,
    modifier: Modifier = Modifier,
    navState: AppNavState = rememberAppNavState(),
    screens: FeatureScreens = HiltFeatureScreens,
) {
    val identity = AppIdentity(stringResource(R.string.app_name), BuildConfig.VERSION_NAME, R.drawable.ic_launcher_foreground)
    val suiteType = NavigationSuiteScaffoldDefaults.navigationSuiteType(currentWindowAdaptiveInfoV2())
    val isBar = suiteType == NavigationSuiteType.ShortNavigationBarCompact || suiteType == NavigationSuiteType.ShortNavigationBarMedium
    val shownType = if (isBar && !navState.isAtTabRoot) NavigationSuiteType.None else suiteType

    val decorators =
        listOf(
            rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
            rememberViewModelStoreNavEntryDecorator<NavKey>(),
        )
    val provider =
        entryProvider<NavKey> {
            addEntryProvider(TopLevelDestination.GLOSSARY.key) { PlaceholderTab(TopLevelDestination.GLOSSARY) }
            with(screens) { featureEntries(navState) }
            moreEntries(identity, navState, offline = { screens.offline() })
            settingsEntries(
                navState,
                customCategories =
                mapOf(
                    SettingsCategory.LIBRARY to { onBack -> screens.LibrarySettings(onBack) },
                    SettingsCategory.TRANSLATION to { onBack -> screens.TranslationSettings(onOpenStorage = { navState.navigate(SettingsCategoryKey(SettingsCategory.STORAGE)) }, onBack = onBack) },
                    SettingsCategory.PIPELINE to { onBack -> screens.PipelineSettings(onOpenStorage = { navState.navigate(SettingsCategoryKey(SettingsCategory.STORAGE)) }, onBack = onBack) },
                    SettingsCategory.BACKGROUND to { onBack -> screens.BackgroundSettings(onBack) },
                    SettingsCategory.STORAGE to { onBack -> screens.StorageSettings(onBack) },
                    SettingsCategory.ADVANCED to { onBack -> screens.AdvancedSettings(onOpenOverlay = { navState.navigate(DetectionOverlayKey) }, onBack = onBack) },
                ),
            )
        }
    // Decorate every tab's stack (not just the visible one), so switching tabs keeps each tab's state.
    val entriesByTab = navState.stacks.mapValues { (_, stack) -> rememberDecoratedNavEntries(stack, decorators, provider) }

    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteType = shownType,
        navigationItems = {
            TopLevelDestination.entries.forEach { dest ->
                NavigationSuiteItem(
                    selected = dest.key == navState.currentTab,
                    onClick = { navState.selectTab(dest.key) },
                    icon = { Icon(painterResource(dest.icon), contentDescription = null) },
                    label = { Text(stringResource(dest.label)) },
                    navigationSuiteType = shownType,
                    modifier = Modifier.testTag("nav_${dest.name.lowercase()}"),
                )
            }
        },
    ) {
        NavDisplay(
            entries = entriesByTab.getValue(navState.currentTab),
            sceneStrategies = listOf(rememberListDetailSceneStrategy()),
            onBack = { navState.goBack() },
        )
    }
    // At a tab's first screen, back returns to Library before it leaves the app.
    BackHandler(enabled = navState.isAtTabRoot && navState.currentTab != LibraryKey) { navState.selectTab(LibraryKey) }

    if (showCrashNotice) {
        AlertDialog(
            onDismissRequest = onDismissCrashNotice,
            title = { Text(stringResource(R.string.crash_dialog_title)) },
            text = { Text(stringResource(R.string.crash_dialog_body)) },
            confirmButton = {
                TextButton(onClick = onDismissCrashNotice, modifier = Modifier.testTag("crash_dismiss")) {
                    Text(stringResource(R.string.crash_dialog_dismiss))
                }
            },
        )
    }
}

/** A tab whose content arrives in a later milestone. */
@Composable
private fun PlaceholderTab(dest: TopLevelDestination) {
    Scaffold { padding ->
        EmptyState(
            title = stringResource(dest.emptyTitle),
            hint = stringResource(dest.emptyHint),
            icon = painterResource(dest.icon),
            modifier = Modifier.padding(padding).testTag("screen_${dest.name.lowercase()}"),
        )
    }
}
