package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.freefall.android.direct.CustomProviderProfile
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.ui.theme.FreefallColors
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Bottom sheet for adding or editing a named OpenAI-compatible Custom Provider
 * (e.g. Groq, DeepSeek, Together AI, or a self-hosted server) with its own
 * Keystore-encrypted API key slot and live Fetch & Ping model dropdown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomProviderSheet(
    existing: CustomProviderProfile?,
    hasSavedKey: Boolean,
    cachedCatalog: ModelCatalogResult?,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onCatalogUpdated: (String, ModelCatalogResult) -> Unit,
    onSave: (CustomProviderProfile, String?) -> Unit,
    onDeleteKey: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val profileId = remember(existing?.id) { existing?.id ?: UUID.randomUUID().toString() }
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var baseUrl by remember(existing) { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var selectedModel by remember(existing) { mutableStateOf(existing?.selectedModel.orEmpty()) }
    var apiKeyDraft by remember { mutableStateOf("") }
    var keyDeleted by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var catalog by remember(profileId, cachedCatalog) { mutableStateOf(cachedCatalog) }
    var isFetching by remember { mutableStateOf(false) }
    var probingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val effectiveHasKey = hasSavedKey && !keyDeleted

    fun buildConfig(): DirectApiConfig = DirectApiConfig(
        provider = DirectProvider.CUSTOM_OPENAI,
        model = selectedModel.trim(),
        customBaseUrl = baseUrl.trim(),
        customProviderId = profileId,
        customProviderName = name.trim(),
    )

    fun triggerFetch() {
        val trimmedUrl = baseUrl.trim()
        if (trimmedUrl.isEmpty()) {
            validationError = "Enter a Base URL first (e.g. https://api.groq.com/openai/v1)."
            return
        }
        validationError = null
        isFetching = true
        scope.launch {
            val result = onFetchModels(buildConfig(), apiKeyDraft.trim())
            catalog = result
            onCatalogUpdated(profileId, result)
            if (result.ok && !result.bestModelId.isNullOrBlank()) {
                selectedModel = result.bestModelId
            }
            isFetching = false
        }
    }

    LaunchedEffect(existing?.id) {
        if (existing != null && cachedCatalog == null && existing.baseUrl.isNotBlank() && hasSavedKey) {
            triggerFetch()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (existing == null) "Add Custom Provider" else "Edit ${existing.name}",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.ink,
            )

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    validationError = null
                },
                label = { Text("Provider Name") },
                placeholder = { Text("e.g. Groq, DeepSeek, Together AI") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.action,
                    unfocusedBorderColor = palette.line,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                ),
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    validationError = null
                },
                label = { Text("Base URL (OpenAI-compatible /v1)") },
                placeholder = { Text("https://api.groq.com/openai/v1") },
                supportingText = {
                    Text("HTTPS required for remote hosts. Loopback http://127.0.0.1 is allowed.")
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

            if (effectiveHasKey) {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = palette.ok, modifier = Modifier.size(15.dp))
                            Text("Key stored in Keystore", style = MaterialTheme.typography.labelMedium, color = palette.ok)
                        }
                        TextButton(
                            onClick = {
                                onDeleteKey(profileId)
                                keyDeleted = true
                            },
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete key", tint = palette.danger, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Clear", color = palette.danger, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = { Text(if (effectiveHasKey) "Replace API Key" else "API Key") },
                placeholder = { Text(if (effectiveHasKey) "Leave blank to keep saved key" else "sk-… / gsk_…") },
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
                                }
                            },
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste API key", tint = palette.ink2)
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

            // Same full ModelDropdownPicker with Active/Inactive & ping ms
            ModelDropdownPicker(
                selectedModelId = selectedModel,
                catalogResult = catalog,
                isFetching = isFetching,
                probingModelIds = probingIds,
                label = "Model",
                fetchButtonLabel = "Fetch Models & Ping",
                canFetch = baseUrl.isNotBlank(),
                onSelectModel = { selectedModel = it },
                onFetchModels = { triggerFetch() },
                onProbeModel = { modelId ->
                    probingIds = probingIds + modelId
                    scope.launch {
                        val probed = onProbeModel(buildConfig(), apiKeyDraft.trim(), modelId)
                        val merged = mergeProbedModel(catalog, probed)
                        catalog = merged
                        onCatalogUpdated(profileId, merged)
                        probingIds = probingIds - modelId
                    }
                },
            )

            if (!validationError.isNullOrBlank()) {
                Text(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.danger,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, palette.line),
                ) {
                    Text("Cancel", color = palette.ink)
                }
                Button(
                    onClick = {
                        val cleanName = name.trim()
                        val cleanUrl = baseUrl.trim()
                        if (cleanName.isEmpty()) {
                            validationError = "Enter a name for this provider."
                            return@Button
                        }
                        if (cleanUrl.isEmpty()) {
                            validationError = "Enter a valid base URL."
                            return@Button
                        }
                        val profile = CustomProviderProfile(
                            id = profileId,
                            name = cleanName,
                            baseUrl = cleanUrl,
                            selectedModel = selectedModel.trim(),
                        )
                        val newKey = apiKeyDraft.trim().takeIf { it.isNotEmpty() }
                        onSave(profile, newKey)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.action,
                        contentColor = palette.actionText,
                    ),
                ) {
                    Text("Save & Use")
                }
            }
        }
    }
}
