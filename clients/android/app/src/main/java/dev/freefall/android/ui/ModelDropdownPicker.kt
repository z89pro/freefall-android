package dev.freefall.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.direct.ModelHealthStatus
import dev.freefall.android.ui.theme.FreefallColors

/**
 * Reusable Material 3 ExposedDropdownMenuBox showing fetched models with live
 * Active/Inactive/Unknown dots, ping ms, Fastest/Latest pills, per-row Ping button,
 * Refresh action, and a collapsed manual-entry fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelDropdownPicker(
    selectedModelId: String,
    catalogResult: ModelCatalogResult?,
    isFetching: Boolean,
    probingModelIds: Set<String>,
    fallbackModels: List<String> = emptyList(),
    label: String = "Model",
    fetchButtonLabel: String = "Fetch & Ping Models",
    canFetch: Boolean = true,
    onSelectModel: (String) -> Unit,
    onFetchModels: () -> Unit,
    onProbeModel: (String) -> Unit,
) {
    val palette = FreefallColors.palette
    var expanded by remember { mutableStateOf(false) }
    var showManualEntry by remember { mutableStateOf(false) }

    val modelsList: List<FetchedModel> = remember(catalogResult, fallbackModels) {
        if (catalogResult != null && catalogResult.models.isNotEmpty()) {
            catalogResult.models
        } else {
            fallbackModels.mapIndexed { idx, id ->
                FetchedModel(
                    id = id,
                    displayName = id,
                    status = ModelHealthStatus.UNKNOWN,
                    isLatestPreferred = idx == 0,
                )
            }
        }
    }

    val selectedEntry = remember(selectedModelId, modelsList) {
        modelsList.firstOrNull { it.id == selectedModelId }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Dropdown + Refresh button row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = selectedModelId.ifBlank { "Select a model" },
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text(label) },
                    leadingIcon = {
                        StatusDot(status = selectedEntry?.status ?: ModelHealthStatus.UNKNOWN)
                    },
                    trailingIcon = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            selectedEntry?.pingMs?.let { ms ->
                                MiniBadge(
                                    text = "${ms} ms",
                                    color = statusColor(selectedEntry.status),
                                )
                            }
                            if (selectedEntry?.isFastest == true) {
                                MiniBadge(text = "Fastest", color = palette.ok)
                            }
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.action,
                        unfocusedBorderColor = palette.line,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                    ),
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                )

                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier
                        .background(palette.surface)
                        .heightIn(max = 360.dp),
                ) {
                    if (modelsList.isEmpty()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isFetching) "Fetching & pinging models…" else "No models loaded yet. Tap Fetch & Ping.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink2,
                                )
                            },
                            onClick = { expanded = false },
                        )
                    } else {
                        modelsList.forEachIndexed { idx, model ->
                            val isProbing = model.id in probingModelIds
                            val isSelected = model.id == selectedModelId
                            DropdownMenuItem(
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        StatusDot(status = model.status)
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = model.id,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    ),
                                                    color = if (isSelected) palette.accentText else palette.ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (model.isFastest) {
                                                    MiniBadge(text = "Fastest", color = palette.ok)
                                                } else if (model.isLatestPreferred) {
                                                    MiniBadge(text = "Latest", color = palette.accentText)
                                                }
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = when (model.status) {
                                                        ModelHealthStatus.ACTIVE -> "ACTIVE"
                                                        ModelHealthStatus.INACTIVE -> "INACTIVE"
                                                        ModelHealthStatus.UNKNOWN -> "UNCHECKED"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = statusColor(model.status),
                                                )
                                                model.pingMs?.let { ms ->
                                                    Text(
                                                        text = "${ms} ms",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.ink2,
                                                    )
                                                }
                                                model.errorNote?.takeIf { it.isNotBlank() }?.let { note ->
                                                    Text(
                                                        text = "· $note",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.danger,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                        if (isProbing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = palette.action,
                                            )
                                        } else {
                                            IconButton(
                                                onClick = { onProbeModel(model.id) },
                                                modifier = Modifier.size(30.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Speed,
                                                    contentDescription = "Ping ${model.id}",
                                                    tint = palette.ink2,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    onSelectModel(model.id)
                                    expanded = false
                                },
                            )
                            if (idx < modelsList.lastIndex) {
                                HorizontalDivider(color = palette.line.copy(alpha = 0.35f))
                            }
                        }
                    }
                }
            }
        }

        if (isFetching) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp)),
                color = palette.action,
                trackColor = palette.line.copy(alpha = 0.35f),
            )
        }

        // Summary line + Refresh + Manual toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OutlinedButton(
                onClick = onFetchModels,
                enabled = canFetch && !isFetching,
                border = BorderStroke(1.dp, palette.line),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                if (isFetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = palette.action,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Fetching…", style = MaterialTheme.typography.labelSmall, color = palette.ink)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = palette.accentText,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(fetchButtonLabel, style = MaterialTheme.typography.labelSmall, color = palette.ink)
                }
            }

            TextButton(
                onClick = { showManualEntry = !showManualEntry },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = null,
                    tint = palette.ink2,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (showManualEntry) "Hide manual" else "Type model ID",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.ink2,
                )
            }
        }

        // Compact status summary
        catalogResult?.let { res ->
            val summaryText = if (res.ok) {
                val bestEntry = res.bestModelId?.let { bestId -> res.models.firstOrNull { it.id == bestId } }
                val bestHint = when {
                    bestEntry?.pingMs != null -> " · Auto-picked: ${bestEntry.id} (${bestEntry.pingMs} ms)"
                    res.bestModelId != null -> " · Auto-picked: ${res.bestModelId}"
                    else -> ""
                }
                "${res.models.size} models · ${res.activeCount} active" +
                    (if (res.inactiveCount > 0) " · ${res.inactiveCount} inactive" else "") +
                    bestHint
            } else {
                res.message
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = if (res.ok) palette.ink2 else palette.danger,
            )
        }

        // Collapsed manual fallback
        AnimatedVisibility(visible = showManualEntry) {
            OutlinedTextField(
                value = selectedModelId,
                onValueChange = onSelectModel,
                label = { Text("Manual Model ID") },
                placeholder = { Text("e.g. gemini-2.5-flash or qwen3:0.6b") },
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
}

@Composable
fun StatusDot(status: ModelHealthStatus, sizeDp: Int = 9) {
    val color = statusColor(status)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun MiniBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun statusColor(status: ModelHealthStatus): Color {
    val palette = FreefallColors.palette
    return when (status) {
        ModelHealthStatus.ACTIVE -> palette.ok
        ModelHealthStatus.INACTIVE -> palette.danger
        ModelHealthStatus.UNKNOWN -> palette.ink2.copy(alpha = 0.55f)
    }
}

/** Recomputes Fastest badge & active/inactive counts after probing a single model. */
fun mergeProbedModel(
    current: ModelCatalogResult?,
    probed: FetchedModel,
): ModelCatalogResult {
    val existing = current?.models?.toMutableList() ?: mutableListOf()
    val idx = existing.indexOfFirst { it.id == probed.id }
    if (idx >= 0) {
        val old = existing[idx]
        existing[idx] = probed.copy(
            isLatestPreferred = old.isLatestPreferred,
            contextHint = old.contextHint,
        )
    } else {
        existing.add(probed)
    }

    val cleared = existing.map { it.copy(isFastest = false) }
    val fastest = cleared
        .filter { it.status == ModelHealthStatus.ACTIVE && it.pingMs != null }
        .minWithOrNull(compareBy<FetchedModel> { it.pingMs ?: Long.MAX_VALUE }.thenByDescending { it.isLatestPreferred })

    val updated = cleared.map { if (fastest != null && it.id == fastest.id) it.copy(isFastest = true) else it }
    val sorted = updated.sortedWith(
        compareBy<FetchedModel>(
            {
                when {
                    it.isFastest -> 0
                    it.status == ModelHealthStatus.ACTIVE -> 1
                    it.status == ModelHealthStatus.UNKNOWN && it.isLatestPreferred -> 2
                    it.status == ModelHealthStatus.UNKNOWN -> 3
                    else -> 4
                }
            },
            { it.pingMs ?: Long.MAX_VALUE },
            { if (it.isLatestPreferred) 0 else 1 },
            { it.id },
        ),
    )

    val activeCount = sorted.count { it.status == ModelHealthStatus.ACTIVE }
    val inactiveCount = sorted.count { it.status == ModelHealthStatus.INACTIVE }
    val bestId = fastest?.id ?: current?.bestModelId ?: sorted.firstOrNull()?.id

    return ModelCatalogResult(
        ok = true,
        models = sorted,
        bestModelId = bestId,
        message = current?.message ?: "Updated ${probed.id}",
        fetchLatencyMs = current?.fetchLatencyMs ?: (probed.pingMs ?: 0L),
        activeCount = activeCount,
        inactiveCount = inactiveCount,
    )
}
