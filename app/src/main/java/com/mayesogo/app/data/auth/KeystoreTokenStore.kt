package com.mayesogo.app.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.Gson
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stores the session in SharedPreferences, encrypted with an AES-256-GCM key
 * that never leaves the Android Keystore.
 *
 * androidx.security:security-crypto is deprecated, so this is a small wrapper
 * over the platform APIs instead. The stored value is `base64(iv).base64(ct)`;
 * the GCM tag is part of the ciphertext.
 */
class KeystoreTokenStore(
    context: Context,
    private val gson: Gson = Gson(),
) : TokenStore {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val _session = MutableStateFlow<StoredSession?>(null)
    override val session: StateFlow<StoredSession?> = _session.asStateFlow()

    init {
        _session.value = readStoredSession()
    }

    @Synchronized
    override fun saveSession(session: StoredSession) {
        val payload = encrypt(gson.toJson(session))
        preferences.edit().putString(KEY_SESSION, payload).commit()
        _session.value = session
    }

    @Synchronized
    override fun clear() {
        preferences.edit().remove(KEY_SESSION).commit()
        _session.value = null
    }

    private fun readStoredSession(): StoredSession? {
        val payload = preferences.getString(KEY_SESSION, null) ?: return null
        val decrypted = runCatching { decrypt(payload) }.getOrNull()
        val session = decrypted?.let {
            runCatching { gson.fromJson(it, StoredSession::class.java) }.getOrNull()
        }
        if (session == null || session.access.isBlank() || session.refresh.isBlank()) {
            preferences.edit().remove(KEY_SESSION).commit()
            return null
        }
        return session
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return "${Base64.encodeToString(iv, Base64.NO_WRAP)}." +
            Base64.encodeToString(cipherText, Base64.NO_WRAP)
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split('.', limit = 2)
        require(parts.size == 2) { "Malformed encrypted session." }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)
            ?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "mayesogo_auth"
        const val KEY_SESSION = "session"
        const val KEY_ALIAS = "mayesogo_token_key"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
