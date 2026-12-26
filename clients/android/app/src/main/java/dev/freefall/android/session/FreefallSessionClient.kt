package dev.freefall.android.session

import dev.freefall.android.core.AccessibilityBackend
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.core.AxAction
import dev.freefall.android.core.AxActionResult
import dev.freefall.android.core.AxPrivacyFilter
import dev.freefall.android.core.CapturedFrame
import dev.freefall.android.core.ConfirmPolicy
import dev.freefall.android.core.ConsentStore
import dev.freefall.android.core.DisclosureReport
import dev.freefall.android.core.DisplaySnapshot
import dev.freefall.android.core.FakeAccessibilityBackend
import dev.freefall.android.core.FakeScreenCaptureBackend
import dev.freefall.android.core.CommandGuard
import dev.freefall.android.core.GuardDecision
import dev.freefall.android.core.InstantCommandParser
import dev.freefall.android.core.KillSwitch
import dev.freefall.android.core.RecipientDisclosure
import dev.freefall.android.core.ScreenCaptureBackend
import dev.freefall.android.direct.ApiKeyStore
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.DirectProviderClient
import dev.freefall.android.direct.InMemoryApiKeyStore
import dev.freefall.android.protocol.AxElement
import dev.freefall.android.protocol.AxElements
import dev.freefall.android.protocol.AxFocus
import dev.freefall.android.protocol.AxQuery
import dev.freefall.android.protocol.AxResult
import dev.freefall.android.protocol.ClientState
import dev.freefall.android.protocol.CommandResult
import dev.freefall.android.protocol.ComputerCommandResults
import dev.freefall.android.protocol.ComputerCommands
import dev.freefall.android.protocol.ComputerInputNack
import dev.freefall.android.protocol.ConfirmReply
import dev.freefall.android.protocol.ConfirmRequest
import dev.freefall.android.protocol.DisplayInfo
import dev.freefall.android.protocol.DrawEvent
import dev.freefall.android.protocol.Envelope
import dev.freefall.android.protocol.ErrorPayload
import dev.freefall.android.protocol.EventType
import dev.freefall.android.protocol.FrameMeta
import dev.freefall.android.protocol.InputTextAppend
import dev.freefall.android.protocol.LabelUpdated
import dev.freefall.android.protocol.LiveTranscript
import dev.freefall.android.protocol.MediaHeader
import dev.freefall.android.protocol.MediaKind
import dev.freefall.android.protocol.Mode
import dev.freefall.android.protocol.NackScope
import dev.freefall.android.protocol.OwnerProof
import dev.freefall.android.protocol.Pointer
import dev.freefall.android.protocol.Protocol
import dev.freefall.android.protocol.ProtocolJson
import dev.freefall.android.protocol.Say
import dev.freefall.android.protocol.SessionCreate
import dev.freefall.android.protocol.SessionCreated
import dev.freefall.android.protocol.TaskUpdated
import dev.freefall.android.protocol.WireCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Connection lifecycle for [FreefallSessionClient]. */
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    OFFLINE_DEMO,
    STOPPED,
    ERROR,
}

/** Category for live timeline entries displayed in the Compose UI and overlay. */
enum class FeedKind {
    USER,
    AGENT,
    ACTION,
    DRY_RUN,
    SYSTEM,
    ERROR,
}

/** One entry in the session activity feed. */
data class FeedEntry(
    val id: Long,
    val kind: FeedKind,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

/** Immutable UI state exposed by [FreefallSessionClient]. */
data class SessionUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val statusLabel: String = "Idle",
    val sessionId: String? = null,
    val brainVersion: String? = null,
    val brainUrl: String = Protocol.DEFAULT_URL,
    val mode: Mode = Mode.DRY_RUN,
    val connectionMode: ConnectionMode = ConnectionMode.HOST_BRAIN,
    val directProvider: DirectProvider = DirectProvider.GEMINI,
    val directModel: String = DirectProvider.GEMINI.defaultModel,
    val customProviderId: String = "",
    val customProviderName: String = "",
    val lowRamMode: Boolean = false,
    val isOfflineDemo: Boolean = false,
    val consentGranted: Boolean = false,
    val pendingDisclosure: DisclosureReport? = null,
    val pendingConfirm: ConfirmRequest? = null,
    val activeTaskTitle: String? = null,
    val lastAnswer: String? = null,
    val overlayHighlight: String? = null,
    val errorMessage: String? = null,
    val framesSent: Long = 0L,
    val feed: List<FeedEntry> = emptyList(),
)

/**
 * Manages the Freefall v1 WebSocket session, standalone Direct API Key mode (cloud + local loopback),
 * consent gating before the first frame/request, client-side safety checks, binary 13-byte media frames,
 * instant 0-RAM offline commands, and offline fake dry-run demos.
 */
class FreefallSessionClient(
    private val consentStore: ConsentStore = ConsentStore(),
    private val accessibilityBackend: AccessibilityBackend = FakeAccessibilityBackend(),
    private val screenCaptureBackend: ScreenCaptureBackend = FakeScreenCaptureBackend(),
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val clockSec: () -> Double = { System.nanoTime() / 1_000_000_000.0 },
    private val confirmPolicyWhenHeadless: ConfirmPolicy = ConfirmPolicy.DEFAULT,
    private val onSpeakText: ((String) -> Unit)? = null,
    private val onOverlayHighlight: ((String?) -> Unit)? = null,
    private val onEmergencyStop: (() -> Unit)? = null,
    private val apiKeyStore: ApiKeyStore = InMemoryApiKeyStore(),
    private val directProviderClient: DirectProviderClient = DirectProviderClient(okHttpClient),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow(SessionUiState())
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    private val killSwitch = KillSwitch()
    private val nextFeedId = AtomicLong(1L)
    private val nextFrameSeq = AtomicLong(1L)
    private val nextTableSeq = AtomicInteger(1)
    private val nextCmdRef = AtomicLong(1L)

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var currentSettings: AgentSettings = AgentSettings()

    @Volatile
    private var currentDisplay: DisplaySnapshot = screenCaptureBackend.displayInfo()

    @Volatile
    private var sessionStartClockSec: Double = clockSec()

    @Volatile
    private var expectedOwnerNonce: String? = null

    @Volatile
    private var expectedBrainProof: String? = null

    @Volatile
    private var interactiveUi: Boolean = true

    @Volatile
    private var latestDirectFrameJpeg: ByteArray? = null

    @Volatile
    private var directTurnJob: Job? = null

    private val axTables = mutableMapOf<String, List<AxElement>>()
    private val activeCmdIds = mutableSetOf<String>()

    /**
     * Marks whether an interactive confirmation UI is currently visible.
     * When `false` and [confirmPolicyWhenHeadless] is [ConfirmPolicy.DENY], incoming
     * `confirm.request` messages immediately auto-reply `approved = false`.
     */
    fun setInteractiveUi(active: Boolean) {
        interactiveUi = active
    }

    /**
     * Connects to a Freefall host brain over WebSocket OR initializes standalone Direct API Key mode.
     * No screen frame or prompt is sent until consent is accepted for all disclosed recipients.
     */
    fun connect(
        settings: AgentSettings,
        display: DisplaySnapshot = screenCaptureBackend.displayInfo(),
    ) {
        disconnect(resetStatus = false)
        killSwitch.reset()
        val sanitized = settings.sanitized()
        currentSettings = sanitized
        currentDisplay = display
        sessionStartClockSec = clockSec()
        nextFrameSeq.set(1L)
        latestDirectFrameJpeg = null
        axTables.clear()
        activeCmdIds.clear()

        if (sanitized.connectionMode == ConnectionMode.DIRECT_API) {
            connectDirectApi(sanitized)
            return
        }

        val ownerToken = sanitized.ownerToken?.takeIf { it.length >= 32 }
        if (ownerToken != null) {
            val nonce = OwnerProof.randomNonce()
            expectedOwnerNonce = nonce
            expectedBrainProof = OwnerProof.proof(ownerToken, OwnerProof.Role.BRAIN, nonce)
        } else {
            expectedOwnerNonce = null
            expectedBrainProof = null
        }

        _state.value = SessionUiState(
            connectionState = ConnectionState.CONNECTING,
            statusLabel = "Connecting",
            brainUrl = sanitized.brainUrl,
            mode = sanitized.mode,
            connectionMode = ConnectionMode.HOST_BRAIN,
            directProvider = sanitized.directProvider,
            directModel = sanitized.directModel,
            lowRamMode = sanitized.lowRamMode,
            isOfflineDemo = false,
            consentGranted = false,
            feed = listOf(entry(FeedKind.SYSTEM, "Connecting to ${sanitized.brainUrl} (${sanitized.mode.wireName} mode)…")),
        )

        val request = try {
            Request.Builder().url(sanitized.brainUrl).build()
        } catch (e: Exception) {
            failWithError("Invalid brain URL: ${e.message ?: sanitized.brainUrl}")
            return
        }

        webSocket = okHttpClient.newWebSocket(request, SessionSocketListener())
    }

    private fun resolveDirectApiKey(config: dev.freefall.android.direct.DirectApiConfig): String {
        if (config.provider == DirectProvider.CUSTOM_OPENAI && config.customProviderId.isNotBlank()) {
            val slotKey = apiKeyStore.getKeyForId(ApiKeyStore.customKeySlot(config.customProviderId))
            if (!slotKey.isNullOrBlank()) return slotKey.trim()
        }
        return apiKeyStore.getKey(config.provider).orEmpty().trim()
    }

    private fun connectDirectApi(sanitized: AgentSettings) {
        val config = sanitized.directConfig()
        val label = config.displayLabel()
        val baseUrl = config.resolvedBaseUrl()
        val urlErr = DirectProviderClient.validateEndpointUrl(
            url = baseUrl,
            requiresApiKey = config.provider.requiresApiKey,
        )
        if (urlErr != null) {
            failWithError(urlErr)
            return
        }

        val apiKey = resolveDirectApiKey(config)
        if (config.provider.requiresApiKey && apiKey.isEmpty()) {
            failWithError("No API key saved for $label. Open the API Key tab to add one.")
            return
        }

        val host = config.endpointHost()
        val recipient = config.disclosureRecipient()
        val recipients = listOf(recipient)
        val isLocalLoopback = config.provider.isLocal &&
            (RecipientDisclosure.isLoopback(host) || host == "10.0.2.2")
        val report = DisclosureReport(
            brainUrl = baseUrl,
            brainHost = host,
            recipients = recipients,
            newRecipients = consentStore.newRecipients(recipients),
            summary = if (isLocalLoopback) {
                "Local on-device endpoint: $recipient (text/screen stay on this device)."
            } else {
                "Data sent directly to: $recipient (model: ${config.resolvedModel()})."
            },
            isCleartextRemote = RecipientDisclosure.isCleartextRemote(baseUrl),
        )
        val needsConsent = consentStore.needsConsent(recipients)
        val ramNote = if (sanitized.lowRamMode) " · Low-RAM AX-only" else ""
        val sessionTag = if (config.customProviderId.isNotBlank()) {
            "direct-custom-${config.customProviderId}"
        } else {
            "direct-${config.provider.name.lowercase()}"
        }

        _state.value = SessionUiState(
            connectionState = ConnectionState.CONNECTED,
            statusLabel = if (needsConsent) "Consent required" else "Ready ($label)",
            sessionId = sessionTag,
            brainVersion = "$label:${config.resolvedModel()}",
            brainUrl = baseUrl,
            mode = sanitized.mode,
            connectionMode = ConnectionMode.DIRECT_API,
            directProvider = config.provider,
            directModel = config.resolvedModel(),
            customProviderId = config.customProviderId,
            customProviderName = config.customProviderName,
            lowRamMode = sanitized.lowRamMode,
            isOfflineDemo = false,
            consentGranted = !needsConsent,
            pendingDisclosure = if (needsConsent) report else null,
            feed = listOf(
                entry(
                    FeedKind.SYSTEM,
                    "Direct API ready: $label · ${config.resolvedModel()}$ramNote. ${report.summary}",
                ),
            ),
        )
    }

    /**
     * Starts an offline fake dry-run demo without opening any network connection or capturing the real screen.
     */
    fun startOfflineDemo(settings: AgentSettings = currentSettings.copy(mode = Mode.DRY_RUN)) {
        disconnect(resetStatus = false)
        killSwitch.reset()
        val demoSettings = settings.sanitized().copy(mode = Mode.DRY_RUN)
        currentSettings = demoSettings
        val fakeAx = FakeAccessibilityBackend()
        val filtered = AxPrivacyFilter.buildElementTable(
            roots = fakeAx.readTree(1080, 2400, demoSettings.normalizedTargetPackage),
            frameWidth = 1080,
            frameHeight = 2400,
            targetPackage = demoSettings.normalizedTargetPackage,
        )
        axTables["demo"] = filtered.elements
        _state.value = SessionUiState(
            connectionState = ConnectionState.OFFLINE_DEMO,
            statusLabel = "Offline Demo · Dry-Run",
            sessionId = "offline-demo",
            brainVersion = "fake:offline",
            brainUrl = "offline://demo",
            mode = Mode.DRY_RUN,
            connectionMode = demoSettings.connectionMode,
            directProvider = demoSettings.directProvider,
            directModel = demoSettings.directModel,
            lowRamMode = demoSettings.lowRamMode,
            isOfflineDemo = true,
            consentGranted = true,
            lastAnswer = "Offline dry-run ready (0 MB extra RAM). ${filtered.elements.size} safe elements visible; password fields stripped. Try \"Scroll down\", \"Go back\", or \"Search messages\".",
            feed = listOf(
                entry(FeedKind.SYSTEM, "Step 1/3 · Offline demo initialized in dry-run mode (no network, no real screen capture)."),
                entry(FeedKind.DRY_RUN, "Step 2/3 · Privacy filter active: ${filtered.elements.size} safe AX nodes visible (password fields & descendants dropped)."),
                entry(FeedKind.AGENT, "Step 3/3 · Instant commands ready (English + Hinglish). No actions will execute in dry-run mode."),
            ),
        )
    }

    /** Accepts the pending recipient disclosure so screen frames/prompts may begin flowing. */
    fun acceptPendingDisclosure() {
        val report = _state.value.pendingDisclosure ?: return
        consentStore.accept(report.recipients)
        val readyLabel = if (_state.value.connectionMode == ConnectionMode.DIRECT_API) {
            "Ready (${currentSettings.directConfig().displayLabel()})"
        } else {
            "Ready"
        }
        _state.update {
            it.copy(
                pendingDisclosure = null,
                consentGranted = true,
                statusLabel = readyLabel,
                feed = it.feed + entry(FeedKind.SYSTEM, "Consent accepted. ${report.summary}"),
            )
        }
        sendClientState()
    }

    /** Declines the pending recipient disclosure and disconnects without sending any frame. */
    fun declinePendingDisclosure() {
        _state.update {
            it.copy(
                pendingDisclosure = null,
                consentGranted = false,
                statusLabel = "Consent declined",
                feed = it.feed + entry(FeedKind.SYSTEM, "Disclosure declined. No screen frames or prompts were sent."),
            )
        }
        disconnect(resetStatus = false)
    }

    /** Sends a user prompt (`input.text.append`), invokes Direct API, or plans offline in demo mode. */
    fun sendText(text: String, spoken: Boolean = false) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val snap = _state.value
        if (snap.isOfflineDemo) {
            handleOfflineDemoPrompt(trimmed)
            return
        }
        if (killSwitch.isStopped) return

        // Always execute deterministic everyday phone commands immediately (0 ms, works offline or with any API key).
        val instant = InstantCommandParser.parse(trimmed)
        if (instant != null && (snap.connectionState != ConnectionState.CONNECTED || snap.connectionMode == ConnectionMode.DIRECT_API)) {
            executeInstantCommand(trimmed, instant, sourceLabel = "Freefall")
            return
        }

        if (snap.connectionState != ConnectionState.CONNECTED) {
            appendFeed(
                FeedKind.ERROR,
                "Add an API key in the API Key tab and tap 'Start Using Freefall' first.",
            )
            return
        }

        if (snap.connectionMode == ConnectionMode.DIRECT_API) {
            handleDirectApiPrompt(trimmed)
            return
        }

        val ws = webSocket ?: return
        appendFeed(FeedKind.USER, trimmed)
        val payload = InputTextAppend(
            text = trimmed,
            spoken = if (spoken) true else null,
        )
        sendEnvelope(ws, EventType.INPUT_TEXT_APPEND, payload)
    }

    /** Sends a captured JPEG frame over WebSocket, or caches it in-memory for Direct API turns. */
    fun sendFrame(frame: CapturedFrame): Boolean {
        val snap = _state.value
        if (snap.isOfflineDemo || !snap.consentGranted || killSwitch.isStopped) return false
        if (snap.connectionState != ConnectionState.CONNECTED) return false

        if (snap.connectionMode == ConnectionMode.DIRECT_API) {
            if (currentSettings.lowRamMode || !currentSettings.directProvider.supportsImages) {
                latestDirectFrameJpeg = null
                return false
            }
            latestDirectFrameJpeg = frame.jpeg
            _state.update { it.copy(framesSent = it.framesSent + 1L) }
            return true
        }

        val ws = webSocket ?: return false
        val seq = nextFrameSeq.getAndIncrement()
        val ts = sessionClock()
        val packet = MediaHeader.encode(MediaKind.SCREEN_FRAME, ts, seq, frame.jpeg)
        val sent = ws.send(packet.toByteString())
        if (sent) {
            val meta = FrameMeta(
                seq = seq,
                width = frame.width,
                height = frame.height,
                display = currentDisplay.id,
                scale = currentDisplay.density,
                changedRect = frame.changedRect,
                captured = frame.capturedAtSec.coerceAtMost(ts),
            )
            sendEnvelope(ws, EventType.MEDIA_FRAME_META, meta)
            _state.update { it.copy(framesSent = it.framesSent + 1L) }
        }
        return sent
    }

    /** Sends the latest privacy-filtered accessibility element table to the brain. */
    fun sendAxElements(frameWidth: Int = currentDisplay.widthPx, frameHeight: Int = currentDisplay.heightPx) {
        val snap = _state.value
        if (snap.isOfflineDemo || !snap.consentGranted || killSwitch.isStopped) return
        val ws = webSocket ?: return
        if (snap.connectionState != ConnectionState.CONNECTED) return

        val raw = accessibilityBackend.readTree(frameWidth, frameHeight, currentSettings.normalizedTargetPackage)
        val filtered = AxPrivacyFilter.buildElementTable(
            roots = raw,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            targetPackage = currentSettings.normalizedTargetPackage,
        )
        val tableId = "t${nextTableSeq.getAndIncrement()}"
        axTables[tableId] = filtered.elements
        val payload = AxElements(
            table = tableId,
            frameSeq = (nextFrameSeq.get() - 1L).coerceAtLeast(0L),
            frame = listOf(frameWidth, frameHeight),
            elements = filtered.elements,
            truncated = if (filtered.truncated) true else null,
        )
        sendEnvelope(ws, EventType.AX_ELEMENTS, payload)
    }

    /** Answers a pending `confirm.request`. Always defaults to deny when dismissed. */
    fun replyConfirm(confirmId: String, approved: Boolean) {
        val ws = webSocket
        if (ws != null && _state.value.connectionState == ConnectionState.CONNECTED) {
            sendEnvelope(ws, EventType.CONFIRM_REPLY, ConfirmReply(confirmId = confirmId, approved = approved))
        }
        _state.update { current ->
            val cleared = if (current.pendingConfirm?.confirmId == confirmId) null else current.pendingConfirm
            val label = if (approved) "Approved confirmation $confirmId" else "Denied confirmation $confirmId"
            current.copy(
                pendingConfirm = cleared,
                feed = current.feed + entry(FeedKind.SYSTEM, label),
            )
        }
    }

    /** Denies the currently pending confirmation request, if any. */
    fun dismissPendingConfirm() {
        val pending = _state.value.pendingConfirm ?: return
        replyConfirm(pending.confirmId, approved = false)
    }

    /** Sends a `draw.event` notification (cleared/dismissed/moved/paused/resumed). */
    fun sendDrawEvent(event: DrawEvent) {
        val ws = webSocket ?: return
        if (_state.value.connectionState != ConnectionState.CONNECTED) return
        sendEnvelope(ws, EventType.DRAW_EVENT, event)
    }

    /** Updates session mode and notifies the brain via `client.state`. */
    fun updateMode(mode: Mode, driveConsent: Boolean = currentSettings.driveConsentGranted) {
        currentSettings = currentSettings.copy(mode = mode, driveConsentGranted = driveConsent)
        _state.update {
            it.copy(
                mode = mode,
                feed = it.feed + entry(FeedKind.SYSTEM, "Mode set to ${mode.label}"),
            )
        }
        sendClientState()
    }

    /** Updates cached settings (e.g. voice output toggle, low-RAM mode, or private package). */
    fun updateSettings(settings: AgentSettings) {
        currentSettings = settings.sanitized()
        if (currentSettings.lowRamMode) {
            latestDirectFrameJpeg = null
        }
        _state.update {
            it.copy(
                mode = currentSettings.mode,
                brainUrl = currentSettings.brainUrl,
                connectionMode = currentSettings.connectionMode,
                directProvider = currentSettings.directProvider,
                directModel = currentSettings.directModel,
                customProviderId = currentSettings.customProviderId,
                customProviderName = currentSettings.customProviderName,
                lowRamMode = currentSettings.lowRamMode,
            )
        }
        if (_state.value.connectionState == ConnectionState.CONNECTED && webSocket != null) {
            sendClientState()
        }
    }

    /** Immediately stops capture, cancels active Direct API turn, denies pending confirmation, NACKs commands, and closes socket. */
    fun emergencyStop(reason: String = "Stopped by user") {
        killSwitch.trigger(reason)
        directTurnJob?.cancel()
        directTurnJob = null
        latestDirectFrameJpeg = null
        screenCaptureBackend.stop()
        onOverlayHighlight?.invoke(null)
        onEmergencyStop?.invoke()

        val ws = webSocket
        val pending = _state.value.pendingConfirm
        if (ws != null) {
            if (pending != null) {
                sendEnvelope(ws, EventType.CONFIRM_REPLY, ConfirmReply(pending.confirmId, approved = false))
            }
            val nacked = synchronized(activeCmdIds) {
                val copy = activeCmdIds.toList()
                activeCmdIds.clear()
                copy
            }
            if (nacked.isNotEmpty()) {
                sendEnvelope(
                    ws,
                    EventType.COMPUTER_INPUT_NACK,
                    ComputerInputNack(scope = NackScope.ESCAPE, cmdIds = nacked, released = emptyList()),
                )
            }
            runCatching { ws.close(1000, "emergency stop") }
        }
        webSocket = null

        _state.update {
            it.copy(
                connectionState = ConnectionState.STOPPED,
                statusLabel = "Stopped",
                pendingConfirm = null,
                pendingDisclosure = null,
                overlayHighlight = null,
                isOfflineDemo = false,
                consentGranted = false,
                feed = it.feed + entry(FeedKind.SYSTEM, reason),
            )
        }
    }

    /** Cleanly closes the WebSocket session, cancels any Direct API job, and stops screen capture. */
    fun disconnect(resetStatus: Boolean = true) {
        directTurnJob?.cancel()
        directTurnJob = null
        latestDirectFrameJpeg = null
        screenCaptureBackend.stop()
        val ws = webSocket
        webSocket = null
        if (ws != null) {
            runCatching { ws.close(1000, "client disconnect") }
        }
        synchronized(activeCmdIds) { activeCmdIds.clear() }
        expectedOwnerNonce = null
        expectedBrainProof = null
        if (resetStatus) {
            _state.update {
                it.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    statusLabel = "Idle",
                    sessionId = null,
                    pendingDisclosure = null,
                    pendingConfirm = null,
                    consentGranted = false,
                    isOfflineDemo = false,
                    overlayHighlight = null,
                )
            }
        }
    }

    /** Sends the current `client.state` envelope (used when mode/focus/consent changes). */
    fun sendClientState(axFocus: AxFocus? = null, framesHeld: String? = null) {
        val ws = webSocket ?: return
        if (_state.value.connectionState != ConnectionState.CONNECTED) return
        val frontmost = if (currentSettings.isPrivateMode) {
            val pkg = accessibilityBackend.frontmostPackage()
            if (pkg == currentSettings.normalizedTargetPackage) accessibilityBackend.frontmostLabel() else null
        } else {
            null
        }
        val statePayload = ClientState(
            held = emptyList(),
            frontmostApp = frontmost,
            frontmostBundle = if (currentSettings.isPrivateMode && frontmost != null) currentSettings.normalizedTargetPackage else null,
            pointer = Pointer(0.0, 0.0),
            driveConsent = currentSettings.driveConsentGranted,
            axFocus = axFocus,
            framesHeld = framesHeld,
            framesHeldSince = if (framesHeld != null) sessionClock() else null,
        )
        sendEnvelope(ws, EventType.CLIENT_STATE, statePayload)
    }

    /** Handles a single decoded JSON envelope from the brain (exposed internal for unit tests). */
    internal fun handleIncomingEnvelope(rawText: String, socket: WebSocket? = webSocket) {
        val envelope = try {
            ProtocolJson.decodeEnvelope(rawText)
        } catch (e: Exception) {
            appendFeed(FeedKind.ERROR, "Invalid protocol envelope: ${e.message}")
            return
        }

        when (envelope.type) {
            EventType.SESSION_CREATED -> {
                val created = ProtocolJson.decodeData<SessionCreated>(envelope)
                handleSessionCreated(created, socket)
            }
            EventType.COMPUTER_LABEL_UPDATED -> {
                val label = ProtocolJson.decodeData<LabelUpdated>(envelope)
                _state.update { it.copy(statusLabel = label.label) }
            }
            EventType.SAY -> {
                val say = ProtocolJson.decodeData<Say>(envelope)
                _state.update {
                    it.copy(
                        lastAnswer = say.text,
                        feed = it.feed + entry(FeedKind.AGENT, say.text),
                    )
                }
                if (currentSettings.voiceOutputEnabled) {
                    onSpeakText?.invoke(say.text)
                }
            }
            EventType.TASK_UPDATED -> {
                val task = ProtocolJson.decodeData<TaskUpdated>(envelope)
                _state.update {
                    it.copy(
                        activeTaskTitle = task.title,
                        feed = it.feed + entry(FeedKind.SYSTEM, "Task (${task.state.wireName}): ${task.title}"),
                    )
                }
            }
            EventType.LIVE_TRANSCRIPT -> {
                val transcript = ProtocolJson.decodeData<LiveTranscript>(envelope)
                if (transcript.final == true || transcript.text.isNotBlank()) {
                    val kind = if (transcript.role == "user") FeedKind.USER else FeedKind.AGENT
                    appendFeed(kind, transcript.text)
                }
            }
            EventType.CONFIRM_REQUEST -> {
                val req = ProtocolJson.decodeData<ConfirmRequest>(envelope)
                if (!interactiveUi && confirmPolicyWhenHeadless == ConfirmPolicy.DENY) {
                    if (socket != null) {
                        sendEnvelope(
                            socket,
                            EventType.CONFIRM_REPLY,
                            ConfirmReply(confirmId = req.confirmId, approved = false),
                        )
                    }
                    _state.update {
                        it.copy(
                            pendingConfirm = null,
                            feed = it.feed + entry(
                                FeedKind.SYSTEM,
                                "Auto-denied confirmation ${req.confirmId} (headless mode): ${req.summary}",
                            ),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            pendingConfirm = req,
                            feed = it.feed + entry(FeedKind.SYSTEM, "Confirmation requested: ${req.summary}"),
                        )
                    }
                }
            }
            EventType.COMPUTER_COMMANDS -> {
                val commands = ProtocolJson.decodeData<ComputerCommands>(envelope)
                handleCommands(commands, socket)
            }
            EventType.AX_QUERY -> {
                val query = ProtocolJson.decodeData<AxQuery>(envelope)
                handleAxQuery(query, socket)
            }
            EventType.ERROR -> {
                val err = ProtocolJson.decodeData<ErrorPayload>(envelope)
                _state.update {
                    it.copy(
                        errorMessage = "${err.code}: ${err.message}",
                        feed = it.feed + entry(FeedKind.ERROR, "${err.code}: ${err.message}"),
                    )
                }
            }
        }
    }

    private fun handleSessionCreated(created: SessionCreated, socket: WebSocket?) {
        val expected = expectedBrainProof
        if (expected != null) {
            val actual = created.ownerProof
            if (actual == null || !OwnerProof.matches(expected, actual)) {
                failWithError("Owner proof mismatch: refusing unverified brain.")
                socket?.close(1008, "owner proof mismatch")
                return
            }
        }

        val report = RecipientDisclosure.buildReport(
            created = created,
            brainUrl = currentSettings.brainUrl,
            consentStore = consentStore,
        )
        val needsConsent = consentStore.needsConsent(report.recipients)

        _state.update {
            it.copy(
                connectionState = ConnectionState.CONNECTED,
                sessionId = created.session,
                brainVersion = created.brain,
                statusLabel = if (needsConsent) "Consent required" else "Ready",
                consentGranted = !needsConsent,
                pendingDisclosure = if (needsConsent) report else null,
                feed = it.feed + entry(
                    FeedKind.SYSTEM,
                    "Connected to ${created.brain} (session ${created.session}). ${report.summary}",
                ),
            )
        }

        if (!needsConsent) {
            sendClientState()
        }
    }

    private fun handleAxQuery(query: AxQuery, socket: WebSocket?) {
        if (!_state.value.consentGranted || socket == null) return
        val raw = accessibilityBackend.readTree(
            frameWidth = currentDisplay.widthPx,
            frameHeight = currentDisplay.heightPx,
            targetPackage = currentSettings.normalizedTargetPackage,
        )
        val filtered = AxPrivacyFilter.buildElementTable(
            roots = raw,
            frameWidth = currentDisplay.widthPx,
            frameHeight = currentDisplay.heightPx,
            targetPackage = currentSettings.normalizedTargetPackage,
        )
        val result = AxResult(
            queryId = query.queryId,
            app = if (currentSettings.isPrivateMode) accessibilityBackend.frontmostLabel() else null,
            elements = filtered.elements,
            frame = listOf(currentDisplay.widthPx, currentDisplay.heightPx),
        )
        sendEnvelope(socket, EventType.AX_RESULT, result)
    }

    private fun handleCommands(commands: ComputerCommands, socket: WebSocket?) {
        if (killSwitch.isStopped || socket == null) return
        val results = mutableListOf<CommandResult>()

        for (cmd in commands.cmds) {
            synchronized(activeCmdIds) { activeCmdIds.add(cmd.cmdId) }
            val decision = CommandGuard.checkCommand(
                sessionMode = currentSettings.mode,
                cmdMode = cmd.mode,
                line = cmd.line,
                driveConsent = currentSettings.driveConsentGranted,
                targetBound = currentSettings.isPrivateMode || accessibilityBackend.frontmostPackage() != null,
            )
            val result = executeGuardedCommand(cmd, decision)
            results.add(result)
            synchronized(activeCmdIds) { activeCmdIds.remove(cmd.cmdId) }
        }

        sendEnvelope(socket, EventType.COMPUTER_COMMAND_RESULTS, ComputerCommandResults(results))
    }

    private fun executeGuardedCommand(cmd: WireCommand, decision: GuardDecision): CommandResult {
        val now = sessionClock()
        return when (decision) {
            is GuardDecision.PlanDryRun -> {
                appendFeed(FeedKind.DRY_RUN, "Planned (dry-run): ${cmd.line}")
                onOverlayHighlight?.invoke("Dry-run: ${cmd.line}")
                CommandResult(
                    cmdId = cmd.cmdId,
                    ok = true,
                    at = now,
                    observed = buildJsonObject {
                        put("via", JsonPrimitive("dry-run"))
                        put("planned", JsonArray(decision.planned.map { JsonPrimitive(it) }))
                    },
                )
            }
            GuardDecision.AllowOverlay -> {
                val note = if (cmd.line.trim().equals("clear", ignoreCase = true)) null else cmd.line.trim()
                _state.update { it.copy(overlayHighlight = note) }
                onOverlayHighlight?.invoke(note)
                CommandResult(
                    cmdId = cmd.cmdId,
                    ok = true,
                    at = now,
                    observed = buildJsonObject { put("via", JsonPrimitive("overlay")) },
                )
            }
            is GuardDecision.Refuse -> {
                appendFeed(FeedKind.ERROR, "Refused (${decision.errorCode}): ${cmd.line} — ${decision.reason}")
                CommandResult(
                    cmdId = cmd.cmdId,
                    ok = false,
                    at = now,
                    error = "${decision.errorCode}: ${decision.reason}",
                )
            }
            GuardDecision.AllowAccessibility -> {
                val action = parseAndroidAction(cmd.line)
                    ?: return CommandResult(cmd.cmdId, ok = false, at = now, error = "bad_command: unsupported line")
                val element = cmd.element?.let { ref ->
                    axTables[ref.table]?.firstOrNull { it.n == ref.n }
                }
                val axResult: AxActionResult = accessibilityBackend.performAccessibilityAction(
                    element = element,
                    action = action,
                    targetPackage = currentSettings.normalizedTargetPackage,
                )
                appendFeed(
                    if (axResult.ok) FeedKind.ACTION else FeedKind.ERROR,
                    if (axResult.ok) "AX (${axResult.via}): ${cmd.line}" else "AX failed: ${axResult.error}",
                )
                CommandResult(
                    cmdId = cmd.cmdId,
                    ok = axResult.ok,
                    at = now,
                    error = axResult.error,
                    observed = buildJsonObject { put("via", JsonPrimitive(axResult.via)) },
                )
            }
            GuardDecision.AllowGesture -> {
                val action = parseAndroidAction(cmd.line)
                    ?: return CommandResult(cmd.cmdId, ok = false, at = now, error = "bad_command: unsupported line")
                val gestureResult = accessibilityBackend.performGesture(
                    action = action,
                    mode = currentSettings.mode,
                    driveConsent = currentSettings.driveConsentGranted,
                )
                appendFeed(
                    if (gestureResult.ok) FeedKind.ACTION else FeedKind.ERROR,
                    if (gestureResult.ok) "Drive (${gestureResult.via}): ${cmd.line}" else "Drive failed: ${gestureResult.error}",
                )
                CommandResult(
                    cmdId = cmd.cmdId,
                    ok = gestureResult.ok,
                    at = now,
                    error = gestureResult.error,
                    observed = buildJsonObject { put("via", JsonPrimitive(gestureResult.via)) },
                )
            }
        }
    }

    private fun handleDirectApiPrompt(prompt: String) {
        val snap = _state.value
        if (!snap.consentGranted) {
            appendFeed(FeedKind.ERROR, "Accept the recipient disclosure before sending a prompt.")
            return
        }

        // Fast 0-RAM deterministic path for local models on everyday phone commands.
        if (currentSettings.directProvider.isLocal) {
            val instant = InstantCommandParser.parse(prompt)
            if (instant != null) {
                executeInstantCommand(prompt, instant, sourceLabel = "Instant (0 MB RAM)")
                return
            }
        }

        val config = currentSettings.directConfig()
        val label = config.displayLabel()
        val apiKey = resolveDirectApiKey(config)
        if (config.provider.requiresApiKey && apiKey.isEmpty()) {
            appendFeed(FeedKind.ERROR, "Missing API key for $label.")
            return
        }

        val (axElements, axSummary) = buildSafeAxSummary(maxChars = if (currentSettings.lowRamMode) 900 else 2500)
        axTables["direct"] = axElements
        val frameCopy = if (currentSettings.lowRamMode) null else latestDirectFrameJpeg?.copyOf()

        _state.update {
            it.copy(
                activeTaskTitle = prompt,
                statusLabel = "Thinking ($label)…",
                feed = it.feed + entry(FeedKind.USER, prompt),
            )
        }

        directTurnJob?.cancel()
        directTurnJob = scope.launch {
            val result = directProviderClient.sendTurn(
                config = config,
                apiKey = apiKey,
                userText = prompt,
                jpegFrame = frameCopy,
                axSummary = axSummary,
                mode = currentSettings.mode,
                lowRamMode = currentSettings.lowRamMode,
            )
            if (killSwitch.isStopped) return@launch

            if (result.error != null) {
                _state.update {
                    it.copy(
                        statusLabel = "Error",
                        errorMessage = result.error,
                        feed = it.feed + entry(FeedKind.ERROR, result.error),
                    )
                }
                return@launch
            }

            if (result.replyText.isNotBlank()) {
                _state.update {
                    it.copy(
                        statusLabel = "Ready ($label)",
                        lastAnswer = result.replyText,
                        errorMessage = null,
                        feed = it.feed + entry(
                            FeedKind.AGENT,
                            "${result.replyText}  (${result.latencyMs} ms)",
                        ),
                    )
                }
                if (currentSettings.voiceOutputEnabled) {
                    onSpeakText?.invoke(result.replyText)
                }
            } else {
                _state.update { it.copy(statusLabel = "Ready ($label)", errorMessage = null) }
            }

        // Route every model-proposed command through the exact same client-side CommandGuard.
            for (cmdLine in result.proposedCommands) {
                val cmdId = "direct-${nextCmdRef.getAndIncrement()}"
                val elementNum = Regex("""#(\d+)""").find(cmdLine)?.groupValues?.get(1)?.toIntOrNull()
                val elementRef = elementNum?.let {
                    dev.freefall.android.protocol.ElementRef(table = "direct", n = it)
                }
                val decision = CommandGuard.checkCommand(
                    sessionMode = currentSettings.mode,
                    cmdMode = null,
                    line = cmdLine,
                    driveConsent = currentSettings.driveConsentGranted,
                    targetBound = currentSettings.isPrivateMode || accessibilityBackend.frontmostPackage() != null ||
                        cmdLine.trim().lowercase().startsWith("open ") || cmdLine.trim().lowercase().startsWith("launch "),
                )
                executeGuardedCommand(
                    WireCommand(cmdId = cmdId, line = cmdLine, element = elementRef),
                    decision,
                )
            }
        }
    }

    private fun executeInstantCommand(
        prompt: String,
        instant: dev.freefall.android.core.InstantCommand,
        sourceLabel: String,
    ) {
        val (elements, summary) = buildSafeAxSummary(maxChars = 900)
        axTables["instant"] = elements
        val cmdId = "inst-${nextCmdRef.getAndIncrement()}"

        if (instant.isReadScreen) {
            val answer = if (elements.isEmpty()) {
                "$sourceLabel: No visible accessible elements found."
            } else {
                "$sourceLabel: ${elements.size} safe element(s) visible (passwords stripped):\n$summary"
            }
            _state.update {
                it.copy(
                    activeTaskTitle = prompt,
                    lastAnswer = answer,
                    overlayHighlight = "Screen summary (${elements.size} items)",
                    feed = it.feed +
                        entry(FeedKind.USER, prompt) +
                        entry(FeedKind.AGENT, answer),
                )
            }
            if (currentSettings.voiceOutputEnabled) onSpeakText?.invoke(answer)
            return
        }

        val targetEl = instant.targetElementNumber?.let { n -> elements.firstOrNull { it.n == n } }
        val isGlobalOrLaunch = instant.action is AxAction.OpenApp ||
            instant.action is AxAction.Back ||
            instant.action is AxAction.Home ||
            instant.action is AxAction.AppSwitch
        val decision = CommandGuard.checkCommand(
            sessionMode = currentSettings.mode,
            cmdMode = null,
            line = instant.commandLine,
            driveConsent = currentSettings.driveConsentGranted,
            targetBound = isGlobalOrLaunch || currentSettings.isPrivateMode || accessibilityBackend.frontmostPackage() != null,
        )
        appendFeed(FeedKind.USER, prompt)
        val wireCmd = WireCommand(
            cmdId = cmdId,
            line = instant.commandLine,
            element = targetEl?.n?.let { dev.freefall.android.protocol.ElementRef(table = "instant", n = it) },
        )
        val outcome = executeGuardedCommand(wireCmd, decision)
        val reply = if (outcome.ok) {
            if (decision is GuardDecision.PlanDryRun) {
                "Preview mode (Dry-run): would run ${instant.summary}. Tap 'Dry-run' at the top to switch to Live."
            } else {
                "Done: ${instant.summary}."
            }
        } else {
            val friendlyError = when (outcome.error) {
                "accessibility_service_disabled" -> "Turn on Accessibility for Freefall in Android Settings first."
                "no_scrollable_target" -> "Nothing scrollable on this screen."
                "stale_target" -> "Couldn't find that button on screen."
                else -> outcome.error ?: "command refused"
            }
            "Couldn't run: $friendlyError"
        }
        _state.update {
            it.copy(
                activeTaskTitle = prompt,
                lastAnswer = reply,
                feed = it.feed + entry(FeedKind.AGENT, reply),
            )
        }
        if (currentSettings.voiceOutputEnabled) onSpeakText?.invoke(reply)
    }

    private fun buildSafeAxSummary(maxChars: Int): Pair<List<AxElement>, String> {
        val raw = accessibilityBackend.readTree(
            frameWidth = currentDisplay.widthPx,
            frameHeight = currentDisplay.heightPx,
            targetPackage = currentSettings.normalizedTargetPackage,
        )
        val filtered = AxPrivacyFilter.buildElementTable(
            roots = raw,
            frameWidth = currentDisplay.widthPx,
            frameHeight = currentDisplay.heightPx,
            targetPackage = currentSettings.normalizedTargetPackage,
        )
        val lines = filtered.elements.map { el ->
            val label = listOfNotNull(el.title, el.label, el.placeholder, el.value, el.id)
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
            "#${el.n} ${el.role}${if (label.isNotEmpty()) " \"$label\"" else ""}"
        }
        return filtered.elements to lines.joinToString("\n").take(maxChars)
    }

    private fun handleOfflineDemoPrompt(prompt: String) {
        val cmdId = "demo-${nextCmdRef.getAndIncrement()}"
        val elements = axTables["demo"].orEmpty()
        val instant = InstantCommandParser.parse(prompt)

        if (instant != null && instant.isReadScreen) {
            val preview = elements.joinToString(", ") { "#${it.n} ${it.role} \"${it.title ?: it.placeholder ?: it.id ?: ""}\"" }
            val answer = "Offline dry-run screen scan (${elements.size} safe elements; passwords hidden): $preview."
            _state.update {
                it.copy(
                    statusLabel = "Offline Demo · Read Screen",
                    activeTaskTitle = prompt,
                    lastAnswer = answer,
                    overlayHighlight = "highlight ${elements.size} safe elements",
                    feed = it.feed +
                        entry(FeedKind.USER, prompt) +
                        entry(FeedKind.DRY_RUN, "[$cmdId] Step 1/2 · Privacy filter removed password & secret nodes.") +
                        entry(FeedKind.DRY_RUN, "[$cmdId] Step 2/2 · Visible: $preview") +
                        entry(FeedKind.AGENT, answer),
                )
            }
            onOverlayHighlight?.invoke("highlight ${elements.size} safe elements")
            if (currentSettings.voiceOutputEnabled) onSpeakText?.invoke(answer)
            return
        }

        val matched = if (instant?.targetElementNumber != null) {
            elements.firstOrNull { it.n == instant.targetElementNumber }
        } else {
            elements.firstOrNull { el ->
                val label = listOfNotNull(el.title, el.label, el.placeholder, el.id).joinToString(" ")
                label.isNotBlank() && prompt.lowercase().split(' ').any { word ->
                    word.length > 2 && label.lowercase().contains(word)
                }
            } ?: elements.firstOrNull { it.role == "button" || it.role == "field" }
        }

        val plannedLine = when {
            instant != null -> instant.commandLine
            matched?.n != null -> "press #${matched.n} (${matched.title ?: matched.placeholder ?: matched.role})"
            else -> "say \"Planned locally for: $prompt\""
        }
        val decision = CommandGuard.checkCommand(
            sessionMode = Mode.DRY_RUN,
            cmdMode = null,
            line = plannedLine,
            driveConsent = false,
            targetBound = true,
        )
        val step1 = "[$cmdId] Step 1/3 · Intent parsed (${if (instant != null) "instant 0-RAM command" else "AX element match"})."
        val step2 = "[$cmdId] Step 2/3 · CommandGuard (${decision.javaClass.simpleName}): `$plannedLine`."
        val step3 = "[$cmdId] Step 3/3 · Simulated highlight shown; zero input dispatched."
        val answer = when {
            instant != null ->
                "Offline dry-run plan for \"$prompt\": would run `${instant.commandLine}` (${instant.summary}). No input was executed."
            matched != null ->
                "Offline dry-run plan for \"$prompt\": would target #${matched.n} (${matched.role} \"${matched.title ?: matched.placeholder ?: ""}\"). Password fields stay stripped. No input was executed."
            else ->
                "Offline dry-run received \"$prompt\". No input was executed."
        }
        _state.update {
            it.copy(
                statusLabel = "Offline Demo · Planned",
                activeTaskTitle = prompt,
                lastAnswer = answer,
                overlayHighlight = plannedLine,
                feed = it.feed +
                    entry(FeedKind.USER, prompt) +
                    entry(FeedKind.DRY_RUN, step1) +
                    entry(FeedKind.DRY_RUN, step2) +
                    entry(FeedKind.DRY_RUN, step3) +
                    entry(FeedKind.AGENT, answer),
            )
        }
        onOverlayHighlight?.invoke(plannedLine)
        if (currentSettings.voiceOutputEnabled) {
            onSpeakText?.invoke(answer)
        }
    }

    private fun sendSessionCreate(ws: WebSocket) {
        val ownerToken = currentSettings.ownerToken?.takeIf { it.length >= 32 }
        val nonce = expectedOwnerNonce
        val appProof = if (ownerToken != null && nonce != null) {
            OwnerProof.proof(ownerToken, OwnerProof.Role.APP, nonce)
        } else {
            null
        }
        val create = SessionCreate(
            client = Protocol.CLIENT_NAME,
            displays = listOf(
                DisplayInfo(
                    id = currentDisplay.id,
                    widthPt = currentDisplay.widthPt,
                    heightPt = currentDisplay.heightPt,
                    scale = currentDisplay.density,
                    origin = listOf(0.0, 0.0),
                ),
            ),
            modes = Protocol.DEFAULT_MODES,
            mode = currentSettings.mode,
            inputBackend = when (currentSettings.mode) {
                Mode.DRY_RUN -> "dry-run"
                Mode.GUIDE -> "guide"
                Mode.BACKGROUND -> "accessibility"
                Mode.DRIVE -> "gesture"
            },
            targetApp = currentSettings.normalizedTargetPackage,
            capabilities = Protocol.DEFAULT_CAPABILITIES,
            driveConsent = currentSettings.driveConsentGranted,
            capture = currentSettings.captureScopeWire,
            confirmations = currentSettings.confirmationsEnabled,
            platform = Protocol.PLATFORM_ANDROID,
            ownerNonce = nonce,
            ownerProof = appProof,
        )
        sendEnvelope(ws, EventType.SESSION_CREATE, create)
    }

    private inline fun <reified T> sendEnvelope(ws: WebSocket, type: String, payload: T) {
        val json = ProtocolJson.encodeEnvelope(
            type = type,
            payload = payload,
            session = _state.value.sessionId,
            ts = sessionClock(),
        )
        ws.send(json)
    }

    private fun sessionClock(): Double = (clockSec() - sessionStartClockSec).coerceAtLeast(0.0)

    private fun failWithError(message: String) {
        webSocket = null
        _state.update {
            it.copy(
                connectionState = ConnectionState.ERROR,
                statusLabel = "Error",
                errorMessage = message,
                consentGranted = false,
                feed = it.feed + entry(FeedKind.ERROR, message),
            )
        }
    }

    private fun appendFeed(kind: FeedKind, text: String) {
        _state.update { it.copy(feed = (it.feed + entry(kind, text)).takeLast(120)) }
    }

    private fun entry(kind: FeedKind, text: String): FeedEntry =
        FeedEntry(id = nextFeedId.getAndIncrement(), kind = kind, text = text)

    private inner class SessionSocketListener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            sendSessionCreate(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleIncomingEnvelope(text, webSocket)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (killSwitch.isStopped) return
            failWithError(t.message ?: "WebSocket connection failed")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (killSwitch.isStopped) return
            _state.update {
                if (it.connectionState == ConnectionState.STOPPED || it.connectionState == ConnectionState.ERROR) {
                    it
                } else {
                    it.copy(
                        connectionState = ConnectionState.DISCONNECTED,
                        statusLabel = "Disconnected",
                        consentGranted = false,
                        feed = it.feed + entry(FeedKind.SYSTEM, "Session closed ($code): ${reason.ifEmpty { "done" }}"),
                    )
                }
            }
        }
    }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        internal fun parseAndroidAction(line: String): AxAction? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split(Regex("\\s+"))
            val verb = parts[0].lowercase()
            return when (verb) {
                "back" -> AxAction.Back
                "home" -> AxAction.Home
                "app_switch", "recents" -> AxAction.AppSwitch
                "focus" -> AxAction.Focus
                "open", "launch" -> {
                    val appName = trimmed.substringAfter(' ', "").trim().trim('"', '\'')
                    if (appName.isEmpty()) return null
                    AxAction.OpenApp(appName)
                }
                "press", "click", "tap" -> {
                    if (parts.size >= 3 && !parts[1].startsWith("#")) {
                        val x = parts[1].toFloatOrNull() ?: return null
                        val y = parts[2].toFloatOrNull() ?: return null
                        AxAction.TapAt(x, y)
                    } else {
                        AxAction.Click
                    }
                }
                "type", "set_text" -> {
                    val quoted = Regex("\"((?:\\\\.|[^\"])*)\"").find(trimmed)?.groupValues?.get(1)
                    val value = quoted ?: parts.drop(1).filterNot { it.startsWith("#") }.joinToString(" ")
                    AxAction.SetText(value.replace("\\\"", "\""))
                }
                "scroll" -> {
                    val dx = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val dy = parts.getOrNull(2)?.toIntOrNull() ?: 0
                    AxAction.Scroll(dx, dy)
                }
                else -> null
            }
        }
    }
}
