package dev.freefall.android.direct

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Saved named Custom OpenAI-compatible provider profile (API key stored separately in [ApiKeyStore]
 * under [ApiKeyStore.customKeySlot]).
 */
@Serializable
data class CustomProviderProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val selectedModel: String = "",
)

/** Storage abstraction for user-defined OpenAI-compatible provider profiles. */
interface CustomProviderStore {
    fun listProfiles(): List<CustomProviderProfile>
    fun getProfile(id: String): CustomProviderProfile?
    fun saveProfile(profile: CustomProviderProfile)
    fun deleteProfile(id: String)
}

/** In-memory [CustomProviderStore] for tests and previews. */
class InMemoryCustomProviderStore(
    initial: List<CustomProviderProfile> = emptyList(),
) : CustomProviderStore {
    private val profiles = linkedMapOf<String, CustomProviderProfile>()

    init {
        initial.forEach { saveProfile(it) }
    }

    override fun listProfiles(): List<CustomProviderProfile> = profiles.values.toList()

    override fun getProfile(id: String): CustomProviderProfile? = profiles[id]

    override fun saveProfile(profile: CustomProviderProfile) {
        val cleanId = profile.id.trim()
        if (cleanId.isEmpty()) return
        profiles[cleanId] = profile.copy(
            id = cleanId,
            name = profile.name.trim(),
            baseUrl = profile.baseUrl.trim().trimEnd('/'),
            selectedModel = profile.selectedModel.trim(),
        )
    }

    override fun deleteProfile(id: String) {
        profiles.remove(id.trim())
    }
}

/** JSON serialization helpers for persisting [CustomProviderProfile] lists in SharedPreferences. */
object CustomProviderJson {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encodeProfiles(profiles: List<CustomProviderProfile>): String =
        json.encodeToString(profiles)

    fun decodeProfiles(raw: String?): List<CustomProviderProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<CustomProviderProfile>>(raw)
                .filter { it.id.isNotBlank() && it.name.isNotBlank() && it.baseUrl.isNotBlank() }
        }.getOrDefault(emptyList())
    }
}
