package dev.rrachitp.mtl.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/*
 * Navigation 3 keys. Each screen is identified by a serializable key, so back stacks survive process death.
 * Features only know these keys and the [Navigator], never each other (DESIGN.md §3).
 */

/** The four tabs. Each has its own back stack. */
@Serializable
sealed interface TopLevelKey : NavKey

@Serializable
data object LibraryKey : TopLevelKey

@Serializable
data object QueueKey : TopLevelKey

@Serializable
data object GlossaryKey : TopLevelKey

@Serializable
data object MoreKey : TopLevelKey

/** Settings: list of categories (list pane on wide screens). */
@Serializable
data object SettingsKey : NavKey

/** One settings category (detail pane on wide screens). */
@Serializable
data class SettingsCategoryKey(
    val category: SettingsCategory,
) : NavKey

/** Settings categories, in display order (DESIGN.md §5). */
@Serializable
enum class SettingsCategory {
    APPEARANCE,
    LIBRARY,
    TRANSLATION,
    PIPELINE,
    BACKGROUND,
    STORAGE,
    PRIVACY,
    ADVANCED,
}

/** One series' chapter list (Library tab). */
@Serializable
data class SeriesKey(
    val seriesId: Long,
) : NavKey

/** Pick or change the Mihon folder (from the Library's empty state or Settings > Library & Mihon folder). */
@Serializable
data object MihonFolderKey : NavKey

/** Settings > Advanced > Detection overlay: the boxes the text detector finds on a page (M05 developer tool). */
@Serializable
data object DetectionOverlayKey : NavKey
