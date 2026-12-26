package dev.freefall.android.core

import dev.freefall.android.protocol.SessionCreated
import java.net.InetAddress
import java.net.URI

/**
 * Report describing who receives screen frames, text, and audio before consent is granted.
 */
data class DisclosureReport(
    val brainUrl: String,
    val brainHost: String?,
    val recipients: List<String>,
    val newRecipients: List<String>,
    val summary: String,
    val isCleartextRemote: Boolean,
)

/**
 * Names every hosted service and non-loopback brain that receives user data,
 * mirroring `clients/core/src/disclosure.rs`.
 */
object RecipientDisclosure {
    private val OFFLINE_VENDORS: Set<String> = setOf(
        "local", "heuristic", "none", "fake", "off",
        "whisper-local", "parakeet", "canary", "whisper",
    )

    private val SELF_HOSTED: Map<String, String> = mapOf(
        "ollama" to "Ollama",
        "lmstudio" to "LM Studio",
        "vllm" to "vLLM",
        "nemotron" to "Nemotron",
        "openai-compatible" to "OpenAI-compatible",
    )

    fun extractHost(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            uri.host?.trim('[', ']') ?: fallbackHost(trimmed)
        } catch (_: Exception) {
            fallbackHost(trimmed)
        }
    }

    private fun fallbackHost(url: String): String {
        val rest = url.substringAfter("://", url)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        return if (hostPort.startsWith("[")) {
            hostPort.substringAfter('[').substringBefore(']')
        } else {
            hostPort.substringBefore(':')
        }
    }

    fun isLoopback(host: String): Boolean {
        val normalized = host.trim().lowercase()
        if (normalized == "localhost" || normalized == "127.0.0.1" || normalized == "::1") {
            return true
        }
        return try {
            if (normalized.matches(Regex("""\d+\.\d+\.\d+\.\d+"""))) {
                InetAddress.getByName(normalized).isLoopbackAddress
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isCleartextRemote(brainUrl: String): Boolean {
        val trimmed = brainUrl.trim().lowercase()
        if (!trimmed.startsWith("ws://") && !trimmed.startsWith("http://")) return false
        val host = extractHost(brainUrl)
        return host.isNotEmpty() && !isLoopback(host)
    }

    fun brainRecipient(brainUrl: String): String? {
        val host = extractHost(brainUrl)
        return if (host.isNotEmpty() && !isLoopback(host)) {
            "the brain at $host"
        } else {
            null
        }
    }

    fun recipient(spec: String, baseUrlLookup: (String) -> String? = { null }): String? {
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return null
        val colonIdx = trimmed.indexOf(':')
        val vendor = (if (colonIdx >= 0) trimmed.substring(0, colonIdx) else trimmed).trim().lowercase()
        val rest = (if (colonIdx >= 0) trimmed.substring(colonIdx + 1) else "").trim()
        if (vendor in OFFLINE_VENDORS) return null
        if (vendor == "structured") return recipient(rest, baseUrlLookup)
        if ((vendor == "jev" || vendor == "typesafe") && rest.lowercase().startsWith("openrouter:")) {
            return "OpenRouter"
        }
        val selfHostedLabel = SELF_HOSTED[vendor]
        if (selfHostedLabel != null) {
            val base = baseUrlLookup(vendor)?.trim()?.takeIf { it.isNotEmpty() }
            return when {
                base != null && isLoopback(extractHost(base)) -> null
                base != null -> "the $selfHostedLabel server at ${extractHost(base)}"
                vendor != "openai-compatible" -> null
                else -> "the $selfHostedLabel server set in the brain's config"
            }
        }
        val company = vendorCompany(vendor) ?: return vendor
        val routed = modelCompany(rest)
        return if (routed != null && routed != company) {
            "$company ($routed model)"
        } else {
            company
        }
    }

    fun recipients(
        created: SessionCreated,
        brainUrl: String,
        baseUrlLookup: (String) -> String? = { null },
    ): List<String> = recipientsWithJobs(created, brainUrl, baseUrlLookup).map { it.first }

    fun summaryLine(
        created: SessionCreated,
        brainUrl: String,
        baseUrlLookup: (String) -> String? = { null },
    ): String {
        val jobs = recipientsWithJobs(created, brainUrl, baseUrlLookup)
        if (jobs.isEmpty()) {
            return "No hosted services named: screen, text, and audio stay on the local brain."
        }
        val formatted = jobs.joinToString("; ") { (name, roles) -> "$name (${roles.joinToString(", ")})" }
        return "Data sent to: $formatted"
    }

    fun buildReport(
        created: SessionCreated,
        brainUrl: String,
        consentStore: ConsentStore,
        baseUrlLookup: (String) -> String? = { null },
    ): DisclosureReport {
        val host = extractHost(brainUrl).ifEmpty { null }
        val allRecipients = recipients(created, brainUrl, baseUrlLookup)
        return DisclosureReport(
            brainUrl = brainUrl,
            brainHost = host,
            recipients = allRecipients,
            newRecipients = consentStore.newRecipients(allRecipients),
            summary = summaryLine(created, brainUrl, baseUrlLookup),
            isCleartextRemote = isCleartextRemote(brainUrl),
        )
    }

    private fun recipientsWithJobs(
        created: SessionCreated,
        brainUrl: String,
        baseUrlLookup: (String) -> String?,
    ): List<Pair<String, MutableList<String>>> {
        val result = mutableListOf<Pair<String, MutableList<String>>>()
        fun add(name: String, job: String) {
            val existing = result.firstOrNull { it.first == name }
            if (existing != null) {
                if (job !in existing.second) existing.second.add(job)
            } else {
                result.add(name to mutableListOf(job))
            }
        }

        brainRecipient(brainUrl)?.let { add(it, "brain server") }

        val sttSpec: String? = if (created.voiceLocal == true) null else created.stt
        val jobs = listOf(
            "planner" to (if (created.provider == null) Pair(false, null) else Pair(true, created.provider)),
            "safety check" to (if (created.decider == null) Pair(false, null) else Pair(true, created.decider)),
            "speech-to-text" to (if (created.voiceLocal == true) Pair(true, null) else if (created.stt == null) Pair(false, null) else Pair(true, sttSpec)),
        )
        for ((job, state) in jobs) {
            val (known, spec) = state
            val name = if (!known) {
                "an unknown service"
            } else {
                spec?.let { recipient(it, baseUrlLookup) } ?: continue
            }
            add(name, job)
        }
        return result
    }

    private fun vendorCompany(vendor: String): String? = when (vendor) {
        "openrouter" -> "OpenRouter"
        "openai", "openai-responses", "openai-realtime", "realtime",
        "openai-decisions", "decisions", "chatgpt", "codex" -> "OpenAI"
        "anthropic", "claude" -> "Anthropic"
        "gemini", "google", "gemini-live", "gemini-computer-use" -> "Google"
        "deepseek" -> "DeepSeek"
        "dashscope", "qwen", "qwen-omni" -> "Alibaba Cloud"
        "vercel" -> "Vercel"
        "groq" -> "Groq"
        "jev", "typesafe" -> "TypeSafe"
        else -> null
    }

    private fun modelCompany(model: String): String? {
        val slash = model.indexOf('/')
        if (slash <= 0) return null
        return when (model.substring(0, slash).lowercase()) {
            "google" -> "Google"
            "openai" -> "OpenAI"
            "anthropic" -> "Anthropic"
            "meta-llama", "meta" -> "Meta"
            "mistralai", "mistral" -> "Mistral"
            "qwen" -> "Alibaba Cloud"
            "x-ai", "xai" -> "xAI"
            "deepseek" -> "DeepSeek"
            "moonshotai" -> "Moonshot AI"
            "z-ai" -> "Zhipu AI"
            "amazon" -> "Amazon"
            "microsoft" -> "Microsoft"
            "cohere" -> "Cohere"
            else -> null
        }
    }
}

/**
 * Storage abstraction for accepted disclosure recipients so [ConsentStore] stays pure JVM.
 */
interface ConsentPersistence {
    /** Returns null when the user has never consented yet; emptySet when consented to local-only. */
    fun loadAccepted(): Set<String>?
    fun saveAccepted(accepted: Set<String>)
    fun clear()
}

/** In-memory [ConsentPersistence] for tests and offline previews. */
class InMemoryConsentPersistence(initial: Set<String>? = null) : ConsentPersistence {
    private var stored: Set<String>? = initial?.toSet()
    override fun loadAccepted(): Set<String>? = stored?.toSet()
    override fun saveAccepted(accepted: Set<String>) {
        stored = accepted.toSet()
    }
    override fun clear() {
        stored = null
    }
}

/**
 * Tracks per-recipient user consent mirroring `clients/core/src/consent.rs`.
 *
 * - First run always requires consent, even when all services are local.
 * - Any new recipient (new hosted model, safety check, or remote brain host) re-prompts.
 */
class ConsentStore(private val persistence: ConsentPersistence = InMemoryConsentPersistence()) {
    fun acceptedRecipients(): Set<String>? = persistence.loadAccepted()

    fun newRecipients(recipients: List<String>): List<String> {
        val before = persistence.loadAccepted() ?: return recipients.distinct()
        return recipients.distinct().filter { it !in before }
    }

    fun needsConsent(recipients: List<String>): Boolean {
        val before = persistence.loadAccepted() ?: return true
        return recipients.any { it !in before }
    }

    fun accept(recipients: List<String>) {
        val updated = (persistence.loadAccepted() ?: emptySet()) + recipients
        persistence.saveAccepted(updated)
    }

    fun revokeAll() {
        persistence.clear()
    }
}
