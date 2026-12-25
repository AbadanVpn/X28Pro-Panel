package com.abadanvpn.x28manager

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the modem panel password encrypted with a key that never leaves
 * the Android Keystore. The password is only ever sent to the modem itself
 * (as a salted SHA-256 hash, the way the panel login works).
 *
 * All key/ciphertext operations run under one process-wide lock: two
 * SecureStore instances (or threads) must never generate/recreate the
 * key concurrently, or one could store ciphertext under a key the other
 * just replaced. If the key itself becomes invalid (keystore
 * corruption, OEM invalidation), the alias is deleted and recreated so
 * future saves work again; the old ciphertext is unrecoverable and is
 * cleared instead of failing every load forever.
 */
class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("x28manager", Context.MODE_PRIVATE)

    var ip: String
        get() = prefs.getString("ip", "192.168.70.1") ?: "192.168.70.1"
        set(value) = prefs.edit().putString("ip", value).apply()

    var username: String
        get() = prefs.getString("username", "admin") ?: "admin"
        set(value) = prefs.edit().putString("username", value).apply()

    var english: Boolean
        get() = prefs.getBoolean("english", false)
        set(value) = prefs.edit().putBoolean("english", value).apply()

    var rememberPassword: Boolean
        get() = prefs.getBoolean("remember", false)
        set(value) = prefs.edit().putBoolean("remember", value).apply()

    /** Returns false when encryption or the prefs write failed. */
    fun savePassword(password: String): Boolean = synchronized(KEY_LOCK) {
        try {
            encryptAndStore(password)
        } catch (e: Exception) {
            if (!isInvalidKeyFailure(e)) {
                prefs.edit().remove("password").apply()
                return@synchronized false
            }
            // Invalid key: delete the alias, recreate it and retry
            // once so remembering the password works again instead of
            // failing on every save from now on.
            try {
                recreateKey()
                encryptAndStore(password)
            } catch (retryFailure: Exception) {
                prefs.edit().remove("password").apply()
                false
            }
        }
    }

    private fun encryptAndStore(password: String): Boolean {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val encrypted = Base64.encodeToString(
            cipher.doFinal(password.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP
        )
        return prefs.edit().putString("password", "$iv:$encrypted").commit()
    }

    fun loadPassword(): String = synchronized(KEY_LOCK) {
        val stored = prefs.getString("password", null)
            ?: return@synchronized ""
        val (ivPart, dataPart) = parseStoredPassword(stored)
            ?: return@synchronized ""
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(ivPart, Base64.NO_WRAP))
            )
            String(
                cipher.doFinal(Base64.decode(dataPart, Base64.NO_WRAP)),
                Charsets.UTF_8
            )
        } catch (e: Exception) {
            when {
                isInvalidKeyFailure(e) -> {
                    // The key is gone/invalid: the stored ciphertext can
                    // never be decrypted. Recreate the key so the next
                    // save works, and clear the dead ciphertext.
                    try {
                        recreateKey()
                    } catch (ignored: Exception) {
                        // Next save retries recovery; load stays "".
                    }
                    prefs.edit().remove("password").apply()
                }
                e is AEADBadTagException -> {
                    // Ciphertext does not match the current key (key was
                    // replaced, or data corrupted): unrecoverable, so
                    // clear it instead of failing every load. The key
                    // itself may be fine and is left alone.
                    prefs.edit().remove("password").apply()
                }
            }
            ""
        }
    }

    fun clearPassword(): Boolean =
        prefs.edit().remove("password").commit()

    /** Caller must hold [KEY_LOCK]. */
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        return generateKey()
    }

    /** Caller must hold [KEY_LOCK]. Deletes the alias, then recreates it. */
    private fun recreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(ALIAS)) {
            keyStore.deleteEntry(ALIAS)
        }
        return generateKey()
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ALIAS = "x28manager_password_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        /** Process-wide: key generation/recovery is never concurrent. */
        private val KEY_LOCK = Any()

        /**
         * True when [e] (or a cause) says the keystore key itself is
         * invalid/unrecoverable, as opposed to bad data. Android wraps
         * keystore failures, so the whole cause chain is checked.
         */
        internal fun isInvalidKeyFailure(e: Throwable): Boolean {
            var current: Throwable? = e
            while (current != null) {
                if (current is InvalidKeyException ||
                    current is UnrecoverableKeyException ||
                    current is KeyStoreException
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }

        /** Split a stored "iv:ciphertext" value; null when malformed. */
        internal fun parseStoredPassword(stored: String): Pair<String, String>? {
            val parts = stored.split(":", limit = 2)
            if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                return null
            }
            return parts[0] to parts[1]
        }
    }
}
