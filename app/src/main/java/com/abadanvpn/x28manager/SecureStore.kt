package com.abadanvpn.x28manager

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
 * Stores the modem panel password encrypted with a key that never leaves
 * the Android Keystore. The password is only ever sent to the modem itself
 * (as a salted SHA-256 hash, the way the panel login works).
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
    fun savePassword(password: String): Boolean {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val encrypted = Base64.encodeToString(
                cipher.doFinal(password.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP
            )
            prefs.edit().putString("password", "$iv:$encrypted").commit()
        } catch (e: Exception) {
            prefs.edit().remove("password").apply()
            false
        }
    }

    fun loadPassword(): String {
        val stored = prefs.getString("password", null) ?: return ""
        return try {
            val (ivPart, dataPart) = stored.split(":", limit = 2)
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
            ""
        }
    }

    fun clearPassword(): Boolean =
        prefs.edit().remove("password").commit()

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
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
    }
}
