package com.meatproxy.autoflow.data.security

import android.content.Context
import android.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Encrypts/decrypts secret variable payloads outside plaintext SQLite tables.
 */
interface SecretsVault {
    fun encrypt(vaultKey: String, plaintext: String): String
    fun decrypt(vaultKey: String, ciphertext: String): String
}

/**
 * Android Keystore + Tink AES256-GCM backed vault.
 */
class TinkSecretsVault(context: Context) : SecretsVault {

    private val aead: Aead by lazy {
        AeadConfig.register()
        val keysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(context.applicationContext, KEYSET_NAME, PREF_FILE_NAME)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(vaultKey: String, plaintext: String): String {
        val ct = aead.encrypt(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            vaultKey.toByteArray(StandardCharsets.UTF_8)
        )
        return Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    override fun decrypt(vaultKey: String, ciphertext: String): String {
        val raw = Base64.decode(ciphertext, Base64.NO_WRAP)
        val pt = aead.decrypt(raw, vaultKey.toByteArray(StandardCharsets.UTF_8))
        return String(pt, StandardCharsets.UTF_8)
    }

    companion object {
        private const val KEYSET_NAME = "autoflow_secrets_keyset"
        private const val PREF_FILE_NAME = "autoflow_secrets_prefs"
        private const val MASTER_KEY_URI = "android-keystore://autoflow_master_key"
    }
}

/** Deterministic vault implementation for JVM/Robolectric unit tests. */
class InMemorySecretsVault : SecretsVault {
    private val map = ConcurrentHashMap<String, String>()

    override fun encrypt(vaultKey: String, plaintext: String): String {
        val token = "enc_${vaultKey}_${plaintext.hashCode()}"
        map[token] = plaintext
        return token
    }

    override fun decrypt(vaultKey: String, ciphertext: String): String =
        map[ciphertext] ?: error("Missing secret for key=$vaultKey")
}
