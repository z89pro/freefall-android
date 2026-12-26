package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.ui.theme.FreefallColors
import kotlin.math.roundToInt

/**
 * Bottom sheet for secondary runtime knobs (frame width, low-RAM AX-only mode, private package,
 * spoken replies, floating pill overlay, action confirmations, disclosure reset).
 * Provider/API key selection lives front-and-center in the dedicated `API Key` tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: AgentSettings,
    hasOverlayPermission: Boolean,
    acceptedRecipientsCount: Int,
    onSave: (AgentSettings) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRevokeConsent: () -> Unit,
    onOpenApiKeyTab: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = FreefallColors.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var maxWidth by remember(settings) { mutableIntStateOf(settings.maxFrameWidth) }
    var privatePackage by remember(settings) { mutableStateOf(settings.privateAppPackage) }
    var lowRamMode by remember(settings) { mutableStateOf(settings.lowRamMode) }
    var voiceOutput by remember(settings) { mutableStateOf(settings.voiceOutputEnabled) }
    var overlayEnabled by remember(settings) { mutableStateOf(settings.overlayEnabled) }
    var confirmations by remember(settings) { mutableStateOf(settings.confirmationsEnabled) }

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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.ink,
            )

            // Quick shortcut to the dedicated API Key & Provider tab
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.cardOn,
                border = BorderStroke(1.dp, palette.action.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Provider & API Key",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.accentText,
                        )
                        Text(
                            text = if (settings.connectionMode == ConnectionMode.DIRECT_API) {
                                "${settings.directConfig().displayLabel()} · ${settings.directModel}"
                            } else {
                                "Host Brain · ${settings.brainUrl}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenApiKeyTab()
                        },
                        border = BorderStroke(1.dp, palette.action.copy(alpha = 0.5f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = palette.accentText,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Open", color = palette.accentText)
                    }
                }
            }

            // Max width slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Max frame width",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Text(
                        text = "${maxWidth}px",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accentText,
                    )
                }
                Slider(
                    value = maxWidth.toFloat(),
                    onValueChange = { maxWidth = ((it / 64f).roundToInt() * 64).coerceIn(320, 2560) },
                    valueRange = 320f..2560f,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.action,
                        activeTrackColor = palette.action,
                    ),
                )
                Text(
                    text = "Downscales screenshots by a whole factor. 1280px keeps local models fast.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }

            // Private app package
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = privatePackage,
                    onValueChange = { privatePackage = it },
                    label = { Text("Private app package (optional)") },
                    placeholder = { Text("e.g. com.android.chrome") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Leave blank for full-screen mode. When set, accessibility reads & actions stay inside this package.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }

            HorizontalDivider(color = palette.line.copy(alpha = 0.6f))

            // Toggles
            SettingsToggleRow(
                title = "Low-RAM mode (AX text only)",
                subtitle = "Skips screenshot JPEG payloads in Direct API / local mode for 4–6 GB RAM phones.",
                checked = lowRamMode,
                onCheckedChange = { lowRamMode = it },
            )

            SettingsToggleRow(
                title = "Spoken replies (TTS)",
                subtitle = "Off by default. Reads brain answers aloud and stops immediately on Talk or Stop.",
                checked = voiceOutput,
                onCheckedChange = { voiceOutput = it },
            )

            SettingsToggleRow(
                title = "Floating companion pill",
                subtitle = if (hasOverlayPermission) {
                    "Shows live status, target highlight, answer snippet, and Stop over other apps."
                } else {
                    "Requires \"Display over other apps\" permission."
                },
                checked = overlayEnabled,
                onCheckedChange = { enabled ->
                    overlayEnabled = enabled
                    if (enabled && !hasOverlayPermission) {
                        onRequestOverlayPermission()
                    }
                },
            )

            SettingsToggleRow(
                title = "Action confirmations",
                subtitle = "Ask before risky actions. Dismissing or timing out always denies.",
                checked = confirmations,
                onCheckedChange = { confirmations = it },
            )

            if (acceptedRecipientsCount > 0) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Saved disclosures",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.ink,
                            )
                            Text(
                                text = "$acceptedRecipientsCount recipient(s) approved",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        OutlinedButton(onClick = onRevokeConsent) {
                            Text("Reset", color = palette.danger)
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Credits & License",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Text(
                        text = "Built on Freefall by walidboulanouar · MIT License",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = palette.ink2,
                    )
                    Text(
                        text = "https://github.com/walidboulanouar/freefall",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accentText,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                        onSave(
                            settings.copy(
                                maxFrameWidth = maxWidth,
                                privateAppPackage = privatePackage,
                                lowRamMode = lowRamMode,
                                voiceOutputEnabled = voiceOutput,
                                overlayEnabled = overlayEnabled,
                                confirmationsEnabled = confirmations,
                            ).sanitized(),
                        )
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.action,
                        contentColor = palette.actionText,
                    ),
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = FreefallColors.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = palette.ink,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
