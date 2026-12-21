package dev.rrachitp.mtl.translate.gemini

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.common.Clock
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.logging.Redactor
import dev.rrachitp.mtl.core.security.Secret
import dev.rrachitp.mtl.core.security.SecretName
import dev.rrachitp.mtl.core.security.SecretState
import dev.rrachitp.mtl.core.security.SecretStore
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Duration
import java.time.Instant

sealed interface KeyStatus {
    data object None : KeyStatus

    /** [hint] is the key's last four characters. */
    data class Saved(
        val hint: String,
    ) : KeyStatus

    data object Unreadable : KeyStatus
}

data class GeminiState(
    val key: KeyStatus = KeyStatus.None,
    /** Usable models from the last list. */
    val models: List<GeminiModel> = emptyList(),
    /** The user's own choice; null means automatic. */
    val chosen: String? = null,
    /** The chosen model is retired or no longer offered: the user has to pick another. */
    val chosenGone: Boolean = false,
    val listedAt: Instant? = null,
) {
    /** What the next request uses. Null without a list, and when the chosen model is gone. */
    val inUse: GeminiModel?
        get() = when {
            chosenGone -> null
            chosen == null -> GeminiModels.default(models)
            else -> models.firstOrNull { it.id == chosen }
        }
}

/** The user's Gemini key and model choice, for the Translation settings and the provider. No method returns the key. */
interface GeminiAccount {
    val state: Flow<GeminiState>

    /** Checks the key with Google (by listing the models) and saves it only if that works. Null on success. */
    suspend fun saveKey(typed: String): ProviderFailure?

    suspend fun deleteKey()

    /** Fetches the model list again. Null on success. */
    suspend fun refreshModels(): ProviderFailure?

    /** Null = automatic. */
    suspend fun choose(modelId: String?)
}

internal sealed interface Ready {
    data class Go(
        val key: Secret,
        val model: String,
        val automatic: Boolean,
    ) : Ready

    data class No(
        val failure: ProviderFailure,
    ) : Ready
}

class DefaultGeminiAccount(
    private val api: GeminiApi,
    private val secrets: SecretStore,
    private val store: DataStore<Preferences>,
    /** Suspends instead of blocking: the settings screen calls this class from the main thread. */
    private val isOffline: suspend () -> Boolean,
    private val clock: Clock = Clock.System,
) : GeminiAccount {
    private val prefs = store.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    override val state: Flow<GeminiState> =
        combine(secrets.observe(SecretName.GEMINI_API_KEY), prefs) { key, p ->
            val status =
                when (key) {
                    SecretState.None -> KeyStatus.None
                    is SecretState.Saved -> KeyStatus.Saved(key.secret.hint)
                    SecretState.Unreadable -> KeyStatus.Unreadable
                }
            state(status, p)
        }.distinctUntilChanged()

    private fun state(
        key: KeyStatus,
        p: Preferences,
    ): GeminiState {
        val models = p[LIST]?.let(::decode).orEmpty()
        val chosen = p[CHOSEN]
        val gone = chosen != null && (p[GONE] == chosen || (models.isNotEmpty() && models.none { it.id == chosen }))
        return GeminiState(key, models, chosen, gone, p[LISTED_AT]?.let(Instant::ofEpochMilli))
    }

    private fun decode(json: String): List<GeminiModel> = try {
        Json.decodeFromString<List<GeminiModel>>(json)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    override suspend fun saveKey(typed: String): ProviderFailure? {
        val text = typed.trim()
        // OkHttp quotes a header value it can't send in its exception, so a pasted sentence must not get that far.
        if (!KEY_SHAPE.matches(text)) return ProviderFailure(Reason.BAD_KEY, detail = "not a key")
        val key = Secret(text)
        Redactor.registerSecret(text)
        val failure = fetch(key)
        if (failure != null) return failure
        return if (secrets.write(SecretName.GEMINI_API_KEY, key)) null else ProviderFailure(Reason.KEY_UNREADABLE)
    }

    override suspend fun deleteKey() {
        secrets.delete(SecretName.GEMINI_API_KEY)
        // The list belongs to the key: another project may see other models.
        store.edit { p -> listOf(LIST, CHOSEN, GONE).forEach { p.remove(it) }.also { p.remove(LISTED_AT) } }
    }

    override suspend fun refreshModels(): ProviderFailure? = when (val s = secrets.read(SecretName.GEMINI_API_KEY)) {
        SecretState.None -> ProviderFailure(Reason.NO_KEY)
        SecretState.Unreadable -> ProviderFailure(Reason.KEY_UNREADABLE)
        is SecretState.Saved -> fetch(s.secret)
    }

    private suspend fun fetch(key: Secret): ProviderFailure? {
        if (isOffline()) return ProviderFailure(Reason.OFFLINE)
        val all =
            when (val r = api.models(key)) {
                is ApiResult.Failed -> return r.failure
                is ApiResult.Ok -> r.value
            }
        val usable = GeminiModels.usable(all)
        Log.i(TAG, "model list: ${all.size} models, ${usable.size} for text")
        if (usable.isEmpty()) return ProviderFailure(Reason.NO_MODEL)
        store.edit { p ->
            p[LIST] = Json.encodeToString(usable)
            p[LISTED_AT] = clock.now().toEpochMilli()
        }
        return null
    }

    override suspend fun choose(modelId: String?) {
        store.edit { p ->
            if (modelId == null) p.remove(CHOSEN) else p[CHOSEN] = modelId
            p.remove(GONE)
        }
    }

    /** Key and model for a request. The list is fetched when there is none or it is a day old; an old list is better than none. */
    internal suspend fun ready(): Ready {
        if (isOffline()) return Ready.No(ProviderFailure(Reason.OFFLINE))
        val key =
            when (val s = secrets.read(SecretName.GEMINI_API_KEY)) {
                SecretState.None -> return Ready.No(ProviderFailure(Reason.NO_KEY))
                SecretState.Unreadable -> return Ready.No(ProviderFailure(Reason.KEY_UNREADABLE))
                is SecretState.Saved -> s.secret
            }
        val listed = prefs.first()[LISTED_AT]?.let(Instant::ofEpochMilli)
        if (listed == null || Duration.between(listed, clock.now()).abs() > MAX_AGE) {
            val failure = fetch(key)
            if (failure != null && listed == null) return Ready.No(failure)
        }
        val s = state(KeyStatus.None, prefs.first())
        val model = s.inUse ?: return Ready.No(ProviderFailure(if (s.chosenGone) Reason.MODEL_GONE else Reason.NO_MODEL, detail = s.chosen))
        return Ready.Go(key, model.id, automatic = s.chosen == null)
    }

    /**
     * Google answered that [model] does not exist. A chosen model is marked, so the settings ask for another one. With
     * automatic choice the list is refreshed without it. True when another model is ready to try.
     */
    internal suspend fun modelGone(
        key: Secret,
        model: String,
        automatic: Boolean,
    ): Boolean {
        Log.w(TAG, "model $model is no longer available")
        fetch(key)
        if (!automatic) {
            store.edit { p -> if (p[CHOSEN] == model) p[GONE] = model }
            return false
        }
        var left = false
        store.edit { p ->
            val rest = p[LIST]?.let(::decode).orEmpty().filter { it.id != model }
            left = rest.isNotEmpty()
            p[LIST] = Json.encodeToString(rest)
        }
        return left
    }

    private companion object {
        const val TAG = "Gemini"
        val MAX_AGE: Duration = Duration.ofHours(24)

        /** Printable, no spaces. Google does not document a format for its new keys, so nothing stricter is safe. */
        val KEY_SHAPE = Regex("[!-~]{20,512}")
        val LIST = stringPreferencesKey("gemini_models")
        val LISTED_AT = longPreferencesKey("gemini_models_at")
        val CHOSEN = stringPreferencesKey("gemini_model")
        val GONE = stringPreferencesKey("gemini_model_gone")
    }
}
