package dev.rrachitp.mtl.translate.gemini

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.data.TokenCount
import dev.rrachitp.mtl.core.data.TokenUseRepository
import dev.rrachitp.mtl.core.network.OfflineMode
import dev.rrachitp.mtl.core.security.SecretStore
import dev.rrachitp.mtl.translate.PromptedProvider
import dev.rrachitp.mtl.translate.ProviderChain
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object GeminiModule {
    @Provides
    @Singleton
    fun api(
        http: OkHttpClient,
        offline: OfflineMode,
    ): GeminiApi = GeminiApi(http, isOffline = offline::isOn)

    @Provides
    @Singleton
    fun defaultAccount(
        api: GeminiApi,
        secrets: SecretStore,
        store: DataStore<Preferences>,
        offline: OfflineMode,
    ): DefaultGeminiAccount = DefaultGeminiAccount(api, secrets, store, isOffline = { offline.enabled.first() })

    @Provides
    fun account(impl: DefaultGeminiAccount): GeminiAccount = impl

    @Provides
    @Singleton
    fun model(
        api: GeminiApi,
        account: DefaultGeminiAccount,
        use: TokenUseRepository,
    ): GeminiTextModel = GeminiTextModel(api, account, record = { use.record(TokenCount(it.requests.toLong(), it.input, it.output)) })

    @Provides
    fun check(
        model: GeminiTextModel,
        account: DefaultGeminiAccount,
    ): GeminiCheck = GeminiCheck(PromptedProvider(model), before = account::wakeKeys)

    /** The providers in order. M08 adds the on-device model and the user's order. */
    @Provides
    @Singleton
    fun chain(model: GeminiTextModel): ProviderChain = ProviderChain(listOf(PromptedProvider(model)))
}
