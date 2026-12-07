package com.ziyaulhuk.alexa.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists the refresh token, access token and website cookies encrypted with an
 * AES-256-GCM key that never leaves Android Keystore.
 *
 * The account password is never handled by the app: it is typed into Amazon's
 * own page inside the login WebView.
 */
class SecureSessionStore(
    context: Context,
    private val keyName: String = KEY_SESSION,
) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(session: AlexaSession): Boolean = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(session.toJson().toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + ciphertext
        prefs.edit()
            .putString(keyName, Base64.getEncoder().encodeToString(packed))
            .commit()
        true
    }.getOrDefault(false)

    fun load(): AlexaSession? = runCatching {
        val packedText = prefs.getString(keyName, null) ?: return null
        val packed = Base64.getDecoder().decode(packedText)
        if (packed.size <= IV_SIZE) return null
        val iv = packed.copyOfRange(0, IV_SIZE)
        val ciphertext = packed.copyOfRange(IV_SIZE, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        val plaintext = cipher.doFinal(ciphertext)
        AlexaSession.fromJson(String(plaintext, Charsets.UTF_8))
    }.getOrNull()

    fun clear() {
        prefs.edit().remove(keyName).commit()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "alexa_home_poc_session_v1"
        const val PREFS_NAME = "alexa_home_poc_secure"
        const val KEY_SESSION = "session_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
