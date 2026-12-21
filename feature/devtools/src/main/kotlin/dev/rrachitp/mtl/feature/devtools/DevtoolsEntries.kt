package dev.rrachitp.mtl.feature.devtools

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.DetectionOverlayKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey

/** Developer tool screens as navigation entries (opened from Settings > Advanced). */
fun EntryProviderScope<NavKey>.devtoolsEntries(navigator: Navigator) {
    entry<DetectionOverlayKey> {
        DetectionOverlayRoute(
            onOpenStorage = { navigator.navigate(SettingsCategoryKey(SettingsCategory.STORAGE)) },
            onBack = { navigator.closeFrom(DetectionOverlayKey) },
        )
    }
}
