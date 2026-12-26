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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.creator.CreatorStudio
import dev.freefall.android.direct.ConnectionMode
import dev.freefall.android.direct.DirectApiConfig
import dev.freefall.android.direct.DirectProvider
import dev.freefall.android.direct.KeyTestResult
import dev.freefall.android.protocol.Mode
import dev.freefall.android.session.ConnectionState
import dev.freefall.android.session.FeedEntry
import dev.freefall.android.session.FeedKind
import dev.freefall.android.session.SessionUiState
import dev.freefall.android.ui.theme.FreefallColors
import dev.freefall.android.voice.VoiceInputState

/** Top-level bottom navigation tabs. */
enum class MainTab(val label: String, val icon: ImageVector) {
    AGENT("Agent", Icons.Rounded.SmartToy),
    API_KEY("API Key", Icons.Rounded.Key),
    CREATOR("Creator", Icons.Rounded.AutoFixHigh),
    STYLES("Styles", Icons.Rounded.Palette),
}

/** Readiness snapshot for the permissions checklist card. */
data class PermissionReadiness(
    val screenCaptureReady: Boolean = false,
    val accessibilityReady: Boolean = false,
    val microphoneReady: Boolean = false,
    val notificationsReady: Boolean = true,
    val notificationsRequired: Boolean = false,
    val overlayReady: Boolean = false,
) {
    val coreGrantedCount: Int
        get() = listOf(screenCaptureReady, accessibilityReady, microphoneReady).count { it }
}

private val QUICK_COMMANDS = listOf(
    "Scroll down",
    "Go back",
    "Go home",
    "Read screen",
    "Search settings",
)

@Composable
fun MainScreen(
    uiState: SessionUiState,
    settings: AgentSettings,
    permissions: PermissionReadiness,
    voiceState: VoiceInputState,
    isScreenSharing: Boolean,
    acceptedRecipientsCount: Int,
    configuredProviders: Set<DirectProvider>,
    creatorStudio: CreatorStudio,
    onConnect: () -> Unit,
    onConnectWithSettings: (AgentSettings) -> Unit,
    onStartDemo: () -> Unit,
    onDisconnect: () -> Unit,
    onEmergencyStop: () -> Unit,
    onSelectMode: (Mode, Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onTogglePushToTalk: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestOverlay: () -> Unit,
    onSaveSettings: (AgentSettings) -> Unit,
    onSaveApiKey: (DirectProvider, String) -> Unit,
    onDeleteApiKey: (DirectProvider) -> Unit,
    onTestConnection: suspend (DirectApiConfig, String) -> KeyTestResult,
    onRevokeConsent: () -> Unit,
) {
    val palette = FreefallColors.palette
    var currentTab by remember { mutableStateOf(MainTab.AGENT) }
    var draftText by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    if (showSettings) {
        SettingsSheet(
            settings = settings,
            hasOverlayPermission = permissions.overlayReady,
            acceptedRecipientsCount = acceptedRecipientsCount,
            onSave = onSaveSettings,
            onRequestOverlayPermission = onRequestOverlay,
            onRevokeConsent = onRevokeConsent,
            onOpenApiKeyTab = { currentTab = MainTab.API_KEY },
            onDismiss = { showSettings = false },
        )
    }

    val sendToAgentComposer: (String) -> Unit = { prefilled ->
        draftText = prefilled
        currentTab = MainTab.AGENT
    }

    Scaffold(
        containerColor = palette.surface,
        bottomBar = {
            NavigationBar(
                containerColor = palette.surface,
                tonalElevation = 3.dp,
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                maxLines = 1,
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
                MainTab.AGENT -> {
                    AgentTabContent(
                        uiState = uiState,
                        settings = settings,
                        permissions = permissions,
                        voiceState = voiceState,
                        isScreenSharing = isScreenSharing,
                        configuredProviders = configuredProviders,
                        draftText = draftText,
                        onDraftChange = { draftText = it },
                        onOpenSettings = { showSettings = true },
                        onOpenApiKeyTab = { currentTab = MainTab.API_KEY },
                        onConnect = onConnect,
                        onStartDemo = onStartDemo,
                        onDisconnect = onDisconnect,
                        onEmergencyStop = onEmergencyStop,
                        onSelectMode = onSelectMode,
                        onSendPrompt = onSendPrompt,
                        onTogglePushToTalk = onTogglePushToTalk,
                        onRequestScreenCapture = onRequestScreenCapture,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onRequestMicrophone = onRequestMicrophone,
                        onRequestNotifications = onRequestNotifications,
                        onRequestOverlay = onRequestOverlay,
                    )
                }

                MainTab.API_KEY -> {
                    SetupScreen(
                        settings = settings,
                        configuredProviders = configuredProviders,
                        onSaveSettings = onSaveSettings,
                        onSaveApiKey = onSaveApiKey,
                        onDeleteApiKey = onDeleteApiKey,
                        onTestConnection = onTestConnection,
                        onConnectNow = { updated ->
                            onConnectWithSettings(updated)
                            currentTab = MainTab.AGENT
                        },
                        onStartDemo = {
                            onStartDemo()
                            currentTab = MainTab.AGENT
                        },
                    )
                }

                MainTab.CREATOR -> {
                    CreatorStudioScreen(
                        studio = creatorStudio,
                        onSendToAgent = sendToAgentComposer,
                    )
                }

                MainTab.STYLES -> {
                    StyleCatalogScreen(
                        catalog = creatorStudio.styleCatalog,
                        onSendToAgent = sendToAgentComposer,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentTabContent(
    uiState: SessionUiState,
    settings: AgentSettings,
    permissions: PermissionReadiness,
    voiceState: VoiceInputState,
    isScreenSharing: Boolean,
    configuredProviders: Set<DirectProvider>,
    draftText: String,
    onDraftChange: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenApiKeyTab: () -> Unit,
    onConnect: () -> Unit,
    onStartDemo: () -> Unit,
    onDisconnect: () -> Unit,
    onEmergencyStop: () -> Unit,
    onSelectMode: (Mode, Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onTogglePushToTalk: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestOverlay: () -> Unit,
) {
    val palette = FreefallColors.palette
    var checklistExpanded by remember { mutableStateOf(false) }
    var showDriveConsentDialog by remember { mutableStateOf(false) }
    val feedListState = rememberLazyListState()

    val isActiveSession = uiState.connectionState == ConnectionState.CONNECTED ||
        uiState.connectionState == ConnectionState.CONNECTING ||
        uiState.connectionState == ConnectionState.OFFLINE_DEMO ||
        isScreenSharing

    val isDirectConfigured = settings.connectionMode == ConnectionMode.DIRECT_API &&
        (!settings.directProvider.requiresApiKey || settings.directProvider in configuredProviders)
    val isHostConfigured = settings.connectionMode == ConnectionMode.HOST_BRAIN &&
        settings.brainUrl.isNotBlank()
    val hasAnySetup = isDirectConfigured || isHostConfigured || configuredProviders.isNotEmpty()

    LaunchedEffect(uiState.feed.size) {
        if (uiState.feed.isNotEmpty()) {
            feedListState.animateScrollToItem(uiState.feed.lastIndex)
        }
    }

    if (showDriveConsentDialog) {
        DriveConsentDialog(
            onAccept = {
                showDriveConsentDialog = false
                onSelectMode(Mode.DRIVE, true)
            },
            onCancel = { showDriveConsentDialog = false },
        )
    }

    val activeEngineLabel = when {
        uiState.isOfflineDemo -> "Offline Demo"
        settings.connectionMode == ConnectionMode.DIRECT_API && !settings.directProvider.requiresApiKey ->
            "${settings.directProvider.displayName} · ${settings.directModel}"
        settings.connectionMode == ConnectionMode.DIRECT_API && settings.directProvider in configuredProviders ->
            "${settings.directProvider.displayName} · ${settings.directModel}"
        settings.connectionMode == ConnectionMode.DIRECT_API ->
            "Not set up · Add API Key"
        else -> "Host Brain"
    }

    val connectionBadgeText = when {
        uiState.isOfflineDemo -> "Offline Demo"
        uiState.connectionMode == ConnectionMode.DIRECT_API && uiState.directProvider.isLocal -> "Local Model"
        uiState.connectionMode == ConnectionMode.DIRECT_API -> "Direct API"
        else -> "Host Brain"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .imePadding(),
    ) {
        // Sky gradient header band matching Freefall macOS identity
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.skyBrush)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Freefall",
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (palette.isDark) Color.White else palette.ink,
                        )
                        StatusPill(
                            uiState = uiState,
                            isScreenSharing = isScreenSharing,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isActiveSession || voiceState.isListening) {
                            Surface(
                                shape = CircleShape,
                                color = palette.danger,
                                modifier = Modifier
                                    .clickable(onClick = onEmergencyStop)
                                    .padding(end = 6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Stop",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Settings",
                                tint = if (palette.isDark) Color.White else palette.ink,
                            )
                        }
                    }
                }

                // Tappable active provider/model pill jumping straight to API Key tab
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface.copy(alpha = 0.84f),
                    border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.14f)),
                    modifier = Modifier.clickable(onClick = onOpenApiKeyTab),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = palette.accentText,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = activeEngineLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Open API Key tab",
                            tint = palette.ink2,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                // Connection / Demo quick bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (uiState.connectionState) {
                        ConnectionState.CONNECTED,
                        ConnectionState.CONNECTING,
                        ConnectionState.OFFLINE_DEMO,
                        -> {
                            OutlinedButton(
                                onClick = onDisconnect,
                                border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.25f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.surface.copy(alpha = 0.72f),
                                    contentColor = palette.ink,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Disconnect", style = MaterialTheme.typography.labelLarge)
                            }
                            if (uiState.framesSent > 0) {
                                Text(
                                    text = "${uiState.framesSent} frames",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (palette.isDark) Color.White.copy(alpha = 0.85f) else palette.ink,
                                )
                            }
                        }

                        else -> {
                            Button(
                                onClick = onConnect,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.action,
                                    contentColor = palette.actionText,
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Connect", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onStartDemo,
                                border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.25f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.surface.copy(alpha = 0.85f),
                                    contentColor = palette.ink,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Offline Demo", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }

        // Main scrollable content area
        LazyColumn(
            state = feedListState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Friendly first-run welcome card when not connected and no key is configured
            if (!isActiveSession && (!hasAnySetup || (settings.connectionMode == ConnectionMode.DIRECT_API && !isDirectConfigured))) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.cardOn,
                        border = BorderStroke(1.dp, palette.action.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Set up Freefall in 30 seconds",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.ink,
                            )
                            Text(
                                text = "Add a Gemini, OpenAI, Anthropic, or OpenRouter API key (or pick a low-RAM local model) — or test right now with Offline Demo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = onOpenApiKeyTab,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.action,
                                        contentColor = palette.actionText,
                                    ),
                                ) {
                                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add API Key")
                                }
                                OutlinedButton(
                                    onClick = onStartDemo,
                                    modifier = Modifier.weight(1f),
                                    border = BorderStroke(1.dp, palette.line),
                                ) {
                                    Text("Try Offline Demo", color = palette.ink, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Sleek status hero card
            item {
                StatusHeroCard(
                    uiState = uiState,
                    settings = settings,
                    connectionBadge = connectionBadgeText,
                    isScreenSharing = isScreenSharing,
                )
            }

            // Quick-command horizontal chips
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QUICK_COMMANDS.forEach { cmd ->
                        AssistChip(
                            onClick = {
                                if (isActiveSession) {
                                    onSendPrompt(cmd)
                                } else {
                                    onDraftChange(cmd)
                                }
                            },
                            label = { Text(cmd, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            // Mode selector
            item {
                ModeSelectorCard(
                    selectedMode = uiState.mode,
                    onSelect = { mode ->
                        if (mode == Mode.DRIVE && !settings.driveConsentGranted) {
                            showDriveConsentDialog = true
                        } else {
                            onSelectMode(mode, settings.driveConsentGranted)
                        }
                    },
                )
            }

            // Permissions checklist (collapsible)
            item {
                PermissionsCard(
                    readiness = permissions,
                    expanded = checklistExpanded,
                    onToggleExpand = { checklistExpanded = !checklistExpanded },
                    onRequestScreenCapture = onRequestScreenCapture,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestMicrophone = onRequestMicrophone,
                    onRequestNotifications = onRequestNotifications,
                    onRequestOverlay = onRequestOverlay,
                )
            }

            // Active answer / task / target highlight card
            if (!uiState.lastAnswer.isNullOrBlank() || !uiState.overlayHighlight.isNullOrBlank()) {
                item {
                    AnswerCard(
                        taskTitle = uiState.activeTaskTitle,
                        answer = uiState.lastAnswer,
                        highlight = uiState.overlayHighlight,
                    )
                }
            }

            // Voice error banner
            if (!voiceState.errorMessage.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.dangerContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = palette.danger,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = voiceState.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                            )
                        }
                    }
                }
            }

            // Live activity feed header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Activity",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink2,
                    )
                    if (isActiveSession) {
                        Text(
                            text = uiState.brainUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }

            if (uiState.feed.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Ready when you are",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.ink,
                            )
                            Text(
                                text = "Tap Offline Demo to test dry-run planning right away, or open the API Key tab to pick Gemini, OpenAI, Anthropic, OpenRouter, a local model, or a PC brain.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                            )
                        }
                    }
                }
            } else {
                items(uiState.feed, key = { it.id }) { entry ->
                    FeedEntryRow(entry = entry)
                }
            }
        }

        // Partial speech transcript strip
        AnimatedVisibility(visible = voiceState.isListening || voiceState.partialTranscript.isNotBlank()) {
            Surface(
                color = palette.cardOn,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(palette.action),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = voiceState.partialTranscript.ifBlank { "Listening… speak your request" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Composer bar (push-to-talk + text input + send)
        Surface(
            color = palette.surface,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = onTogglePushToTalk,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (voiceState.isListening) palette.action else palette.card),
                ) {
                    Icon(
                        imageVector = if (voiceState.isListening) Icons.Rounded.StopCircle else Icons.Rounded.Mic,
                        contentDescription = if (voiceState.isListening) "Stop listening" else "Push to talk",
                        tint = if (voiceState.isListening) palette.actionText else palette.ink,
                    )
                }

                OutlinedTextField(
                    value = draftText,
                    onValueChange = onDraftChange,
                    placeholder = {
                        Text(
                            text = if (uiState.isOfflineDemo) "Try a dry-run or instant command…" else "Ask Freefall…",
                            color = palette.ink2,
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.action,
                        unfocusedBorderColor = palette.line,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (draftText.isNotBlank()) {
                                onSendPrompt(draftText)
                                onDraftChange("")
                            }
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )

                IconButton(
                    onClick = {
                        if (draftText.isNotBlank()) {
                            onSendPrompt(draftText)
                            onDraftChange("")
                        }
                    },
                    enabled = draftText.isNotBlank(),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (draftText.isNotBlank()) palette.action else palette.card,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = if (draftText.isNotBlank()) palette.actionText else palette.ink2,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusHeroCard(
    uiState: SessionUiState,
    settings: AgentSettings,
    connectionBadge: String,
    isScreenSharing: Boolean,
) {
    val palette = FreefallColors.palette
    val stateColor = when (uiState.connectionState) {
        ConnectionState.CONNECTED -> if (isScreenSharing) palette.ok else palette.warn
        ConnectionState.OFFLINE_DEMO -> palette.warn
        ConnectionState.CONNECTING -> palette.action
        ConnectionState.ERROR, ConnectionState.STOPPED -> palette.danger
        ConnectionState.DISCONNECTED -> palette.ink2
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(stateColor),
                    )
                    Text(
                        text = uiState.statusLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                }
                Text(
                    text = "${uiState.framesSent} frames",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.ink2,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HeroBadge(text = connectionBadge, color = palette.accentText)
                HeroBadge(text = "Mode: ${uiState.mode.label}", color = palette.ink)
                if (settings.lowRamMode) {
                    HeroBadge(text = "Low-RAM AX", color = palette.ok)
                }
                if (settings.isPrivateMode) {
                    HeroBadge(
                        text = "Private: ${settings.normalizedTargetPackage}",
                        color = palette.warn,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusPill(
    uiState: SessionUiState,
    isScreenSharing: Boolean,
) {
    val palette = FreefallColors.palette
    val dotColor = when (uiState.connectionState) {
        ConnectionState.CONNECTED -> if (isScreenSharing) palette.ok else palette.warn
        ConnectionState.OFFLINE_DEMO -> palette.warn
        ConnectionState.CONNECTING -> palette.action
        ConnectionState.ERROR -> palette.danger
        ConnectionState.STOPPED -> palette.danger
        ConnectionState.DISCONNECTED -> palette.ink2
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        val sharingSuffix = if (isScreenSharing) " · Sharing screen" else ""
        Text(
            text = "${uiState.statusLabel}$sharingSuffix",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = if (palette.isDark) Color.White.copy(alpha = 0.88f) else palette.ink2,
        )
    }
}

@Composable
private fun ModeSelectorCard(
    selectedMode: Mode,
    onSelect: (Mode) -> Unit,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Mode.entries.forEach { mode ->
                    val selected = mode == selectedMode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) palette.cardOn else palette.surface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) palette.action else palette.line,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelect(mode) },
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) palette.accentText else palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Text(
                text = when (selectedMode) {
                    Mode.DRY_RUN -> "Plans and previews actions only. Never touches apps or injects input."
                    Mode.BACKGROUND -> "Uses Accessibility actions (click, focus, set text, scroll). No touch gestures."
                    Mode.DRIVE -> "Dispatches screen gestures via AccessibilityService. Requires consent."
                    Mode.GUIDE -> "Explains and highlights only. Refuses every acting command locally."
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
        }
    }
}

@Composable
private fun PermissionsCard(
    readiness: PermissionReadiness,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestOverlay: () -> Unit,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Permissions",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Text(
                        text = "${readiness.coreGrantedCount}/3 core ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (readiness.coreGrantedCount == 3) palette.ok else palette.ink2,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = palette.ink2,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PermissionRow(
                        icon = Icons.AutoMirrored.Rounded.ScreenShare,
                        title = "Screen capture",
                        subtitle = "Single-use MediaProjection grant",
                        granted = readiness.screenCaptureReady,
                        actionLabel = "Grant",
                        onClick = onRequestScreenCapture,
                    )
                    PermissionRow(
                        icon = Icons.Rounded.AccessibilityNew,
                        title = "Accessibility service",
                        subtitle = "Non-password UI reads & Background/Drive",
                        granted = readiness.accessibilityReady,
                        actionLabel = "Enable",
                        onClick = onOpenAccessibilitySettings,
                    )
                    PermissionRow(
                        icon = Icons.Rounded.Mic,
                        title = "Microphone",
                        subtitle = "Optional push-to-talk speech input",
                        granted = readiness.microphoneReady,
                        actionLabel = "Allow",
                        onClick = onRequestMicrophone,
                    )
                    if (readiness.notificationsRequired) {
                        PermissionRow(
                            icon = Icons.Rounded.Notifications,
                            title = "Notifications",
                            subtitle = "Keeps Stop button reachable (Android 13+)",
                            granted = readiness.notificationsReady,
                            actionLabel = "Allow",
                            onClick = onRequestNotifications,
                        )
                    }
                    PermissionRow(
                        icon = Icons.Rounded.Layers,
                        title = "Floating pill overlay",
                        subtitle = "Optional status & Stop button over apps",
                        granted = readiness.overlayReady,
                        actionLabel = "Allow",
                        onClick = onRequestOverlay,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (granted) palette.ok else palette.accentText,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = palette.ink,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Ready",
                    tint = palette.ok,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accentText,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = palette.accentText,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AnswerCard(
    taskTitle: String?,
    answer: String?,
    highlight: String?,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.cardOn,
        border = BorderStroke(1.dp, palette.action.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = palette.accentText,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = taskTitle?.takeIf { it.isNotBlank() } ?: "Latest response",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!highlight.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surface.copy(alpha = 0.85f),
                ) {
                    Text(
                        text = highlight,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.ink,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (!answer.isNullOrBlank()) {
                Text(
                    text = answer,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink,
                )
            }
        }
    }
}

@Composable
private fun FeedEntryRow(entry: FeedEntry) {
    val palette = FreefallColors.palette
    val (label, accent, bg) = when (entry.kind) {
        FeedKind.USER -> Triple("You", palette.ink, palette.card)
        FeedKind.AGENT -> Triple("Freefall", palette.accentText, palette.cardOn)
        FeedKind.DRY_RUN -> Triple("Dry-run plan", palette.warn, palette.card)
        FeedKind.ACTION -> Triple("Action", palette.ok, palette.card)
        FeedKind.SYSTEM -> Triple("System", palette.ink2, palette.surface)
        FeedKind.ERROR -> Triple("Error", palette.danger, palette.dangerContainer)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, palette.line.copy(alpha = if (entry.kind == FeedKind.SYSTEM) 0.35f else 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
            )
            Text(
                text = entry.text,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.kind == FeedKind.ERROR) palette.danger else palette.ink,
            )
        }
    }
}

@Composable
private fun DriveConsentDialog(
    onAccept: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = FreefallColors.palette
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = palette.surface,
        title = { Text("Enable Drive mode?", color = palette.ink) },
        text = {
            Text(
                text = "Drive mode allows Freefall to dispatch touch gestures (taps and swipes) through Android Accessibility. You can stop immediately at any time using the Stop button or notification.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Keep current mode", color = palette.ink)
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.action,
                    contentColor = palette.actionText,
                ),
            ) {
                Text("Enable Drive")
            }
        },
    )
}
