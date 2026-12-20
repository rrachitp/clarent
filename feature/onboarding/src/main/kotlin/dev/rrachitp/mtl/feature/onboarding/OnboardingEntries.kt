package dev.rrachitp.mtl.feature.onboarding

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.MihonFolderKey
import dev.rrachitp.mtl.core.navigation.Navigator

/** The folder screen as a navigation entry (the first-run flow is shown by the app shell, outside the tabs). */
fun EntryProviderScope<NavKey>.onboardingEntries(navigator: Navigator) {
    entry<MihonFolderKey> { MihonFolderRoute(onBack = { navigator.closeFrom(MihonFolderKey) }) }
}
