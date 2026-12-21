package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TranslationRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Choices that apply to every translation engine. */
interface TranslationSettingsRepository {
    val honorifics: Flow<HonorificPolicy>

    suspend fun setHonorifics(policy: HonorificPolicy)

    /** Which engine translates what (M08). */
    val route: Flow<TranslationRoute>

    suspend fun setRoute(route: TranslationRoute)
}

data class TokenCount(
    val requests: Long = 0,
    val input: Long = 0,
    val output: Long = 0,
) {
    operator fun plus(o: TokenCount) = TokenCount(requests + o.requests, input + o.input, output + o.output)
}

data class TokenUse(
    val today: TokenCount = TokenCount(),
    val total: TokenCount = TokenCount(),
)

/** What this app has sent to and received from an online model, as the service counted it. Numbers only, no text. */
interface TokenUseRepository {
    val use: Flow<TokenUse>

    suspend fun record(count: TokenCount)

    suspend fun reset()
}

/** Both in the app's one settings file (excluded from backups). "Today" follows the phone's own calendar day. */
@Singleton
class DataStoreTranslationSettings(
    private val store: DataStore<Preferences>,
    private val today: () -> LocalDate,
) : TranslationSettingsRepository,
    TokenUseRepository {
    @Inject
    constructor(store: DataStore<Preferences>) : this(store, { LocalDate.now() })

    private val data = store.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    override val honorifics: Flow<HonorificPolicy> = data.map { HonorificPolicy.of(it[HONORIFICS]) }.distinctUntilChanged()

    override suspend fun setHonorifics(policy: HonorificPolicy) {
        store.edit { it[HONORIFICS] = policy.name }
    }

    override val route: Flow<TranslationRoute> = data.map { TranslationRoute.of(it[ROUTE]) }.distinctUntilChanged()

    override suspend fun setRoute(route: TranslationRoute) {
        store.edit { it[ROUTE] = route.name }
    }

    override val use: Flow<TokenUse> =
        data.map { p -> TokenUse(today = if (p[DAY] == today().toString()) TODAY.read(p) else TokenCount(), total = TOTAL.read(p)) }.distinctUntilChanged()

    override suspend fun record(count: TokenCount) {
        store.edit { p ->
            val day = today().toString()
            val before = if (p[DAY] == day) TODAY.read(p) else TokenCount()
            p[DAY] = day
            TODAY.write(p, before + count)
            TOTAL.write(p, TOTAL.read(p) + count)
        }
    }

    override suspend fun reset() {
        store.edit { p ->
            TODAY.write(p, TokenCount())
            TOTAL.write(p, TokenCount())
        }
    }

    private class Keys(
        prefix: String,
    ) {
        private val requests = longPreferencesKey("${prefix}_requests")
        private val input = longPreferencesKey("${prefix}_input")
        private val output = longPreferencesKey("${prefix}_output")

        fun read(p: Preferences) = TokenCount(p[requests] ?: 0, p[input] ?: 0, p[output] ?: 0)

        fun write(
            p: androidx.datastore.preferences.core.MutablePreferences,
            c: TokenCount,
        ) {
            p[requests] = c.requests
            p[input] = c.input
            p[output] = c.output
        }
    }

    private companion object {
        val HONORIFICS = stringPreferencesKey("honorifics")
        val ROUTE = stringPreferencesKey("translation_route")
        val DAY = stringPreferencesKey("token_day")
        val TODAY = Keys("token_today")
        val TOTAL = Keys("token_total")
    }
}
