package dev.rrachitp.mtl.ui.shell

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.feature.devtools.AdvancedSettingsScreen
import dev.rrachitp.mtl.feature.devtools.devtoolsEntries
import dev.rrachitp.mtl.feature.library.libraryEntries
import dev.rrachitp.mtl.feature.models.StorageRoute
import dev.rrachitp.mtl.feature.more.OfflineControl
import dev.rrachitp.mtl.feature.more.offlineControl
import dev.rrachitp.mtl.feature.onboarding.MihonFolderRoute
import dev.rrachitp.mtl.feature.onboarding.onboardingEntries
import dev.rrachitp.mtl.feature.queue.queueEntries
import dev.rrachitp.mtl.feature.settings.BackgroundSettingsRoute
import dev.rrachitp.mtl.feature.settings.PipelineSettingsRoute
import dev.rrachitp.mtl.feature.translation.TranslationSettingsRoute

/**
 * Feature screens backed by Hilt ViewModels. The app uses [HiltFeatureScreens]; Robolectric and screenshot tests
 * (no Hilt there) pass stateless versions with fixed state instead.
 */
interface FeatureScreens {
    fun EntryProviderScope<NavKey>.featureEntries(navigator: Navigator)

    @Composable
    fun LibrarySettings(onBack: () -> Unit)

    /** Settings > Background: auto-translate, charging, Wi-Fi (M11). */
    @Composable
    fun BackgroundSettings(onBack: () -> Unit)

    /** Settings > Storage: on-device models and disk use (M04). */
    @Composable
    fun StorageSettings(onBack: () -> Unit)

    /** Settings > Translation: route, Gemini key and model, on-device model, style and token use (M07, M08). */
    @Composable
    fun TranslationSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    )

    /** Settings > Pipeline: text removal quality (M09). */
    @Composable
    fun PipelineSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    )

    /** More > Offline mode (M07). */
    @Composable
    fun offline(): OfflineControl

    /** Settings > Advanced: developer tools such as the detection overlay (M05). */
    @Composable
    fun AdvancedSettings(
        onOpenOverlay: () -> Unit,
        onBack: () -> Unit,
    )
}

object HiltFeatureScreens : FeatureScreens {
    override fun EntryProviderScope<NavKey>.featureEntries(navigator: Navigator) {
        libraryEntries(navigator)
        queueEntries(navigator)
        onboardingEntries(navigator)
        devtoolsEntries(navigator)
    }

    @Composable
    override fun LibrarySettings(onBack: () -> Unit) = MihonFolderRoute(onBack = onBack)

    @Composable
    override fun BackgroundSettings(onBack: () -> Unit) = BackgroundSettingsRoute(onBack = onBack)

    @Composable
    override fun StorageSettings(onBack: () -> Unit) = StorageRoute(onBack = onBack)

    @Composable
    override fun TranslationSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    ) = TranslationSettingsRoute(onOpenStorage = onOpenStorage, onBack = onBack)

    @Composable
    override fun PipelineSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    ) = PipelineSettingsRoute(onOpenStorage = onOpenStorage, onBack = onBack)

    @Composable
    override fun offline(): OfflineControl = offlineControl()

    @Composable
    override fun AdvancedSettings(
        onOpenOverlay: () -> Unit,
        onBack: () -> Unit,
    ) = AdvancedSettingsScreen(onOpenOverlay = onOpenOverlay, onBack = onBack)
}
