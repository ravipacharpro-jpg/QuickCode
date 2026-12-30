package dev.quickcode.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoiceMode
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HubScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var composerText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // QuickCode Live Voice Orb Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    if (state.voicePhase == VoicePhase.IDLE) {
                                        listOf(QuickCodeColors.Cyan, QuickCodeColors.SurfaceElevated)
                                    } else {
                                        listOf(QuickCodeColors.Emerald, QuickCodeColors.Cyan)
                                    },
                                ),
                            )
                            .clickable { dispatch(QuickCodeIntent.ToggleVoice) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.voicePhase == VoicePhase.IDLE) Icons.Rounded.Mic else Icons.Rounded.Stop,
                            contentDescription = "Voice",
                            tint = QuickCodeColors.Obsidian,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Live Voice Orchestrator", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = QuickCodeColors.InkPrimary)
                        Text(
                            state.liveTranscript.ifEmpty { "Tap orb to speak in Hindi/English or use quick commands below." },
                            fontSize = 12.sp,
                            color = QuickCodeColors.InkMuted,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.voiceMode == mode,
                            onClick = { dispatch(QuickCodeIntent.SelectVoiceMode(mode)) },
                            label = { Text(mode.label, fontSize = 11.sp) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { dispatch(QuickCodeIntent.ToggleVoice) },
                        colors = ButtonDefaults.buttonColors(containerColor = QuickCodeColors.Emerald),
                    ) {
                        Text(if (state.voicePhase == VoicePhase.IDLE) "Start Live Voice" else "End Voice")
                    }
                    OutlinedButton(onClick = { dispatch(QuickCodeIntent.BargeInVoice) }) {
                        Text("Barge-In (<20ms)")
                    }
                }
            }
        }

        // Quick Intent-Routed Chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("screen", "open settings", "sh uname -a", "Explain repo architecture").forEach { preset ->
                AssistChip(
                    onClick = { dispatch(QuickCodeIntent.SubmitCommand(preset)) },
                    label = { Text(preset, fontSize = 12.sp) },
                )
            }
        }

        // OpenClaw-style Compact Worked Feed
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.activityFeed, key = { it.id }) { card ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { dispatch(QuickCodeIntent.ToggleCardExpanded(card.id)) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceElevated),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Worked · ${card.routeLabel}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = QuickCodeColors.Cyan)
                            Text("${card.status} · ${card.elapsedMs}ms", fontSize = 11.sp, color = QuickCodeColors.Emerald)
                        }
                        Text(card.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = QuickCodeColors.InkPrimary)
                        if (card.expanded || state.activityFeed.firstOrNull()?.id == card.id) {
                            Text(card.detail, fontSize = 12.sp, color = QuickCodeColors.InkMuted)
                        }
                    }
                }
            }
        }

        // Bottom Command Composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = composerText,
                onValueChange = { composerText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask ${state.selectedAgent.title}, 'open chrome', 'screen', 'sh ls'") },
                singleLine = true,
            )
            IconButton(
                onClick = {
                    val cmd = composerText.trim()
                    if (cmd.isNotEmpty()) {
                        dispatch(QuickCodeIntent.SubmitCommand(cmd))
                        composerText = ""
                    }
                },
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = Color(0xFF00E5A3))
            }
        }
    }
}
