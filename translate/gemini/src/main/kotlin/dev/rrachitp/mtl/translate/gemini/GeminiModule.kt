package dev.rrachitp.mtl.translate.gemini

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.data.TokenCount
import dev.rrachitp.mtl.core.data.TokenUseRepository
import dev.rrachitp.mtl.core.network.OfflineMode
import dev.rrachitp.mtl.core.security.SecretStore
import dev.rrachitp.mtl.translate.PromptedProvider
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object GeminiModule {
    @Provides
    @Singleton
    fun api(
        http: Lazy<OkHttpClient>,
        offline: OfflineMode,
    ): GeminiApi = GeminiApi(http::get, isOffline = offline::isOn)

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
}
