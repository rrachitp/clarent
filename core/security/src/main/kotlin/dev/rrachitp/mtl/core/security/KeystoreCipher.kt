package dev.rrachitp.mtl.core.security

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore
import java.security.GeneralSecurityException

/**
 * Tink's AES-256-GCM on a key made inside Android Keystore (hardware-backed where the phone has it); the key itself is
 * never readable, not even by this app. ADR 0011: Tink deprecated its older AndroidKeysetManager.
 */
class KeystoreCipher(
    private val alias: String = "mtl_secrets_v1",
) : SecretCipher {
    private val lock = Any()

    override fun encrypt(
        plain: ByteArray,
        context: ByteArray,
    ): ByteArray = guarded {
        if (!AndroidKeystore.hasKey(alias)) AndroidKeystore.generateNewAes256GcmKey(alias)
        aead().encrypt(plain, context)
    }

    override fun decrypt(
        sealed: ByteArray,
        context: ByteArray,
    ): ByteArray = guarded {
        if (!AndroidKeystore.hasKey(alias)) throw GeneralSecurityException("no key in the Keystore")
        aead().decrypt(sealed, context)
    }

    private fun aead(): Aead = AndroidKeystore.getAead(alias)

    /** Some phones report Keystore trouble as unchecked exceptions (ProviderException, IllegalStateException). */
    private fun <T> guarded(block: () -> T): T = synchronized(lock) {
        try {
            block()
        } catch (e: RuntimeException) {
            throw GeneralSecurityException("Keystore: ${e.javaClass.simpleName}", e)
        }
    }
}
