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

private const val SECRET_TRANSFORMATION = "AES/GCM/NoPadding"
private const val SECRET_IV_SIZE = 12
private const val SECRET_TAG_BITS = 128

/**
 * Encrypts [plaintext] using provider-generated GCM IVs.
 *
 * Android KeyStore keys use randomized encryption by default and reject
 * caller-supplied IVs in ENCRYPT_MODE with InvalidAlgorithmParameterException.
 */
internal fun encryptSecretPayload(plaintext: String, key: SecretKey): ByteArray? {
    val cipher = Cipher.getInstance(SECRET_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    if (iv == null || iv.size != SECRET_IV_SIZE) return null
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    return iv + ciphertext
}

internal fun decryptSecretPayload(packed: ByteArray, key: SecretKey): String? {
    if (packed.size <= SECRET_IV_SIZE) return null
    val cipher = Cipher.getInstance(SECRET_TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(SECRET_TAG_BITS, packed, 0, SECRET_IV_SIZE))
    return String(cipher.doFinal(packed, SECRET_IV_SIZE, packed.size - SECRET_IV_SIZE), Charsets.UTF_8)
}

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
            decryptSecretPayload(packed, secretKey())
        }.getOrNull()
    }

    fun write(key: String, value: String?): Boolean {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(key).apply()
            return true
        }
        val encrypted = runCatching {
            val packed = encryptSecretPayload(value, secretKey()) ?: return false
            PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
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
    }
}
