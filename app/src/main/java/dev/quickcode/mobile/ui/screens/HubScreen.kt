package dev.quickcode.mobile.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.DelegatedTaskUi
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.domain.WorkedToolCard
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

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Live Voice Console (Voice.proto -> agy --hub)
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Gemini Live Voice (No API Key)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = QuickCodeColors.InkPrimary,
                    )

                    VoiceOrb(
                        phase = state.voicePhase,
                        enabled = runtimeReady && state.agyHub.installed && state.agyHub.loggedIn,
                        onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) },
                    )

                    Text(
                        text = state.voiceStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.InkMuted,
                    )

                    // Real call controls only when runtime + agy are ready
                    if (state.agyHub.loggedIn) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (inCall) QuickCodeColors.Coral else QuickCodeColors.Emerald,
                                ),
                            ) {
                                Icon(
                                    imageVector = if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Call,
                                    contentDescription = null,
                                )
                                Text(
                                    text = if (inCall) " End Voice" else " Start Voice",
                                    fontWeight = FontWeight.SemiBold,
                                )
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
                                        tint = if (state.voiceMuted) QuickCodeColors.Coral else QuickCodeColors.Emerald,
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
                                )
                            }
                        }
                    }

                    if (state.userTranscript.isNotBlank() || state.agentTranscript.isNotBlank()) {
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (state.userTranscript.isNotBlank()) {
                                    Text(
                                        text = "You: ${state.userTranscript}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = QuickCodeColors.Cyan,
                                    )
                                }
                                if (state.agentTranscript.isNotBlank()) {
                                    Text(
                                        text = "Gemini: ${state.agentTranscript}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = QuickCodeColors.InkPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Google OAuth + agy --hub status card
        if (runtimeReady) {
            item {
                val hub = state.agyHub
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val agyJob = state.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }
                        when {
                            !hub.installed -> {
                                Text(
                                    text = if (agyJob?.installing == true) {
                                        "Provisioning Antigravity CLI (agy): ${agyJob.installStage}"
                                    } else {
                                        "Antigravity CLI (agy) required for Google-OAuth Live Voice."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = QuickCodeColors.InkPrimary,
                                )
                                if (agyJob?.installing != true) {
                                    Button(onClick = { dispatch(QuickCodeIntent.StartAgyInstall) }) {
                                        Text("Install agy CLI")
                                    }
                                }
                            }
                            !hub.loggedIn -> {
                                Text(
                                    text = "Google Account Sign-In (Zero API Key)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = QuickCodeColors.InkPrimary,
                                )
                                Text(
                                    text = "Sign in with Google via agy login --no-browser, then paste the localhost redirect URL or code below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkMuted,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { dispatch(QuickCodeIntent.StartGoogleLogin) }) {
                                        Text("Sign in with Google")
                                    }
                                }
                                if (hub.loginUrl.isNotBlank() || hub.loginState == "pending") {
                                    OutlinedTextField(
                                        value = oauthCodeInput,
                                        onValueChange = { oauthCodeInput = it },
                                        label = { Text("Paste http://127.0.0.1 redirect URL or code") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Button(
                                        enabled = oauthCodeInput.isNotBlank(),
                                        onClick = {
                                            dispatch(QuickCodeIntent.SubmitGoogleAuthInput(oauthCodeInput))
                                            oauthCodeInput = ""
                                        },
                                    ) {
                                        Text("Complete Google Login")
                                    }
                                }
                                if (hub.loginError.isNotBlank()) {
                                    Text(
                                        text = hub.loginError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = QuickCodeColors.Coral,
                                    )
                                }
                            }
                            else -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(
                                            text = "Google OAuth Active ${hub.email}".trim(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = QuickCodeColors.Emerald,
                                        )
                                        Text(
                                            text = "agy --hub :${hub.hubPort} • voice=${hub.voiceState}",
                                            style = MaterialTheme.typography.bodySmall,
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

            // 3. Direct Universal MCP Delegation Prompt Bar
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Delegate via Universal MCP (/mcp)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = QuickCodeColors.InkPrimary,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AgentKind.entries.forEach { agent ->
                                FilterChip(
                                    selected = state.selectedAgent == agent,
                                    onClick = { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                                    label = { Text(agent.title) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = promptText,
                                onValueChange = { promptText = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Send task to ${state.selectedAgent.id}…") },
                                singleLine = true,
                            )
                            IconButton(
                                enabled = promptText.isNotBlank(),
                                onClick = {
                                    dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(promptText))
                                    promptText = ""
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send")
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
private fun WorkedCardRow(card: WorkedToolCard, onToggle: () -> Unit) {
    Surface(
        color = QuickCodeColors.SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Worked ${card.elapsedMs}ms • ${card.toolName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = QuickCodeColors.Emerald,
                )
                Text(
                    text = "${card.status} ${if (card.expanded) "▲" else "▼"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.InkMuted,
                )
            }
            Text(
                text = card.title,
                style = MaterialTheme.typography.bodySmall,
                color = QuickCodeColors.InkPrimary,
            )
            if (card.expanded && card.detail.isNotBlank()) {
                Text(
                    text = card.detail.take(800),
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
            }
        }
    }
}

@Composable
private fun VoiceOrb(phase: VoicePhase, enabled: Boolean, onClick: () -> Unit) {
    val active = phase != VoicePhase.IDLE
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse",
    )
    val orbBrush = when (phase) {
        VoicePhase.LISTENING, VoicePhase.SPEAKING -> Brush.radialGradient(listOf(QuickCodeColors.Emerald, QuickCodeColors.Cyan))
        VoicePhase.CONNECTING, VoicePhase.THINKING -> Brush.radialGradient(listOf(QuickCodeColors.Amber, QuickCodeColors.Cyan))
        VoicePhase.INTERRUPTED -> Brush.radialGradient(listOf(QuickCodeColors.Coral, QuickCodeColors.Amber))
        VoicePhase.IDLE -> Brush.radialGradient(listOf(QuickCodeColors.SurfaceElevated, QuickCodeColors.Obsidian))
    }

    Box(
        modifier = Modifier
            .size(116.dp)
            .scale(if (active) pulse else 1f)
            .clip(CircleShape)
            .background(orbBrush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (active) Icons.Rounded.Mic else Icons.Rounded.Call,
            contentDescription = phase.name,
            tint = QuickCodeColors.InkPrimary,
            modifier = Modifier.size(40.dp),
        )
    }
}

@Composable
private fun TaskCard(task: DelegatedTaskUi, onStop: () -> Unit) {
    Surface(
        color = QuickCodeColors.SurfaceCard,
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${task.agent.title} • ${task.id}",
                    style = MaterialTheme.typography.labelLarge,
                    color = QuickCodeColors.Cyan,
                )
                Text(
                    text = task.status.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (task.status) {
                        "completed" -> QuickCodeColors.Emerald
                        "failed", "stopped" -> QuickCodeColors.Coral
                        else -> QuickCodeColors.Amber
                    },
                )
            }
            Text(
                text = task.prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = QuickCodeColors.InkPrimary,
            )
            if (task.output.isNotBlank()) {
                Text(
                    text = task.output.takeLast(600),
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
            }
            if (task.error.isNotBlank()) {
                Text(
                    text = task.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Coral,
                )
            }
            if (task.status == "running") {
                OutlinedButton(onClick = onStop) {
                    Text("Stop Task")
                }
            }
        }
    }
}
