package com.example.xraylite.config

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the node config encrypted with a key that never leaves the Android Keystore. */
object SecureStore {
    private const val ALIAS = "xraylite_config"
    private const val KEY = "outbound_encrypted"
    private const val OLD_PLAINTEXT_KEY = "outbound"
    private const val IV_BYTES = 12

    fun save(context: Context, text: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(text.toByteArray())
        SettingsFile.update(context) {
            put(KEY, Base64.encodeToString(data, Base64.NO_WRAP))
            remove(OLD_PLAINTEXT_KEY)
        }
    }

    /** Encrypts a config saved in plaintext by an earlier version. UI process only. */
    fun migrate(context: Context) {
        val old = SettingsFile.read(context).optString(OLD_PLAINTEXT_KEY)
        if (old.isNotEmpty()) save(context, old)
    }

    fun load(context: Context): String {
        val settings = SettingsFile.read(context)
        val plaintext = settings.optString(OLD_PLAINTEXT_KEY)
        if (plaintext.isNotEmpty()) return plaintext
        val stored = settings.optString(KEY).ifEmpty { return "" }
        return runCatching {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_BYTES))
            String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES))
        }.getOrDefault("")
    }

    @Synchronized
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }
}
