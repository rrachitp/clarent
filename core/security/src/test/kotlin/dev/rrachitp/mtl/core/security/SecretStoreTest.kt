package dev.rrachitp.mtl.core.security

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.logging.Redactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with a key in memory: what [KeystoreCipher] does on a phone (that one is checked by SecretDeviceTest). */
private class MemoryCipher : SecretCipher {
    private var key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    var refuse = false

    fun loseKey() {
        key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    override fun encrypt(
        plain: ByteArray,
        context: ByteArray,
    ): ByteArray {
        if (refuse) throw GeneralSecurityException("refused")
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        c.updateAAD(context)
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(
        sealed: ByteArray,
        context: ByteArray,
    ): ByteArray {
        if (sealed.size < 28) throw GeneralSecurityException("too short")
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12)) }
        c.updateAAD(context)
        return c.doFinal(sealed, 12, sealed.size - 12)
    }
}

/** M07.key.store: the key is only ever stored encrypted, and trouble with the Keystore never crashes or leaks it. */
class SecretStoreTest {
    private val prefs = MemoryPreferences()
    private val cipher = MemoryCipher()
    private val store = EncryptedSecretStore(prefs, cipher, Dispatchers.Unconfined)
    private val key = "not-a-known-format-0123456789"

    private fun raw() = prefs.current.asMap().values.joinToString()

    @Test
    fun roundTripsAndStoresOnlyCiphertext() = runTest {
        assertThat(store.read(SecretName.GEMINI_API_KEY)).isEqualTo(SecretState.None)
        assertThat(store.write(SecretName.GEMINI_API_KEY, Secret(key))).isTrue()
        assertThat((store.read(SecretName.GEMINI_API_KEY) as SecretState.Saved).secret.reveal()).isEqualTo(key)
        assertThat(raw()).doesNotContain(key)
        assertThat(String(java.util.Base64.getDecoder().decode(raw()), Charsets.ISO_8859_1)).doesNotContain(key)
        store.delete(SecretName.GEMINI_API_KEY)
        assertThat(store.read(SecretName.GEMINI_API_KEY)).isEqualTo(SecretState.None)
        assertThat(prefs.current.asMap()).isEmpty()
    }

    @Test
    fun aLostKeystoreKeyOrDamagedFileAsksAgainInsteadOfCrashing() = runTest {
        store.write(SecretName.GEMINI_API_KEY, Secret(key))
        cipher.loseKey()
        assertThat(store.read(SecretName.GEMINI_API_KEY)).isEqualTo(SecretState.Unreadable)
        prefs.updateData { p -> p.toMutablePreferences().apply { this[androidx.datastore.preferences.core.stringPreferencesKey("gemini_api_key")] = "%%%" } }
        assertThat(store.read(SecretName.GEMINI_API_KEY)).isEqualTo(SecretState.Unreadable)
    }

    @Test
    fun whenTheKeystoreRefusesNothingIsStored() = runTest {
        cipher.refuse = true
        assertThat(store.write(SecretName.GEMINI_API_KEY, Secret(key))).isFalse()
        assertThat(prefs.current.asMap()).isEmpty()
    }

    @Test
    fun aValueCannotBeMovedToAnotherName() = runTest {
        store.write(SecretName.SELF_TEST, Secret(key))
        val sealed = prefs.current[androidx.datastore.preferences.core.stringPreferencesKey("self_test")]!!
        prefs.updateData { p -> p.toMutablePreferences().apply { this[androidx.datastore.preferences.core.stringPreferencesKey("gemini_api_key")] = sealed } }
        assertThat(store.read(SecretName.GEMINI_API_KEY)).isEqualTo(SecretState.Unreadable)
    }

    /** ROADMAP M07 AC: the key never appears in logs or crash files, whatever its format. */
    @Test
    fun theKeyIsRedactedEverywhereOnceItPassedThrough() = runTest {
        val other = "another-unknown-format-98765"
        store.write(SecretName.SELF_TEST, Secret(other))
        assertThat(Redactor().redact("failed with $other!")).isEqualTo("failed with ${Redactor.SECRET}!")
        assertThat(Secret(other).toString()).doesNotContain(other)
        assertThat("${SecretState.Saved(Secret(other))}").doesNotContain(other)
        assertThat(Secret(other).hint).isEqualTo("8765")
        assertThat(Secret("short").hint).isEmpty()
    }
}
