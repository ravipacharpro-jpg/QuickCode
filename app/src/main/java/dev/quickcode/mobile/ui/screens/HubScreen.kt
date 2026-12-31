package dev.quickcode.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.domain.WorkedToolCard
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HubScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var promptText by remember { mutableStateOf("") }
    var oauthCodeInput by remember { mutableStateOf("") }
    var showControlSheet by remember { mutableStateOf(false) }

    val hub = state.agyHub
    val agyCat = state.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }
    val selectedCat = state.catalog.firstOrNull { it.kind == state.selectedAgent }
    val openCodeInstalled = state.catalog.firstOrNull { it.kind == AgentKind.OPENCODE }?.installed == true
    val agyInstalled = hub.installed || agyCat?.installed == true
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val inCall = state.voicePhase != VoicePhase.IDLE
    val hasPendingAuth = runtimeReady && agyInstalled && !hub.loggedIn &&
        (hub.loginState == "pending" || hub.loginUrl.isNotBlank() || hub.clipboardRedirectHint.isNotBlank() || hub.loginBusy || hub.loginError.isNotBlank())

    val workedByTask = remember(state.workedCards) {
        state.workedCards.filter { !it.linkedTaskId.isNullOrBlank() }.associateBy { it.linkedTaskId!! }
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(state.chatMessages.lastIndex) }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 1. Minimal Apple-style Top Control Strip (One selector pill + Voice + ••• menu)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = QuickCodeCardDefaults.Border,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.clickable { showControlSheet = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (state.selectedAgent == AgentKind.OPENCODE) {
                            "OpenCode • ${shortModelName(state.openCode.activeModel)}"
                        } else {
                            state.selectedAgent.title
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 235.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Switch agent",
                        tint = QuickCodeColors.InkMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (runtimeReady && agyInstalled) {
                Surface(
                    color = if (inCall) QuickCodeColors.Coral else QuickCodeColors.AccentDim,
                    border = BorderStroke(1.dp, (if (inCall) QuickCodeColors.Coral else QuickCodeColors.Accent).copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.clickable {
                        if (hub.loggedIn) dispatch(QuickCodeIntent.ToggleVoiceCall)
                        else showControlSheet = true
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Call,
                            contentDescription = "Live Voice",
                            tint = if (inCall) QuickCodeColors.Void else QuickCodeColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (inCall) "End" else "Voice",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (inCall) QuickCodeColors.Void else QuickCodeColors.Accent,
                        )
                    }
                }
            }

            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = QuickCodeCardDefaults.Border,
                shape = CircleShape,
                modifier = Modifier.size(34.dp),
            ) {
                IconButton(onClick = { showControlSheet = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = "More options",
                        tint = QuickCodeColors.InkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Active Voice Call Strip (shown ONLY when calling)
        AnimatedVisibility(visible = inCall) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = BorderStroke(1.dp, QuickCodeColors.Accent.copy(alpha = 0.55f)),
                shape = QuickCodeCardDefaults.Shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceOrb(phase = state.voicePhase, enabled = true, onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(state.voicePhase.name, style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.Accent)
                            Text(state.voiceStatusText, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted, maxLines = 2)
                        }
                        IconButton(onClick = { dispatch(QuickCodeIntent.BargeInVoice) }) {
                            Icon(Icons.Rounded.PanTool, contentDescription = "Barge-in", tint = QuickCodeColors.Cyan)
                        }
                        IconButton(onClick = { dispatch(QuickCodeIntent.ToggleVoiceMute) }) {
                            Icon(
                                imageVector = if (state.voiceMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = "Mute",
                                tint = if (state.voiceMuted) QuickCodeColors.Coral else QuickCodeColors.InkPrimary,
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioOutputRoute.entries.forEach { route ->
                            FilterChip(
                                selected = state.audioRoute == route,
                                onClick = { dispatch(QuickCodeIntent.SelectAudioRoute(route)) },
                                label = { Text(route.label, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Compact Hand-Over Card ONLY when a Chrome Google Sign-In flow is actively pending
        AnimatedVisibility(visible = hasPendingAuth) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = BorderStroke(1.dp, QuickCodeColors.Amber.copy(alpha = 0.5f)),
                shape = QuickCodeCardDefaults.Shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = QuickCodeColors.Amber, modifier = Modifier.size(16.dp))
                        Text("Complete Google Sign-In", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.Amber)
                    }
                    if (hub.loginBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = QuickCodeColors.Accent)
                    }
                    if (hub.clipboardRedirectHint.isNotBlank()) {
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.CompactControlH),
                            onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Paste Detected Redirect & Finish")
                        }
                    }
                    OutlinedTextField(
                        value = oauthCodeInput,
                        onValueChange = { oauthCodeInput = it },
                        label = { Text("Redirect URL or code") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            enabled = oauthCodeInput.isNotBlank() && !hub.loginBusy,
                            onClick = {
                                dispatch(QuickCodeIntent.SubmitGoogleAuthInput(oauthCodeInput))
                                oauthCodeInput = ""
                            },
                        ) { Text("Finish", maxLines = 1) }
                        OutlinedButton(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            onClick = { dispatch(QuickCodeIntent.ReopenGoogleLoginUrl) },
                        ) { Text("Chrome", maxLines = 1) }
                    }
                    if (hub.loginError.isNotBlank()) {
                        Text(hub.loginError, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                    }
                }
            }
        }

        // 2. Generous, Uncluttered Chat Canvas
        if (state.chatMessages.isEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "How can I help?",
                            style = MaterialTheme.typography.titleLarge,
                            color = QuickCodeColors.InkPrimary,
                        )
                        Text(
                            text = if (state.selectedAgent == AgentKind.OPENCODE) {
                                "Ready on OpenCode (${state.openCode.activeModel.removePrefix("opencode/")}) — zero API key needed."
                            } else {
                                "Delegating via ${state.selectedAgent.title} & MCP tools."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = QuickCodeColors.InkMuted,
                        )
                    }
                }
                items(
                    listOf(
                        "Check workspace files & git status",
                        "Inspect installed CLI agents",
                        "Open Chrome or inspect phone screen",
                    ),
                ) { suggestion ->
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        border = QuickCodeCardDefaults.Border,
                        shape = QuickCodeCardDefaults.Shape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = runtimeReady) {
                                dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(suggestion))
                            },
                    ) {
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.bodyMedium,
                            color = QuickCodeColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.chatMessages, key = { it.id }) { msg ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val linkedWorked = if (msg.role == ChatRole.ASSISTANT) msg.linkedTaskId?.let { workedByTask[it] } else null
                        if (linkedWorked != null) {
                            WorkedCardRow(
                                card = linkedWorked,
                                onToggle = { dispatch(QuickCodeIntent.ToggleWorkedCard(linkedWorked.id)) },
                                onCopy = { copyToClipboard(linkedWorked.toolName, linkedWorked.detail) },
                            )
                        }
                        ChatBubbleItem(
                            message = msg,
                            showOpenCodeRecovery = openCodeInstalled && msg.error.contains("authentication", ignoreCase = true),
                            showGoogleLoginRecovery = msg.error.contains("authentication", ignoreCase = true) || msg.error.contains("agy login", ignoreCase = true),
                            onGoogleLogin = { dispatch(QuickCodeIntent.StartGoogleLogin) },
                            onSwitchOpenCode = { dispatch(QuickCodeIntent.SelectAgent(AgentKind.OPENCODE)) },
                            onCopy = { copyToClipboard("QuickCode Message", listOf(msg.text, msg.error).filter { it.isNotBlank() }.joinToString("\n")) },
                            onStop = { msg.linkedTaskId?.let { dispatch(QuickCodeIntent.StopTask(it)) } },
                        )
                    }
                }
            }
        }

        // 3. Single Sleek Apple Composer Bar
        if (runtimeReady && selectedCat?.installed == false && !selectedCat.installing) {
            Surface(
                color = QuickCodeColors.SurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { dispatch(QuickCodeIntent.InstallAgent(state.selectedAgent)) },
            ) {
                Text(
                    text = "${state.selectedAgent.title} not installed • Tap to Install",
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.Amber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(QuickCodeColors.Obsidian)
                .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = promptText,
                onValueChange = { promptText = it },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Ask ${state.selectedAgent.title}…", maxLines = 1) },
                maxLines = 4,
            )

            Surface(
                color = if (promptText.isNotBlank() && runtimeReady) QuickCodeColors.Accent else QuickCodeColors.SurfaceCard,
                border = if (promptText.isBlank()) QuickCodeCardDefaults.Border else null,
                shape = CircleShape,
                modifier = Modifier.size(46.dp),
            ) {
                IconButton(
                    enabled = promptText.isNotBlank() && runtimeReady,
                    onClick = {
                        dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(promptText))
                        promptText = ""
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = if (promptText.isNotBlank() && runtimeReady) QuickCodeColors.Void else QuickCodeColors.InkMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    // 4. Unified Agent, Model & Voice Settings Bottom Sheet
    if (showControlSheet) {
        ModalBottomSheet(
            onDismissRequest = { showControlSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Assistant & Live Voice", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)

                Text("Active Agent", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AgentKind.entries.forEach { agent ->
                        val cat = state.catalog.firstOrNull { it.kind == agent }
                        FilterChip(
                            selected = state.selectedAgent == agent,
                            onClick = { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                            label = { Text((if (cat?.installed == true) "● " else "○ ") + agent.title, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = QuickCodeColors.AccentDim,
                                selectedLabelColor = QuickCodeColors.Accent,
                            ),
                        )
                    }
                }

                if (openCodeInstalled) {
                    Text("OpenCode Free Models (No API Key)", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.openCode.models.take(7).forEach { m ->
                            FilterChip(
                                selected = state.openCode.activeModel == m,
                                onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(m)) },
                                label = { Text(m.removePrefix("opencode/"), maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                }

                HorizontalDivider(color = QuickCodeColors.SurfaceBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Gemini Live Voice", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                        Text(
                            text = when {
                                !agyInstalled -> "Install agy CLI in Agents"
                                !hub.loggedIn -> "Sign in with Google for Voice.proto"
                                hub.voiceReady -> "Ready (${hub.email.ifBlank { "Google OAuth" }})"
                                else -> "Signed in • Ready to connect"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Cyan,
                        )
                    }
                    if (agyInstalled && !hub.loggedIn) {
                        Button(
                            onClick = {
                                dispatch(QuickCodeIntent.StartGoogleLogin)
                                showControlSheet = false
                            },
                        ) { Text("Sign In") }
                    } else if (agyInstalled && hub.loggedIn) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    dispatch(QuickCodeIntent.ToggleVoiceCall)
                                    showControlSheet = false
                                },
                            ) { Text(if (inCall) "End" else "Call") }
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.LogoutGoogle) }) { Text("Logout") }
                        }
                    }
                }

                if (state.chatMessages.isNotEmpty() || state.workedCards.isNotEmpty()) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            dispatch(QuickCodeIntent.ClearChat)
                            showControlSheet = false
                        },
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Clear Conversation")
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessageUi,
    showOpenCodeRecovery: Boolean,
    showGoogleLoginRecovery: Boolean,
    onGoogleLogin: () -> Unit,
    onSwitchOpenCode: () -> Unit,
    onCopy: () -> Unit,
    onStop: () -> Unit,
) {
    val isUser = message.role == ChatRole.USER
    val bubbleShape = if (isUser) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceCard,
            border = BorderStroke(1.dp, if (isUser) QuickCodeColors.Accent.copy(alpha = 0.35f) else QuickCodeColors.SurfaceBorder),
            shape = bubbleShape,
            modifier = if (isUser) Modifier.widthIn(min = 96.dp, max = 290.dp) else Modifier.fillMaxWidth(0.95f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = if (isUser) Modifier else Modifier.weight(1f),
                    ) {
                        Text(
                            text = message.senderLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isUser) QuickCodeColors.Accent else QuickCodeColors.Cyan,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        if (message.status.isNotBlank() && !isUser && message.status != "completed") {
                            Text(
                                text = "• ${message.status.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (message.status == "failed") QuickCodeColors.Coral else QuickCodeColors.Amber,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (message.timestamp.isNotBlank()) {
                            Text(message.timestamp, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                        }
                        if (!isUser && (message.text.isNotBlank() || message.error.isNotBlank())) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy",
                                tint = QuickCodeColors.InkMuted,
                                modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                            )
                        }
                    }
                }

                if (message.text.isNotBlank()) {
                    SelectionContainer {
                        FormattedChatText(raw = message.text, baseColor = QuickCodeColors.InkPrimary)
                    }
                }

                if (message.error.isNotBlank()) {
                    Surface(
                        color = Color(0xFF28121B),
                        border = BorderStroke(1.dp, QuickCodeColors.Coral.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(message.error, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                            if (showGoogleLoginRecovery || showOpenCodeRecovery) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (showGoogleLoginRecovery) {
                                        Button(
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            onClick = onGoogleLogin,
                                        ) { Text("Sign in Google", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    }
                                    if (showOpenCodeRecovery) {
                                        OutlinedButton(
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            onClick = onSwitchOpenCode,
                                        ) { Text("Use OpenCode", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                }

                if (message.status == "running" && message.linkedTaskId != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(modifier = Modifier.height(34.dp), onClick = onStop) {
                            Text("Stop", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormattedChatText(raw: String, baseColor: Color) {
    val segments = remember(raw) {
        val out = mutableListOf<Pair<Boolean, String>>()
        val parts = raw.split("```")
        parts.forEachIndexed { idx, chunk ->
            val clean = if (idx % 2 == 1) {
                chunk.trimStart('\r', '\n').let { c ->
                    val firstNl = c.indexOf('\n')
                    if (firstNl in 1..18 && c.substring(0, firstNl).all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                        c.substring(firstNl + 1)
                    } else {
                        c
                    }
                }.trimEnd()
            } else {
                chunk.trim()
            }
            if (clean.isNotEmpty()) out += (idx % 2 == 1) to clean
        }
        out
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { (isCode, chunk) ->
            if (isCode) {
                Surface(
                    color = QuickCodeColors.Obsidian,
                    border = QuickCodeCardDefaults.Border,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = chunk,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.Cyan,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            } else {
                val displayChunk = remember(chunk) {
                    chunk.lines()
                        .filterNot { line ->
                            val t = line.trim()
                            t.startsWith("|") && t.all { it == '|' || it == '-' || it == ':' || it == ' ' }
                        }
                        .joinToString("\n") { line ->
                            val trimmed = line.trimStart()
                            when {
                                trimmed.startsWith("### ") -> "**${trimmed.removePrefix("### ").trim()}**"
                                trimmed.startsWith("## ") -> "**${trimmed.removePrefix("## ").trim()}**"
                                trimmed.startsWith("# ") -> "**${trimmed.removePrefix("# ").trim()}**"
                                else -> line
                            }
                        }
                }
                val annotated = remember(displayChunk) {
                    buildAnnotatedString {
                        val inlineParts = displayChunk.split("`")
                        inlineParts.forEachIndexed { i, part ->
                            if (i % 2 == 1 && i < inlineParts.lastIndex) {
                                withStyle(
                                    SpanStyle(
                                        fontFamily = FontFamily.Monospace,
                                        color = QuickCodeColors.Cyan,
                                        background = QuickCodeColors.SurfaceElevated,
                                    ),
                                ) {
                                    append(" $part ")
                                }
                            } else {
                                val boldParts = part.split("**")
                                boldParts.forEachIndexed { b, bp ->
                                    if (b % 2 == 1 && b < boldParts.lastIndex) {
                                        withStyle(
                                            SpanStyle(
                                                fontWeight = FontWeight.SemiBold,
                                                color = QuickCodeColors.InkPrimary,
                                            ),
                                        ) {
                                            append(bp)
                                        }
                                    } else {
                                        append(bp)
                                    }
                                }
                            }
                        }
                    }
                }
                Text(text = annotated, style = MaterialTheme.typography.bodyMedium, color = baseColor)
            }
        }
    }
}

internal fun shortModelName(raw: String): String {
    val clean = raw.removePrefix("opencode/").trim()
    return when {
        clean.startsWith("deepseek-v4.1") -> "DeepSeek 4.1"
        clean.startsWith("mimo-v2.6") -> "MiMo 2.6"
        clean.startsWith("nemotron-3.5") -> "Nemotron 3.5"
        clean.startsWith("big-pickle") -> "Big Pickle"
        else -> clean.removeSuffix("-free").let { if (it.length <= 16) it else it.take(15) + "…" }
    }
}

private fun formatElapsed(ms: Long): String = when {
    ms <= 0L -> ""
    ms < 1000L -> "${ms}ms"
    else -> String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
}

@Composable
private fun WorkedCardRow(
    card: WorkedToolCard,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    val failed = card.status.equals("Failed", ignoreCase = true) ||
        card.status.equals("Error", ignoreCase = true) ||
        card.status.equals("Blocked", ignoreCase = true)
    Surface(
        color = QuickCodeColors.Obsidian,
        border = QuickCodeCardDefaults.Border,
        shape = QuickCodeCardDefaults.CompactShape,
        modifier = Modifier.fillMaxWidth(0.95f).clickable(onClick = onToggle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                    contentDescription = card.status,
                    tint = if (failed) QuickCodeColors.Coral else QuickCodeColors.Accent,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = card.status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (failed) QuickCodeColors.Coral else QuickCodeColors.InkPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val durText = formatElapsed(card.elapsedMs)
                if (durText.isNotEmpty()) {
                    Text(durText, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                }
                Icon(
                    imageVector = if (card.expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Expand",
                    tint = QuickCodeColors.InkMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (card.expanded && (card.detail.isNotBlank() || card.toolName.isNotBlank())) {
                Surface(
                    color = QuickCodeColors.SurfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = card.toolName,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = QuickCodeColors.Cyan,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy detail",
                                tint = QuickCodeColors.InkMuted,
                                modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                            )
                        }
                        if (card.detail.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = card.detail.take(1200),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = QuickCodeColors.InkPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceOrb(phase: VoicePhase, enabled: Boolean, onClick: () -> Unit) {
    val active = phase != VoicePhase.IDLE
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(950), RepeatMode.Reverse),
        label = "pulse",
    )
    val ringColor = when (phase) {
        VoicePhase.LISTENING, VoicePhase.SPEAKING -> QuickCodeColors.Accent
        VoicePhase.CONNECTING, VoicePhase.THINKING -> QuickCodeColors.Violet
        VoicePhase.INTERRUPTED -> QuickCodeColors.Coral
        VoicePhase.IDLE -> if (enabled) QuickCodeColors.Cyan else QuickCodeColors.SurfaceBorder
    }
    val orbBrush = when (phase) {
        VoicePhase.LISTENING, VoicePhase.SPEAKING -> Brush.radialGradient(
            listOf(QuickCodeColors.Accent, QuickCodeColors.Violet.copy(alpha = 0.45f), QuickCodeColors.Obsidian),
        )
        VoicePhase.CONNECTING, VoicePhase.THINKING -> Brush.radialGradient(listOf(QuickCodeColors.Violet, QuickCodeColors.SurfaceElevated))
        VoicePhase.INTERRUPTED -> Brush.radialGradient(listOf(QuickCodeColors.Coral, QuickCodeColors.SurfaceElevated))
        VoicePhase.IDLE -> Brush.radialGradient(listOf(Color(0xFF17223B), QuickCodeColors.Void))
    }

    Box(
        modifier = Modifier
            .size(56.dp)
            .scale(if (active) pulse else 1f)
            .clip(CircleShape)
            .border(2.dp, ringColor.copy(alpha = 0.7f), CircleShape)
            .background(orbBrush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (active) Icons.Rounded.Mic else Icons.Rounded.Call,
            contentDescription = phase.name,
            tint = if (enabled) QuickCodeColors.InkPrimary else QuickCodeColors.InkMuted,
            modifier = Modifier.size(22.dp),
        )
    }
}
