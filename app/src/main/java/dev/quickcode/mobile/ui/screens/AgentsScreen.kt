package dev.quickcode.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
fun AgentsScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var hubUrl by remember(state.hubUrl) { mutableStateOf(state.hubUrl) }
    var agentdUrl by remember(state.agentdUrl) { mutableStateOf(state.agentdUrl) }
    var webhookUrl by remember(state.channelConfig.webhookUrl) { mutableStateOf(state.channelConfig.webhookUrl) }
    var telegramToken by remember(state.channelConfig.telegramBotToken) { mutableStateOf(state.channelConfig.telegramBotToken) }
    var telegramChat by remember(state.channelConfig.telegramChatId) { mutableStateOf(state.channelConfig.telegramChatId) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("All 5 Coding Agents + Universal MCP", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = QuickCodeColors.InkPrimary)
        }

        items(AgentKind.entries) { kind ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.selectedAgent == kind,
                        onClick = { dispatch(QuickCodeIntent.SelectAgent(kind)) },
                    )
                    Column {
                        Text(kind.title, fontWeight = FontWeight.SemiBold, color = QuickCodeColors.InkPrimary)
                        Text(kind.subtitle, fontSize = 12.sp, color = QuickCodeColors.InkMuted)
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bridge & Zero-API Hub Endpoints", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                    OutlinedTextField(value = hubUrl, onValueChange = { hubUrl = it }, label = { Text("agy --hub URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = agentdUrl, onValueChange = { agentdUrl = it }, label = { Text("quickcode-agentd URL") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { dispatch(QuickCodeIntent.UpdateEndpoints(hubUrl, agentdUrl)) }) {
                        Text("Save Endpoints")
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OpenClaw-Inspired Channel Bridge", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                    OutlinedTextField(value = webhookUrl, onValueChange = { webhookUrl = it }, label = { Text("Webhook URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = telegramToken, onValueChange = { telegramToken = it }, label = { Text("Telegram Bot Token") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = telegramChat, onValueChange = { telegramChat = it }, label = { Text("Telegram Chat ID") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            dispatch(
                                QuickCodeIntent.UpdateChannelConfig(
                                    state.channelConfig.copy(
                                        webhookUrl = webhookUrl,
                                        telegramBotToken = telegramToken,
                                        telegramChatId = telegramChat,
                                    ),
                                ),
                            )
                        }) { Text("Save") }
                        OutlinedButton(onClick = { dispatch(QuickCodeIntent.TestChannelAlert("Hello from QuickCode!")) }) {
                            Text("Test Webhook")
                        }
                    }
                    if (state.channelConfig.lastResult.isNotEmpty()) {
                        Text(state.channelConfig.lastResult, fontSize = 12.sp, color = QuickCodeColors.Cyan)
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Auto-Bootstrap Manifest Check", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                    Text(state.setupProgressText, fontSize = 12.sp, color = QuickCodeColors.InkMuted)
                    state.setupItems.forEach { item ->
                        Text(
                            "${if (item.installed) "[READY]" else "[PENDING]"} ${item.name}",
                            fontSize = 12.sp,
                            color = if (item.installed) QuickCodeColors.Emerald else QuickCodeColors.Amber,
                        )
                    }
                    Button(onClick = { dispatch(QuickCodeIntent.RunAutoBootstrap) }) {
                        Text("Auto-Check Environment")
                    }
                }
            }
        }
    }
}
