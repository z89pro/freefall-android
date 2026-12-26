package dev.freefall.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.CustomProviderProfile
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.KeyTestResult
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.offline.HfDownloadProgress
import dev.freefall.android.offline.HfDownloadStatus
import dev.freefall.android.offline.HfModelFile
import dev.freefall.android.offline.HfRepoListResult
import dev.freefall.android.offline.LocalModelFile
import dev.freefall.android.offline.SttEngine
import dev.freefall.android.offline.TinyModelCatalog
import dev.freefall.android.offline.TinyModelPreset
import dev.freefall.android.offline.VoiceEngineConfig
import dev.freefall.android.protocol.Protocol
import dev.freefall.android.ui.theme.FreefallColors
import kotlinx.coroutines.launch

private enum class SetupSubTab(val label: String) {
    CLOUD_API("Cloud API"),
    OFFLINE_HF("Offline & HF"),
    VOICE_STT("Voice STT"),
}

private val BUILTIN_CLOUD_PROVIDERS = listOf(
    DirectProvider.GEMINI,
    DirectProvider.OPENAI,
    DirectProvider.ANTHROPIC,
    DirectProvider.OPENROUTER,
)

/**
 * Clean 3-sub-tab Setup hub:
 * - Cloud API: built-in providers + named custom providers + auto Fetch & Ping model dropdown + Host Brain
 * - Offline & HF: Hugging Face link downloader, curated tiny <500 MB task models, local loopback runtime
 * - Voice STT: Android Offline SpeechRecognizer (with hands-free loop) vs local loopback Whisper/Sherpa-ONNX
 */
@Composable
fun SetupScreen(
    settings: AgentSettings,
    configuredProviders: Set<DirectProvider>,
    customProfiles: List<CustomProviderProfile>,
    configuredCustomProfileIds: Set<String>,
    hasHfToken: Boolean,
    localModelFiles: List<LocalModelFile>,
    activeDownload: HfDownloadProgress?,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onSaveCustomProfile: (CustomProviderProfile, String?) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onDeleteCustomKey: (String) -> Unit,
    onTestConnection: suspend (DirectApiConfig, String) -> KeyTestResult,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onSaveHfToken: (String) -> Unit,
    onDeleteHfToken: () -> Unit,
    onListHfFiles: suspend (String, String?) -> HfRepoListResult,
    onDownloadHfFile: (HfModelFile, String?) -> Unit,
    onCancelHfDownload: () -> Unit,
    onDeleteLocalModel: (String) -> Unit,
    onConnectNow: (AgentSettings) -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = FreefallColors.palette

    var activeSubTab by remember {
        mutableStateOf(
            when {
                settings.connectionMode == ConnectionMode.DIRECT_API && settings.directProvider.isLocal -> SetupSubTab.OFFLINE_HF
                else -> SetupSubTab.CLOUD_API
            },
        )
    }

    // Shared in-memory cache of fetched model catalogs per slot ("GEMINI", "LOCAL_OLLAMA", "custom:<id>", etc.)
    val catalogCache = remember { mutableStateMapOf<String, ModelCatalogResult>() }
    var editingCustomProfile by remember { mutableStateOf<CustomProviderProfile?>(null) }
    var showCustomSheet by remember { mutableStateOf(false) }

    if (showCustomSheet) {
        val editing = editingCustomProfile
        val cached = editing?.let { catalogCache["custom:${it.id}"] }
        CustomProviderSheet(
            existing = editing,
            hasSavedKey = editing != null && editing.id in configuredCustomProfileIds,
            cachedCatalog = cached,
            onFetchModels = onFetchModels,
            onProbeModel = onProbeModel,
            onCatalogUpdated = { id, res -> catalogCache["custom:$id"] = res },
            onSave = { profile, newKey ->
                onSaveCustomProfile(profile, newKey)
                val updated = settings.copy(
                    connectionMode = ConnectionMode.DIRECT_API,
                    directProvider = DirectProvider.CUSTOM_OPENAI,
                    directModel = profile.selectedModel.ifBlank { settings.directModel },
                    directCustomBaseUrl = profile.baseUrl,
                    customProviderId = profile.id,
                    customProviderName = profile.name,
                ).sanitized()
                onSaveSettings(updated)
            },
            onDeleteKey = onDeleteCustomKey,
            onDismiss = {
                showCustomSheet = false
                editingCustomProfile = null
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface),
    ) {
        // Header band
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.skyBrush)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Setup",
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (palette.isDark) Color.White else palette.ink,
                )
                Text(
                    text = "Cloud API keys, custom providers, tiny offline models & voice STT.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (palette.isDark) Color.White.copy(alpha = 0.85f) else palette.ink2,
                )
            }
        }

        // 3 clean segmented sub-tabs
        TabRow(
            selectedTabIndex = activeSubTab.ordinal,
            containerColor = palette.surface,
            contentColor = palette.accentText,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[activeSubTab.ordinal]),
                    color = palette.action,
                )
            },
        ) {
            SetupSubTab.entries.forEach { tab ->
                Tab(
                    selected = activeSubTab == tab,
                    onClick = { activeSubTab = tab },
                    text = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (activeSubTab == tab) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    },
                    selectedContentColor = palette.accentText,
                    unselectedContentColor = palette.ink2,
                )
            }
        }

        when (activeSubTab) {
            SetupSubTab.CLOUD_API -> CloudApiSubTab(
                settings = settings,
                configuredProviders = configuredProviders,
                customProfiles = customProfiles,
                configuredCustomProfileIds = configuredCustomProfileIds,
                catalogCache = catalogCache,
                onSaveSettings = onSaveSettings,
                onSaveApiKey = onSaveApiKey,
                onDeleteApiKey = onDeleteApiKey,
                onOpenAddCustom = {
                    editingCustomProfile = null
                    showCustomSheet = true
                },
                onOpenEditCustom = { profile ->
                    editingCustomProfile = profile
                    showCustomSheet = true
                },
                onSelectCustom = { profile ->
                    val updated = settings.copy(
                        connectionMode = ConnectionMode.DIRECT_API,
                        directProvider = DirectProvider.CUSTOM_OPENAI,
                        directModel = profile.selectedModel.ifBlank { DirectProvider.CUSTOM_OPENAI.defaultModel },
                        directCustomBaseUrl = profile.baseUrl,
                        customProviderId = profile.id,
                        customProviderName = profile.name,
                    ).sanitized()
                    onSaveSettings(updated)
                },
                onDeleteCustom = onDeleteCustomProfile,
                onTestConnection = onTestConnection,
                onFetchModels = onFetchModels,
                onProbeModel = onProbeModel,
                onConnectNow = onConnectNow,
                onStartDemo = onStartDemo,
            )

            SetupSubTab.OFFLINE_HF -> OfflineAndHfSubTab(
                settings = settings,
                hasHfToken = hasHfToken,
                localModelFiles = localModelFiles,
                activeDownload = activeDownload,
                catalogCache = catalogCache,
                onSaveSettings = onSaveSettings,
                onTestConnection = onTestConnection,
                onFetchModels = onFetchModels,
                onProbeModel = onProbeModel,
                onSaveHfToken = onSaveHfToken,
                onDeleteHfToken = onDeleteHfToken,
                onListHfFiles = onListHfFiles,
                onDownloadHfFile = onDownloadHfFile,
                onCancelHfDownload = onCancelHfDownload,
                onDeleteLocalModel = onDeleteLocalModel,
                onConnectNow = onConnectNow,
            )

            SetupSubTab.VOICE_STT -> VoiceSttSubTab(
                settings = settings,
                onSaveSettings = onSaveSettings,
            )
        }
    }
}

@Composable
private fun CloudApiSubTab(
    settings: AgentSettings,
    configuredProviders: Set<DirectProvider>,
    customProfiles: List<CustomProviderProfile>,
    configuredCustomProfileIds: Set<String>,
    catalogCache: MutableMap<String, ModelCatalogResult>,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onOpenAddCustom: () -> Unit,
    onOpenEditCustom: (CustomProviderProfile) -> Unit,
    onSelectCustom: (CustomProviderProfile) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onTestConnection: suspend (DirectApiConfig, String) -> KeyTestResult,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onConnectNow: (AgentSettings) -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var selectedProvider by remember(settings.directProvider) {
        mutableStateOf(
            if (settings.directProvider in BUILTIN_CLOUD_PROVIDERS) settings.directProvider else DirectProvider.GEMINI,
        )
    }
    var modelText by remember(settings.directModel) {
        mutableStateOf(
            if (settings.directProvider == selectedProvider) settings.directModel else selectedProvider.defaultModel,
        )
    }
    var apiKeyDraft by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var isFetching by remember { mutableStateOf(false) }
    var probingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<KeyTestResult?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var hostExpanded by remember { mutableStateOf(settings.connectionMode == ConnectionMode.HOST_BRAIN) }
    var brainUrl by remember(settings.brainUrl) { mutableStateOf(settings.brainUrl) }

    val slotKey = selectedProvider.name
    val hasStoredKey = selectedProvider in configuredProviders
    val cachedCatalog = catalogCache[slotKey]

    fun buildConfig(modelOverride: String = modelText): DirectApiConfig = DirectApiConfig(
        provider = selectedProvider,
        model = modelOverride.trim().ifEmpty { selectedProvider.defaultModel },
    )

    fun triggerFetch(keyOverride: String = apiKeyDraft.trim()) {
        isFetching = true
        statusNotice = null
        scope.launch {
            val result = onFetchModels(buildConfig(), keyOverride)
            catalogCache[slotKey] = result
            if (result.ok && !result.bestModelId.isNullOrBlank()) {
                modelText = result.bestModelId
                onSaveSettings(
                    settings.copy(
                        connectionMode = ConnectionMode.DIRECT_API,
                        directProvider = selectedProvider,
                        directModel = modelText,
                        customProviderId = "",
                        customProviderName = "",
                    ).sanitized(),
                )
            }
            isFetching = false
        }
    }

    LaunchedEffect(selectedProvider) {
        testResult = null
        statusNotice = null
        apiKeyDraft = ""
        showKey = false
        if (settings.directProvider == selectedProvider && settings.directModel.isNotBlank()) {
            modelText = settings.directModel
        } else {
            modelText = catalogCache[selectedProvider.name]?.bestModelId ?: selectedProvider.defaultModel
        }
        if (selectedProvider in configuredProviders && catalogCache[selectedProvider.name] == null) {
            triggerFetch("")
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Offline Demo quick banner
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onStartDemo),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(20.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Try Offline Demo (no key needed)", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        Text("Instant dry-run planner + 0-RAM commands", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                    }
                }
            }
        }

        // Built-in providers
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Built-in Platforms", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                BUILTIN_CLOUD_PROVIDERS.forEach { provider ->
                    val isActive = settings.connectionMode == ConnectionMode.DIRECT_API &&
                        settings.directProvider == provider &&
                        settings.customProviderId.isBlank()
                    val selected = selectedProvider == provider
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) palette.cardOn else palette.card,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) palette.action else palette.line.copy(alpha = 0.7f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedProvider = provider },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cloud,
                                contentDescription = null,
                                tint = if (selected) palette.accentText else palette.ink2,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = provider.displayName + if (isActive) " · Active" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) palette.accentText else palette.ink,
                                )
                                Text(
                                    text = provider.defaultHost,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink2,
                                )
                            }
                            if (provider in configuredProviders) {
                                Surface(shape = RoundedCornerShape(8.dp), color = palette.ok.copy(alpha = 0.14f)) {
                                    Text(
                                        text = "Key saved",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.ok,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // API key + Auto-Fetch & Ping Model Dropdown
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${selectedProvider.displayName} API Key & Model", style = MaterialTheme.typography.titleSmall, color = palette.ink)

                if (hasStoredKey) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.ok.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, palette.ok.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = palette.ok, modifier = Modifier.size(15.dp))
                                Text("Encrypted in Android Keystore", style = MaterialTheme.typography.labelMedium, color = palette.ok)
                            }
                            TextButton(
                                onClick = {
                                    onDeleteApiKey(selectedProvider)
                                    catalogCache.remove(slotKey)
                                    testResult = null
                                    statusNotice = "Deleted saved key for ${selectedProvider.displayName}."
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete key", tint = palette.danger, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("Delete", color = palette.danger, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = {
                        apiKeyDraft = it
                        statusNotice = null
                    },
                    label = {
                        Text(if (hasStoredKey) "Replace API Key" else "${selectedProvider.displayName} API Key")
                    },
                    placeholder = {
                        Text(if (hasStoredKey) "Leave blank to keep saved key" else "Paste key (${selectedProvider.keyHeaderName})")
                    },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                    if (pasted.isNotEmpty()) {
                                        apiKeyDraft = pasted
                                        onSaveApiKey(selectedProvider, pasted)
                                        statusNotice = "Saved key & fetching models…"
                                        triggerFetch(pasted)
                                        apiKeyDraft = ""
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste & Save key", tint = palette.ink2)
                            }
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showKey) "Hide key" else "Show key",
                                    tint = palette.ink2,
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.action,
                        unfocusedBorderColor = palette.line,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                    ),
                )

                Text(
                    text = "Get a key at ${selectedProvider.keyPortalHint}. Sent only to ${selectedProvider.defaultHost} over HTTPS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )

                // Model Dropdown Picker with Active/Inactive & Ping ms
                ModelDropdownPicker(
                    selectedModelId = modelText,
                    catalogResult = cachedCatalog,
                    isFetching = isFetching,
                    probingModelIds = probingIds,
                    fallbackModels = selectedProvider.presetModels,
                    label = "Model (auto-picks fastest active)",
                    fetchButtonLabel = "Fetch & Ping Models",
                    canFetch = apiKeyDraft.isNotBlank() || hasStoredKey,
                    onSelectModel = { newId ->
                        modelText = newId
                        onSaveSettings(
                            settings.copy(
                                connectionMode = ConnectionMode.DIRECT_API,
                                directProvider = selectedProvider,
                                directModel = newId,
                                customProviderId = "",
                                customProviderName = "",
                            ).sanitized(),
                        )
                    },
                    onFetchModels = { triggerFetch() },
                    onProbeModel = { modelId ->
                        probingIds = probingIds + modelId
                        scope.launch {
                            val probed = onProbeModel(buildConfig(modelId), apiKeyDraft.trim(), modelId)
                            catalogCache[slotKey] = mergeProbedModel(catalogCache[slotKey], probed)
                            probingIds = probingIds - modelId
                        }
                    },
                )

                val targetSettings = settings.copy(
                    connectionMode = ConnectionMode.DIRECT_API,
                    directProvider = selectedProvider,
                    directModel = modelText.trim().ifEmpty { selectedProvider.defaultModel },
                    directCustomBaseUrl = "",
                    customProviderId = "",
                    customProviderName = "",
                ).sanitized()

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val candidate = apiKeyDraft.trim()
                            if (candidate.isNotEmpty()) {
                                onSaveApiKey(selectedProvider, candidate)
                                apiKeyDraft = ""
                            }
                            onSaveSettings(targetSettings)
                            testing = true
                            testResult = null
                            scope.launch {
                                val res = onTestConnection(targetSettings.directConfig(), candidate)
                                testing = false
                                testResult = res
                                if (res.ok) {
                                    triggerFetch(candidate)
                                }
                            }
                        },
                        enabled = !testing && (apiKeyDraft.isNotBlank() || hasStoredKey),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.actionText)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Testing…")
                        } else {
                            Text("Save, Test & Fetch")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val candidate = apiKeyDraft.trim()
                            if (candidate.isNotEmpty()) {
                                onSaveApiKey(selectedProvider, candidate)
                                apiKeyDraft = ""
                            }
                            onConnectNow(targetSettings)
                        },
                        enabled = apiKeyDraft.isNotBlank() || hasStoredKey,
                        border = BorderStroke(1.dp, palette.line),
                    ) {
                        Text("Use & Go", color = palette.ink)
                    }
                }

                testResult?.let { result ->
                    TestResultBanner(result = result)
                }
                if (!statusNotice.isNullOrBlank()) {
                    Text(statusNotice.orEmpty(), style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                }
            }
        }

        // Named Custom Providers Section
        item {
            HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Custom Providers", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                    Text("Groq, DeepSeek, Together AI, or self-hosted /v1", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                }
                OutlinedButton(
                    onClick = onOpenAddCustom,
                    border = BorderStroke(1.dp, palette.action.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Custom", color = palette.accentText, style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (customProfiles.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "No custom providers added yet. Tap \"+ Add Custom\" to configure any OpenAI-compatible HTTPS or loopback endpoint with auto model fetch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    customProfiles.forEach { profile ->
                        val isActive = settings.connectionMode == ConnectionMode.DIRECT_API &&
                            settings.directProvider == DirectProvider.CUSTOM_OPENAI &&
                            settings.customProviderId == profile.id
                        val keySaved = profile.id in configuredCustomProfileIds
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) palette.cardOn else palette.card,
                            border = BorderStroke(
                                width = if (isActive) 1.5.dp else 1.dp,
                                color = if (isActive) palette.action else palette.line.copy(alpha = 0.7f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectCustom(profile) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = profile.name + if (isActive) " · Active" else "",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isActive) palette.accentText else palette.ink,
                                        )
                                        if (keySaved) {
                                            Text("Key saved", style = MaterialTheme.typography.labelSmall, color = palette.ok)
                                        }
                                    }
                                    Text(
                                        text = "${profile.baseUrl} · ${profile.selectedModel.ifBlank { "no model selected" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.ink2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { onOpenEditCustom(profile) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit ${profile.name}", tint = palette.ink2, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onDeleteCustom(profile.id) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${profile.name}", tint = palette.danger, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Collapsible Host Brain (PC WebSocket) card
        item {
            HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { hostExpanded = !hostExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Lan, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(18.dp))
                            Column {
                                Text("Host Brain (PC / Mac / Linux WebSocket)", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                Text("Use adb reverse tcp:8765 tcp:8765 over USB", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                            }
                        }
                        Text(if (hostExpanded) "Hide" else "Setup", style = MaterialTheme.typography.labelMedium, color = palette.accentText)
                    }
                    AnimatedVisibility(visible = hostExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = brainUrl,
                                onValueChange = { brainUrl = it },
                                label = { Text("Brain WebSocket URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.action,
                                    unfocusedBorderColor = palette.line,
                                    focusedContainerColor = palette.surface,
                                    unfocusedContainerColor = palette.surface,
                                ),
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AssistChip(onClick = { brainUrl = Protocol.DEFAULT_URL }, label = { Text("adb reverse: 127.0.0.1:8765") })
                                AssistChip(onClick = { brainUrl = "ws://10.0.2.2:8765/v1/session" }, label = { Text("Emulator: 10.0.2.2:8765") })
                            }
                            Button(
                                onClick = {
                                    onConnectNow(
                                        settings.copy(
                                            connectionMode = ConnectionMode.HOST_BRAIN,
                                            brainUrl = brainUrl.trim().ifEmpty { Protocol.DEFAULT_URL },
                                        ).sanitized(),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
                            ) {
                                Text("Save & Connect Host Brain")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineAndHfSubTab(
    settings: AgentSettings,
    hasHfToken: Boolean,
    localModelFiles: List<LocalModelFile>,
    activeDownload: HfDownloadProgress?,
    catalogCache: MutableMap<String, ModelCatalogResult>,
    onSaveSettings: (AgentSettings) -> Unit,
    onTestConnection: suspend (DirectApiConfig, String) -> KeyTestResult,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onSaveHfToken: (String) -> Unit,
    onDeleteHfToken: () -> Unit,
    onListHfFiles: suspend (String, String?) -> HfRepoListResult,
    onDownloadHfFile: (HfModelFile, String?) -> Unit,
    onCancelHfDownload: () -> Unit,
    onDeleteLocalModel: (String) -> Unit,
    onConnectNow: (AgentSettings) -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var hfUrl by remember { mutableStateOf("") }
    var hfTokenDraft by remember { mutableStateOf("") }
    var showHfToken by remember { mutableStateOf(false) }
    var showTokenSection by remember { mutableStateOf(false) }
    var pendingRetryFile by remember { mutableStateOf<HfModelFile?>(null) }
    var isListingHf by remember { mutableStateOf(false) }
    var hfListResult by remember { mutableStateOf<HfRepoListResult?>(null) }
    var copiedPathNotice by remember { mutableStateOf<String?>(null) }

    var localProvider by remember(settings.directProvider) {
        mutableStateOf(
            if (settings.directProvider.isLocal) settings.directProvider else DirectProvider.LOCAL_OLLAMA,
        )
    }
    var localBaseUrl by remember(settings.directCustomBaseUrl, localProvider) {
        mutableStateOf(
            if (settings.directProvider.isLocal && settings.directCustomBaseUrl.isNotBlank()) {
                settings.directCustomBaseUrl
            } else {
                localProvider.defaultBaseUrl
            },
        )
    }
    var localModel by remember(settings.directModel, localProvider) {
        mutableStateOf(
            if (settings.directProvider.isLocal && settings.directModel.isNotBlank()) {
                settings.directModel
            } else {
                localProvider.defaultModel
            },
        )
    }
    var lowRamMode by remember(settings.lowRamMode) { mutableStateOf(settings.lowRamMode) }
    var isFetchingLocal by remember { mutableStateOf(false) }
    var probingLocalIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var localTestResult by remember { mutableStateOf<KeyTestResult?>(null) }

    val localSlotKey = localProvider.name
    val localCatalog = catalogCache[localSlotKey]

    fun buildLocalConfig(modelOverride: String = localModel): DirectApiConfig = DirectApiConfig(
        provider = localProvider,
        model = modelOverride.trim().ifEmpty { localProvider.defaultModel },
        customBaseUrl = localBaseUrl.trim().ifEmpty { localProvider.defaultBaseUrl },
    )

    fun triggerLocalFetch() {
        isFetchingLocal = true
        scope.launch {
            val result = onFetchModels(buildLocalConfig(), "")
            catalogCache[localSlotKey] = result
            if (result.ok && !result.bestModelId.isNullOrBlank()) {
                localModel = result.bestModelId
            }
            isFetchingLocal = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 0-RAM instant commands note
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.ok.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, palette.ok.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = palette.ok, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Built-in Instant Commands — 0 MB extra RAM", style = MaterialTheme.typography.labelLarge, color = palette.ok)
                        Text(
                            "\"scroll down\", \"go back\", \"peeche jao\", \"go home\", \"tap #N\", \"type ...\", \"read screen\" work offline right now with no model download.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink,
                        )
                    }
                }
            }
        }

        // Hugging Face link downloader card
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Download from Hugging Face Link", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                    Text(
                        "Paste any repo, /blob/, or /resolve/ .gguf/.onnx/.litertlm link. Only HTTPS Hugging Face & CDN hosts are allowed. Weights run in llama.cpp / PocketPal / Ollama (never bundled in APK).",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2,
                    )
                    OutlinedTextField(
                        value = hfUrl,
                        onValueChange = { hfUrl = it },
                        label = { Text("Hugging Face URL") },
                        placeholder = { Text("https://huggingface.co/owner/repo") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { hfUrl = it }
                                },
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste link", tint = palette.ink2)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.action,
                            unfocusedBorderColor = palette.line,
                            focusedContainerColor = palette.surface,
                            unfocusedContainerColor = palette.surface,
                        ),
                    )
                    val listNeedsToken = hfListResult?.ok == false && hfListResult?.requiresToken == true
                    val downloadNeedsToken = activeDownload?.status == HfDownloadStatus.ERROR &&
                        (activeDownload.error?.contains("401") == true ||
                            activeDownload.error?.contains("403") == true ||
                            activeDownload.error?.contains("token", ignoreCase = true) == true)
                    val tokenPromptVisible = showTokenSection || listNeedsToken || downloadNeedsToken

                    Button(
                        onClick = {
                            val tokenToUse = hfTokenDraft.trim().takeIf { it.isNotEmpty() }
                            if (tokenToUse != null) {
                                onSaveHfToken(tokenToUse)
                                hfTokenDraft = ""
                            }
                            pendingRetryFile = null
                            isListingHf = true
                            scope.launch {
                                val res = onListHfFiles(hfUrl.trim(), tokenToUse)
                                hfListResult = res
                                if (!res.requiresToken) {
                                    showTokenSection = false
                                }
                                isListingHf = false
                            }
                        },
                        enabled = hfUrl.isNotBlank() && !isListingHf,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
                    ) {
                        if (isListingHf) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.actionText)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Listing files…")
                        } else {
                            Text("List / Fetch Model Files")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (hasHfToken) {
                                "No token needed for public models · Token saved"
                            } else {
                                "No token needed for public models."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink2,
                            modifier = Modifier.weight(1f),
                        )
                        if (hasHfToken) {
                            TextButton(
                                onClick = { showTokenSection = !showTokenSection },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    text = if (showTokenSection) "Hide token" else "Manage token",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accentText,
                                )
                            }
                        }
                    }

                    // Token box is hidden by default and auto-shown ONLY when Hugging Face replies 401/403 (or user opens Manage token).
                    if (tokenPromptVisible) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.warn.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, palette.warn.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = if (listNeedsToken || downloadNeedsToken) {
                                        "Server replied 401/403 — this repo is gated or private. Add a Hugging Face token to retry."
                                    } else {
                                        "Saved Hugging Face token (only sent if a repo asks for authentication)."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.warn,
                                )
                                OutlinedTextField(
                                    value = hfTokenDraft,
                                    onValueChange = { hfTokenDraft = it },
                                    label = { Text(if (hasHfToken) "Replace HF Token" else "Hugging Face Token") },
                                    placeholder = { Text(if (hasHfToken) "Saved securely in Keystore" else "hf_…") },
                                    singleLine = true,
                                    visualTransformation = if (showHfToken) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (hasHfToken) {
                                                IconButton(onClick = onDeleteHfToken) {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete HF token", tint = palette.danger, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                            IconButton(onClick = { showHfToken = !showHfToken }) {
                                                Icon(
                                                    imageVector = if (showHfToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                    contentDescription = "Toggle token visibility",
                                                    tint = palette.ink2,
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = palette.action,
                                        unfocusedBorderColor = palette.line,
                                        focusedContainerColor = palette.surface,
                                        unfocusedContainerColor = palette.surface,
                                    ),
                                )
                                Button(
                                    onClick = {
                                        val tokenToUse = hfTokenDraft.trim().takeIf { it.isNotEmpty() }
                                        if (tokenToUse != null) {
                                            onSaveHfToken(tokenToUse)
                                            hfTokenDraft = ""
                                        }
                                        val retryFile = pendingRetryFile
                                        if (downloadNeedsToken && retryFile != null) {
                                            onDownloadHfFile(retryFile, tokenToUse)
                                        } else if (hfUrl.isNotBlank()) {
                                            isListingHf = true
                                            scope.launch {
                                                val res = onListHfFiles(hfUrl.trim(), tokenToUse)
                                                hfListResult = res
                                                if (res.ok) showTokenSection = false
                                                isListingHf = false
                                            }
                                        }
                                    },
                                    enabled = hfTokenDraft.isNotBlank() && (hfUrl.isNotBlank() || pendingRetryFile != null),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
                                ) {
                                    Text("Save Token & Retry")
                                }
                            }
                        }
                    }

                    // Active download progress
                    activeDownload?.let { dl ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.cardOn,
                            border = BorderStroke(1.dp, palette.action.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = dl.fileName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (dl.status == HfDownloadStatus.DOWNLOADING) {
                                        IconButton(onClick = onCancelHfDownload, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Cancel download", tint = palette.danger, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                                if (dl.status == HfDownloadStatus.DOWNLOADING) {
                                    LinearProgressIndicator(
                                        progress = { dl.percent / 100f },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = palette.action,
                                    )
                                    val speedMb = String.format(java.util.Locale.US, "%.1f MB/s", dl.bytesPerSec / (1024.0 * 1024.0))
                                    Text("${dl.percent}% · $speedMb", style = MaterialTheme.typography.labelSmall, color = palette.ink2)
                                } else {
                                    val statusColor = when (dl.status) {
                                        HfDownloadStatus.COMPLETED -> palette.ok
                                        HfDownloadStatus.ERROR -> palette.danger
                                        else -> palette.warn
                                    }
                                    Text(
                                        text = dl.error ?: dl.status.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                    )
                                }
                            }
                        }
                    }

                    // Listed files
                    hfListResult?.let { res ->
                        if (!res.ok) {
                            Text(res.message, style = MaterialTheme.typography.bodySmall, color = palette.danger)
                        } else if (res.files.isEmpty()) {
                            Text("No .gguf / .onnx / .litertlm / .bin files found in ${res.owner}/${res.repo}.", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${res.owner}/${res.repo} — ${res.files.size} files", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                                res.files.take(12).forEach { file ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = palette.surface,
                                        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.6f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(file.fileName, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    text = file.sizeLabel + (file.quantHint?.let { " · $it" } ?: ""),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.ink2,
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    pendingRetryFile = file
                                                    onDownloadHfFile(file, hfTokenDraft.trim().takeIf { it.isNotEmpty() })
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            ) {
                                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.accentText)
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Get", style = MaterialTheme.typography.labelSmall, color = palette.accentText)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Downloaded local files list
                    if (localModelFiles.isNotEmpty()) {
                        HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
                        Text("Downloaded Models", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        localModelFiles.forEach { file ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(file.fileName, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(file.sizeLabel, style = MaterialTheme.typography.labelSmall, color = palette.ink2)
                                }
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(file.file.absolutePath))
                                        copiedPathNotice = "Copied path for ${file.fileName}"
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy path", tint = palette.ink2, modifier = Modifier.size(16.dp))
                                }
                                IconButton(onClick = { onDeleteLocalModel(file.fileName) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${file.fileName}", tint = palette.danger, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        if (!copiedPathNotice.isNullOrBlank()) {
                            Text(copiedPathNotice.orEmpty(), style = MaterialTheme.typography.labelSmall, color = palette.ok)
                        }
                    }
                }
            }
        }

        // Curated Tiny Task Models (<500 MB) + optional Heavy Vision
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Curated Tiny Task Models (< 500 MB)", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                TinyModelCatalog.tinyTaskModels.forEach { preset ->
                    TinyPresetCard(
                        preset = preset,
                        selected = localModel == preset.ollamaTag,
                        onSelect = {
                            hfUrl = preset.hfRepoUrl
                            localModel = preset.ollamaTag
                            lowRamMode = true
                        },
                    )
                }
                TinyModelCatalog.heavyVisionModels.forEach { preset ->
                    TinyPresetCard(
                        preset = preset,
                        selected = localModel == preset.ollamaTag,
                        onSelect = {
                            hfUrl = preset.hfRepoUrl
                            localModel = preset.ollamaTag
                        },
                    )
                }
            }
        }

        // Local Loopback Runtime (Ollama / llama.cpp)
        item {
            HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Local Loopback Runtime (No API Key)", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = localProvider == DirectProvider.LOCAL_OLLAMA,
                        onClick = {
                            localProvider = DirectProvider.LOCAL_OLLAMA
                            localBaseUrl = DirectProvider.LOCAL_OLLAMA.defaultBaseUrl
                            localModel = DirectProvider.LOCAL_OLLAMA.defaultModel
                        },
                        label = { Text("Ollama (:11434)") },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = localProvider == DirectProvider.LOCAL_LLAMACPP,
                        onClick = {
                            localProvider = DirectProvider.LOCAL_LLAMACPP
                            localBaseUrl = DirectProvider.LOCAL_LLAMACPP.defaultBaseUrl
                            localModel = DirectProvider.LOCAL_LLAMACPP.defaultModel
                        },
                        label = { Text("llama.cpp (:8080)") },
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = localBaseUrl,
                    onValueChange = { localBaseUrl = it },
                    label = { Text("Loopback Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.action,
                        unfocusedBorderColor = palette.line,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                    ),
                )
                ModelDropdownPicker(
                    selectedModelId = localModel,
                    catalogResult = localCatalog,
                    isFetching = isFetchingLocal,
                    probingModelIds = probingLocalIds,
                    fallbackModels = localProvider.presetModels,
                    label = "Local Model",
                    fetchButtonLabel = "Fetch & Ping Local",
                    canFetch = localBaseUrl.isNotBlank(),
                    onSelectModel = { localModel = it },
                    onFetchModels = { triggerLocalFetch() },
                    onProbeModel = { modelId ->
                        probingLocalIds = probingLocalIds + modelId
                        scope.launch {
                            val probed = onProbeModel(buildLocalConfig(modelId), "", modelId)
                            catalogCache[localSlotKey] = mergeProbedModel(catalogCache[localSlotKey], probed)
                            probingLocalIds = probingLocalIds - modelId
                        }
                    },
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Low-RAM Mode (AX text only)", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                            Text("Skips JPEG screenshots to keep RAM tiny on 4–6 GB phones.", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                        }
                        Switch(checked = lowRamMode, onCheckedChange = { lowRamMode = it })
                    }
                }
                val localSettings = settings.copy(
                    connectionMode = ConnectionMode.DIRECT_API,
                    directProvider = localProvider,
                    directModel = localModel.trim().ifEmpty { localProvider.defaultModel },
                    directCustomBaseUrl = localBaseUrl.trim().ifEmpty { localProvider.defaultBaseUrl },
                    customProviderId = "",
                    customProviderName = "",
                    lowRamMode = lowRamMode,
                ).sanitized()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onSaveSettings(localSettings)
                            scope.launch {
                                localTestResult = onTestConnection(localSettings.directConfig(), "")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, palette.line),
                    ) {
                        Text("Test Local", color = palette.ink)
                    }
                    Button(
                        onClick = { onConnectNow(localSettings) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
                    ) {
                        Text("Use Local Model")
                    }
                }
                localTestResult?.let { TestResultBanner(result = it) }
            }
        }
    }
}

@Composable
private fun VoiceSttSubTab(
    settings: AgentSettings,
    onSaveSettings: (AgentSettings) -> Unit,
) {
    val palette = FreefallColors.palette
    var engine by remember(settings.sttEngine) { mutableStateOf(settings.sttEngine) }
    var language by remember(settings.sttLanguage) { mutableStateOf(settings.sttLanguage) }
    var serverUrl by remember(settings.sttServerUrl) { mutableStateOf(settings.sttServerUrl) }
    var continuousLoop by remember(settings.continuousVoiceLoop) { mutableStateOf(settings.continuousVoiceLoop) }

    val serverUrlValid = engine != SttEngine.LOCAL_WHISPER_SERVER || VoiceEngineConfig.isLoopbackSttUrl(serverUrl)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Stage 1: Speech Recognition Engine", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                SttEngine.entries.forEach { option ->
                    val selected = engine == option
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) palette.cardOn else palette.card,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) palette.action else palette.line.copy(alpha = 0.7f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { engine = option },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (option == SttEngine.ANDROID_OFFLINE) Icons.Rounded.Mic else Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = if (selected) palette.accentText else palette.ink2,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(option.label, style = MaterialTheme.typography.titleSmall, color = if (selected) palette.accentText else palette.ink)
                                Text(
                                    text = if (option == SttEngine.ANDROID_OFFLINE) {
                                        "0 MB extra, instant startup using EXTRA_PREFER_OFFLINE."
                                    } else {
                                        "Loopback-only OpenAI-compatible STT (Whisper Tiny, Moonshine, Parakeet, Zipformer). Audio never leaves the phone."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink2,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (engine == SttEngine.LOCAL_WHISPER_SERVER) {
            item {
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Loopback STT Server URL") },
                    placeholder = { Text(VoiceEngineConfig.DEFAULT_STT_SERVER_URL) },
                    isError = !serverUrlValid,
                    supportingText = {
                        Text(
                            if (serverUrlValid) "Loopback validated — audio stays on this device."
                            else "Must target loopback (127.0.0.1 / ::1 / 10.0.2.2) for privacy.",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.action,
                        unfocusedBorderColor = palette.line,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                    ),
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Recognition Language", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VoiceEngineConfig.LANGUAGE_PRESETS.forEach { (tag, label) ->
                        FilterChip(
                            selected = language == tag,
                            onClick = { language = tag },
                            label = { Text("$label ($tag)") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.cardOn,
                                selectedLabelColor = palette.accentText,
                            ),
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Hands-Free Continuous Loop", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        Text("Automatically restarts listening after each command. Stops instantly on Stop, mute, or leaving the app.", style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                    }
                    Switch(checked = continuousLoop, onCheckedChange = { continuousLoop = it })
                }
            }
        }

        item {
            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            sttEngine = engine,
                            sttLanguage = language,
                            sttServerUrl = serverUrl.trim().ifEmpty { VoiceEngineConfig.DEFAULT_STT_SERVER_URL },
                            continuousVoiceLoop = continuousLoop,
                        ).sanitized(),
                    )
                },
                enabled = serverUrlValid,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.action, contentColor = palette.actionText),
            ) {
                Text("Save Voice Settings")
            }
        }

        // Transparent PixelBoard / Gboard Rambler note
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("About PixelBoard / Gboard Rambler", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        Text(
                            "PixelBoard / Gboard Rambler relies on Google's proprietary Gboard binary, so it cannot be legally embedded inside an open-source MIT app. Android Offline SpeechRecognizer, Sherpa-ONNX, and whisper.cpp are the open-source on-device equivalents supported here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TinyPresetCard(
    preset: TinyModelPreset,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.cardOn else palette.card,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) palette.action else palette.line.copy(alpha = 0.7f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) palette.accentText else palette.ink,
                    )
                    Surface(shape = RoundedCornerShape(6.dp), color = palette.surface) {
                        Text(
                            text = preset.sizeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (preset.isHeavyVision) palette.warn else palette.ok,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    if (preset.isGated) {
                        Surface(shape = RoundedCornerShape(6.dp), color = palette.warn.copy(alpha = 0.14f)) {
                            Text("Gated on HF", style = MaterialTheme.typography.labelSmall, color = palette.warn, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                    }
                    if (preset.isHeavyVision) {
                        Surface(shape = RoundedCornerShape(6.dp), color = palette.warn.copy(alpha = 0.14f)) {
                            Text("6–8 GB+ Vision", style = MaterialTheme.typography.labelSmall, color = palette.warn, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                    }
                }
                Text(
                    text = "${preset.specialty} · ${preset.latencyLabel} · ${preset.languages}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = palette.action, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun TestResultBanner(result: KeyTestResult) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (result.ok) palette.ok.copy(alpha = 0.12f) else palette.dangerContainer,
        border = BorderStroke(1.dp, if (result.ok) palette.ok.copy(alpha = 0.4f) else palette.danger.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (result.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (result.ok) palette.ok else palette.danger,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (result.ok) "Connected · ${result.latencyMs} ms (${result.model})" else "Check failed (${result.latencyMs} ms)",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (result.ok) palette.ok else palette.danger,
                )
                Text(
                    text = result.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result.ok) palette.ink else palette.danger,
                )
            }
        }
    }
}
