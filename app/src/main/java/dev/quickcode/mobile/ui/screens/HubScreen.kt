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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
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

@Composable
internal fun HubScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var oauthCodeInput by remember { mutableStateOf("") }
    var promptText by remember { mutableStateOf("") }

    val hub = state.agyHub
    val agyCat = state.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }
    val openCodeInstalled = state.catalog.firstOrNull { it.kind == AgentKind.OPENCODE }?.installed == true
    val selectedCat = state.catalog.firstOrNull { it.kind == state.selectedAgent }
    val agyInstalled = hub.installed || agyCat?.installed == true
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val inCall = state.voicePhase != VoicePhase.IDLE
    val hasPendingAuth = runtimeReady && agyInstalled && !hub.loggedIn &&
        (hub.loginState == "pending" || hub.loginUrl.isNotBlank() || hub.clipboardRedirectHint.isNotBlank() || hub.loginBusy || hub.loginError.isNotBlank())

    val workedByTask = remember(state.workedCards) {
        state.workedCards.filter { !it.linkedTaskId.isNullOrBlank() }.associateBy { it.linkedTaskId!! }
    }
            val unlinkedWorked = remember(state.workedCards) {
        state.workedCards.filter { it.linkedTaskId.isNullOrBlank() }.take(2)
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            runCatching {
                listState.animateScrollToItem((state.chatMessages.size + unlinkedWorked.size).coerceAtLeast(0))
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
            verticalArrangement = Arrangement.spacedBy(QuickCodeSpace.SectionGap),
        ) {
            // 1. Sleek Top Voice & Google OAuth Status Bar (compact by default so chat breathes)
            item(key = "voice_console") {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    border = if (inCall) BorderStroke(1.dp, QuickCodeColors.Accent) else QuickCodeCardDefaults.GlowBorder,
                    shape = QuickCodeCardDefaults.Shape,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(QuickCodeSpace.CardPad),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(QuickCodeSpace.RowGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Gemini Live Voice",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = QuickCodeColors.InkPrimary,
                                )
                                Text(
                                    text = when {
                                        !runtimeReady -> state.runtime.message
                                        !agyInstalled && agyCat?.installing == true -> "Provisioning agy CLI (${agyCat.installStage})…"
                                        !agyInstalled -> "Syncing agy CLI status…"
                                        !hub.loggedIn -> "● agy ready • Sign In for Voice"
                                        inCall -> state.voiceStatusText
                                        hub.voiceReady -> "Voice.proto ready • 600ms pre-roll + AEC"
                                        else -> "OAuth active • Tap Call for /voice/ws"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (inCall || hub.voiceReady) QuickCodeColors.Accent else QuickCodeColors.Cyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (state.chatMessages.isNotEmpty() || state.workedCards.isNotEmpty()) {
                                IconButton(
                                    modifier = Modifier.size(34.dp),
                                    onClick = { dispatch(QuickCodeIntent.ClearChat) },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = "Clear Chat",
                                        tint = QuickCodeColors.InkMuted,
                                    )
                                }
                            }

                            if (runtimeReady && agyInstalled) {
                                Surface(
                                    color = if (hub.loggedIn) QuickCodeColors.Accent else QuickCodeColors.AccentDim,
                                    border = BorderStroke(1.dp, QuickCodeColors.Accent.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable {
                                        if (hub.loggedIn) dispatch(QuickCodeIntent.ToggleVoiceCall)
                                        else dispatch(QuickCodeIntent.StartGoogleLogin)
                                    },
                                ) {
                                    Text(
                                        text = when {
                                            inCall -> "End"
                                            hub.loggedIn -> "Call"
                                            else -> "Sign In"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (hub.loggedIn) QuickCodeColors.Void else QuickCodeColors.Accent,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }

                            Surface(
                                color = QuickCodeColors.SurfaceElevated,
                                border = QuickCodeCardDefaults.Border,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable {
                                    dispatch(QuickCodeIntent.SetVoiceConsoleExpanded(!state.voiceConsoleExpanded))
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (state.voiceConsoleExpanded) "Hide" else "Orb",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkPrimary,
                                    )
                                    Icon(
                                        imageVector = if (state.voiceConsoleExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = "Toggle voice console",
                                        tint = QuickCodeColors.Accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }

                        // Compact 2x2 readiness grid always neatly visible at top
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReadinessChip("agy CLI", agyInstalled, Modifier.weight(1f))
                                ReadinessChip("Google Auth", hub.loggedIn, Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReadinessChip("Hub :${hub.hubPort}", hub.running, Modifier.weight(1f))
                                ReadinessChip("/voice/ws", hub.voiceReady, Modifier.weight(1f))
                            }
                        }

                        // Expandable Full VoiceOrb + Audio Controls OR Pending Google Sign-In Hand-Over
                        AnimatedVisibility(visible = state.voiceConsoleExpanded || inCall || hasPendingAuth) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (state.voiceConsoleExpanded || inCall) {
                                    VoiceOrb(
                                        phase = state.voicePhase,
                                        enabled = runtimeReady && agyInstalled,
                                        onClick = {
                                            if (hub.loggedIn) dispatch(QuickCodeIntent.ToggleVoiceCall)
                                            else dispatch(QuickCodeIntent.StartGoogleLogin)
                                        },
                                    )
                                }

                                if (runtimeReady && agyInstalled) {
                                    if (!hub.loggedIn) {
                                        Surface(
                                            color = QuickCodeColors.SurfaceElevated,
                                            border = BorderStroke(1.dp, QuickCodeColors.Amber.copy(alpha = 0.45f)),
                                            shape = QuickCodeCardDefaults.CompactShape,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = QuickCodeColors.Amber, modifier = Modifier.size(18.dp))
                                                    Text(
                                                        text = "Hand-Over Needed: Google Sign-In",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        color = QuickCodeColors.Amber,
                                                    )
                                                }
                                                Text(
                                                    text = "1) Chrome me Google account + screen-lock verify karein.\n" +
                                                        "2) Redirect URL (http://127.0.0.1...) copy karke Complete karein.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = QuickCodeColors.InkMuted,
                                                )
                                                if (hub.loginBusy) {
                                                    LinearProgressIndicator(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        color = QuickCodeColors.Accent,
                                                        trackColor = QuickCodeColors.Obsidian,
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Button(
                                                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                                        enabled = !hub.loginBusy,
                                                        onClick = { dispatch(QuickCodeIntent.StartGoogleLogin) },
                                                    ) {
                                                        Text(if (hub.loginState == "pending") "Restart Sign-In" else "Sign in with Google", maxLines = 1)
                                                    }
                                                    if (hub.loginUrl.isNotBlank()) {
                                                        OutlinedButton(
                                                            modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                                            onClick = { dispatch(QuickCodeIntent.ReopenGoogleLoginUrl) },
                                                        ) {
                                                            Text("Chrome", maxLines = 1)
                                                        }
                                                    }
                                                }
                                                if (hub.clipboardRedirectHint.isNotBlank()) {
                                                    Button(
                                                        modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.CompactControlH),
                                                        onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = QuickCodeColors.Cyan,
                                                            contentColor = QuickCodeColors.Void,
                                                        ),
                                                    ) {
                                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Text(" Paste Redirect & Complete", fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                                if (hub.loginState == "pending" || hub.loginUrl.isNotBlank()) {
                                                    OutlinedTextField(
                                                        value = oauthCodeInput,
                                                        onValueChange = { oauthCodeInput = it },
                                                        label = { Text("Redirect URL or auth code") },
                                                        modifier = Modifier.fillMaxWidth(),
                                                        shape = RoundedCornerShape(12.dp),
                                                        singleLine = true,
                                                    )
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        Button(
                                                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                                            enabled = oauthCodeInput.isNotBlank() && !hub.loginBusy,
                                                            onClick = {
                                                                dispatch(QuickCodeIntent.SubmitGoogleAuthInput(oauthCodeInput))
                                                                oauthCodeInput = ""
                                                            },
                                                        ) {
                                                            Text("Complete Login", maxLines = 1)
                                                        }
                                                        OutlinedButton(
                                                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                                            enabled = !hub.loginBusy,
                                                            onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                                                        ) {
                                                            Text("Paste Clipboard", maxLines = 1)
                                                        }
                                                    }
                                                }
                                                if (hub.loginError.isNotBlank()) {
                                                    Text(text = hub.loginError, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                                                }
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Button(
                                                modifier = Modifier.weight(1f).height(QuickCodeSpace.ControlH),
                                                onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (inCall) QuickCodeColors.Coral else QuickCodeColors.Accent,
                                                    contentColor = QuickCodeColors.Void,
                                                ),
                                            ) {
                                                Icon(if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Call, contentDescription = null)
                                                Text(if (inCall) " End Call" else " Start Live Call", fontWeight = FontWeight.Bold)
                                            }
                                            if (inCall) {
                                                OutlinedButton(
                                                    modifier = Modifier.height(QuickCodeSpace.ControlH),
                                                    onClick = { dispatch(QuickCodeIntent.BargeInVoice) },
                                                ) {
                                                    Icon(Icons.Rounded.PanTool, contentDescription = "Barge-in", modifier = Modifier.size(16.dp))
                                                    Text(" Barge-In")
                                                }
                                                IconButton(onClick = { dispatch(QuickCodeIntent.ToggleVoiceMute) }) {
                                                    Icon(
                                                        imageVector = if (state.voiceMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                                        contentDescription = "Mute",
                                                        tint = if (state.voiceMuted) QuickCodeColors.Coral else QuickCodeColors.Accent,
                                                    )
                                                }
                                            } else {
                                                OutlinedButton(
                                                    modifier = Modifier.height(QuickCodeSpace.ControlH),
                                                    onClick = { dispatch(QuickCodeIntent.LogoutGoogle) },
                                                ) {
                                                    Text("Logout")
                                                }
                                            }
                                        }
                                        if (inCall) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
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
                            }
                        }
                    }
                }
            }

            // 2. Empty Welcome State + Starter Prompts (prominent & uncluttered!)
            if (state.chatMessages.isEmpty() && state.workedCards.isEmpty()) {
                item(key = "chat_empty") {
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        border = QuickCodeCardDefaults.Border,
                        shape = QuickCodeCardDefaults.Shape,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "QuickCode Assistant",
                                style = MaterialTheme.typography.titleSmall,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = "Delegate tasks via /mcp to ${state.selectedAgent.title}, run live Voice.proto calls, or automate Phone & Browser tools.",
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkMuted,
                            )
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    "Check CLI tools in /root/.local/bin",
                                    "List files in /root/workspace",
                                    "Summarize git status",
                                    "Reply with OK if ready",
                                ).forEach { sample ->
                                    AssistChip(
                                        enabled = runtimeReady,
                                        onClick = { dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(sample)) },
                                        label = { Text(sample, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Chronological Conversation Turns + Inline Worked Tool Trace before each reply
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

            // 4. Unlinked Phone/Browser/Studio/Installer Worked Tool Cards
            if (unlinkedWorked.isNotEmpty()) {
                items(unlinkedWorked, key = { "u_${it.id}" }) { card ->
                    WorkedCardRow(
                        card = card,
                        onToggle = { dispatch(QuickCodeIntent.ToggleWorkedCard(card.id)) },
                        onCopy = { copyToClipboard(card.toolName, card.detail) },
                    )
                }
            }
        }

        // 5. Persistent Docked Bottom Chat Composer Bar
        Surface(
            color = QuickCodeColors.Obsidian,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = QuickCodeColors.SurfaceBorder, thickness = 1.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentKind.entries.forEach { agent ->
                        val cat = state.catalog.firstOrNull { it.kind == agent }
                        val isInstalled = cat?.installed == true
                        val selected = state.selectedAgent == agent
                        FilterChip(
                            selected = selected,
                            onClick = { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                            label = {
                                Text(
                                    text = (if (isInstalled) "● " else "○ ") + agent.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = QuickCodeColors.AccentDim,
                                selectedLabelColor = QuickCodeColors.Accent,
                            ),
                        )
                    }
                }

                if (runtimeReady && state.selectedAgent == AgentKind.OPENCODE && selectedCat?.installed == true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = QuickCodeSpace.ScreenH)
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "No-Key Free:",
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.Cyan,
                        )
                        state.openCode.models.take(5).forEach { m ->
                            val picked = state.openCode.activeModel == m
                            FilterChip(
                                selected = picked,
                                onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(m)) },
                                label = { Text(m.removePrefix("opencode/"), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                } else if (runtimeReady && selectedCat?.installed == false && !selectedCat.installing) {
                    Surface(
                        color = QuickCodeColors.SurfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = QuickCodeSpace.ScreenH)
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { dispatch(QuickCodeIntent.InstallAgent(state.selectedAgent)) },
                    ) {
                        Text(
                            text = "${state.selectedAgent.title} not installed yet • Tap here to Install",
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.Amber,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = QuickCodeSpace.ScreenH, end = QuickCodeSpace.ScreenH, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(22.dp),
                        placeholder = { Text("Message ${state.selectedAgent.title}…", maxLines = 1) },
                        maxLines = 3,
                    )

                    Surface(
                        color = if (inCall) QuickCodeColors.Coral else QuickCodeColors.SurfaceElevated,
                        border = QuickCodeCardDefaults.Border,
                        shape = CircleShape,
                        modifier = Modifier.size(44.dp),
                    ) {
                        IconButton(
                            enabled = runtimeReady && agyInstalled,
                            onClick = {
                                if (hub.loggedIn) dispatch(QuickCodeIntent.ToggleVoiceCall)
                                else dispatch(QuickCodeIntent.SetVoiceConsoleExpanded(!state.voiceConsoleExpanded))
                            },
                        ) {
                            Icon(
                                imageVector = if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Mic,
                                contentDescription = "Voice Call",
                                tint = if (inCall) QuickCodeColors.Void else QuickCodeColors.Cyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Surface(
                        color = if (promptText.isNotBlank() && runtimeReady) QuickCodeColors.Accent else QuickCodeColors.SurfaceElevated,
                        shape = CircleShape,
                        modifier = Modifier.size(44.dp),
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
            border = BorderStroke(
                width = 1.dp,
                color = if (isUser) QuickCodeColors.Accent.copy(alpha = 0.4f) else QuickCodeColors.SurfaceBorder,
            ),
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
                        if (message.status.isNotBlank() && !isUser) {
                            val stColor = when (message.status) {
                                "completed", "voice" -> QuickCodeColors.Accent
                                "failed", "stopped" -> QuickCodeColors.Coral
                                else -> QuickCodeColors.Amber
                            }
                            Text(
                                text = "• ${message.status.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = stColor,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (message.timestamp.isNotBlank()) {
                            Text(
                                text = message.timestamp,
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                        if (!isUser && (message.text.isNotBlank() || message.error.isNotBlank())) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy reply",
                                tint = QuickCodeColors.InkMuted,
                                modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                            )
                        }
                    }
                }

                if (message.text.isNotBlank()) {
                    SelectionContainer {
                        FormattedChatText(
                            raw = message.text,
                            baseColor = QuickCodeColors.InkPrimary,
                        )
                    }
                }

                if (message.error.isNotBlank()) {
                    Surface(
                        color = Color(0xFF28121B),
                        border = BorderStroke(1.dp, QuickCodeColors.Coral.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = message.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.Coral,
                            )
                            if (showGoogleLoginRecovery || showOpenCodeRecovery) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (showGoogleLoginRecovery) {
                                        Button(
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            onClick = onGoogleLogin,
                                        ) {
                                            Text("Sign in Google", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                    }
                                    if (showOpenCodeRecovery) {
                                        OutlinedButton(
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            onClick = onSwitchOpenCode,
                                        ) {
                                            Text("Use OpenCode", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (message.status == "running" && message.linkedTaskId != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(
                            modifier = Modifier.height(34.dp),
                            onClick = onStop,
                        ) {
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
                val annotated = remember(chunk) {
                    buildAnnotatedString {
                        val inlineParts = chunk.split("`")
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
                                append(part)
                            }
                        }
                    }
                }
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.bodyMedium,
                    color = baseColor,
                )
            }
        }
    }
}

@Composable
private fun ReadinessChip(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = if (ok) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceElevated,
        border = BorderStroke(1.dp, if (ok) QuickCodeColors.Accent.copy(alpha = 0.5f) else QuickCodeColors.SurfaceBorder),
        shape = RoundedCornerShape(10.dp),
    ) {
        Text(
            text = (if (ok) "● " else "○ ") + label,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            maxLines = 1,
        )
    }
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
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
                    modifier = Modifier.size(16.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Worked ${card.elapsedMs}ms • ${card.toolName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.InkPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = card.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = QuickCodeColors.InkMuted,
                        maxLines = 1,
                    )
                }
                if (card.timestamp.isNotBlank()) {
                    Text(
                        text = card.timestamp,
                        style = MaterialTheme.typography.labelSmall,
                        color = QuickCodeColors.InkMuted,
                    )
                }
                Text(
                    text = card.status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) QuickCodeColors.Coral else QuickCodeColors.Cyan,
                )
                Icon(
                    imageVector = if (card.expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Expand",
                    tint = QuickCodeColors.InkMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (card.expanded && card.detail.isNotBlank()) {
                Surface(
                    color = QuickCodeColors.SurfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy detail",
                                tint = QuickCodeColors.InkMuted,
                                modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                            )
                        }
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
            .size(96.dp)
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
            modifier = Modifier.size(34.dp),
        )
    }
}
