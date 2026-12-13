package org.andypandy.relay

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ciphertext and IV, base64. Only these are stored, never the password itself. */
data class Sealed(val cipherText: String, val iv: String)

/** AES-GCM with a non-exportable key in the Android Keystore. */
object Secrets {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "relay_smtp_password"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    fun seal(plain: String): Sealed {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return Sealed(encoder.encodeToString(bytes), encoder.encodeToString(cipher.iv))
    }

    fun open(sealed: Sealed): String {
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORM)
        val spec = GCMParameterSpec(128, decoder.decode(sealed.iv))
        cipher.init(Cipher.DECRYPT_MODE, key(), spec)
        val bytes = cipher.doFinal(decoder.decode(sealed.cipherText))
        return String(bytes, Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE)
        store.load(null)
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(spec)
        return generator.generateKey()
    }
}
