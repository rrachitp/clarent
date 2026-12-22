package dev.rrachitp.mtl.feature.queue

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.MihonFolderKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey

fun EntryProviderScope<NavKey>.queueEntries(navigator: Navigator) {
    entry<QueueKey> { QueueRoute(onFix = { navigator.navigate(it.key()) }) }
}

/** The screen where a problem can be put right. */
fun QueueFix.key(): NavKey = when (this) {
    QueueFix.FOLDER -> MihonFolderKey
    QueueFix.MODELS -> SettingsCategoryKey(SettingsCategory.STORAGE)
    QueueFix.TRANSLATION -> SettingsCategoryKey(SettingsCategory.TRANSLATION)
}
