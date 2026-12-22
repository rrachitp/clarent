package dev.rrachitp.mtl.feature.library

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MihonFolderKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.SeriesKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey

/** Library tab screens: the Library itself and one series' chapters. */
fun EntryProviderScope<NavKey>.libraryEntries(navigator: Navigator) {
    entry<LibraryKey> {
        LibraryRoute(
            onOpenSeries = { navigator.navigate(SeriesKey(it)) },
            onChooseFolder = { navigator.navigate(MihonFolderKey) },
        )
    }
    entry<SeriesKey> { key ->
        SeriesRoute(
            key.seriesId,
            onBack = { navigator.closeFrom(key) },
            onChooseFolder = { navigator.navigate(MihonFolderKey) },
            onOpenStorage = { navigator.navigate(SettingsCategoryKey(SettingsCategory.STORAGE)) },
        )
    }
}
