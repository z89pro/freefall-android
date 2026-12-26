package dev.freefall.android.direct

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
 * Storage interface for per-provider API keys.
 * Implementations must NEVER log keys or include raw keys in exception messages.
 */
interface ApiKeyStore {
    fun saveKey(provider: DirectProvider, apiKey: String)
    fun getKey(provider: DirectProvider): String?
    fun deleteKey(provider: DirectProvider)
    fun hasKey(provider: DirectProvider): Boolean = !getKey(provider).isNullOrBlank()
    fun configuredProviders(): Set<DirectProvider> =
        DirectProvider.entries.filter { hasKey(it) }.toSet()
}

/** Pure-JVM in-memory [ApiKeyStore] for tests and offline previews. */
class InMemoryApiKeyStore(
    initial: Map<DirectProvider, String> = emptyMap(),
) : ApiKeyStore {
    private val keys = mutableMapOf<DirectProvider, String>()

    init {
        initial.forEach { (provider, key) -> saveKey(provider, key) }
    }

    override fun saveKey(provider: DirectProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            keys.remove(provider)
        } else {
            keys[provider] = trimmed
        }
    }

    override fun getKey(provider: DirectProvider): String? = keys[provider]

    override fun deleteKey(provider: DirectProvider) {
        keys.remove(provider)
    }
}

/**
 * Hardware-backed AES/GCM key store using Android Keystore + private SharedPreferences.
 * Only ciphertext and random IVs are written to disk; plaintext keys are never persisted or logged.
 */
class AndroidKeystoreApiKeyStore(context: Context) : ApiKeyStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveKey(provider: DirectProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            deleteKey(provider)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(prefKey(provider), encoded).apply()
    }

    override fun getKey(provider: DirectProvider): String? {
        val stored = prefs.getString(prefKey(provider), null) ?: return null
        val parts = stored.split(':', limit = 2)
        if (parts.size != 2) {
            deleteKey(provider)
            return null
        }
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            deleteKey(provider)
            null
        }
    }

    override fun deleteKey(provider: DirectProvider) {
        prefs.edit().remove(prefKey(provider)).apply()
    }

    private fun prefKey(provider: DirectProvider): String = "api_key_${provider.name.lowercase()}"

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "freefall_direct_api_master_key_v1"
        private const val PREFS_NAME = "freefall_direct_api_keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
