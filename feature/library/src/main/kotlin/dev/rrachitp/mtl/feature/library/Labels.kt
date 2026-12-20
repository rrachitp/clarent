package dev.rrachitp.mtl.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.rrachitp.mtl.core.designsystem.component.BadgeSpec
import dev.rrachitp.mtl.core.designsystem.component.BadgeTone
import dev.rrachitp.mtl.core.designsystem.component.LibraryDisplayMode
import dev.rrachitp.mtl.core.model.LibraryLayout
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.LibrarySort
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TranslationFilter

internal fun LibraryLayout.toDisplayMode() = when (this) {
    LibraryLayout.COMPACT_GRID -> LibraryDisplayMode.COMPACT_GRID
    LibraryLayout.COMFORTABLE_GRID -> LibraryDisplayMode.COMFORTABLE_GRID
    LibraryLayout.LIST -> LibraryDisplayMode.LIST
}

@Composable
internal fun SourceLanguage.label(): String = stringResource(
    when (this) {
        SourceLanguage.JAPANESE -> R.string.lang_japanese
        SourceLanguage.CHINESE -> R.string.lang_chinese
        SourceLanguage.OTHER -> R.string.lang_other
    },
)

@Composable
internal fun TranslationFilter.label(): String = stringResource(
    when (this) {
        TranslationFilter.ALL -> R.string.filter_all
        TranslationFilter.UNTRANSLATED -> R.string.filter_untranslated
        TranslationFilter.TRANSLATED -> R.string.filter_translated
    },
)

@Composable
internal fun LibrarySort.label(): String = stringResource(
    when (this) {
        LibrarySort.TITLE -> R.string.sort_title
        LibrarySort.LATEST -> R.string.sort_latest
        LibrarySort.CHAPTERS -> R.string.sort_chapters
        LibrarySort.UNTRANSLATED -> R.string.sort_untranslated
    },
)

@Composable
internal fun LibraryLayout.label(): String = stringResource(
    when (this) {
        LibraryLayout.COMPACT_GRID -> R.string.layout_compact
        LibraryLayout.COMFORTABLE_GRID -> R.string.layout_comfortable
        LibraryLayout.LIST -> R.string.layout_list
    },
)

/** Mihon-style cover badges: translated (primary), not translated (tertiary), refused (neutral). Words, not colour. */
@Composable
internal fun LibrarySeries.badges(): List<BadgeSpec> = buildList {
    if (translatedCount > 0) {
        add(BadgeSpec(stringResource(R.string.badge_translated, translatedCount), BadgeTone.PRIMARY, pluralStringResource(R.plurals.badge_translated_desc, translatedCount, translatedCount)))
    }
    if (untranslatedCount > 0) {
        add(BadgeSpec(stringResource(R.string.badge_untranslated, untranslatedCount), BadgeTone.TERTIARY, pluralStringResource(R.plurals.badge_untranslated_desc, untranslatedCount, untranslatedCount)))
    }
    if (rejectedCount > 0) {
        add(BadgeSpec(stringResource(R.string.badge_rejected, rejectedCount), BadgeTone.NEUTRAL, pluralStringResource(R.plurals.badge_rejected_desc, rejectedCount, rejectedCount)))
    }
}

@Composable
internal fun LibrarySeries.subtitle(): String = stringResource(R.string.lib_subtitle, sourceName, pluralStringResource(R.plurals.lib_chapters, chapterCount, chapterCount))
