package dev.freefall.android.direct

import dev.freefall.android.core.RecipientDisclosure

/** Connection strategy for the Android Freefall app. */
enum class ConnectionMode(val label: String) {
    HOST_BRAIN("Host Brain"),
    DIRECT_API("Direct API"),
}

/** Health probe status for a model returned by a provider's `/models` endpoint. */
enum class ModelHealthStatus {
    ACTIVE,
    INACTIVE,
    UNKNOWN,
}

/** One model entry returned by [DirectProviderClient.fetchModels] / [DirectProviderClient.probeModel]. */
data class FetchedModel(
    val id: String,
    val displayName: String,
    val status: ModelHealthStatus = ModelHealthStatus.UNKNOWN,
    val pingMs: Long? = null,
    val isLatestPreferred: Boolean = false,
    val isFastest: Boolean = false,
    val errorNote: String? = null,
    val contextHint: String? = null,
)

/** Result of listing and optionally probing models for a provider. */
data class ModelCatalogResult(
    val ok: Boolean,
    val models: List<FetchedModel>,
    val bestModelId: String?,
    val message: String,
    val fetchLatencyMs: Long,
    val activeCount: Int,
    val inactiveCount: Int,
)

/** Supported direct HTTPS cloud providers and local loopback OpenAI-compatible servers (no vendor SDKs). */
enum class DirectProvider(
    val displayName: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val defaultBaseUrl: String,
    val defaultHost: String,
    val keyHeaderName: String,
    val keyPortalHint: String,
    val supportsImages: Boolean = true,
    val requiresApiKey: Boolean = true,
    val isLocal: Boolean = false,
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultModel = "gemini-2.5-flash",
        presetModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultHost = "generativelanguage.googleapis.com",
        keyHeaderName = "x-goog-api-key",
        keyPortalHint = "aistudio.google.com/app/api-keys",
    ),
    OPENAI(
        displayName = "OpenAI",
        defaultModel = "gpt-4.1-mini",
        presetModels = listOf("gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini"),
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultHost = "api.openai.com",
        keyHeaderName = "Authorization",
        keyPortalHint = "platform.openai.com/api-keys",
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        defaultModel = "claude-sonnet-4-20250514",
        presetModels = listOf("claude-sonnet-4-20250514", "claude-3-5-haiku-20241022"),
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultHost = "api.anthropic.com",
        keyHeaderName = "x-api-key",
        keyPortalHint = "console.anthropic.com/settings/keys",
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        defaultModel = "google/gemini-2.5-flash",
        presetModels = listOf("google/gemini-2.5-flash", "openai/gpt-4.1-mini", "anthropic/claude-sonnet-4"),
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultHost = "openrouter.ai",
        keyHeaderName = "Authorization",
        keyPortalHint = "openrouter.ai/keys",
    ),
    CUSTOM_OPENAI(
        displayName = "Custom OpenAI-compatible",
        defaultModel = "gpt-4.1-mini",
        presetModels = listOf("gpt-4.1-mini", "llama-3.3-70b-versatile"),
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultHost = "api.openai.com",
        keyHeaderName = "Authorization",
        keyPortalHint = "Your provider's HTTPS /v1 endpoint",
    ),
    LOCAL_OLLAMA(
        displayName = "Local Ollama",
        defaultModel = "qwen3:0.6b",
        presetModels = listOf("qwen3:0.6b", "gemma3:270m", "qwen2.5:0.5b", "lfm2:350m", "gemma3:1b", "qwen3:1.7b", "gemma4:e2b"),
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
        defaultHost = "127.0.0.1",
        keyHeaderName = "Authorization",
        keyPortalHint = "On-device Ollama server (no API key needed)",
        supportsImages = true,
        requiresApiKey = false,
        isLocal = true,
    ),
    LOCAL_LLAMACPP(
        displayName = "Local llama.cpp / PocketPal",
        defaultModel = "qwen3:0.6b",
        presetModels = listOf("qwen3:0.6b", "gemma3:270m", "qwen2.5:0.5b", "lfm2:350m", "gemma3:1b", "qwen3:1.7b", "gemma4:e2b"),
        defaultBaseUrl = "http://127.0.0.1:8080/v1",
        defaultHost = "127.0.0.1",
        keyHeaderName = "Authorization",
        keyPortalHint = "On-device llama.cpp / PocketPal server (no API key needed)",
        supportsImages = true,
        requiresApiKey = false,
        isLocal = true,
    ),
}

/** Provider/model/base-URL selection without the secret API key. */
data class DirectApiConfig(
    val provider: DirectProvider = DirectProvider.GEMINI,
    val model: String = provider.defaultModel,
    val customBaseUrl: String = "",
    val customProviderId: String = "",
    val customProviderName: String = "",
) {
    fun resolvedBaseUrl(): String {
        val usesCustom = (provider == DirectProvider.CUSTOM_OPENAI || provider.isLocal) && customBaseUrl.isNotBlank()
        val raw = if (usesCustom) customBaseUrl.trim() else provider.defaultBaseUrl
        return raw.trimEnd('/')
    }

    fun resolvedModel(): String = model.trim().ifEmpty { provider.defaultModel }

    fun endpointHost(): String =
        RecipientDisclosure.extractHost(resolvedBaseUrl()).ifEmpty { provider.defaultHost }

    /** User-visible label honoring custom provider names. */
    fun displayLabel(): String =
        if (provider == DirectProvider.CUSTOM_OPENAI && customProviderName.isNotBlank()) {
            customProviderName.trim()
        } else {
            provider.displayName
        }

    /** Human-readable recipient string shown in [dev.freefall.android.ui.ConsentDisclosureDialog]. */
    fun disclosureRecipient(): String {
        val host = endpointHost()
        val label = displayLabel()
        return if (provider.isLocal && RecipientDisclosure.isLoopback(host)) {
            "$label on this device ($host)"
        } else {
            "$label ($host)"
        }
    }
}

/** Result of testing an API key or local endpoint. */
data class KeyTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val model: String,
)

/** Result of one standalone on-device Direct API turn. */
data class DirectTurnResult(
    val replyText: String,
    val rawModelText: String,
    val proposedCommands: List<String>,
    val latencyMs: Long,
    val provider: DirectProvider,
    val model: String,
    val error: String? = null,
)
