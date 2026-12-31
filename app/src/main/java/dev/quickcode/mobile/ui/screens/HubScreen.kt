package dev.quickcode.mobile.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.DelegatedTaskUi
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.domain.WorkedToolCard
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
internal fun HubScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var promptText by remember { mutableStateOf("") }
    var oauthCodeInput by remember { mutableStateOf("") }
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val inCall = state.voicePhase != VoicePhase.IDLE
    val hub = state.agyHub
    val agyCat = state.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }
    val agyInstalled = hub.installed || agyCat?.installed == true

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Voice-First Obsidian Hero Console + Live Status Strip
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = if (inCall) BorderStroke(1.dp, QuickCodeColors.Accent) else QuickCodeCardDefaults.GlowBorder,
                shape = QuickCodeCardDefaults.Shape,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Gemini Live Voice",
                                style = MaterialTheme.typography.titleMedium,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = "Voice.proto • 600ms pre-roll • AEC + NS • <20ms barge-in",
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.Cyan,
                            )
                        }
                    }

                    // Live 2x2 readiness grid from single source of truth
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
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

                    VoiceOrb(
                        phase = state.voicePhase,
                        enabled = runtimeReady && agyInstalled && hub.loggedIn,
                        onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) },
                    )

                    Text(
                        text = when {
                            !runtimeReady -> state.runtime.message
                            !agyInstalled && agyCat?.installing == true -> "Provisioning agy CLI (${agyCat.installStage})…"
                            !agyInstalled -> "Waiting for agy CLI setup"
                            !hub.loggedIn -> "User hand-over needed: Sign in with Google below"
                            inCall -> state.voiceStatusText
                            hub.voiceReady -> "Live Voice Ready — tap orb or Start Call"
                            hub.running -> "agy --hub warming /voice/health (${hub.voiceState})"
                            else -> "OAuth active — tap Start Call or Start Hub"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (inCall || hub.voiceReady) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                    )

                    if (agyInstalled && hub.loggedIn) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (inCall) QuickCodeColors.Coral else QuickCodeColors.Accent,
                                    contentColor = QuickCodeColors.Void,
                                ),
                            ) {
                                Icon(if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Call, contentDescription = null)
                                Text(if (inCall) " End Call" else " Start Call", fontWeight = FontWeight.Bold)
                            }

                            if (inCall) {
                                OutlinedButton(onClick = { dispatch(QuickCodeIntent.BargeInVoice) }) {
                                    Icon(Icons.Rounded.PanTool, contentDescription = "Barge-in")
                                    Text(" Barge-In")
                                }
                                IconButton(onClick = { dispatch(QuickCodeIntent.ToggleVoiceMute) }) {
                                    Icon(
                                        imageVector = if (state.voiceMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                        contentDescription = "Mute",
                                        tint = if (state.voiceMuted) QuickCodeColors.Coral else QuickCodeColors.Accent,
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AudioOutputRoute.entries.forEach { route ->
                                FilterChip(
                                    selected = state.audioRoute == route,
                                    onClick = { dispatch(QuickCodeIntent.SelectAudioRoute(route)) },
                                    label = { Text(route.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = QuickCodeColors.AccentDim,
                                        selectedLabelColor = QuickCodeColors.Accent,
                                    ),
                                )
                            }
                        }
                    }

                    if (state.userTranscript.isNotBlank() || state.agentTranscript.isNotBlank()) {
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (state.userTranscript.isNotBlank()) {
                                    Text("You: ${state.userTranscript}", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Cyan)
                                }
                                if (state.agentTranscript.isNotBlank()) {
                                    Text("Gemini: ${state.agentTranscript}", style = MaterialTheme.typography.bodyMedium, color = QuickCodeColors.InkPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Google OAuth + User Hand-Over Card (when runtime ready)
        if (runtimeReady) {
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    border = if (!hub.loggedIn) BorderStroke(1.dp, QuickCodeColors.Amber.copy(alpha = 0.6f)) else QuickCodeCardDefaults.Border,
                    shape = QuickCodeCardDefaults.Shape,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when {
                            !agyInstalled -> {
                                Text(
                                    text = if (agyCat?.installing == true) {
                                        "Provisioning Antigravity CLI (agy): ${agyCat.installStage}"
                                    } else {
                                        "Antigravity CLI (agy) required for Google-OAuth Voice Hub."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (agyCat?.installing != true) {
                                    Button(onClick = { dispatch(QuickCodeIntent.StartAgyInstall) }) {
                                        Text("Install agy CLI")
                                    }
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = QuickCodeColors.Accent)
                                }
                            }

                            !hub.loggedIn -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = QuickCodeColors.Amber)
                                    Text(
                                        text = "Hand-Over Needed: Google Sign-In",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = QuickCodeColors.Amber,
                                    )
                                }
                                Text(
                                    text = "1) Chrome me apna Google account & screen-lock/fingerprint verify karein.\n" +
                                        "2) Redirect hone par browser URL bar (http://127.0.0.1...) ya auth code copy karein.\n" +
                                        "3) Yahan Paste karke Complete dabayein.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkMuted,
                                )

                                if (hub.loginBusy) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = QuickCodeColors.Amber)
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !hub.loginBusy,
                                        onClick = { dispatch(QuickCodeIntent.StartGoogleLogin) },
                                    ) {
                                        Text(if (hub.loginState == "pending") "Restart Sign-In" else "Sign in with Google")
                                    }
                                    if (hub.loginUrl.isNotBlank()) {
                                        OutlinedButton(onClick = { dispatch(QuickCodeIntent.ReopenGoogleLoginUrl) }) {
                                            Text("Open Chrome")
                                        }
                                    }
                                }

                                if (hub.clipboardRedirectHint.isNotBlank()) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = QuickCodeColors.Cyan,
                                            contentColor = QuickCodeColors.Void,
                                        ),
                                    ) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null)
                                        Text(" Paste Detected Redirect & Complete", fontWeight = FontWeight.Bold)
                                    }
                                }

                                if (hub.loginState == "pending" || hub.loginUrl.isNotBlank()) {
                                    OutlinedTextField(
                                        value = oauthCodeInput,
                                        onValueChange = { oauthCodeInput = it },
                                        label = { Text("Paste http://127.0.0.1 redirect URL or code") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            enabled = oauthCodeInput.isNotBlank() && !hub.loginBusy,
                                            onClick = {
                                                dispatch(QuickCodeIntent.SubmitGoogleAuthInput(oauthCodeInput))
                                                oauthCodeInput = ""
                                            },
                                        ) {
                                            Text("Complete Login")
                                        }
                                        OutlinedButton(
                                            enabled = !hub.loginBusy,
                                            onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                                        ) {
                                            Text("Paste Clipboard")
                                        }
                                    }
                                }

                                if (hub.loginError.isNotBlank()) {
                                    Text(text = hub.loginError, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                                }
                            }

                            else -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Google OAuth Active ${hub.email}".trim(),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = QuickCodeColors.Accent,
                                        )
                                        Text(
                                            text = "agy --hub :${hub.hubPort} • voice=${hub.voiceState} • csrf=${if (hub.csrfToken.isNotBlank()) "ok" else "pending"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = QuickCodeColors.InkMuted,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                dispatch(if (hub.running) QuickCodeIntent.StopAgyHub else QuickCodeIntent.StartAgyHub)
                                            },
                                        ) {
                                            Text(if (hub.running) "Stop Hub" else "Start Hub")
                                        }
                                        OutlinedButton(onClick = { dispatch(QuickCodeIntent.LogoutGoogle) }) {
                                            Text("Logout")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Universal MCP Agent Delegation Bar
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    border = QuickCodeCardDefaults.Border,
                    shape = QuickCodeCardDefaults.Shape,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Delegate via Universal MCP (/mcp)",
                            style = MaterialTheme.typography.titleSmall,
                            color = QuickCodeColors.InkPrimary,
                        )
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AgentKind.entries.forEach { agent ->
                                FilterChip(
                                    selected = state.selectedAgent == agent,
                                    onClick = { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                                    label = { Text(agent.title) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = QuickCodeColors.AccentDim,
                                        selectedLabelColor = QuickCodeColors.Accent,
                                    ),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = promptText,
                                onValueChange = { promptText = it },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                placeholder = { Text("Send task to ${state.selectedAgent.id}…") },
                                singleLine = true,
                            )
                            Surface(
                                color = if (promptText.isNotBlank()) QuickCodeColors.Accent else QuickCodeColors.SurfaceElevated,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(48.dp),
                            ) {
                                IconButton(
                                    enabled = promptText.isNotBlank(),
                                    onClick = {
                                        dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(promptText))
                                        promptText = ""
                                    },
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Send",
                                        tint = if (promptText.isNotBlank()) QuickCodeColors.Void else QuickCodeColors.InkMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Collapsible "Worked" Tool Summary Cards
        items(state.workedCards, key = { it.id }) { card ->
            WorkedCardRow(
                card = card,
                onToggle = { dispatch(QuickCodeIntent.ToggleWorkedCard(card.id)) },
            )
        }

        // 5. Live Delegated Tasks Feed
        items(state.tasks, key = { it.id }) { task ->
            TaskCard(task = task, onStop = { dispatch(QuickCodeIntent.StopTask(task.id)) })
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun WorkedCardRow(card: WorkedToolCard, onToggle: () -> Unit) {
    Surface(
        color = QuickCodeColors.SurfaceCard,
        border = QuickCodeCardDefaults.Border,
        shape = QuickCodeCardDefaults.CompactShape,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Worked ${card.elapsedMs}ms • ${card.toolName}", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Accent)
                Text("${card.status} ${if (card.expanded) "▲" else "▼"}", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
            }
            Text(card.title, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
            if (card.expanded && card.detail.isNotBlank()) {
                Text(card.detail.take(800), style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
            }
        }
    }
}

@Composable
private fun VoiceOrb(phase: VoicePhase, enabled: Boolean, onClick: () -> Unit) {
    val active = phase != VoicePhase.IDLE
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.07f,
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
            .size(124.dp)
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
            modifier = Modifier.size(42.dp),
        )
    }
}

@Composable
private fun TaskCard(task: DelegatedTaskUi, onStop: () -> Unit) {
    Surface(
        color = QuickCodeColors.SurfaceCard,
        border = QuickCodeCardDefaults.Border,
        shape = QuickCodeCardDefaults.CompactShape,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${task.agent.title} • ${task.id}", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.Cyan)
                Text(
                    text = task.status.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (task.status) {
                        "completed" -> QuickCodeColors.Accent
                        "failed", "stopped" -> QuickCodeColors.Coral
                        else -> QuickCodeColors.Amber
                    },
                )
            }
            Text(task.prompt, style = MaterialTheme.typography.bodyMedium, color = QuickCodeColors.InkPrimary)
            if (task.output.isNotBlank()) {
                Text(task.output.takeLast(600), style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
            }
            if (task.error.isNotBlank()) {
                Text(task.error, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
            }
            if (task.status == "running") {
                OutlinedButton(onClick = onStop) { Text("Stop Task") }
            }
        }
    }
}
