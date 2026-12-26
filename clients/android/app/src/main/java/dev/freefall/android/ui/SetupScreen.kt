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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.KeyTestResult
import dev.freefall.android.protocol.Protocol
import dev.freefall.android.ui.theme.FreefallColors
import kotlinx.coroutines.launch

private enum class SetupCategory(val title: String, val subtitle: String, val icon: ImageVector) {
    CLOUD_API("Direct API Key", "No PC needed", Icons.Rounded.Key),
    LOCAL_MODEL("Offline Local Model", "Low RAM · No key", Icons.Rounded.Memory),
    HOST_BRAIN("Host Brain", "PC WebSocket", Icons.Rounded.Lan),
}

private data class LocalRamPreset(
    val ramTier: String,
    val badge: String,
    val modelId: String,
    val sizeNote: String,
)

private val LOCAL_RAM_PRESETS = listOf(
    LocalRamPreset("4 GB RAM", "Ultra-Low", "gemma3:1b", "~720 MB Q4 · basic commands"),
    LocalRamPreset("6 GB RAM", "Hinglish", "qwen3:1.7b", "~1.1 GB Q4 · multilingual"),
    LocalRamPreset("6 GB RAM", "Fastest", "smollm2:1.7b", "~1.1 GB Q4 · snappy replies"),
    LocalRamPreset("6–8 GB RAM", "Vision + Agent", "gemma4:e2b", "~2.6–3.0 GB · text/image/audio"),
    LocalRamPreset("8–12 GB RAM", "Stronger", "llama3.2:3b", "~2.2 GB Q4 · solid reasoning"),
    LocalRamPreset("8–12 GB RAM", "Stronger", "phi4-mini", "~2.7 GB Q4 · structured output"),
)

private val CLOUD_PROVIDERS = listOf(
    DirectProvider.GEMINI,
    DirectProvider.OPENAI,
    DirectProvider.ANTHROPIC,
    DirectProvider.OPENROUTER,
    DirectProvider.CUSTOM_OPENAI,
)

/**
 * Dedicated first-run friendly "API Key" tab letting users pick between:
 * - Standalone Direct API Key mode (Gemini, OpenAI, Anthropic, OpenRouter, Custom OpenAI)
 * - Offline Local Model mode (Ollama / llama.cpp loopback with RAM-tiered presets & Low-RAM AX mode)
 * - Host Brain WebSocket mode (PC/Mac/Linux via adb reverse or emulator)
 * - One-tap Offline Demo (zero setup, zero API key)
 */
@Composable
fun SetupScreen(
    settings: AgentSettings,
    configuredProviders: Set<DirectProvider>,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onTestConnection: suspend (DirectApiConfig, String) -> KeyTestResult,
    onConnectNow: (AgentSettings) -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var activeCategory by remember(settings.connectionMode, settings.directProvider) {
        mutableStateOf(
            when {
                settings.connectionMode == ConnectionMode.HOST_BRAIN -> SetupCategory.HOST_BRAIN
                settings.directProvider.isLocal -> SetupCategory.LOCAL_MODEL
                else -> SetupCategory.CLOUD_API
            },
        )
    }
    var selectedProvider by remember(settings.directProvider) {
        mutableStateOf(settings.directProvider)
    }
    var modelText by remember(settings.directModel) { mutableStateOf(settings.directModel) }
    var customBaseUrl by remember(settings.directCustomBaseUrl) { mutableStateOf(settings.directCustomBaseUrl) }
    var apiKeyDraft by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var lowRamMode by remember(settings.lowRamMode) { mutableStateOf(settings.lowRamMode) }
    var brainUrl by remember(settings.brainUrl) { mutableStateOf(settings.brainUrl) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<KeyTestResult?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedProvider) {
        testResult = null
        statusNotice = null
        apiKeyDraft = ""
        showKey = false
    }

    fun selectProvider(provider: DirectProvider) {
        selectedProvider = provider
        modelText = provider.defaultModel
        customBaseUrl = if (provider.isLocal) provider.defaultBaseUrl else ""
        if (provider.isLocal) {
            lowRamMode = true
        }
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
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Setup & API Key",
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (palette.isDark) Color.White else palette.ink,
                )
                Text(
                    text = "Choose how Freefall thinks — cloud key, local model, PC brain, or offline demo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (palette.isDark) Color.White.copy(alpha = 0.85f) else palette.ink2,
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Connection mode cards
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "How do you want to run Freefall?",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SetupCategory.entries.forEach { category ->
                            val selected = activeCategory == category
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) palette.cardOn else palette.card,
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) palette.action else palette.line,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        activeCategory = category
                                        testResult = null
                                        statusNotice = null
                                        when (category) {
                                            SetupCategory.CLOUD_API -> {
                                                if (selectedProvider.isLocal) {
                                                    selectProvider(DirectProvider.GEMINI)
                                                }
                                            }
                                            SetupCategory.LOCAL_MODEL -> {
                                                if (!selectedProvider.isLocal) {
                                                    selectProvider(DirectProvider.LOCAL_OLLAMA)
                                                }
                                                lowRamMode = true
                                            }
                                            SetupCategory.HOST_BRAIN -> Unit
                                        }
                                    },
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = category.icon,
                                        contentDescription = null,
                                        tint = if (selected) palette.accentText else palette.ink2,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = category.title,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = if (selected) palette.accentText else palette.ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = category.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.ink2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Always-available zero-setup demo banner
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onStartDemo),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.cardOn),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = palette.accentText,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Try Offline Demo (no key needed)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.ink,
                                )
                                Text(
                                    text = "Instant dry-run planner + 0-RAM offline phone commands",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink2,
                                )
                            }
                        }
                    }
                }
            }

            // CLOUD DIRECT API KEY FLOW
            if (activeCategory == SetupCategory.CLOUD_API) {
                item {
                    val hasStoredKey = selectedProvider in configuredProviders
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "1. Pick your AI platform",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                        )
                        CLOUD_PROVIDERS.forEach { provider ->
                            val selected = selectedProvider == provider
                            val keySaved = provider in configuredProviders
                            ProviderCard(
                                provider = provider,
                                selected = selected,
                                keySaved = keySaved,
                                onClick = { selectProvider(provider) },
                            )
                        }

                        HorizontalDivider(color = palette.line.copy(alpha = 0.5f))

                        Text(
                            text = "2. Model & API Key",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                        )

                        // Model input + quick presets
                        OutlinedTextField(
                            value = modelText,
                            onValueChange = { modelText = it },
                            label = { Text("Model ID") },
                            placeholder = { Text(selectedProvider.defaultModel) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.action,
                                unfocusedBorderColor = palette.line,
                                focusedContainerColor = palette.card,
                                unfocusedContainerColor = palette.card,
                            ),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            selectedProvider.presetModels.forEach { preset ->
                                FilterChip(
                                    selected = modelText.trim() == preset,
                                    onClick = { modelText = preset },
                                    label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.cardOn,
                                        selectedLabelColor = palette.accentText,
                                    ),
                                )
                            }
                        }

                        // Custom Base URL (only for Custom OpenAI-compatible)
                        AnimatedVisibility(visible = selectedProvider == DirectProvider.CUSTOM_OPENAI) {
                            OutlinedTextField(
                                value = customBaseUrl,
                                onValueChange = { customBaseUrl = it },
                                label = { Text("Custom HTTPS Base URL") },
                                placeholder = { Text("https://api.example.com/v1") },
                                supportingText = {
                                    Text("HTTPS required for non-loopback endpoints.")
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

                        // Stored Keystone badge
                        if (hasStoredKey) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.ok.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, palette.ok.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = null,
                                            tint = palette.ok,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = "Saved securely in Android Keystore",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.ok,
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            onDeleteApiKey(selectedProvider)
                                            apiKeyDraft = ""
                                            testResult = null
                                            statusNotice = "Deleted saved key for ${selectedProvider.displayName}."
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete key",
                                            tint = palette.danger,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text("Delete", color = palette.danger, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                        // Masked API Key field with Paste + Eye toggle
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = {
                                apiKeyDraft = it
                                statusNotice = null
                            },
                            label = {
                                Text(
                                    if (hasStoredKey) "Replace ${selectedProvider.displayName} API Key"
                                    else "${selectedProvider.displayName} API Key",
                                )
                            },
                            placeholder = {
                                Text(
                                    if (hasStoredKey) "Leave blank to keep saved key"
                                    else "Paste your key (${selectedProvider.keyHeaderName})",
                                )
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
                                                statusNotice = "Pasted key from clipboard (tap Save & Test)."
                                            }
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentPaste,
                                            contentDescription = "Paste API key",
                                            tint = palette.ink2,
                                        )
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
                            text = "Get a key at ${selectedProvider.keyPortalHint}. Keys are encrypted with AES/GCM in Android Keystore, never logged, and sent only to ${selectedProvider.defaultHost}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )

                        // Save & Test + Connect buttons
                        val updatedSettings = settings.copy(
                            connectionMode = ConnectionMode.DIRECT_API,
                            directProvider = selectedProvider,
                            directModel = modelText.trim().ifEmpty { selectedProvider.defaultModel },
                            directCustomBaseUrl = customBaseUrl.trim(),
                            lowRamMode = lowRamMode,
                        ).sanitized()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    val candidateKey = apiKeyDraft.trim()
                                    if (candidateKey.isNotEmpty()) {
                                        onSaveApiKey(selectedProvider, candidateKey)
                                        apiKeyDraft = ""
                                    }
                                    onSaveSettings(updatedSettings)
                                    testing = true
                                    testResult = null
                                    statusNotice = null
                                    scope.launch {
                                        val res = onTestConnection(updatedSettings.directConfig(), candidateKey)
                                        testing = false
                                        testResult = res
                                    }
                                },
                                enabled = !testing && (apiKeyDraft.isNotBlank() || hasStoredKey),
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.action,
                                    contentColor = palette.actionText,
                                ),
                            ) {
                                if (testing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.actionText,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Testing…")
                                } else {
                                    Text("Save & Test Key")
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val candidateKey = apiKeyDraft.trim()
                                    if (candidateKey.isNotEmpty()) {
                                        onSaveApiKey(selectedProvider, candidateKey)
                                        apiKeyDraft = ""
                                    }
                                    onConnectNow(updatedSettings)
                                },
                                enabled = apiKeyDraft.isNotBlank() || hasStoredKey,
                                border = BorderStroke(1.dp, palette.line),
                            ) {
                                Text("Use & Go", color = palette.ink)
                            }
                        }
                    }
                }
            }

            // OFFLINE LOCAL MODEL (LOW RAM) FLOW
            if (activeCategory == SetupCategory.LOCAL_MODEL) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Zero-RAM instant commands callout
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.ok.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, palette.ok.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = palette.ok,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Built-in Instant Commands — 0 MB extra RAM",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.ok,
                                    )
                                    Text(
                                        text = "\"scroll down\", \"go back\", \"peeche jao\", \"go home\", \"tap #N\", \"type ...\", \"read screen\" already work instantly with zero internet and zero LLM weights.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.ink,
                                    )
                                }
                            }
                        }

                        // Endpoint chips
                        Text(
                            text = "1. Local server endpoint (no API key)",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = selectedProvider == DirectProvider.LOCAL_OLLAMA,
                                onClick = {
                                    selectedProvider = DirectProvider.LOCAL_OLLAMA
                                    customBaseUrl = DirectProvider.LOCAL_OLLAMA.defaultBaseUrl
                                    if (modelText.isBlank()) modelText = DirectProvider.LOCAL_OLLAMA.defaultModel
                                },
                                label = { Text("Ollama (:11434)") },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.cardOn,
                                    selectedLabelColor = palette.accentText,
                                ),
                            )
                            FilterChip(
                                selected = selectedProvider == DirectProvider.LOCAL_LLAMACPP,
                                onClick = {
                                    selectedProvider = DirectProvider.LOCAL_LLAMACPP
                                    customBaseUrl = DirectProvider.LOCAL_LLAMACPP.defaultBaseUrl
                                    if (modelText.isBlank()) modelText = DirectProvider.LOCAL_LLAMACPP.defaultModel
                                },
                                label = { Text("llama.cpp / PocketPal (:8080)") },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.cardOn,
                                    selectedLabelColor = palette.accentText,
                                ),
                            )
                        }

                        OutlinedTextField(
                            value = customBaseUrl,
                            onValueChange = { customBaseUrl = it },
                            label = { Text("Loopback Endpoint URL") },
                            placeholder = { Text(selectedProvider.defaultBaseUrl) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.action,
                                unfocusedBorderColor = palette.line,
                                focusedContainerColor = palette.card,
                                unfocusedContainerColor = palette.card,
                            ),
                        )

                        // RAM presets
                        Text(
                            text = "2. Pick a model matching your phone RAM",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LOCAL_RAM_PRESETS.forEach { preset ->
                                val selected = modelText.trim() == preset.modelId
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) palette.cardOn else palette.card,
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) palette.action else palette.line.copy(alpha = 0.7f),
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { modelText = preset.modelId },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = preset.modelId,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) palette.accentText else palette.ink,
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = palette.surface,
                                                ) {
                                                    Text(
                                                        text = preset.ramTier,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.ink2,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${preset.badge} · ${preset.sizeNote}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.ink2,
                                            )
                                        }
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "Selected",
                                                tint = palette.action,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = modelText,
                            onValueChange = { modelText = it },
                            label = { Text("Local Model Tag") },
                            placeholder = { Text(selectedProvider.defaultModel) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.action,
                                unfocusedBorderColor = palette.line,
                                focusedContainerColor = palette.card,
                                unfocusedContainerColor = palette.card,
                            ),
                        )

                        // Low-RAM mode toggle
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
                                    Text(
                                        text = "Low-RAM Mode (AX text only)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.ink,
                                    )
                                    Text(
                                        text = "Skips screenshot JPEG encoding & sends compact accessibility text only. Recommended for 4–6 GB RAM phones.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.ink2,
                                    )
                                }
                                Switch(
                                    checked = lowRamMode,
                                    onCheckedChange = { lowRamMode = it },
                                )
                            }
                        }

                        Text(
                            text = "Note: Model weights are not bundled inside the APK so the app stays ~16 MB and crash-free. Run Ollama (Termux) or llama.cpp / PocketPal locally on loopback (127.0.0.1).",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )

                        val localSettings = settings.copy(
                            connectionMode = ConnectionMode.DIRECT_API,
                            directProvider = if (selectedProvider.isLocal) selectedProvider else DirectProvider.LOCAL_OLLAMA,
                            directModel = modelText.trim().ifEmpty { selectedProvider.defaultModel },
                            directCustomBaseUrl = customBaseUrl.trim().ifEmpty { selectedProvider.defaultBaseUrl },
                            lowRamMode = lowRamMode,
                        ).sanitized()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    onSaveSettings(localSettings)
                                    testing = true
                                    testResult = null
                                    scope.launch {
                                        val res = onTestConnection(localSettings.directConfig(), "")
                                        testing = false
                                        testResult = res
                                    }
                                },
                                enabled = !testing,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.action,
                                    contentColor = palette.actionText,
                                ),
                            ) {
                                if (testing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.actionText,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Checking…")
                                } else {
                                    Text("Save & Test Local")
                                }
                            }
                            OutlinedButton(
                                onClick = { onConnectNow(localSettings) },
                                border = BorderStroke(1.dp, palette.line),
                            ) {
                                Text("Use & Go", color = palette.ink)
                            }
                        }
                    }
                }
            }

            // HOST BRAIN WEBSOCKET FLOW
            if (activeCategory == SetupCategory.HOST_BRAIN) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Connect to your PC / Mac / Linux Freefall Brain",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                        )
                        OutlinedTextField(
                            value = brainUrl,
                            onValueChange = { brainUrl = it },
                            label = { Text("Brain WebSocket URL") },
                            placeholder = { Text(Protocol.DEFAULT_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.action,
                                unfocusedBorderColor = palette.line,
                                focusedContainerColor = palette.card,
                                unfocusedContainerColor = palette.card,
                            ),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AssistChip(
                                onClick = { brainUrl = Protocol.DEFAULT_URL },
                                label = { Text("adb reverse: 127.0.0.1:8765") },
                            )
                            AssistChip(
                                onClick = { brainUrl = "ws://10.0.2.2:8765/v1/session" },
                                label = { Text("Emulator: 10.0.2.2:8765") },
                            )
                        }
                        Text(
                            text = "Over USB, run: adb reverse tcp:8765 tcp:8765 on your computer, then tap Save & Connect. Heavy video rendering runs on the host brain.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                        val hostSettings = settings.copy(
                            connectionMode = ConnectionMode.HOST_BRAIN,
                            brainUrl = brainUrl.trim().ifEmpty { Protocol.DEFAULT_URL },
                            lowRamMode = lowRamMode,
                        ).sanitized()
                        Button(
                            onClick = { onConnectNow(hostSettings) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.action,
                                contentColor = palette.actionText,
                            ),
                        ) {
                            Text("Save & Connect")
                        }
                    }
                }
            }

            // Test result / status notice banner
            if (testResult != null || !statusNotice.isNullOrBlank()) {
                item {
                    testResult?.let { result ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (result.ok) palette.ok.copy(alpha = 0.12f) else palette.dangerContainer,
                            border = BorderStroke(
                                1.dp,
                                if (result.ok) palette.ok.copy(alpha = 0.4f) else palette.danger.copy(alpha = 0.4f),
                            ),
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
                                        text = if (result.ok) {
                                            "Connected · ${result.latencyMs} ms (${result.model})"
                                        } else {
                                            "Check failed (${result.latencyMs} ms)"
                                        },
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
                    if (!statusNotice.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.line),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = statusNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: DirectProvider,
    selected: Boolean,
    keySaved: Boolean,
    onClick: () -> Unit,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) palette.cardOn else palette.card,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) palette.action else palette.line.copy(alpha = 0.7f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (selected) palette.action.copy(alpha = 0.14f) else palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = if (selected) palette.accentText else palette.ink2,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = provider.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) palette.accentText else palette.ink,
                )
                Text(
                    text = "${provider.defaultHost} · ${provider.defaultModel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (keySaved) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.ok.copy(alpha = 0.14f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Key saved",
                            tint = palette.ok,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Key saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ok,
                        )
                    }
                }
            }
        }
    }
}
