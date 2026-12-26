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
import dev.freefall.android.direct.AndroidKeystoreApiKeyStore
import dev.freefall.android.direct.ApiKeyStore
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.CustomProviderJson
import dev.freefall.android.direct.CustomProviderProfile
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.DirectProviderClient
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.KeyTestResult
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.offline.HfDownloadProgress
import dev.freefall.android.offline.HfDownloadStatus
import dev.freefall.android.offline.HfModelDownloader
import dev.freefall.android.offline.HfModelFile
import dev.freefall.android.offline.HfRepoListResult
import dev.freefall.android.offline.LocalModelFile
import dev.freefall.android.offline.SttEngine
import dev.freefall.android.offline.VoiceEngineConfig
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * Single-activity host for the Freefall Android client.
 * Wires runtime permissions, MediaProjection foreground capture, AccessibilityService bridge,
 * voice-first speech input (language + continuous loop), opt-in spoken replies, optional overlay,
 * Android Keystore API key slots (including named Custom Providers and optional HF token),
 * auto model fetch/ping client, Hugging Face model downloader, and session client.
 */
class MainActivity : ComponentActivity() {

    private lateinit var consentStore: ConsentStore
    private lateinit var apiKeyStore: AndroidKeystoreApiKeyStore
    private lateinit var directProviderClient: DirectProviderClient
    private lateinit var hfDownloader: HfModelDownloader
    private lateinit var modelsDir: File
    private lateinit var accessibilityBridge: AccessibilityBridge
    private lateinit var captureBackend: MediaProjectionCaptureBackend
    private lateinit var sessionClient: FreefallSessionClient
    private lateinit var voiceInput: VoiceInputManager
    private lateinit var spokenReply: SpokenReplyManager

    private var settings by mutableStateOf(AgentSettings())
    private var permissions by mutableStateOf(PermissionReadiness())
    private var acceptedRecipientsCount by mutableStateOf(0)
    private var configuredProviders by mutableStateOf<Set<DirectProvider>>(emptySet())
    private var customProfiles by mutableStateOf<List<CustomProviderProfile>>(emptyList())
    private var configuredCustomProfileIds by mutableStateOf<Set<String>>(emptySet())
    private var hasHfToken by mutableStateOf(false)
    private var localModelFiles by mutableStateOf<List<LocalModelFile>>(emptyList())
    private var activeDownload by mutableStateOf<HfDownloadProgress?>(null)
    private var downloadJob: Job? = null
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
                (ui.connectionMode == ConnectionMode.HOST_BRAIN || !settings.lowRamMode)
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
        val okHttp = FreefallSessionClient.defaultOkHttpClient()
        directProviderClient = DirectProviderClient(okHttp)
        hfDownloader = HfModelDownloader(okHttp)
        modelsDir = File(filesDir, "models").apply { mkdirs() }

        settings = loadSettings()
        customProfiles = loadCustomProfiles()
        acceptedRecipientsCount = consentStore.acceptedRecipients()?.size ?: 0
        refreshKeyStates()
        refreshLocalModels()

        voiceInput = VoiceInputManager(this).apply {
            configure(settings.sttLanguage, settings.continuousVoiceLoop)
        }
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
                    customProfiles = customProfiles,
                    configuredCustomProfileIds = configuredCustomProfileIds,
                    hasHfToken = hasHfToken,
                    localModelFiles = localModelFiles,
                    activeDownload = activeDownload,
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
                        refreshKeyStates()
                    },
                    onDeleteApiKey = { provider ->
                        apiKeyStore.deleteKey(provider)
                        refreshKeyStates()
                    },
                    onSaveCustomProfile = { profile, newKey ->
                        if (!newKey.isNullOrBlank()) {
                            apiKeyStore.saveKeyForId(ApiKeyStore.customKeySlot(profile.id), newKey)
                        }
                        val next = customProfiles.filterNot { it.id == profile.id } + profile
                        customProfiles = next
                        saveCustomProfiles(next)
                        refreshKeyStates()
                    },
                    onDeleteCustomProfile = { profileId ->
                        apiKeyStore.deleteKeyForId(ApiKeyStore.customKeySlot(profileId))
                        val next = customProfiles.filterNot { it.id == profileId }
                        customProfiles = next
                        saveCustomProfiles(next)
                        if (settings.customProviderId == profileId) {
                            applySettings(
                                settings.copy(
                                    directProvider = DirectProvider.GEMINI,
                                    directModel = DirectProvider.GEMINI.defaultModel,
                                    directCustomBaseUrl = "",
                                    customProviderId = "",
                                    customProviderName = "",
                                ),
                            )
                        }
                        refreshKeyStates()
                    },
                    onDeleteCustomKey = { profileId ->
                        apiKeyStore.deleteKeyForId(ApiKeyStore.customKeySlot(profileId))
                        refreshKeyStates()
                    },
                    onTestConnection = { config, keyOverride ->
                        directProviderClient.testKey(config, resolveKeyForConfig(config, keyOverride))
                    },
                    onFetchModels = { config, keyOverride ->
                        directProviderClient.fetchAndProbeModels(config, resolveKeyForConfig(config, keyOverride))
                    },
                    onProbeModel = { config, keyOverride, modelId ->
                        directProviderClient.probeModel(config, resolveKeyForConfig(config, keyOverride), modelId)
                    },
                    onSaveHfToken = { token ->
                        apiKeyStore.saveKeyForId(HF_TOKEN_SLOT, token)
                        refreshKeyStates()
                    },
                    onDeleteHfToken = {
                        apiKeyStore.deleteKeyForId(HF_TOKEN_SLOT)
                        refreshKeyStates()
                    },
                    onListHfFiles = { url, tokenOverride ->
                        val tok = tokenOverride?.takeIf { it.isNotBlank() } ?: apiKeyStore.getKeyForId(HF_TOKEN_SLOT)
                        hfDownloader.listRepoModelFiles(url, tok)
                    },
                    onDownloadHfFile = { file, tokenOverride ->
                        startHfDownload(file, tokenOverride)
                    },
                    onCancelHfDownload = {
                        downloadJob?.cancel()
                        downloadJob = null
                    },
                    onDeleteLocalModel = { fileName ->
                        HfModelDownloader.deleteLocalModel(modelsDir, fileName)
                        refreshLocalModels()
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
        refreshKeyStates()
        refreshLocalModels()
        voiceInput.refreshAvailability()
    }

    override fun onPause() {
        // Always stop continuous mic loop when leaving the foreground app.
        if (voiceInput.state.value.isContinuousLoopActive) {
            voiceInput.cancel()
        }
        super.onPause()
    }

    override fun onDestroy() {
        downloadJob?.cancel()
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

    private fun resolveKeyForConfig(config: DirectApiConfig, keyOverride: String): String {
        if (!config.provider.requiresApiKey) return ""
        val trimmedOverride = keyOverride.trim()
        if (trimmedOverride.isNotEmpty()) return trimmedOverride
        if (config.provider == DirectProvider.CUSTOM_OPENAI && config.customProviderId.isNotBlank()) {
            return apiKeyStore.getKeyForId(ApiKeyStore.customKeySlot(config.customProviderId)).orEmpty()
        }
        return apiKeyStore.getKey(config.provider).orEmpty()
    }

    private fun startHfDownload(file: HfModelFile, tokenOverride: String?) {
        downloadJob?.cancel()
        val tok = tokenOverride?.takeIf { it.isNotBlank() } ?: apiKeyStore.getKeyForId(HF_TOKEN_SLOT)
        downloadJob = lifecycleScope.launch {
            hfDownloader.downloadFile(file.downloadUrl, modelsDir, file.fileName, tok).collect { progress ->
                activeDownload = progress
                if (progress.status == HfDownloadStatus.COMPLETED) {
                    refreshLocalModels()
                }
            }
        }
    }

    private fun refreshKeyStates() {
        configuredProviders = apiKeyStore.configuredProviders()
        configuredCustomProfileIds = customProfiles
            .filter { apiKeyStore.hasKeyForId(ApiKeyStore.customKeySlot(it.id)) }
            .map { it.id }
            .toSet()
        hasHfToken = apiKeyStore.hasKeyForId(HF_TOKEN_SLOT)
    }

    private fun refreshLocalModels() {
        localModelFiles = HfModelDownloader.listLocalModels(modelsDir)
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
        if (voiceInput.state.value.isListening || voiceInput.state.value.isContinuousLoopActive) {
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
        voiceInput.startListening(
            languageTag = settings.sttLanguage,
            continuousLoop = settings.continuousVoiceLoop,
        ) { transcript ->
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
        voiceInput.configure(sanitized.sttLanguage, sanitized.continuousVoiceLoop)
        saveSettings(sanitized)
    }

    private fun loadCustomProfiles(): List<CustomProviderProfile> {
        val raw = getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PROFILES, null)
        return CustomProviderJson.decodeProfiles(raw)
    }

    private fun saveCustomProfiles(profiles: List<CustomProviderProfile>) {
        getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_PROFILES, CustomProviderJson.encodeProfiles(profiles))
            .apply()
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
        val savedStt = prefs.getString(KEY_STT_ENGINE, SttEngine.ANDROID_OFFLINE.name)
            ?.let { runCatching { SttEngine.valueOf(it) }.getOrNull() }
            ?: SttEngine.ANDROID_OFFLINE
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
            customProviderId = prefs.getString(KEY_CUSTOM_PROVIDER_ID, "") ?: "",
            customProviderName = prefs.getString(KEY_CUSTOM_PROVIDER_NAME, "") ?: "",
            lowRamMode = prefs.getBoolean(KEY_LOW_RAM_MODE, false),
            sttEngine = savedStt,
            sttLanguage = prefs.getString(KEY_STT_LANGUAGE, VoiceEngineConfig.DEFAULT_STT_LANGUAGE)
                ?: VoiceEngineConfig.DEFAULT_STT_LANGUAGE,
            sttServerUrl = prefs.getString(KEY_STT_SERVER_URL, VoiceEngineConfig.DEFAULT_STT_SERVER_URL)
                ?: VoiceEngineConfig.DEFAULT_STT_SERVER_URL,
            continuousVoiceLoop = prefs.getBoolean(KEY_CONTINUOUS_VOICE_LOOP, false),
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
            .putString(KEY_CUSTOM_PROVIDER_ID, s.customProviderId)
            .putString(KEY_CUSTOM_PROVIDER_NAME, s.customProviderName)
            .putBoolean(KEY_LOW_RAM_MODE, s.lowRamMode)
            .putString(KEY_STT_ENGINE, s.sttEngine.name)
            .putString(KEY_STT_LANGUAGE, s.sttLanguage)
            .putString(KEY_STT_SERVER_URL, s.sttServerUrl)
            .putBoolean(KEY_CONTINUOUS_VOICE_LOOP, s.continuousVoiceLoop)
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
        private const val HF_TOKEN_SLOT = "hf:token"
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
        private const val KEY_CUSTOM_PROVIDER_ID = "custom_provider_id"
        private const val KEY_CUSTOM_PROVIDER_NAME = "custom_provider_name"
        private const val KEY_CUSTOM_PROFILES = "custom_profiles_json"
        private const val KEY_LOW_RAM_MODE = "low_ram_mode"
        private const val KEY_STT_ENGINE = "stt_engine"
        private const val KEY_STT_LANGUAGE = "stt_language"
        private const val KEY_STT_SERVER_URL = "stt_server_url"
        private const val KEY_CONTINUOUS_VOICE_LOOP = "continuous_voice_loop"
        private const val KEY_HAS_ACCEPTED = "has_accepted"
        private const val KEY_ACCEPTED_RECIPIENTS = "accepted_recipients"
    }
}
