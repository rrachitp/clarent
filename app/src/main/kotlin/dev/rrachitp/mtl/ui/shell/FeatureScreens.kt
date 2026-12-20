package dev.rrachitp.mtl.ui.shell

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.feature.library.libraryEntries
import dev.rrachitp.mtl.feature.onboarding.MihonFolderRoute
import dev.rrachitp.mtl.feature.onboarding.onboardingEntries

/**
 * Feature screens backed by Hilt ViewModels. The app uses [HiltFeatureScreens]; Robolectric and screenshot tests
 * (no Hilt there) pass stateless versions with fixed state instead.
 */
interface FeatureScreens {
    fun EntryProviderScope<NavKey>.featureEntries(navigator: Navigator)

    @Composable
    fun LibrarySettings(onBack: () -> Unit)
}

object HiltFeatureScreens : FeatureScreens {
    override fun EntryProviderScope<NavKey>.featureEntries(navigator: Navigator) {
        libraryEntries(navigator)
        onboardingEntries(navigator)
    }

    @Composable
    override fun LibrarySettings(onBack: () -> Unit) = MihonFolderRoute(onBack = onBack)
}
