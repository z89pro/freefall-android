package dev.freefall.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dev.freefall.android.accessibility.AccessibilityBridge
import dev.freefall.android.accessibility.FreefallAccessibilityService
import dev.freefall.android.capture.MediaProjectionCaptureBackend
import dev.freefall.android.capture.ScreenCaptureService
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.core.ConsentPersistence
import dev.freefall.android.core.ConsentStore
import dev.freefall.android.creator.CreatorStudio
import dev.freefall.android.direct.AndroidKeystoreApiKeyStore
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.DirectProviderClient
import dev.freefall.android.direct.KeyTestResult
import dev.freefall.android.overlay.CompanionOverlayService
import dev.freefall.android.overlay.OverlayPillState
import dev.freefall.android.protocol.Mode
import dev.freefall.android.protocol.Protocol
import dev.freefall.android.session.ConnectionState
import dev.freefall.android.session.FreefallSessionClient
import dev.freefall.android.ui.ConfirmRequestDialog
import dev.freefall.android.ui.ConsentDisclosureDialog
import dev.freefall.android.ui.MainScreen
import dev.freefall.android.ui.PermissionReadiness
import dev.freefall.android.ui.theme.FreefallTheme
import dev.freefall.android.voice.SpokenReplyManager
import dev.freefall.android.voice.VoiceInputManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Single-activity host for the Freefall Android client.
 * Wires runtime permissions, MediaProjection foreground capture, AccessibilityService bridge,
 * push-to-talk speech input, opt-in spoken replies, optional floating overlay,
 * Android Keystore API key storage, direct HTTPS / local model client, offline Creator Studio,
 * and session client.
 */
class MainActivity : ComponentActivity() {

    private lateinit var consentStore: ConsentStore
    private lateinit var apiKeyStore: AndroidKeystoreApiKeyStore
    private lateinit var directProviderClient: DirectProviderClient
    private lateinit var creatorStudio: CreatorStudio
    private lateinit var accessibilityBridge: AccessibilityBridge
    private lateinit var captureBackend: MediaProjectionCaptureBackend
    private lateinit var sessionClient: FreefallSessionClient
    private lateinit var voiceInput: VoiceInputManager
    private lateinit var spokenReply: SpokenReplyManager

    private var settings by mutableStateOf(AgentSettings())
    private var permissions by mutableStateOf(PermissionReadiness())
    private var acceptedRecipientsCount by mutableStateOf(0)
    private var configuredProviders by mutableStateOf<Set<DirectProvider>>(emptySet())
    private var pendingVoiceStart = false

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val data = result.data!!
            ScreenCaptureService.setPendingProjection(result.resultCode, data)
            captureBackend.setProjectionGrant(result.resultCode, data)
            refreshPermissions()
            val ui = sessionClient.state.value
            if (ui.connectionState == ConnectionState.CONNECTED &&
                ui.consentGranted &&
                !ui.isOfflineDemo &&
                !settings.lowRamMode
            ) {
                startCaptureIfPermitted()
            }
        }
    }

    private val recordAudioLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshPermissions()
        if (granted && pendingVoiceStart) {
            pendingVoiceStart = false
            beginPushToTalk()
        } else {
            pendingVoiceStart = false
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        consentStore = ConsentStore(SharedPreferencesConsentPersistence(this))
        apiKeyStore = AndroidKeystoreApiKeyStore(this)
        directProviderClient = DirectProviderClient(FreefallSessionClient.defaultOkHttpClient())
        creatorStudio = CreatorStudio.fromAssets(this)

        settings = loadSettings()
        acceptedRecipientsCount = consentStore.acceptedRecipients()?.size ?: 0
        configuredProviders = apiKeyStore.configuredProviders()

        voiceInput = VoiceInputManager(this)
        spokenReply = SpokenReplyManager(this).apply {
            setEnabled(settings.voiceOutputEnabled)
        }
        accessibilityBridge = AccessibilityBridge()
        captureBackend = MediaProjectionCaptureBackend(
            context = this,
            onProjectionStopped = { reason ->
                runOnUiThread {
                    ScreenCaptureService.stop(this)
                    refreshPermissions()
                    if (sessionClient.state.value.connectionState == ConnectionState.CONNECTED) {
                        sessionClient.emergencyStop(reason)
                    }
                }
            },
        )
        sessionClient = FreefallSessionClient(
            consentStore = consentStore,
            accessibilityBackend = accessibilityBridge,
            screenCaptureBackend = captureBackend,
            apiKeyStore = apiKeyStore,
            directProviderClient = directProviderClient,
            onSpeakText = { text ->
                if (settings.voiceOutputEnabled) {
                    spokenReply.speak(text)
                }
            },
            onOverlayHighlight = { highlight ->
                pushOverlayState(highlightOverride = highlight)
            },
            onEmergencyStop = {
                voiceInput.cancel()
                spokenReply.stop()
                ScreenCaptureService.stop(this)
                CompanionOverlayService.hide(this)
                refreshPermissions()
            },
        )
        sessionClient.setInteractiveUi(true)

        ScreenCaptureService.onStopRequested = { reason ->
            runOnUiThread { sessionClient.emergencyStop(reason) }
        }
        CompanionOverlayService.onStopRequested = { reason ->
            runOnUiThread { sessionClient.emergencyStop(reason) }
        }

        refreshPermissions()

        setContent {
            FreefallTheme {
                val uiState by sessionClient.state.collectAsState()
                val voiceState by voiceInput.state.collectAsState()
                val axConnected by FreefallAccessibilityService.isConnected.collectAsState()
                val captureRunning by ScreenCaptureService.isRunning.collectAsState()

                LaunchedEffect(axConnected, captureRunning) {
                    refreshPermissions()
                }

                // Begin screen capture automatically ONLY after consent disclosure is accepted.
                LaunchedEffect(uiState.connectionState, uiState.consentGranted, uiState.isOfflineDemo, settings.lowRamMode) {
                    if (uiState.connectionState == ConnectionState.CONNECTED &&
                        uiState.consentGranted &&
                        !uiState.isOfflineDemo
                    ) {
                        val shouldCapture = uiState.connectionMode == ConnectionMode.HOST_BRAIN || !settings.lowRamMode
                        if (shouldCapture && captureBackend.hasProjectionGrant() && !captureBackend.isCapturing) {
                            startCaptureIfPermitted()
                        }
                        if (accessibilityBridge.isAvailable && uiState.connectionMode == ConnectionMode.HOST_BRAIN) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                sessionClient.sendAxElements()
                            }
                        }
                    }
                    syncOverlayVisibility(uiState.connectionState, uiState.isOfflineDemo)
                    pushOverlayState()
                }

                LaunchedEffect(uiState.statusLabel, uiState.lastAnswer, uiState.overlayHighlight, uiState.mode) {
                    pushOverlayState()
                }

                MainScreen(
                    uiState = uiState,
                    settings = settings,
                    permissions = permissions,
                    voiceState = voiceState,
                    isScreenSharing = captureRunning,
                    acceptedRecipientsCount = acceptedRecipientsCount,
                    configuredProviders = configuredProviders,
                    creatorStudio = creatorStudio,
                    onConnect = { connectSession(settings) },
                    onConnectWithSettings = { updated ->
                        applySettings(updated)
                        sessionClient.updateSettings(settings)
                        connectSession(settings)
                    },
                    onStartDemo = { startOfflineDemo() },
                    onDisconnect = { disconnectSession() },
                    onEmergencyStop = { sessionClient.emergencyStop("Stopped by user") },
                    onSelectMode = { mode, driveConsent ->
                        val updated = settings.copy(
                            mode = mode,
                            driveConsentGranted = driveConsent,
                        )
                        applySettings(updated)
                        sessionClient.updateMode(mode, driveConsent)
                    },
                    onSendPrompt = { prompt ->
                        spokenReply.stop()
                        sessionClient.sendText(prompt, spoken = false)
                    },
                    onTogglePushToTalk = { togglePushToTalk() },
                    onRequestScreenCapture = { requestScreenCapture() },
                    onOpenAccessibilitySettings = { openAccessibilitySettings() },
                    onRequestMicrophone = { requestMicrophonePermission(startAfterGrant = false) },
                    onRequestNotifications = { requestNotificationPermission() },
                    onRequestOverlay = { requestOverlayPermission() },
                    onSaveSettings = { updated ->
                        applySettings(updated)
                        sessionClient.updateSettings(settings)
                        syncOverlayVisibility(uiState.connectionState, uiState.isOfflineDemo)
                    },
                    onSaveApiKey = { provider, key ->
                        apiKeyStore.saveKey(provider, key)
                        configuredProviders = apiKeyStore.configuredProviders()
                    },
                    onDeleteApiKey = { provider ->
                        apiKeyStore.deleteKey(provider)
                        configuredProviders = apiKeyStore.configuredProviders()
                    },
                    onTestConnection = { config, keyOverride ->
                        testDirectConnection(config, keyOverride)
                    },
                    onRevokeConsent = {
                        consentStore.revokeAll()
                        acceptedRecipientsCount = 0
                    },
                )

                uiState.pendingDisclosure?.let { report ->
                    ConsentDisclosureDialog(
                        report = report,
                        onAccept = {
                            sessionClient.acceptPendingDisclosure()
                            acceptedRecipientsCount = consentStore.acceptedRecipients()?.size ?: 0
                            val shouldCapture = uiState.connectionMode == ConnectionMode.HOST_BRAIN || !settings.lowRamMode
                            if (shouldCapture) {
                                if (captureBackend.hasProjectionGrant() && !captureBackend.isCapturing) {
                                    startCaptureIfPermitted()
                                } else if (!captureBackend.hasProjectionGrant() &&
                                    uiState.connectionMode == ConnectionMode.HOST_BRAIN
                                ) {
                                    requestScreenCapture()
                                }
                            }
                        },
                        onDecline = {
                            sessionClient.declinePendingDisclosure()
                            ScreenCaptureService.stop(this)
                        },
                    )
                }

                uiState.pendingConfirm?.let { confirm ->
                    ConfirmRequestDialog(
                        request = confirm,
                        onApprove = { sessionClient.replyConfirm(confirm.confirmId, approved = true) },
                        onDeny = { sessionClient.replyConfirm(confirm.confirmId, approved = false) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sessionClient.setInteractiveUi(true)
        refreshPermissions()
        configuredProviders = apiKeyStore.configuredProviders()
        voiceInput.refreshAvailability()
    }

    override fun onDestroy() {
        sessionClient.setInteractiveUi(false)
        ScreenCaptureService.onStopRequested = null
        CompanionOverlayService.onStopRequested = null
        voiceInput.release()
        spokenReply.release()
        if (isFinishing) {
            captureBackend.stop()
            ScreenCaptureService.stop(this)
            CompanionOverlayService.hide(this)
            sessionClient.disconnect(resetStatus = false)
        }
        super.onDestroy()
    }

    private suspend fun testDirectConnection(config: DirectApiConfig, keyOverride: String): KeyTestResult {
        val key = if (config.provider.requiresApiKey) {
            keyOverride.trim().ifEmpty { apiKeyStore.getKey(config.provider).orEmpty() }
        } else {
            ""
        }
        return directProviderClient.testKey(config, key)
    }

    private fun connectSession(targetSettings: AgentSettings) {
        spokenReply.stop()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            requestNotificationPermission()
        }
        sessionClient.connect(targetSettings.sanitized(), captureBackend.displayInfo())
    }

    private fun startOfflineDemo() {
        spokenReply.stop()
        ScreenCaptureService.stop(this)
        sessionClient.startOfflineDemo(settings.copy(mode = Mode.DRY_RUN))
    }

    private fun disconnectSession() {
        voiceInput.cancel()
        spokenReply.stop()
        captureBackend.stop()
        ScreenCaptureService.stop(this)
        CompanionOverlayService.hide(this)
        sessionClient.disconnect(resetStatus = true)
        refreshPermissions()
    }

    private fun togglePushToTalk() {
        if (voiceInput.state.value.isListening) {
            voiceInput.stopListening()
            return
        }
        spokenReply.stop()
        if (!voiceInput.hasRecordAudioPermission()) {
            requestMicrophonePermission(startAfterGrant = true)
            return
        }
        beginPushToTalk()
    }

    private fun beginPushToTalk() {
        voiceInput.startListening { transcript ->
            if (transcript.isNotBlank()) {
                sessionClient.sendText(transcript, spoken = true)
            }
        }
    }

    private fun startCaptureIfPermitted() {
        if (!captureBackend.hasProjectionGrant()) return
        ScreenCaptureService.start(this)
        lifecycleScope.launch(Dispatchers.Default) {
            ScreenCaptureService.isRunning.first { it }
            captureBackend.start(settings) { frame ->
                sessionClient.sendFrame(frame)
            }
        }
    }

    private fun requestScreenCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            requestNotificationPermission()
        }
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching {
            mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun requestMicrophonePermission(startAfterGrant: Boolean) {
        pendingVoiceStart = startAfterGrant
        recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun refreshPermissions() {
        permissions = PermissionReadiness(
            screenCaptureReady = captureBackend.hasProjectionGrant() || ScreenCaptureService.isRunning.value,
            accessibilityReady = accessibilityBridge.isAvailable,
            microphoneReady = voiceInput.hasRecordAudioPermission(),
            notificationsReady = hasNotificationPermission(),
            notificationsRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
            overlayReady = Settings.canDrawOverlays(this),
        )
    }

    private fun syncOverlayVisibility(connectionState: ConnectionState, isOfflineDemo: Boolean) {
        val active = connectionState == ConnectionState.CONNECTED || isOfflineDemo
        if (settings.overlayEnabled && active && Settings.canDrawOverlays(this)) {
            CompanionOverlayService.show(this)
        } else {
            CompanionOverlayService.hide(this)
        }
    }

    private fun pushOverlayState(highlightOverride: String? = null) {
        val ui = sessionClient.state.value
        val active = ui.connectionState == ConnectionState.CONNECTED || ui.isOfflineDemo
        CompanionOverlayService.update(
            OverlayPillState(
                statusLabel = ui.statusLabel,
                mode = ui.mode,
                answerSnippet = ui.lastAnswer,
                highlightLabel = highlightOverride ?: ui.overlayHighlight,
                isActive = active,
            ),
        )
    }

    private fun applySettings(updated: AgentSettings) {
        val sanitized = updated.sanitized()
        settings = sanitized
        spokenReply.setEnabled(sanitized.voiceOutputEnabled)
        saveSettings(sanitized)
    }

    private fun loadSettings(): AgentSettings {
        val prefs = getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
        val savedMode = prefs.getString(KEY_MODE, Mode.DRY_RUN.wireName)
            ?.let { Mode.fromWire(it) }
            ?: Mode.DRY_RUN
        val savedConnMode = prefs.getString(KEY_CONNECTION_MODE, ConnectionMode.HOST_BRAIN.name)
            ?.let { runCatching { ConnectionMode.valueOf(it) }.getOrNull() }
            ?: ConnectionMode.HOST_BRAIN
        val savedProvider = prefs.getString(KEY_DIRECT_PROVIDER, DirectProvider.GEMINI.name)
            ?.let { runCatching { DirectProvider.valueOf(it) }.getOrNull() }
            ?: DirectProvider.GEMINI
        return AgentSettings(
            brainUrl = prefs.getString(KEY_BRAIN_URL, Protocol.DEFAULT_URL) ?: Protocol.DEFAULT_URL,
            mode = savedMode,
            maxFrameWidth = prefs.getInt(KEY_MAX_WIDTH, 1280),
            privateAppPackage = prefs.getString(KEY_PRIVATE_PACKAGE, "") ?: "",
            voiceOutputEnabled = prefs.getBoolean(KEY_VOICE_OUTPUT, false),
            overlayEnabled = prefs.getBoolean(KEY_OVERLAY_ENABLED, false),
            confirmationsEnabled = prefs.getBoolean(KEY_CONFIRMATIONS, true),
            driveConsentGranted = prefs.getBoolean(KEY_DRIVE_CONSENT, false),
            connectionMode = savedConnMode,
            directProvider = savedProvider,
            directModel = prefs.getString(KEY_DIRECT_MODEL, savedProvider.defaultModel) ?: savedProvider.defaultModel,
            directCustomBaseUrl = prefs.getString(KEY_DIRECT_CUSTOM_BASE_URL, "") ?: "",
            lowRamMode = prefs.getBoolean(KEY_LOW_RAM_MODE, false),
        ).sanitized()
    }

    private fun saveSettings(s: AgentSettings) {
        getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BRAIN_URL, s.brainUrl)
            .putString(KEY_MODE, s.mode.wireName)
            .putInt(KEY_MAX_WIDTH, s.maxFrameWidth)
            .putString(KEY_PRIVATE_PACKAGE, s.privateAppPackage)
            .putBoolean(KEY_VOICE_OUTPUT, s.voiceOutputEnabled)
            .putBoolean(KEY_OVERLAY_ENABLED, s.overlayEnabled)
            .putBoolean(KEY_CONFIRMATIONS, s.confirmationsEnabled)
            .putBoolean(KEY_DRIVE_CONSENT, s.driveConsentGranted)
            .putString(KEY_CONNECTION_MODE, s.connectionMode.name)
            .putString(KEY_DIRECT_PROVIDER, s.directProvider.name)
            .putString(KEY_DIRECT_MODEL, s.directModel)
            .putString(KEY_DIRECT_CUSTOM_BASE_URL, s.directCustomBaseUrl)
            .putBoolean(KEY_LOW_RAM_MODE, s.lowRamMode)
            .apply()
    }

    private class SharedPreferencesConsentPersistence(context: Context) : ConsentPersistence {
        private val prefs = context.applicationContext
            .getSharedPreferences(PREFS_CONSENT, Context.MODE_PRIVATE)

        override fun loadAccepted(): Set<String>? {
            if (!prefs.getBoolean(KEY_HAS_ACCEPTED, false)) return null
            return prefs.getStringSet(KEY_ACCEPTED_RECIPIENTS, emptySet())?.toSet() ?: emptySet()
        }

        override fun saveAccepted(accepted: Set<String>) {
            prefs.edit()
                .putBoolean(KEY_HAS_ACCEPTED, true)
                .putStringSet(KEY_ACCEPTED_RECIPIENTS, accepted.toSet())
                .apply()
        }

        override fun clear() {
            prefs.edit().clear().apply()
        }
    }

    companion object {
        private const val PREFS_SETTINGS = "freefall_settings"
        private const val PREFS_CONSENT = "freefall_consent"
        private const val KEY_BRAIN_URL = "brain_url"
        private const val KEY_MODE = "mode"
        private const val KEY_MAX_WIDTH = "max_width"
        private const val KEY_PRIVATE_PACKAGE = "private_package"
        private const val KEY_VOICE_OUTPUT = "voice_output"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_CONFIRMATIONS = "confirmations"
        private const val KEY_DRIVE_CONSENT = "drive_consent"
        private const val KEY_CONNECTION_MODE = "connection_mode"
        private const val KEY_DIRECT_PROVIDER = "direct_provider"
        private const val KEY_DIRECT_MODEL = "direct_model"
        private const val KEY_DIRECT_CUSTOM_BASE_URL = "direct_custom_base_url"
        private const val KEY_LOW_RAM_MODE = "low_ram_mode"
        private const val KEY_HAS_ACCEPTED = "has_accepted"
        private const val KEY_ACCEPTED_RECIPIENTS = "accepted_recipients"
    }
}
