package org.kumadroid.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts session credentials with an Android Keystore AES-GCM key before
 * persisting them. Values written by older versions without the `enc1:` prefix
 * are returned as-is and transparently re-encrypted on read when possible; if
 * encryption fails, the legacy plaintext is left untouched so credentials are
 * not lost.
 */
internal class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("kuma_session", Context.MODE_PRIVATE)

    fun read(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        if (!stored.startsWith(PREFIX)) {
            // Best-effort migration of legacy plaintext values. The plaintext is
            // still returned if encryption fails, so credentials are not lost.
            write(key, stored)
            return stored
        }
        return runCatching {
            val packed = Base64.decode(stored.substring(PREFIX.length), Base64.NO_WRAP)
            if (packed.size <= IV_SIZE) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, packed, 0, IV_SIZE))
            String(cipher.doFinal(packed, IV_SIZE, packed.size - IV_SIZE), Charsets.UTF_8)
        }.getOrNull()
    }

    fun write(key: String, value: String?): Boolean {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(key).apply()
            return true
        }
        val encrypted = runCatching {
            val iv = ByteArray(IV_SIZE).also { java.security.SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
        }.getOrNull() ?: return false
        prefs.edit().putString(key, encrypted).apply()
        return true
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFIX = "enc1:"
        const val KEY_ALIAS = "kumadroid_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
