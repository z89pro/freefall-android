package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.CustomProviderProfile
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.offline.SttEngine
import dev.freefall.android.offline.VoiceEngineConfig
import dev.freefall.android.ui.theme.FreefallColors
import kotlinx.coroutines.launch

private val CLOUD_PROVIDERS = listOf(
    DirectProvider.GEMINI,
    DirectProvider.OPENAI,
    DirectProvider.ANTHROPIC,
    DirectProvider.OPENROUTER,
)

/**
 * Simple, clutter-free API Key setup screen.
 *
 * Pick a provider (or add a custom one), paste your API key, auto-fetch and pick
 * the fastest active model from the dropdown, and start talking.
 */
@Composable
fun SetupScreen(
    settings: AgentSettings,
    configuredProviders: Set<DirectProvider>,
    customProfiles: List<CustomProviderProfile>,
    configuredCustomProfileIds: Set<String>,
    acceptedRecipientsCount: Int,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onSaveCustomProfile: (CustomProviderProfile, String?) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onDeleteCustomKey: (String) -> Unit,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onRevokeConsent: () -> Unit,
    onStartUsing: (AgentSettings) -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var selectedProvider by remember {
        mutableStateOf(
            if (settings.directProvider in CLOUD_PROVIDERS || settings.directProvider == DirectProvider.CUSTOM_OPENAI) {
                settings.directProvider
            } else {
                DirectProvider.GEMINI
            },
        )
    }
    var selectedCustomId by remember { mutableStateOf(settings.customProviderId) }
    var selectedModel by remember {
        mutableStateOf(settings.directModel.ifBlank { selectedProvider.defaultModel })
    }
    var sttLanguage by remember(settings.sttLanguage) { mutableStateOf(settings.sttLanguage) }

    var keyDraft by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var isFetching by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var probingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val catalogCache = remember { mutableStateMapOf<String, ModelCatalogResult>() }

    var showCustomSheet by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<CustomProviderProfile?>(null) }

    val activeCustom = if (selectedProvider == DirectProvider.CUSTOM_OPENAI) {
        customProfiles.firstOrNull { it.id == selectedCustomId } ?: customProfiles.firstOrNull()
    } else {
        null
    }

    val slotKey = if (activeCustom != null) "custom:${activeCustom.id}" else selectedProvider.name
    val hasSavedKey = if (activeCustom != null) {
        activeCustom.id in configuredCustomProfileIds
    } else {
        selectedProvider in configuredProviders
    }
    val currentCatalog = catalogCache[slotKey]

    fun buildConfig(modelOverride: String = selectedModel): DirectApiConfig =
        if (activeCustom != null) {
            DirectApiConfig(
                provider = DirectProvider.CUSTOM_OPENAI,
                model = modelOverride.ifBlank { activeCustom.selectedModel },
                customBaseUrl = activeCustom.baseUrl,
                customProviderId = activeCustom.id,
                customProviderName = activeCustom.name,
            )
        } else {
            DirectApiConfig(
                provider = selectedProvider,
                model = modelOverride.ifBlank { selectedProvider.defaultModel },
            )
        }

    fun buildUpdatedSettings(modelOverride: String = selectedModel): AgentSettings =
        settings.copy(
            mode = if (settings.mode == dev.freefall.android.protocol.Mode.DRY_RUN) {
                dev.freefall.android.protocol.Mode.BACKGROUND
            } else {
                settings.mode
            },
            connectionMode = ConnectionMode.DIRECT_API,
            directProvider = if (activeCustom != null) DirectProvider.CUSTOM_OPENAI else selectedProvider,
            directModel = modelOverride.ifBlank { activeCustom?.selectedModel ?: selectedProvider.defaultModel },
            directCustomBaseUrl = activeCustom?.baseUrl ?: "",
            customProviderId = activeCustom?.id ?: "",
            customProviderName = activeCustom?.name ?: "",
            sttEngine = SttEngine.ANDROID_OFFLINE,
            sttLanguage = sttLanguage,
        )

    fun fetchModelsForCurrent(keyOverride: String = "") {
        val targetSlot = slotKey
        val config = buildConfig()
        isFetching = true
        statusMessage = null
        scope.launch {
            val result = onFetchModels(config, keyOverride)
            catalogCache[targetSlot] = result
            if (result.ok) {
                val picked = result.bestModelId ?: result.models.firstOrNull()?.id
                if (!picked.isNullOrBlank()) {
                    selectedModel = picked
                    if (activeCustom != null) {
                        onSaveCustomProfile(activeCustom.copy(selectedModel = picked), null)
                    }
                    onSaveSettings(buildUpdatedSettings(picked))
                }
                statusIsError = false
                statusMessage = if (result.activeCount > 0 && picked != null) {
                    "Ready · auto-picked $picked"
                } else {
                    result.message
                }
            } else {
                statusIsError = true
                statusMessage = result.message
            }
            isFetching = false
        }
    }

    // Auto-fetch once when switching to a provider that already has a saved key.
    LaunchedEffect(slotKey, hasSavedKey) {
        if (hasSavedKey && catalogCache[slotKey] == null && !isFetching) {
            fetchModelsForCurrent()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(
                text = "API Key",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = palette.ink,
            )
            Text(
                text = "Pick an AI, paste your key, and Freefall automatically picks the fastest working model.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Provider chips (built-in + saved custom + "+ Custom")
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Choose AI Provider", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CLOUD_PROVIDERS.forEach { provider ->
                            val selected = selectedProvider == provider && activeCustom == null
                            val saved = provider in configuredProviders
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedProvider = provider
                                    selectedCustomId = ""
                                    selectedModel = catalogCache[provider.name]?.bestModelId
                                        ?: provider.defaultModel
                                    keyDraft = ""
                                    statusMessage = null
                                },
                                label = {
                                    Text(
                                        text = provider.displayName.removePrefix("Google "),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                },
                                leadingIcon = if (saved) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Saved",
                                            modifier = Modifier.size(16.dp),
                                            tint = if (selected) palette.accentText else palette.ok,
                                        )
                                    }
                                } else {
                                    null
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.cardOn,
                                    selectedLabelColor = palette.accentText,
                                    containerColor = palette.card,
                                    labelColor = palette.ink,
                                ),
                            )
                        }
                        customProfiles.forEach { profile ->
                            val selected = activeCustom?.id == profile.id
                            val saved = profile.id in configuredCustomProfileIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedProvider = DirectProvider.CUSTOM_OPENAI
                                    selectedCustomId = profile.id
                                    selectedModel = catalogCache["custom:${profile.id}"]?.bestModelId
                                        ?: profile.selectedModel
                                    keyDraft = ""
                                    statusMessage = null
                                },
                                label = { Text(profile.name, style = MaterialTheme.typography.labelLarge) },
                                leadingIcon = if (saved) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Saved",
                                            modifier = Modifier.size(16.dp),
                                            tint = if (selected) palette.accentText else palette.ok,
                                        )
                                    }
                                } else {
                                    null
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.cardOn,
                                    selectedLabelColor = palette.accentText,
                                    containerColor = palette.card,
                                    labelColor = palette.ink,
                                ),
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = {
                                editingProfile = null
                                showCustomSheet = true
                            },
                            label = { Text("Custom") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = palette.card,
                                labelColor = palette.accentText,
                            ),
                        )
                    }

                    // Edit/delete bar when a saved custom provider is selected
                    activeCustom?.let { profile ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = profile.baseUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink2,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    editingProfile = profile
                                    showCustomSheet = true
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Edit", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = {
                                    onDeleteCustomProfile(profile.id)
                                    selectedProvider = DirectProvider.GEMINI
                                    selectedCustomId = ""
                                    selectedModel = DirectProvider.GEMINI.defaultModel
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text("Delete", style = MaterialTheme.typography.labelSmall, color = palette.danger)
                            }
                        }
                    }
                }
            }

            // 2. API Key card
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "2. API Key",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.ink,
                            )
                            if (hasSavedKey) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = palette.ok, modifier = Modifier.size(13.dp))
                                    Text("Saved securely", style = MaterialTheme.typography.labelSmall, color = palette.ok)
                                }
                            }
                        }

                        OutlinedTextField(
                            value = keyDraft,
                            onValueChange = { keyDraft = it },
                            placeholder = {
                                Text(
                                    if (hasSavedKey) "Key saved — paste to replace" else "Paste your API key",
                                )
                            },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { keyDraft = it }
                                        },
                                    ) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste key", tint = palette.ink2, modifier = Modifier.size(19.dp))
                                    }
                                    IconButton(onClick = { showKey = !showKey }) {
                                        Icon(
                                            imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "Show/hide key",
                                            tint = palette.ink2,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    if (hasSavedKey) {
                                        IconButton(
                                            onClick = {
                                                if (activeCustom != null) {
                                                    onDeleteCustomKey(activeCustom.id)
                                                } else {
                                                    onDeleteApiKey(selectedProvider)
                                                }
                                                catalogCache.remove(slotKey)
                                                statusMessage = "Key deleted."
                                                statusIsError = false
                                            },
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete key", tint = palette.danger, modifier = Modifier.size(19.dp))
                                        }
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

                        if (activeCustom == null) {
                            Text(
                                text = "Get a key at ${selectedProvider.keyPortalHint}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink2,
                            )
                        }

                        Button(
                            onClick = {
                                val trimmed = keyDraft.trim()
                                if (trimmed.isNotEmpty()) {
                                    if (activeCustom != null) {
                                        onSaveCustomProfile(activeCustom, trimmed)
                                    } else {
                                        onSaveApiKey(selectedProvider, trimmed)
                                    }
                                    keyDraft = ""
                                }
                                fetchModelsForCurrent(trimmed)
                            },
                            enabled = !isFetching && (keyDraft.isNotBlank() || hasSavedKey),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.action,
                                contentColor = palette.actionText,
                            ),
                        ) {
                            if (isFetching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.actionText,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Checking & picking fastest model…")
                            } else {
                                Text(if (hasSavedKey && keyDraft.isBlank()) "Refresh Models" else "Save & Load Models")
                            }
                        }

                        statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (statusIsError) palette.danger else palette.ok,
                            )
                        }
                    }
                }
            }

            // 3. Model Dropdown (auto-populated with ping ms + active/inactive)
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("3. Model", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        ModelDropdownPicker(
                            selectedModelId = selectedModel,
                            catalogResult = currentCatalog,
                            isFetching = isFetching,
                            probingModelIds = probingIds,
                            fallbackModels = if (activeCustom == null) selectedProvider.presetModels else emptyList(),
                            canFetch = hasSavedKey || keyDraft.isNotBlank(),
                            onSelectModel = { modelId ->
                                selectedModel = modelId
                                if (activeCustom != null) {
                                    onSaveCustomProfile(activeCustom.copy(selectedModel = modelId), null)
                                }
                                onSaveSettings(buildUpdatedSettings(modelId))
                            },
                            onFetchModels = {
                                if (hasSavedKey || keyDraft.isNotBlank()) {
                                    fetchModelsForCurrent(keyDraft.trim())
                                }
                            },
                            onProbeModel = { modelId ->
                                if (modelId !in probingIds) {
                                    probingIds = probingIds + modelId
                                    val config = buildConfig(modelId)
                                    scope.launch {
                                        val probed = onProbeModel(config, keyDraft.trim(), modelId)
                                        catalogCache[slotKey] = mergeProbedModel(catalogCache[slotKey], probed)
                                        probingIds = probingIds - modelId
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Voice language (simple single row)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Voice Language", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VoiceEngineConfig.LANGUAGE_PRESETS.forEach { (code, label) ->
                            val selected = sttLanguage == code
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    sttLanguage = code
                                    onSaveSettings(buildUpdatedSettings())
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.cardOn,
                                    selectedLabelColor = palette.accentText,
                                    containerColor = palette.card,
                                    labelColor = palette.ink,
                                ),
                            )
                        }
                    }
                }
            }

            // Primary CTA
            item {
                Button(
                    onClick = {
                        val updated = buildUpdatedSettings()
                        onSaveSettings(updated)
                        onStartUsing(updated)
                    },
                    enabled = hasSavedKey,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.ok,
                        contentColor = palette.surface,
                    ),
                ) {
                    Text("Start Using Freefall", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                }
            }

            // Subtle footer & credit
            item {
                HorizontalDivider(color = palette.line.copy(alpha = 0.4f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Based on Freefall by walidboulanouar (MIT)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.ink2,
                    )
                    if (acceptedRecipientsCount > 0) {
                        OutlinedButton(
                            onClick = onRevokeConsent,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) {
                            Text("Reset consent", style = MaterialTheme.typography.labelSmall, color = palette.danger)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showCustomSheet) {
        val editing = editingProfile
        CustomProviderSheet(
            existing = editing,
            hasSavedKey = editing?.id in configuredCustomProfileIds,
            cachedCatalog = editing?.let { catalogCache["custom:${it.id}"] },
            onFetchModels = onFetchModels,
            onProbeModel = onProbeModel,
            onCatalogUpdated = { id, result -> catalogCache["custom:$id"] = result },
            onSave = { profile, newKey ->
                onSaveCustomProfile(profile, newKey)
                selectedProvider = DirectProvider.CUSTOM_OPENAI
                selectedCustomId = profile.id
                selectedModel = profile.selectedModel
                showCustomSheet = false
                editingProfile = null
                onSaveSettings(
                    settings.copy(
                        connectionMode = ConnectionMode.DIRECT_API,
                        directProvider = DirectProvider.CUSTOM_OPENAI,
                        directModel = profile.selectedModel,
                        directCustomBaseUrl = profile.baseUrl,
                        customProviderId = profile.id,
                        customProviderName = profile.name,
                    ),
                )
            },
            onDeleteKey = { id ->
                onDeleteCustomKey(id)
                catalogCache.remove("custom:$id")
            },
            onDismiss = {
                showCustomSheet = false
                editingProfile = null
            },
        )
    }
}
