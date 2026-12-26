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
 * Storage interface for per-provider and per-custom-profile API keys.
 * Implementations must NEVER log keys or include raw keys in exception messages.
 */
interface ApiKeyStore {
    fun saveKeyForId(slotId: String, key: String)
    fun getKeyForId(slotId: String): String?
    fun deleteKeyForId(slotId: String)
    fun hasKeyForId(slotId: String): Boolean = !getKeyForId(slotId).isNullOrBlank()

    fun saveKey(provider: DirectProvider, apiKey: String) = saveKeyForId(provider.name, apiKey)
    fun getKey(provider: DirectProvider): String? = getKeyForId(provider.name)
    fun deleteKey(provider: DirectProvider) = deleteKeyForId(provider.name)
    fun hasKey(provider: DirectProvider): Boolean = hasKeyForId(provider.name)
    fun configuredProviders(): Set<DirectProvider> =
        DirectProvider.entries.filter { hasKey(it) }.toSet()

    companion object {
        /** Canonical key slot for a saved [CustomProviderProfile]. */
        fun customKeySlot(profileId: String): String = "custom:${profileId.trim()}"
    }
}

/** Pure-JVM in-memory [ApiKeyStore] for tests and offline previews. */
class InMemoryApiKeyStore(
    initial: Map<DirectProvider, String> = emptyMap(),
) : ApiKeyStore {
    private val keys = mutableMapOf<String, String>()

    init {
        initial.forEach { (provider, key) -> saveKey(provider, key) }
    }

    override fun saveKeyForId(slotId: String, key: String) {
        val cleanSlot = slotId.trim()
        if (cleanSlot.isEmpty()) return
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            keys.remove(cleanSlot)
        } else {
            keys[cleanSlot] = trimmed
        }
    }

    override fun getKeyForId(slotId: String): String? = keys[slotId.trim()]

    override fun deleteKeyForId(slotId: String) {
        keys.remove(slotId.trim())
    }
}

/**
 * Hardware-backed AES/GCM key store using Android Keystore + private SharedPreferences.
 * Only ciphertext and random IVs are written to disk; plaintext keys are never persisted or logged.
 */
class AndroidKeystoreApiKeyStore(context: Context) : ApiKeyStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveKeyForId(slotId: String, key: String) {
        val cleanSlot = slotId.trim()
        if (cleanSlot.isEmpty()) return
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            deleteKeyForId(cleanSlot)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(prefKey(cleanSlot), encoded).apply()
    }

    override fun getKeyForId(slotId: String): String? {
        val cleanSlot = slotId.trim()
        if (cleanSlot.isEmpty()) return null
        val stored = prefs.getString(prefKey(cleanSlot), null)
            // Seamless read fallback for Round 1/2 entries stored under `api_key_<lowercase provider>`.
            ?: prefs.getString(legacyPrefKey(cleanSlot), null)
            ?: return null
        val parts = stored.split(':', limit = 2)
        if (parts.size != 2) {
            deleteKeyForId(cleanSlot)
            return null
        }
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            deleteKeyForId(cleanSlot)
            null
        }
    }

    override fun deleteKeyForId(slotId: String) {
        val cleanSlot = slotId.trim()
        if (cleanSlot.isEmpty()) return
        prefs.edit()
            .remove(prefKey(cleanSlot))
            .remove(legacyPrefKey(cleanSlot))
            .apply()
    }

    private fun prefKey(slotId: String): String =
        "api_key_slot_${slotId.lowercase().replace(Regex("""[^a-z0-9_:-]"""), "_")}"

    private fun legacyPrefKey(slotId: String): String =
        "api_key_${slotId.lowercase()}"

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
