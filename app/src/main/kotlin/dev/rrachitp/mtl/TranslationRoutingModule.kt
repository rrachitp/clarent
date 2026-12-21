package dev.rrachitp.mtl

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.network.OfflineMode
import dev.rrachitp.mtl.translate.PromptedProvider
import dev.rrachitp.mtl.translate.ProviderChain
import dev.rrachitp.mtl.translate.TranslationRouter
import dev.rrachitp.mtl.translate.gemini.GeminiTextModel
import dev.rrachitp.mtl.translate.ondevice.OnDeviceProvider
import kotlinx.coroutines.flow.first
import javax.inject.Singleton

/** Puts the two engines behind one chain in the order of the user's route (ROADMAP M08). Only the app knows both. */
@Module
@InstallIn(SingletonComponent::class)
object TranslationRoutingModule {
    @Provides
    @Singleton
    fun router(
        @ApplicationContext context: Context,
        gemini: GeminiTextModel,
        device: OnDeviceProvider,
        settings: TranslationSettingsRepository,
        offline: OfflineMode,
    ): TranslationRouter = TranslationRouter(
        gemini = PromptedProvider(gemini),
        device = device,
        route = { settings.route.first() },
        online = { !offline.enabled.first() && hasInternet(context) },
    )

    @Provides
    @Singleton
    fun chain(router: TranslationRouter): ProviderChain = ProviderChain(router::order)

    private fun hasInternet(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
}
