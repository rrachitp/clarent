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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds

/** Why a key is left alone for now, and until when. */
data class KeyRest(
    val reason: Reason,
    val until: Instant,
)

/** One of the user's keys as the settings show it. Never holds the key. */
data class GeminiKey(
    /** Short fingerprint; tells keys apart in the settings file. */
    val id: String,
    /** The last four characters. */
    val hint: String,
    val rest: KeyRest? = null,
    /** The key that answered most recently. */
    val lastUsed: Boolean = false,
)

data class GeminiState(
    /** In the order they are tried. The first one is the user's preferred key. */
    val keys: List<GeminiKey> = emptyList(),
    /** Keys are stored, but this phone can no longer decrypt them: they have to be entered again. */
    val unreadable: Boolean = false,
    /** Usable models from the last list. */
    val models: List<GeminiModel> = emptyList(),
    /** The user's own choice; null means automatic. */
    val chosen: String? = null,
    /** The chosen model is retired or no longer offered: the user has to pick another. */
    val chosenGone: Boolean = false,
    val listedAt: Instant? = null,
) {
    val hasKey: Boolean get() = keys.isNotEmpty()

    /** What the next request uses. Null without a list, and when the chosen model is gone. */
    val inUse: GeminiModel?
        get() = when {
            chosenGone -> null
            chosen == null -> GeminiModels.default(models)
            else -> models.firstOrNull { it.id == chosen }
        }
}

/** The user's Gemini keys and model choice, for the Translation settings and the provider. No method returns a key. */
interface GeminiAccount {
    val state: Flow<GeminiState>

    /** Checks the key with Google (by listing the models) and adds it as the last one only if that works. Null on success. */
    suspend fun addKey(typed: String): ProviderFailure?

    /** Tries this key first from now on. */
    suspend fun preferKey(id: String)

    suspend fun deleteKey(id: String)

    /** Forgets why keys are resting, so the next request tries them again (after adding credit, say). */
    suspend fun wakeKeys()

    /** Fetches the model list again, with the first key that works. Null on success. */
    suspend fun refreshModels(): ProviderFailure?

    /** Null = automatic. */
    suspend fun choose(modelId: String?)
}

/** A failure that belongs to the key (or its Google project), so another key may still work. */
internal val ProviderFailure.aboutKey: Boolean
    get() = when (reason) {
        Reason.BAD_KEY, Reason.NOT_ALLOWED, Reason.PAYMENT_NEEDED, Reason.QUOTA_USED_UP, Reason.RATE_LIMITED -> true
        else -> false
    }

internal sealed interface Ready {
    data class Go(
        val keyId: String,
        val key: Secret,
        val model: String,
        val automatic: Boolean,
        /** Another key could take over. */
        val others: Boolean,
    ) : Ready

    /** This key failed while the model list was fetched; another one may work. */
    data class KeyFailed(
        val keyId: String,
        val failure: ProviderFailure,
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
    /** All keys are one encrypted value, so adding, ordering and deleting are single writes. */
    @Serializable
    private class StoredKey(
        val key: String,
    )

    @Serializable
    private class StoredRest(
        val reason: String,
        val until: Long,
    )

    private class Entry(
        val id: String,
        val secret: Secret,
    )

    private val prefs = store.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
    private val keyLock = Mutex()

    override val state: Flow<GeminiState> =
        combine(secrets.observe(SecretName.GEMINI_API_KEY), prefs) { stored, p ->
            val rests = rests(p)
            val keys = entries(stored).map { GeminiKey(it.id, it.secret.hint, rests[it.id], lastUsed = p[USED] == it.id) }
            models(p).copy(keys = keys, unreadable = stored == SecretState.Unreadable)
        }.distinctUntilChanged()

    /** The part of the state that comes from the settings file. */
    private fun models(p: Preferences): GeminiState {
        val models = p[LIST]?.let { decode<List<GeminiModel>>(it) }.orEmpty()
        val chosen = p[CHOSEN]
        val gone = chosen != null && (p[GONE] == chosen || (models.isNotEmpty() && models.none { it.id == chosen }))
        return GeminiState(models = models, chosen = chosen, chosenGone = gone, listedAt = p[LISTED_AT]?.let(Instant::ofEpochMilli))
    }

    private inline fun <reified T> decode(json: String): T? = try {
        Json.decodeFromString<T>(json)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Reads the stored value: a list, or the single bare key that the first M07 build saved. */
    private fun entries(stored: SecretState): List<Entry> {
        val text = (stored as? SecretState.Saved)?.secret?.reveal() ?: return emptyList()
        val keys = if (text.startsWith("[")) decode<List<StoredKey>>(text).orEmpty().map { it.key } else listOf(text)
        return keys.map { k ->
            // The store registers what it decrypts, which is the whole list: each key has to be known by itself.
            Redactor.registerSecret(k)
            Entry(fingerprint(k), Secret(k))
        }
    }

    private suspend fun entries() = entries(secrets.read(SecretName.GEMINI_API_KEY))

    private suspend fun save(keys: List<Entry>): Boolean = secrets.write(SecretName.GEMINI_API_KEY, Secret(Json.encodeToString(keys.map { StoredKey(it.secret.reveal()) })))

    private fun fingerprint(key: String): String = MessageDigest
        .getInstance("SHA-256")
        .digest(key.encodeToByteArray())
        .take(4)
        .joinToString("") { "%02x".format(it) }

    override suspend fun addKey(typed: String): ProviderFailure? {
        val text = typed.trim()
        // OkHttp quotes a header value it can't send in its exception, so a pasted sentence must not get that far.
        if (!KEY_SHAPE.matches(text)) return ProviderFailure(Reason.BAD_KEY, detail = "not a key")
        val added = Entry(fingerprint(text), Secret(text))
        Redactor.registerSecret(text)
        val failure = fetch(added.secret)
        if (failure != null) return failure
        wake(added.id)
        return keyLock.withLock {
            val keys = entries()
            if (keys.any { it.id == added.id } || save(keys + added)) null else ProviderFailure(Reason.KEY_UNREADABLE)
        }
    }

    override suspend fun preferKey(id: String) {
        keyLock.withLock {
            val (first, rest) = entries().partition { it.id == id }
            if (first.isNotEmpty()) save(first + rest)
        }
    }

    override suspend fun deleteKey(id: String) {
        val left =
            keyLock.withLock {
                val keys = entries().filter { it.id != id }
                if (keys.isEmpty()) secrets.delete(SecretName.GEMINI_API_KEY) else save(keys)
                keys.size
            }
        wake(id)
        // Without any key the list has no owner: the next key's project may see other models.
        if (left == 0) {
            store.edit { p ->
                listOf(LIST, CHOSEN, GONE, USED, RESTS).forEach { p.remove(it) }
                p.remove(LISTED_AT)
            }
        }
    }

    private fun rests(p: Preferences): Map<String, KeyRest> {
        val now = clock.now()
        return p[RESTS]
            ?.let { decode<Map<String, StoredRest>>(it) }
            .orEmpty()
            .mapNotNull { (id, r) ->
                val reason = Reason.entries.firstOrNull { it.name == r.reason } ?: return@mapNotNull null
                val until = Instant.ofEpochMilli(r.until)
                if (now < until) id to KeyRest(reason, until) else null
            }.toMap()
    }

    private suspend fun editRests(change: (Map<String, KeyRest>) -> Map<String, KeyRest>) {
        store.edit { p -> p[RESTS] = Json.encodeToString(change(rests(p)).mapValues { (_, r) -> StoredRest(r.reason.name, r.until.toEpochMilli()) }) }
    }

    private suspend fun wake(id: String) = editRests { it - id }

    override suspend fun wakeKeys() = editRests { emptyMap() }

    /** Leaves a key alone after a failure that waiting a moment won't fix. */
    internal suspend fun rest(
        id: String,
        f: ProviderFailure,
    ) {
        val now = clock.now()
        val until =
            when {
                f.retryAfter != null -> now.plusMillis(f.retryAfter!!.inWholeMilliseconds)

                f.reason == Reason.RATE_LIMITED -> now.plusSeconds(60)

                // Google's daily limits start again at midnight Pacific time.
                f.reason == Reason.QUOTA_USED_UP -> now.atZone(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant()

                // No credit, rejected, not allowed: only the user can fix that. One try an hour notices when they have.
                else -> now.plusSeconds(3_600)
            }
        Log.i(TAG, "key $id rests until $until (${f.reason})")
        editRests { it + (id to KeyRest(f.reason, until)) }
    }

    internal suspend fun used(id: String) {
        if (prefs.first()[USED] != id) store.edit { it[USED] = id }
    }

    override suspend fun refreshModels(): ProviderFailure? {
        val stored = secrets.read(SecretName.GEMINI_API_KEY)
        if (stored == SecretState.Unreadable) return ProviderFailure(Reason.KEY_UNREADABLE)
        var failure = ProviderFailure(Reason.NO_KEY)
        for (k in entries(stored)) {
            failure = fetch(k.secret) ?: return null
            if (!failure.aboutKey) return failure
        }
        return failure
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

    /**
     * Key and model for a request: the first key that is not in [tried] and not resting. The model list is fetched when there
     * is none or it is a day old; an old list is better than none.
     */
    internal suspend fun ready(tried: Set<String> = emptySet()): Ready {
        if (isOffline()) return Ready.No(ProviderFailure(Reason.OFFLINE))
        val stored = secrets.read(SecretName.GEMINI_API_KEY)
        if (stored == SecretState.Unreadable) return Ready.No(ProviderFailure(Reason.KEY_UNREADABLE))
        val keys = entries(stored)
        if (keys.isEmpty()) return Ready.No(ProviderFailure(Reason.NO_KEY))
        val rests = rests(prefs.first())
        val free = keys.filter { it.id !in tried && it.id !in rests }
        val k = free.firstOrNull() ?: return Ready.No(allResting(keys.mapNotNull { rests[it.id] }))
        val listed = prefs.first()[LISTED_AT]?.let(Instant::ofEpochMilli)
        if (listed == null || Duration.between(listed, clock.now()).abs() > MAX_AGE) {
            val failure = fetch(k.secret)
            if (failure != null && failure.aboutKey) return Ready.KeyFailed(k.id, failure)
            if (failure != null && listed == null) return Ready.No(failure)
        }
        val s = models(prefs.first())
        val model = s.inUse ?: return Ready.No(ProviderFailure(if (s.chosenGone) Reason.MODEL_GONE else Reason.NO_MODEL, detail = s.chosen))
        return Ready.Go(k.id, k.secret, model.id, automatic = s.chosen == null, others = free.size > 1)
    }

    /** The reason of the key that is back first. */
    private fun allResting(rests: List<KeyRest>): ProviderFailure {
        val r = rests.minByOrNull { it.until } ?: return ProviderFailure(Reason.NO_KEY)
        return ProviderFailure(r.reason, Duration.between(clock.now(), r.until).toMillis().milliseconds)
    }

    internal suspend fun modelInUse(): String? = models(prefs.first()).inUse?.id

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
            val rest = p[LIST]?.let { decode<List<GeminiModel>>(it) }.orEmpty().filter { it.id != model }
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
        val USED = stringPreferencesKey("gemini_key_used")
        val RESTS = stringPreferencesKey("gemini_key_rests")
        val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")
    }
}
