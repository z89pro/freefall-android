package dev.freefall.android.core

import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.protocol.Mode
import dev.freefall.android.protocol.Protocol

/**
 * User-configurable settings for the Android Freefall client.
 */
data class AgentSettings(
    val brainUrl: String = Protocol.DEFAULT_URL,
    val mode: Mode = Mode.DRY_RUN,
    val maxFrameWidth: Int = 1280,
    val jpegQuality: Int = 70,
    val frameDiffThreshold: Double = 0.015,
    val minFrameIntervalMs: Long = 250L,
    /** Empty string means full screen; non-empty pins Private mode to this Android package. */
    val privateAppPackage: String = "",
    /** Spoken replies are opt-in and off by default. */
    val voiceOutputEnabled: Boolean = false,
    /** Optional floating companion overlay pill. */
    val overlayEnabled: Boolean = false,
    /** Ask confirmation before sensitive actions. */
    val confirmationsEnabled: Boolean = true,
    /** Explicit user opt-in required before Drive mode can dispatch gestures. */
    val driveConsentGranted: Boolean = false,
    /** Optional launcher-provided owner proof token (never persisted in logs or sent over the wire). */
    val ownerToken: String? = null,
    /** Host WebSocket brain vs standalone on-device Direct API Key mode. */
    val connectionMode: ConnectionMode = ConnectionMode.HOST_BRAIN,
    /** Selected direct HTTPS provider when [connectionMode] is [ConnectionMode.DIRECT_API]. */
    val directProvider: DirectProvider = DirectProvider.GEMINI,
    /** Selected model ID when [connectionMode] is [ConnectionMode.DIRECT_API]. */
    val directModel: String = DirectProvider.GEMINI.defaultModel,
    /** Optional custom base URL when [directProvider] is [DirectProvider.CUSTOM_OPENAI] or a local server. */
    val directCustomBaseUrl: String = "",
    /** Low-RAM mode sends compact AX element text only (skips JPEG screenshots) for 4–6 GB RAM phones. */
    val lowRamMode: Boolean = false,
) {
    val normalizedTargetPackage: String?
        get() = privateAppPackage.trim().takeIf { it.isNotEmpty() }

    val isPrivateMode: Boolean
        get() = normalizedTargetPackage != null

    val captureScopeWire: String
        get() = if (isPrivateMode) "app" else "screen"

    fun directConfig(): DirectApiConfig = DirectApiConfig(
        provider = directProvider,
        model = directModel.trim().ifEmpty { directProvider.defaultModel },
        customBaseUrl = directCustomBaseUrl.trim(),
    )

    fun sanitized(): AgentSettings = copy(
        brainUrl = brainUrl.trim().ifEmpty { Protocol.DEFAULT_URL },
        maxFrameWidth = maxFrameWidth.coerceIn(320, 2560),
        jpegQuality = jpegQuality.coerceIn(30, 95),
        frameDiffThreshold = frameDiffThreshold.coerceIn(0.0, 1.0),
        minFrameIntervalMs = minFrameIntervalMs.coerceIn(50L, 5000L),
        privateAppPackage = privateAppPackage.trim(),
        directModel = directModel.trim().ifEmpty { directProvider.defaultModel },
        directCustomBaseUrl = directCustomBaseUrl.trim(),
    )
}
