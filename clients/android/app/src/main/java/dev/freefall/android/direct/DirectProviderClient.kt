package dev.freefall.android.direct

import dev.freefall.android.core.RecipientDisclosure
import dev.freefall.android.protocol.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Thin raw-HTTPS client for Gemini, OpenAI, Anthropic, OpenRouter, and OpenAI-compatible APIs.
 *
 * Security invariants:
 * - Zero vendor SDKs.
 * - API keys are transmitted ONLY in provider-specific auth headers (`x-goog-api-key`,
 *   `Authorization: Bearer`, or `x-api-key`), never in URL query strings.
 * - Refuses non-loopback `http://` endpoints whenever sending an API key.
 * - Sanitizes every error message so keys cannot leak into logs or UI.
 */
class DirectProviderClient(
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /** Sends a minimal check request and returns safe status + latency without leaking [apiKey]. */
    suspend fun testKey(config: DirectApiConfig, apiKey: String = ""): KeyTestResult =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            val model = config.resolvedModel()
            if (config.provider.requiresApiKey && cleanKey.isEmpty()) {
                return@withContext KeyTestResult(false, 0L, "Enter an API key first.", model)
            }
            val baseUrl = config.resolvedBaseUrl()
            validateEndpointUrl(baseUrl, requiresApiKey = config.provider.requiresApiKey)?.let { err ->
                return@withContext KeyTestResult(false, 0L, err, model)
            }

            val startNs = System.nanoTime()
            try {
                val request = buildTurnRequest(
                    config = config,
                    apiKey = cleanKey,
                    systemPrompt = "Reply with only OK.",
                    userText = "Ping",
                    jpegFrame = null,
                    maxOutputTokens = 12,
                )
                okHttpClient.newCall(request).execute().use { resp ->
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val safeMsg = extractSafeErrorMessage(resp.code, body, cleanKey)
                        return@withContext KeyTestResult(false, elapsedMs, safeMsg, model)
                    }
                    KeyTestResult(
                        ok = true,
                        latencyMs = elapsedMs,
                        message = "Connected to ${config.provider.displayName} ($model) in ${elapsedMs} ms.",
                        model = model,
                    )
                }
            } catch (e: Exception) {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val safeMsg = sanitizeError(e.message ?: e.javaClass.simpleName, cleanKey)
                KeyTestResult(false, elapsedMs, "Connection failed: $safeMsg", model)
            }
        }

    /** Executes one standalone turn against the configured cloud or local loopback endpoint. */
    suspend fun sendTurn(
        config: DirectApiConfig,
        apiKey: String = "",
        userText: String,
        jpegFrame: ByteArray? = null,
        axSummary: String? = null,
        mode: Mode = Mode.DRY_RUN,
        lowRamMode: Boolean = false,
    ): DirectTurnResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val model = config.resolvedModel()
        if (config.provider.requiresApiKey && cleanKey.isEmpty()) {
            return@withContext DirectTurnResult(
                replyText = "",
                rawModelText = "",
                proposedCommands = emptyList(),
                latencyMs = 0L,
                provider = config.provider,
                model = model,
                error = "No API key configured for ${config.provider.displayName}.",
            )
        }
        val baseUrl = config.resolvedBaseUrl()
        validateEndpointUrl(baseUrl, requiresApiKey = config.provider.requiresApiKey)?.let { err ->
            return@withContext DirectTurnResult(
                replyText = "",
                rawModelText = "",
                proposedCommands = emptyList(),
                latencyMs = 0L,
                provider = config.provider,
                model = model,
                error = err,
            )
        }

        val cappedAx = axSummary?.let { if (lowRamMode) it.take(900) else it.take(2500) }
        val prompt = buildUserPrompt(userText, cappedAx, lowRamMode)
        val systemPrompt = buildSystemPrompt(mode)
        val effectiveFrame = if (lowRamMode) null else jpegFrame?.takeIf { it.isNotEmpty() && config.provider.supportsImages }
        val startNs = System.nanoTime()
        try {
            val request = buildTurnRequest(
                config = config,
                apiKey = cleanKey,
                systemPrompt = systemPrompt,
                userText = prompt,
                jpegFrame = effectiveFrame,
                maxOutputTokens = if (lowRamMode) 256 else 512,
            )
            okHttpClient.newCall(request).execute().use { resp ->
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val safeMsg = extractSafeErrorMessage(resp.code, body, cleanKey)
                    return@withContext DirectTurnResult(
                        replyText = "",
                        rawModelText = "",
                        proposedCommands = emptyList(),
                        latencyMs = elapsedMs,
                        provider = config.provider,
                        model = model,
                        error = safeMsg,
                    )
                }
                val rawText = parseAssistantText(config.provider, body).trim()
                val (reply, commands) = parseReplyAndCommands(rawText)
                DirectTurnResult(
                    replyText = reply,
                    rawModelText = rawText,
                    proposedCommands = commands,
                    latencyMs = elapsedMs,
                    provider = config.provider,
                    model = model,
                )
            }
        } catch (e: Exception) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            val safeMsg = sanitizeError(e.message ?: e.javaClass.simpleName, cleanKey)
            DirectTurnResult(
                replyText = "",
                rawModelText = "",
                proposedCommands = emptyList(),
                latencyMs = elapsedMs,
                provider = config.provider,
                model = model,
                error = "Request failed: $safeMsg",
            )
        }
    }

    internal fun buildTurnRequest(
        config: DirectApiConfig,
        apiKey: String,
        systemPrompt: String,
        userText: String,
        jpegFrame: ByteArray?,
        maxOutputTokens: Int,
    ): Request {
        val baseUrl = config.resolvedBaseUrl()
        val model = config.resolvedModel()
        val imageB64 = jpegFrame?.let { Base64.getEncoder().encodeToString(it) }

        return when (config.provider) {
            DirectProvider.GEMINI -> {
                val encodedModel = URLEncoder.encode(model, "UTF-8").replace("+", "%20")
                val url = "$baseUrl/models/$encodedModel:generateContent"
                val parts = buildJsonArray {
                    add(buildJsonObject { put("text", JsonPrimitive(userText)) })
                    if (imageB64 != null) {
                        add(
                            buildJsonObject {
                                put(
                                    "inline_data",
                                    buildJsonObject {
                                        put("mime_type", JsonPrimitive("image/jpeg"))
                                        put("data", JsonPrimitive(imageB64))
                                    },
                                )
                            },
                        )
                    }
                }
                val payload = buildJsonObject {
                    put(
                        "system_instruction",
                        buildJsonObject {
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(systemPrompt)) }) })
                        },
                    )
                    put(
                        "contents",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put("parts", parts)
                                },
                            )
                        },
                    )
                    put(
                        "generationConfig",
                        buildJsonObject {
                            put("maxOutputTokens", JsonPrimitive(maxOutputTokens))
                            put("temperature", JsonPrimitive(0.2))
                        },
                    )
                }
                Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", apiKey)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
            }

            DirectProvider.ANTHROPIC -> {
                val url = "$baseUrl/messages"
                val contentBlocks = buildJsonArray {
                    if (imageB64 != null) {
                        add(
                            buildJsonObject {
                                put("type", JsonPrimitive("image"))
                                put(
                                    "source",
                                    buildJsonObject {
                                        put("type", JsonPrimitive("base64"))
                                        put("media_type", JsonPrimitive("image/jpeg"))
                                        put("data", JsonPrimitive(imageB64))
                                    },
                                )
                            },
                        )
                    }
                    add(
                        buildJsonObject {
                            put("type", JsonPrimitive("text"))
                            put("text", JsonPrimitive(userText))
                        },
                    )
                }
                val payload = buildJsonObject {
                    put("model", JsonPrimitive(model))
                    put("max_tokens", JsonPrimitive(maxOutputTokens))
                    put("system", JsonPrimitive(systemPrompt))
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put("content", contentBlocks)
                                },
                            )
                        },
                    )
                }
                Request.Builder()
                    .url(url)
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
            }

            DirectProvider.OPENAI,
            DirectProvider.OPENROUTER,
            DirectProvider.CUSTOM_OPENAI,
            DirectProvider.LOCAL_OLLAMA,
            DirectProvider.LOCAL_LLAMACPP,
            -> {
                val url = "$baseUrl/chat/completions"
                val userContent = if (imageB64 != null) {
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", JsonPrimitive("text"))
                                put("text", JsonPrimitive(userText))
                            },
                        )
                        add(
                            buildJsonObject {
                                put("type", JsonPrimitive("image_url"))
                                put(
                                    "image_url",
                                    buildJsonObject {
                                        put("url", JsonPrimitive("data:image/jpeg;base64,$imageB64"))
                                    },
                                )
                            },
                        )
                    }
                } else {
                    JsonPrimitive(userText)
                }
                val payload = buildJsonObject {
                    put("model", JsonPrimitive(model))
                    put("max_tokens", JsonPrimitive(maxOutputTokens))
                    put("temperature", JsonPrimitive(0.2))
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("system"))
                                    put("content", JsonPrimitive(systemPrompt))
                                },
                            )
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put("content", userContent)
                                },
                            )
                        },
                    )
                }
                val builder = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                if (apiKey.isNotEmpty()) {
                    builder.header("Authorization", "Bearer $apiKey")
                }
                if (config.provider == DirectProvider.OPENROUTER) {
                    builder.header("X-Title", "Freefall Android")
                }
                builder.build()
            }
        }
    }

    internal fun parseAssistantText(provider: DirectProvider, responseBody: String): String {
        val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
            ?: return ""
        return when (provider) {
            DirectProvider.GEMINI -> {
                val parts = root["candidates"]?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject
                    ?.get("parts")?.jsonArray
                parts?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
                    ?.joinToString("\n")
                    .orEmpty()
            }
            DirectProvider.ANTHROPIC -> {
                root["content"]?.jsonArray
                    ?.filter { it.jsonObject["type"]?.jsonPrimitive?.content == "text" }
                    ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
                    ?.joinToString("\n")
                    .orEmpty()
            }
            DirectProvider.OPENAI,
            DirectProvider.OPENROUTER,
            DirectProvider.CUSTOM_OPENAI,
            DirectProvider.LOCAL_OLLAMA,
            DirectProvider.LOCAL_LLAMACPP,
            -> {
                val content = root["choices"]?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject
                    ?.get("content")
                when (content) {
                    is JsonPrimitive -> content.content
                    is JsonArray -> content.mapNotNull {
                        (it as? JsonObject)?.get("text")?.jsonPrimitive?.content
                    }.joinToString("\n")
                    else -> ""
                }
            }
        }
    }

    internal fun parseReplyAndCommands(rawText: String): Pair<String, List<String>> {
        if (rawText.isBlank()) return "" to emptyList()
        val replyLines = mutableListOf<String>()
        val commands = mutableListOf<String>()
        for (rawLine in rawText.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("CMD:", ignoreCase = true) -> {
                    val cmd = line.substring(4).trim()
                    if (cmd.isNotEmpty()) commands.add(cmd)
                }
                isStandaloneCommandLine(line) -> commands.add(line)
                else -> replyLines.add(line)
            }
        }
        val reply = replyLines.joinToString("\n").ifBlank {
            if (commands.isNotEmpty()) "Proposed ${commands.size} action(s)." else ""
        }
        return reply to commands
    }

    private fun isStandaloneCommandLine(line: String): Boolean {
        val lower = line.lowercase()
        return when {
            lower == "back" || lower == "home" || lower == "recents" || lower == "app_switch" || lower == "clear" -> true
            Regex("""(?i)^(?:tap|click)\s+\d+(?:\.\d+)?\s+\d+(?:\.\d+)?$""").matches(line) -> true
            Regex("""(?i)^press\s+#\d+$""").matches(line) -> true
            Regex("""(?i)^scroll\s+-?\d+\s+-?\d+$""").matches(line) -> true
            Regex("""(?i)^(?:type|set_text)\s+".*"$""").matches(line) -> true
            Regex("""(?i)^(?:open|launch)\s+.+$""").matches(line) && line.length <= 60 -> true
            Regex("""(?i)^highlight\s+.+$""").matches(line) && line.length <= 80 -> true
            else -> false
        }
    }

    private fun extractSafeErrorMessage(code: Int, body: String, apiKey: String): String {
        val parsed = runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: obj["message"]?.jsonPrimitive?.content
        }.getOrNull()
        val raw = parsed?.takeIf { it.isNotBlank() } ?: when (code) {
            401 -> "Unauthorized — check your API key."
            403 -> "Forbidden — verify key permissions and billing."
            404 -> "Model or endpoint not found."
            429 -> "Rate limited — try again shortly."
            else -> "HTTP $code from provider."
        }
        return "HTTP $code: ${sanitizeError(raw, apiKey)}"
    }

    /**
     * Fetches the available model list from the configured provider endpoint.
     * Enforces HTTPS for non-loopback hosts and never leaks API keys in errors.
     */
    suspend fun fetchModels(config: DirectApiConfig, apiKey: String = ""): ModelCatalogResult =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (config.provider.requiresApiKey && cleanKey.isEmpty()) {
                return@withContext ModelCatalogResult(
                    ok = false,
                    models = emptyList(),
                    bestModelId = null,
                    message = "Enter an API key first.",
                    fetchLatencyMs = 0L,
                    activeCount = 0,
                    inactiveCount = 0,
                )
            }
            val baseUrl = config.resolvedBaseUrl()
            validateEndpointUrl(baseUrl, requiresApiKey = config.provider.requiresApiKey)?.let { err ->
                return@withContext ModelCatalogResult(
                    ok = false,
                    models = emptyList(),
                    bestModelId = null,
                    message = err,
                    fetchLatencyMs = 0L,
                    activeCount = 0,
                    inactiveCount = 0,
                )
            }

            val startNs = System.nanoTime()
            val primaryUrl = "$baseUrl/models"
            try {
                val req = buildModelsRequest(config.provider, primaryUrl, cleanKey)
                val primaryResult = okHttpClient.newCall(req).execute().use { resp ->
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val parsed = parseModelsResponse(config.provider, body)
                        val ranked = rankFetchedModels(config.provider, parsed)
                        val best = ranked.firstOrNull { it.isLatestPreferred }?.id ?: ranked.firstOrNull()?.id
                        return@withContext ModelCatalogResult(
                            ok = true,
                            models = ranked,
                            bestModelId = best,
                            message = "Fetched ${ranked.size} model(s) from ${config.displayLabel()} in ${elapsedMs} ms.",
                            fetchLatencyMs = elapsedMs,
                            activeCount = 0,
                            inactiveCount = 0,
                        )
                    }
                    elapsedMs to extractSafeErrorMessage(resp.code, body, cleanKey)
                }

                // Local Ollama fallback: GET {origin}/api/tags when /v1/models fails/404s.
                if (config.provider == DirectProvider.LOCAL_OLLAMA) {
                    val tagsResult = fetchOllamaTagsFallback(baseUrl, cleanKey, startNs)
                    if (tagsResult != null) return@withContext tagsResult
                }

                ModelCatalogResult(
                    ok = false,
                    models = emptyList(),
                    bestModelId = null,
                    message = primaryResult.second,
                    fetchLatencyMs = primaryResult.first,
                    activeCount = 0,
                    inactiveCount = 0,
                )
            } catch (e: Exception) {
                if (config.provider == DirectProvider.LOCAL_OLLAMA) {
                    val tagsResult = fetchOllamaTagsFallback(baseUrl, cleanKey, startNs)
                    if (tagsResult != null) return@withContext tagsResult
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val safeMsg = sanitizeError(e.message ?: e.javaClass.simpleName, cleanKey)
                ModelCatalogResult(
                    ok = false,
                    models = emptyList(),
                    bestModelId = null,
                    message = "Failed to fetch models: $safeMsg",
                    fetchLatencyMs = elapsedMs,
                    activeCount = 0,
                    inactiveCount = 0,
                )
            }
        }

    /**
     * Runs a minimal fast ping probe against a single [modelId] (~8s timeout, 4 output tokens).
     * Returns [ModelHealthStatus.ACTIVE] with [FetchedModel.pingMs] on 2xx, or [ModelHealthStatus.INACTIVE]
     * with a redacted [FetchedModel.errorNote].
     */
    suspend fun probeModel(
        config: DirectApiConfig,
        apiKey: String = "",
        modelId: String,
    ): FetchedModel = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val cleanModel = modelId.trim()
        val preferred = isPreferredModel(config.provider, cleanModel)
        if (config.provider.requiresApiKey && cleanKey.isEmpty()) {
            return@withContext FetchedModel(
                id = cleanModel,
                displayName = cleanModel,
                status = ModelHealthStatus.INACTIVE,
                isLatestPreferred = preferred,
                errorNote = "Missing API key",
            )
        }
        val baseUrl = config.resolvedBaseUrl()
        validateEndpointUrl(baseUrl, requiresApiKey = config.provider.requiresApiKey)?.let { err ->
            return@withContext FetchedModel(
                id = cleanModel,
                displayName = cleanModel,
                status = ModelHealthStatus.INACTIVE,
                isLatestPreferred = preferred,
                errorNote = err,
            )
        }

        val probeClient = okHttpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        val probeConfig = config.copy(model = cleanModel)
        val startNs = System.nanoTime()
        try {
            val req = buildTurnRequest(
                config = probeConfig,
                apiKey = cleanKey,
                systemPrompt = "Reply OK.",
                userText = "OK",
                jpegFrame = null,
                maxOutputTokens = 4,
            )
            probeClient.newCall(req).execute().use { resp ->
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    FetchedModel(
                        id = cleanModel,
                        displayName = cleanModel,
                        status = ModelHealthStatus.ACTIVE,
                        pingMs = elapsedMs,
                        isLatestPreferred = preferred,
                    )
                } else {
                    FetchedModel(
                        id = cleanModel,
                        displayName = cleanModel,
                        status = ModelHealthStatus.INACTIVE,
                        pingMs = elapsedMs,
                        isLatestPreferred = preferred,
                        errorNote = extractSafeErrorMessage(resp.code, body, cleanKey),
                    )
                }
            }
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            FetchedModel(
                id = cleanModel,
                displayName = cleanModel,
                status = ModelHealthStatus.INACTIVE,
                pingMs = elapsedMs,
                isLatestPreferred = preferred,
                errorNote = sanitizeError(e.message ?: e.javaClass.simpleName, cleanKey),
            )
        }
    }

    /**
     * Fetches the model list, probes the top [maxProbeCount] latest/preferred candidates concurrently
     * (bounded to 4 in-flight probes), flags the fastest ACTIVE model, and keeps unprobed models as UNKNOWN.
     */
    suspend fun fetchAndProbeModels(
        config: DirectApiConfig,
        apiKey: String = "",
        maxProbeCount: Int = 6,
    ): ModelCatalogResult = coroutineScope {
        val fetched = fetchModels(config, apiKey)
        if (!fetched.ok || fetched.models.isEmpty()) return@coroutineScope fetched

        val probeLimit = maxProbeCount.coerceIn(0, 12)
        val candidates = fetched.models.take(probeLimit)
        val semaphore = Semaphore(4)
        val probedById = candidates.map { candidate ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val result = probeModel(config, apiKey, candidate.id)
                    candidate.id to candidate.copy(
                        status = result.status,
                        pingMs = result.pingMs,
                        errorNote = result.errorNote,
                    )
                }
            }
        }.awaitAll().toMap()

        val originalRank = fetched.models.mapIndexed { idx, m -> m.id to idx }.toMap()
        val merged = fetched.models.map { m -> probedById[m.id] ?: m }

        val activeModels = merged.filter { it.status == ModelHealthStatus.ACTIVE }
        val fastestActive = activeModels.minWithOrNull(
            compareBy<FetchedModel> { it.pingMs ?: Long.MAX_VALUE }
                .thenByDescending { it.isLatestPreferred }
                .thenBy { originalRank[it.id] ?: Int.MAX_VALUE },
        )

        val flagged = merged.map { m ->
            if (fastestActive != null && m.id == fastestActive.id) m.copy(isFastest = true) else m
        }

        val sorted = flagged.sortedWith(
            compareBy<FetchedModel> {
                when (it.status) {
                    ModelHealthStatus.ACTIVE -> 0
                    ModelHealthStatus.UNKNOWN -> 1
                    ModelHealthStatus.INACTIVE -> 2
                }
            }
                .thenBy { if (it.status == ModelHealthStatus.ACTIVE) (it.pingMs ?: Long.MAX_VALUE) else 0L }
                .thenBy { originalRank[it.id] ?: Int.MAX_VALUE },
        )

        val inactiveCount = sorted.count { it.status == ModelHealthStatus.INACTIVE }
        val bestModelId = fastestActive?.id
            ?: sorted.firstOrNull { it.isLatestPreferred }?.id
            ?: sorted.firstOrNull()?.id

        val summary = buildString {
            append("${sorted.size} models · ${activeModels.size} active")
            if (inactiveCount > 0) append(" · $inactiveCount inactive")
            if (fastestActive != null) {
                append(" · Fastest: ${fastestActive.id} (${fastestActive.pingMs ?: 0} ms)")
            } else if (bestModelId != null) {
                append(" · Suggested: $bestModelId")
            }
        }

        ModelCatalogResult(
            ok = true,
            models = sorted,
            bestModelId = bestModelId,
            message = summary,
            fetchLatencyMs = fetched.fetchLatencyMs,
            activeCount = activeModels.size,
            inactiveCount = inactiveCount,
        )
    }

    private fun buildModelsRequest(provider: DirectProvider, url: String, apiKey: String): Request {
        val builder = Request.Builder().url(url).get()
        when (provider) {
            DirectProvider.GEMINI -> if (apiKey.isNotEmpty()) builder.header("x-goog-api-key", apiKey)
            DirectProvider.ANTHROPIC -> {
                if (apiKey.isNotEmpty()) builder.header("x-api-key", apiKey)
                builder.header("anthropic-version", ANTHROPIC_VERSION)
            }
            DirectProvider.OPENAI,
            DirectProvider.OPENROUTER,
            DirectProvider.CUSTOM_OPENAI,
            DirectProvider.LOCAL_OLLAMA,
            DirectProvider.LOCAL_LLAMACPP,
            -> {
                if (apiKey.isNotEmpty()) builder.header("Authorization", "Bearer $apiKey")
                if (provider == DirectProvider.OPENROUTER) {
                    builder.header("X-Title", "Freefall Android")
                }
            }
        }
        return builder.build()
    }

    private fun fetchOllamaTagsFallback(baseUrl: String, apiKey: String, startNs: Long): ModelCatalogResult? {
        return try {
            val uri = URI(baseUrl)
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            val tagsUrl = "${uri.scheme}://${uri.host}$portPart/api/tags"
            val reqBuilder = Request.Builder().url(tagsUrl).get()
            if (apiKey.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $apiKey")
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val parsed = parseOllamaTagsResponse(body)
                val ranked = rankFetchedModels(DirectProvider.LOCAL_OLLAMA, parsed)
                val best = ranked.firstOrNull { it.isLatestPreferred }?.id ?: ranked.firstOrNull()?.id
                ModelCatalogResult(
                    ok = true,
                    models = ranked,
                    bestModelId = best,
                    message = "Fetched ${ranked.size} model(s) from Ollama (/api/tags) in ${elapsedMs} ms.",
                    fetchLatencyMs = elapsedMs,
                    activeCount = 0,
                    inactiveCount = 0,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseModelsResponse(provider: DirectProvider, body: String): List<FetchedModel> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        return when (provider) {
            DirectProvider.GEMINI -> {
                val modelsArr = root["models"]?.jsonArray ?: return emptyList()
                modelsArr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }
                    if (methods != null && "generateContent" !in methods) return@mapNotNull null
                    val rawName = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val id = rawName.removePrefix("models/").trim()
                    if (id.isEmpty()) return@mapNotNull null
                    val display = obj["displayName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: id
                    val ctx = obj["inputTokenLimit"]?.jsonPrimitive?.content?.toLongOrNull()?.let { formatContextHint(it) }
                    FetchedModel(
                        id = id,
                        displayName = display,
                        isLatestPreferred = isPreferredModel(provider, id),
                        contextHint = ctx,
                    )
                }.distinctBy { it.id }
            }
            else -> {
                val dataArr = root["data"]?.jsonArray ?: return emptyList()
                dataArr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (id.isEmpty()) return@mapNotNull null
                    val display = obj["display_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                        ?: obj["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                        ?: id
                    val ctx = (obj["context_length"] ?: obj["context_window"])
                        ?.let { (it as? JsonPrimitive)?.content?.toLongOrNull() }
                        ?.let { formatContextHint(it) }
                    FetchedModel(
                        id = id,
                        displayName = display,
                        isLatestPreferred = isPreferredModel(provider, id),
                        contextHint = ctx,
                    )
                }.distinctBy { it.id }
            }
        }
    }

    internal fun parseOllamaTagsResponse(body: String): List<FetchedModel> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["models"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["name"]?.jsonPrimitive?.content?.trim()
                ?: obj["model"]?.jsonPrimitive?.content?.trim()
                ?: return@mapNotNull null
            if (id.isEmpty()) return@mapNotNull null
            FetchedModel(
                id = id,
                displayName = id,
                isLatestPreferred = isPreferredModel(DirectProvider.LOCAL_OLLAMA, id),
            )
        }.distinctBy { it.id }
    }

    private fun rankFetchedModels(provider: DirectProvider, models: List<FetchedModel>): List<FetchedModel> {
        val presetOrder = provider.presetModels.mapIndexed { idx, id -> id.lowercase() to idx }.toMap()
        return models.sortedWith(
            compareBy<FetchedModel> { modelPriorityBucket(provider, it.id) }
                .thenBy { presetOrder[it.id.lowercase()] ?: Int.MAX_VALUE }
                .thenByDescending { versionScore(it.id) }
                .thenBy { it.id.lowercase() },
        )
    }

    private fun modelPriorityBucket(provider: DirectProvider, id: String): Int {
        val lower = id.lowercase()
        val isNonChat = NON_CHAT_TOKENS.any { lower.contains(it) }
        if (isNonChat) return 5
        if (isPreferredModel(provider, id)) return 0
        val isChat = when (provider) {
            DirectProvider.GEMINI -> lower.contains("gemini") && (lower.contains("flash") || lower.contains("pro"))
            DirectProvider.ANTHROPIC -> lower.contains("claude")
            DirectProvider.OPENAI -> lower.startsWith("gpt-") || lower.startsWith("o3") || lower.startsWith("o4")
            else -> lower.contains("flash") || lower.contains("mini") || lower.contains("chat") || lower.contains("instruct") || lower.contains("llama") || lower.contains("qwen") || lower.contains("gemma")
        }
        if (isChat) return 1
        return 3
    }

    private fun isPreferredModel(provider: DirectProvider, id: String): Boolean {
        val lower = id.lowercase()
        if (NON_CHAT_TOKENS.any { lower.contains(it) }) return false
        if (provider.presetModels.any { it.equals(id, ignoreCase = true) }) return true
        return when (provider) {
            DirectProvider.GEMINI ->
                Regex("""gemini-(?:2\.5|2\.0|3)(?:\.\d+)?-(?:flash|pro)(?!.*(?:preview-tts|exp-image))""").containsMatchIn(lower)
            DirectProvider.OPENAI ->
                Regex("""^(?:gpt-4\.1|gpt-4o|gpt-5|o4-mini|o3)""").containsMatchIn(lower) && !lower.contains("audio") && !lower.contains("realtime")
            DirectProvider.ANTHROPIC ->
                Regex("""^claude-(?:sonnet-4|opus-4|3-7-sonnet|3-5-sonnet|3-5-haiku)""").containsMatchIn(lower)
            else ->
                lower.contains("2.5-flash") || lower.contains("gpt-4.1") || lower.contains("claude-sonnet-4") ||
                    lower.contains("gemma3:1b") || lower.contains("qwen3:1.7b") || lower.contains("gemma4:e2b")
        }
    }

    private fun versionScore(id: String): Double {
        val m = Regex("""(\d+)(?:\.(\d+))?""").find(id) ?: return 0.0
        val major = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val minor = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val flashBonus = if (id.contains("flash", ignoreCase = true) || id.contains("mini", ignoreCase = true)) 0.05 else 0.0
        return major + (minor / 10.0) + flashBonus
    }

    private fun formatContextHint(tokens: Long): String = when {
        tokens >= 1_000_000L -> "${tokens / 1_000_000L}M ctx"
        tokens >= 1_000L -> "${tokens / 1_000L}k ctx"
        else -> "$tokens ctx"
    }

    companion object {
        const val ANTHROPIC_VERSION: String = "2023-06-01"

        private val NON_CHAT_TOKENS = listOf(
            "embedding", "embed", "tts", "imagen", "veo", "aqa", "whisper",
            "moderation", "dall-e", "transcribe", "robotics", "babbage", "davinci",
        )

        fun validateEndpointUrl(url: String, requiresApiKey: Boolean = true): String? {
            val trimmed = url.trim()
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return "Invalid endpoint URL."
            }
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = RecipientDisclosure.extractHost(trimmed)
            if (host.isEmpty()) return "Endpoint URL is missing a valid host."
            val isLocalOrEmulator = RecipientDisclosure.isLoopback(host) || host == "10.0.2.2"
            return when (scheme) {
                "https" -> null
                "http" -> {
                    if (isLocalOrEmulator) null
                    else if (requiresApiKey) {
                        "Refusing insecure http:// endpoint for API key. Use https:// for remote hosts."
                    } else {
                        "Refusing insecure http:// endpoint for non-loopback host. Use https:// or 127.0.0.1."
                    }
                }
                else -> "Endpoint URL must use https:// (or http:// on localhost)."
            }
        }

        fun sanitizeError(message: String, apiKey: String): String {
            var clean = message
            if (apiKey.length >= 4) {
                clean = clean.replace(apiKey, "[REDACTED]")
            }
            clean = clean.replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._\-]+"""), "Bearer [REDACTED]")
            clean = clean.replace(Regex("""\b(?:sk-[A-Za-z0-9_\-]{8,}|AIza[0-9A-Za-z_\-]{12,})"""), "[REDACTED]")
            return clean.take(240)
        }

        fun buildSystemPrompt(mode: Mode): String = buildString {
            appendLine("You are Freefall, a helpful Android on-device assistant.")
            appendLine("Active safety mode: ${mode.wireName}.")
            appendLine("Keep answers concise and direct for a phone screen.")
            appendLine("If the user asks you to perform a device action, propose one plain command per line prefixed with `CMD: ` using only:")
            appendLine("CMD: open <app name> | CMD: press #<n> | CMD: type \"<text>\" | CMD: scroll <dx> <dy> | CMD: back | CMD: home | CMD: app_switch | CMD: tap <x> <y> | CMD: highlight <label> | CMD: clear")
            appendLine("Never include secrets, passwords, or multi-line JSON. If no device action is needed, just answer normally.")
        }

        fun buildUserPrompt(userText: String, axSummary: String?, lowRamMode: Boolean = false): String = buildString {
            append(userText.trim())
            if (!axSummary.isNullOrBlank()) {
                val cap = if (lowRamMode) 900 else 2500
                append("\n\nVisible screen elements (password fields filtered out):\n")
                append(axSummary.take(cap))
            }
        }

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
