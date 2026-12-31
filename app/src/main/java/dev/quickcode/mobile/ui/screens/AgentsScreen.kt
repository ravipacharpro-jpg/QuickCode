package dev.quickcode.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@Composable
internal fun AgentsScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val installedCount = state.catalog.count { it.installed }
    var expandedLogs by remember { mutableStateOf(setOf<String>()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
        verticalArrangement = Arrangement.spacedBy(QuickCodeSpace.SectionGap),
    ) {
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(QuickCodeSpace.CardPad),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Universal MCP & PRoot Runtime",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = if (runtimeReady) {
                                    "127.0.0.1:${state.runtime.agentdPort}/mcp • Bearer ${state.runtime.agentdTokenHint}"
                                } else {
                                    state.runtime.message
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                        if (runtimeReady) {
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                onClick = { dispatch(QuickCodeIntent.RefreshAll) },
                            ) {
                                Text("Refresh")
                            }
                        }
                    }

                    Text(
                        text = "$installedCount / ${state.catalog.size} Agents Ready • ${state.tasks.size} Delegated Tasks",
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.Cyan,
                    )

                    if (state.mcpTools.isNotEmpty()) {
                        Text(
                            text = "Active MCP Tools: " + state.mcpTools.joinToString { it.name },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Accent,
                        )
                    }
                }
            }
        }

        items(state.catalog, key = { it.kind.id }) { item ->
            val badgeColor = when {
                item.installing -> QuickCodeColors.Cyan
                item.installed -> QuickCodeColors.Accent
                else -> QuickCodeColors.Amber
            }
            val badgeBg = when {
                item.installing -> QuickCodeColors.CyanDim
                item.installed -> QuickCodeColors.AccentDim
                else -> QuickCodeColors.SurfaceElevated
            }
            val logOpen = item.installing || (item.kind.id in expandedLogs)

            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = if (item.installed) QuickCodeCardDefaults.GlowBorder else QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(QuickCodeSpace.CardPad),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.kind.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = item.kind.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                        Surface(
                            color = badgeBg,
                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = when {
                                    item.installing -> item.installStage.uppercase()
                                    item.installed -> item.version.ifBlank { "INSTALLED" }
                                    else -> "NOT INSTALLED"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                            )
                        }
                    }

                    if (item.binaryPath.isNotBlank()) {
                        Text(
                            text = item.binaryPath,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = QuickCodeColors.Cyan,
                        )
                    }

                    if (item.kind == AgentKind.OPENCODE && item.installed) {
                        var ollamaInput by remember(state.openCode.ollamaUrl) { mutableStateOf(state.openCode.ollamaUrl) }
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = BorderStroke(1.dp, QuickCodeColors.Accent.copy(alpha = 0.4f)),
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "No API Key Needed • Ready",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = QuickCodeColors.Accent,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = if (state.openCode.mcpConfigured) "MCP Wired" else "MCP Syncing",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.Cyan,
                                    )
                                }
                                Text(
                                    text = "Model: ${state.openCode.activeModel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkPrimary,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    state.openCode.models.take(8).forEach { modelId ->
                                        val selected = state.openCode.activeModel == modelId
                                        FilterChip(
                                            selected = selected,
                                            onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(model = modelId, ollamaUrl = ollamaInput)) },
                                            label = {
                                                Text(
                                                    text = modelId.removePrefix("opencode/"),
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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = ollamaInput,
                                        onValueChange = { ollamaInput = it },
                                        label = { Text("Local Ollama URL (optional)") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                    OutlinedButton(
                                        modifier = Modifier.height(42.dp),
                                        onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(model = state.openCode.activeModel, ollamaUrl = ollamaInput)) },
                                    ) {
                                        Text("Sync", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    if (item.installing) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = QuickCodeColors.Accent,
                            trackColor = QuickCodeColors.SurfaceElevated,
                        )
                    }

                    if (item.installLog.isNotBlank()) {
                        if (!item.installing) {
                            Text(
                                text = if (logOpen) "Hide Install Log ▲" else "Show Install Log ▼",
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.InkMuted,
                                modifier = Modifier.clickable {
                                    expandedLogs = if (item.kind.id in expandedLogs) expandedLogs - item.kind.id else expandedLogs + item.kind.id
                                },
                            )
                        }
                        if (logOpen) {
                            Surface(
                                color = QuickCodeColors.SurfaceElevated,
                                border = QuickCodeCardDefaults.Border,
                                shape = QuickCodeCardDefaults.CompactShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = item.installLog.lines().takeLast(6).joinToString("\n"),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = QuickCodeColors.InkMuted,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }

                    if (runtimeReady) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(QuickCodeSpace.RowGap),
                        ) {
                            if (item.installed) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    enabled = !item.installing,
                                    onClick = { dispatch(QuickCodeIntent.InstallAgent(item.kind)) },
                                ) {
                                    Text("Reinstall", maxLines = 1)
                                }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    onClick = { dispatch(QuickCodeIntent.TestAgent(item.kind)) },
                                ) {
                                    Text("Test", maxLines = 1)
                                }
                                Button(
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    onClick = {
                                        dispatch(QuickCodeIntent.SelectAgent(item.kind))
                                        dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                                    },
                                ) {
                                    Text("Use", maxLines = 1)
                                }
                            } else {
                                Button(
                                    modifier = Modifier.fillMaxWidth().height(42.dp),
                                    enabled = !item.installing,
                                    onClick = { dispatch(QuickCodeIntent.InstallAgent(item.kind)) },
                                ) {
                                    Text(if (item.installing) "Installing (${item.installStage})…" else "Install ${item.kind.id}")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.tasks.isNotEmpty()) {
            items(state.tasks.take(5), key = { "agent_task_${it.id}" }) { task ->
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    border = QuickCodeCardDefaults.Border,
                    shape = QuickCodeCardDefaults.CompactShape,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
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
                                    "completed" -> QuickCodeColors.Accent
                                    "failed", "stopped" -> QuickCodeColors.Coral
                                    else -> QuickCodeColors.Amber
                                },
                            )
                        }
                        Text(task.prompt, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
                        if (task.output.isNotBlank()) {
                            Text(task.output.takeLast(300), style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
                        }
                        if (task.error.isNotBlank()) {
                            Text(task.error, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                        }
                        if (task.status == "running") {
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.StopTask(task.id)) }) {
                                Text("Stop Task")
                            }
                        }
                    }
                }
            }
        }
    }
}
