package dev.freefall.android.direct

import dev.freefall.android.core.RecipientDisclosure
import dev.freefall.android.protocol.Mode
import kotlinx.coroutines.Dispatchers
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

    companion object {
        const val ANTHROPIC_VERSION: String = "2023-06-01"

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
            appendLine("CMD: tap <x> <y> | CMD: press #<n> | CMD: type \"<text>\" | CMD: scroll <dx> <dy> | CMD: back | CMD: home | CMD: highlight <label> | CMD: clear")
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
