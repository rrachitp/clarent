package dev.rrachitp.mtl.core.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.logging.Redactor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Base64

/** A secret in memory. Its text is only given out by [reveal], so it can't end up in a log or a UI state by accident. */
class Secret(
    private val value: String,
) {
    fun reveal(): String = value

    /** The last four characters, enough to tell two keys apart. */
    val hint: String get() = if (value.length >= HINT_MIN) value.takeLast(4) else ""

    override fun toString() = "Secret(hidden)"

    override fun equals(other: Any?) = other is Secret && other.value == value

    override fun hashCode() = value.hashCode()

    private companion object {
        const val HINT_MIN = 16
    }
}

enum class SecretName(
    internal val key: String,
) {
    GEMINI_API_KEY("gemini_api_key"),

    /** Written and removed by the device tests, so they never touch the user's own key. */
    SELF_TEST("self_test"),
}

sealed interface SecretState {
    data object None : SecretState

    data class Saved(
        val secret: Secret,
    ) : SecretState

    /** Something is stored but this phone can't decrypt it (its Keystore key is gone). It has to be entered again. */
    data object Unreadable : SecretState
}

interface SecretStore {
    fun observe(name: SecretName): Flow<SecretState>

    suspend fun read(name: SecretName): SecretState = observe(name).first()

    /** False when the phone's Keystore refused; nothing is stored then (never in the clear). */
    suspend fun write(
        name: SecretName,
        secret: Secret,
    ): Boolean

    suspend fun delete(name: SecretName)
}

/** Authenticated encryption. [context] is bound to the result: a value can't be moved to another name. */
interface SecretCipher {
    @Throws(GeneralSecurityException::class)
    fun encrypt(
        plain: ByteArray,
        context: ByteArray,
    ): ByteArray

    @Throws(GeneralSecurityException::class)
    fun decrypt(
        sealed: ByteArray,
        context: ByteArray,
    ): ByteArray
}

/**
 * Secrets in their own settings file, encrypted by [cipher]. The file is left out of backups and device transfer
 * (data_extraction_rules.xml), and would be useless elsewhere because the key stays in this phone's Keystore. Every
 * secret that passes through is registered with the [Redactor] first.
 */
class EncryptedSecretStore(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
    private val io: CoroutineDispatcher,
) : SecretStore {
    override fun observe(name: SecretName): Flow<SecretState> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[prefKey(name)] }
        .distinctUntilChanged()
        .map { stored -> if (stored == null) SecretState.None else open(name, stored) }
        .flowOn(io)

    private fun open(
        name: SecretName,
        stored: String,
    ): SecretState = try {
        val text = cipher.decrypt(Base64.getDecoder().decode(stored), name.key.encodeToByteArray()).decodeToString()
        Redactor.registerSecret(text)
        SecretState.Saved(Secret(text))
    } catch (e: GeneralSecurityException) {
        unreadable(name, e)
    } catch (e: IllegalArgumentException) {
        unreadable(name, e)
    }

    private fun unreadable(
        name: SecretName,
        e: Exception,
    ): SecretState {
        Log.w(TAG, "${name.key} can't be decrypted on this phone (${e.javaClass.simpleName})")
        return SecretState.Unreadable
    }

    override suspend fun write(
        name: SecretName,
        secret: Secret,
    ): Boolean = withContext(io) {
        Redactor.registerSecret(secret.reveal())
        val sealed =
            try {
                cipher.encrypt(secret.reveal().encodeToByteArray(), name.key.encodeToByteArray())
            } catch (e: GeneralSecurityException) {
                Log.e(TAG, "${name.key} was not saved: the Keystore refused (${e.javaClass.simpleName})")
                return@withContext false
            }
        store.edit { it[prefKey(name)] = Base64.getEncoder().encodeToString(sealed) }
        Log.i(TAG, "${name.key} saved")
        true
    }

    override suspend fun delete(name: SecretName) {
        store.edit { it.remove(prefKey(name)) }
        Log.i(TAG, "${name.key} deleted")
    }

    private fun prefKey(name: SecretName) = stringPreferencesKey(name.key)

    private companion object {
        const val TAG = "Secrets"
    }
}
