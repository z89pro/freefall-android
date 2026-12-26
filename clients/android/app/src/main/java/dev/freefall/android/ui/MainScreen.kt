package dev.freefall.android.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.direct.CustomProviderProfile
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.FetchedModel
import dev.freefall.android.direct.ModelCatalogResult
import dev.freefall.android.session.ConnectionState
import dev.freefall.android.session.FeedEntry
import dev.freefall.android.session.FeedKind
import dev.freefall.android.session.SessionUiState
import dev.freefall.android.ui.theme.FreefallColors
import dev.freefall.android.voice.VoiceInputState

/** Clean 2-tab navigation: Home (speak/type) and API Key (setup). */
enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.SmartToy),
    API_KEY("API Key", Icons.Rounded.Key),
}

/** Readiness snapshot for permissions. */
data class PermissionReadiness(
    val screenCaptureReady: Boolean = false,
    val accessibilityReady: Boolean = false,
    val microphoneReady: Boolean = false,
    val notificationsReady: Boolean = true,
    val notificationsRequired: Boolean = false,
    val overlayReady: Boolean = false,
)

private val STARTER_CHIPS = listOf("Open Settings", "Scroll down", "Go back", "Go home")

@Composable
fun MainScreen(
    uiState: SessionUiState,
    settings: AgentSettings,
    permissions: PermissionReadiness,
    voiceState: VoiceInputState,
    acceptedRecipientsCount: Int,
    configuredProviders: Set<DirectProvider>,
    customProfiles: List<CustomProviderProfile>,
    configuredCustomProfileIds: Set<String>,
    onConnectWithSettings: (AgentSettings) -> Unit,
    onStartDemo: () -> Unit,
    onToggleLiveMode: (Boolean) -> Unit,
    onEmergencyStop: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onTogglePushToTalk: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onSaveCustomProfile: (CustomProviderProfile, String?) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onDeleteCustomKey: (String) -> Unit,
    onFetchModels: suspend (DirectApiConfig, String) -> ModelCatalogResult,
    onProbeModel: suspend (DirectApiConfig, String, String) -> FetchedModel,
    onRevokeConsent: () -> Unit,
) {
    val palette = FreefallColors.palette
    var currentTab by remember { mutableStateOf(MainTab.HOME) }
    var draftText by remember { mutableStateOf("") }

    val hasAnyKey = configuredProviders.any { it.requiresApiKey } || configuredCustomProfileIds.isNotEmpty()
    val isActive = uiState.connectionState == ConnectionState.CONNECTED ||
        uiState.connectionState == ConnectionState.OFFLINE_DEMO ||
        uiState.connectionState == ConnectionState.CONNECTING

    val activeChipText = when {
        uiState.isOfflineDemo -> "Demo"
        uiState.connectionState == ConnectionState.CONNECTED || hasAnyKey -> {
            val providerName = if (settings.directProvider == DirectProvider.CUSTOM_OPENAI &&
                settings.customProviderName.isNotBlank()
            ) {
                settings.customProviderName
            } else {
                settings.directProvider.displayName.removePrefix("Google ")
            }
            val model = settings.directModel.ifBlank { settings.directProvider.defaultModel }
            "$providerName · $model"
        }
        else -> "Add API Key"
    }

    Scaffold(
        containerColor = palette.surface,
        bottomBar = {
            NavigationBar(
                containerColor = palette.surface,
                tonalElevation = 2.dp,
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = palette.accentText,
                            selectedTextColor = palette.accentText,
                            indicatorColor = palette.cardOn,
                            unselectedIconColor = palette.ink2,
                            unselectedTextColor = palette.ink2,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
            when (currentTab) {
                MainTab.HOME -> HomeTabContent(
                    uiState = uiState,
                    permissions = permissions,
                    voiceState = voiceState,
                    hasAnyKey = hasAnyKey,
                    isActive = isActive,
                    isLiveMode = settings.mode != dev.freefall.android.protocol.Mode.DRY_RUN,
                    activeChipText = activeChipText,
                    draftText = draftText,
                    onDraftChange = { draftText = it },
                    onOpenApiKey = { currentTab = MainTab.API_KEY },
                    onStartDemo = onStartDemo,
                    onToggleLiveMode = onToggleLiveMode,
                    onEmergencyStop = onEmergencyStop,
                    onSendPrompt = { text ->
                        onSendPrompt(text)
                        draftText = ""
                    },
                    onTogglePushToTalk = onTogglePushToTalk,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestMicrophone = onRequestMicrophone,
                )

                MainTab.API_KEY -> SetupScreen(
                    settings = settings,
                    configuredProviders = configuredProviders,
                    customProfiles = customProfiles,
                    configuredCustomProfileIds = configuredCustomProfileIds,
                    acceptedRecipientsCount = acceptedRecipientsCount,
                    onSaveSettings = onSaveSettings,
                    onSaveApiKey = onSaveApiKey,
                    onDeleteApiKey = onDeleteApiKey,
                    onSaveCustomProfile = onSaveCustomProfile,
                    onDeleteCustomProfile = onDeleteCustomProfile,
                    onDeleteCustomKey = onDeleteCustomKey,
                    onFetchModels = onFetchModels,
                    onProbeModel = onProbeModel,
                    onRevokeConsent = onRevokeConsent,
                    onStartUsing = { updated ->
                        onConnectWithSettings(updated)
                        currentTab = MainTab.HOME
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeTabContent(
    uiState: SessionUiState,
    permissions: PermissionReadiness,
    voiceState: VoiceInputState,
    hasAnyKey: Boolean,
    isActive: Boolean,
    isLiveMode: Boolean,
    activeChipText: String,
    draftText: String,
    onDraftChange: (String) -> Unit,
    onOpenApiKey: () -> Unit,
    onStartDemo: () -> Unit,
    onToggleLiveMode: (Boolean) -> Unit,
    onEmergencyStop: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onTogglePushToTalk: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
) {
    val palette = FreefallColors.palette
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.feed.size) {
        if (uiState.feed.isNotEmpty()) {
            listState.animateScrollToItem(uiState.feed.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        // Minimal top bar: app name + clickable AI pill + Live/Dry-run toggle + Stop icon when active
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Freefall",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = palette.ink,
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (hasAnyKey || uiState.isOfflineDemo) palette.cardOn else palette.card,
                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clickable(onClick = onOpenApiKey),
            ) {
                Text(
                    text = activeChipText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasAnyKey || uiState.isOfflineDemo) palette.accentText else palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isLiveMode) palette.ok.copy(alpha = 0.14f) else palette.warn.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, if (isLiveMode) palette.ok.copy(alpha = 0.45f) else palette.warn.copy(alpha = 0.45f)),
                modifier = Modifier.clickable { onToggleLiveMode(!isLiveMode) },
            ) {
                Text(
                    text = if (isLiveMode) "● Live" else "Dry-run",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isLiveMode) palette.ok else palette.warn,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            if (isActive || voiceState.isListening) {
                IconButton(
                    onClick = onEmergencyStop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.danger.copy(alpha = 0.14f)),
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = palette.danger, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Single slim permission reminder ONLY when Accessibility is off
        if (!permissions.accessibilityReady) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.warn.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
                    .clickable(onClick = onOpenAccessibilitySettings),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, tint = palette.warn, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Tap to turn on Accessibility so Freefall can control your screen",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Live conversation / action feed
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (uiState.feed.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!hasAnyKey && !uiState.isOfflineDemo) {
                        Text(
                            text = "Add your API key to get started",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.ink,
                        )
                        Text(
                            text = "Supports Gemini, OpenAI, Anthropic, OpenRouter, or any custom URL. Your key stays encrypted on this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(
                            onClick = onOpenApiKey,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.action,
                                contentColor = palette.actionText,
                            ),
                        ) {
                            Text("Add API Key")
                        }
                        TextButton(onClick = onStartDemo) {
                            Text("Try demo without a key", color = palette.accentText)
                        }
                    } else {
                        Text(
                            text = "Tap the mic or type what to do",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                            color = palette.ink,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            STARTER_CHIPS.forEach { cmd ->
                                AssistChip(
                                    onClick = { onSendPrompt(cmd) },
                                    label = { Text(cmd) },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = palette.card,
                                        labelColor = palette.ink,
                                    ),
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(uiState.feed, key = { it.id }) { entry ->
                        MessageBubble(entry)
                    }
                }
            }
        }

        // Voice transcript preview when listening
        if (voiceState.isListening || voiceState.partialTranscript.isNotBlank()) {
            Surface(
                color = palette.cardOn,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = voiceState.partialTranscript.ifBlank { "Listening…" },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.accentText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        // Clean single-row bottom composer: text box + Send + big Mic button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draftText,
                onValueChange = onDraftChange,
                placeholder = { Text("Ask Freefall…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (draftText.isNotBlank()) onSendPrompt(draftText.trim())
                    },
                ),
                trailingIcon = {
                    if (draftText.isNotBlank()) {
                        IconButton(onClick = { onSendPrompt(draftText.trim()) }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send",
                                tint = palette.action,
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.action,
                    unfocusedBorderColor = palette.line,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                ),
            )

            val micBg by animateColorAsState(
                targetValue = if (voiceState.isListening) palette.danger else palette.action,
                label = "micBg",
            )
            IconButton(
                onClick = {
                    if (!permissions.microphoneReady) {
                        onRequestMicrophone()
                    } else {
                        onTogglePushToTalk()
                    }
                },
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(micBg),
            ) {
                Icon(
                    imageVector = if (voiceState.isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = if (voiceState.isListening) "Stop listening" else "Speak",
                    tint = palette.actionText,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(entry: FeedEntry) {
    val palette = FreefallColors.palette
    val isUser = entry.kind == FeedKind.USER
    val bg = when (entry.kind) {
        FeedKind.USER -> palette.cardOn
        FeedKind.ERROR -> palette.danger.copy(alpha = 0.12f)
        FeedKind.ACTION, FeedKind.DRY_RUN -> palette.surface
        else -> palette.card
    }
    val textColor = when (entry.kind) {
        FeedKind.ERROR -> palette.danger
        FeedKind.SYSTEM -> palette.ink2
        else -> palette.ink
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = bg,
            border = if (entry.kind == FeedKind.ACTION || entry.kind == FeedKind.DRY_RUN) {
                BorderStroke(1.dp, palette.line.copy(alpha = 0.6f))
            } else {
                null
            },
        ) {
            Text(
                text = entry.text,
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}
