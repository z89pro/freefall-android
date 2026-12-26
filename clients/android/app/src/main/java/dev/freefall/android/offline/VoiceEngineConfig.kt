package dev.freefall.android.offline

import dev.freefall.android.core.RecipientDisclosure
import java.net.URI

/** Stage 1 Speech-to-Text engine selection for voice-first control. */
enum class SttEngine(val label: String) {
    ANDROID_OFFLINE("Android On-Device"),
    LOCAL_WHISPER_SERVER("Local Whisper / Sherpa-ONNX"),
}

/**
 * Pure helper validating that local STT servers are loopback-only, matching Freefall's
 * `whisper-local` privacy rule (audio never leaves the phone).
 */
object VoiceEngineConfig {
    const val DEFAULT_STT_LANGUAGE: String = "en-IN"
    const val DEFAULT_STT_SERVER_URL: String = "http://127.0.0.1:8178/v1/audio/transcriptions"

    val LANGUAGE_PRESETS: List<Pair<String, String>> = listOf(
        "en-IN" to "English (India)",
        "hi-IN" to "Hindi / Hinglish",
        "en-US" to "English (US)",
        "auto" to "Auto",
    )

    fun isLoopbackSttUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return false
        val host = RecipientDisclosure.extractHost(trimmed)
        return host.isNotEmpty() && (RecipientDisclosure.isLoopback(host) || host == "10.0.2.2")
    }
}
