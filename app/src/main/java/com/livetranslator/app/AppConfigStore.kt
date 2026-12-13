package com.livetranslator.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object AppConfigStore {

    private const val PREFS = "live_translator_config"
    private const val KEY_URL = "worker_url"
    private const val KEY_TOKEN = "encrypted_app_token"
    private const val KEY_ALIAS = "live_translator_app_key"

    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getWorkerUrl(context: Context): String {
        return preferences(context).getString(KEY_URL, "") ?: ""
    }

    fun getToken(context: Context): String {
        val encrypted = preferences(context).getString(KEY_TOKEN, "")
            ?: return ""

        if (encrypted.isEmpty()) return ""

        return try {
            val data = Base64.decode(encrypted, Base64.NO_WRAP)
            val iv = data.copyOfRange(0, 12)
            val ciphertext = data.copyOfRange(12, data.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getSecretKey(),
                GCMParameterSpec(128, iv)
            )

            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    fun save(
        context: Context,
        workerUrl: String,
        token: String
    ) {
        val editor = preferences(context).edit()

        editor.putString(KEY_URL, workerUrl.trim())

        if (token.isNotBlank()) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getSecretKey())

            val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            val combined = cipher.iv + encrypted

            editor.putString(
                KEY_TOKEN,
                Base64.encodeToString(combined, Base64.NO_WRAP)
            )
        }

        editor.apply()
    }

    fun hasToken(context: Context): Boolean {
        return getToken(context).isNotEmpty()
    }

    private fun getSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)

        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()

        generator.init(spec)
        return generator.generateKey()
    }
}
