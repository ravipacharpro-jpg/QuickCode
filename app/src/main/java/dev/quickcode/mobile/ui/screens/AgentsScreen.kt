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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentCatalogItem
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentsScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val installedCount = state.catalog.count { it.installed }
    var sheetAgent by remember { mutableStateOf<AgentKind?>(null) }
    var showMcpSheet by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Minimal Summary Row (1 clean card, ••• for MCP details)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$installedCount of ${state.catalog.size} Agents Ready",
                        style = MaterialTheme.typography.titleSmall,
                        color = QuickCodeColors.InkPrimary,
                    )
                    Text(
                        text = if (state.selectedAgent == AgentKind.OPENCODE && state.openCode.noKeyReady) {
                            "Active: OpenCode (${shortModelName(state.openCode.activeModel)})"
                        } else {
                            "Active: ${state.selectedAgent.title}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.Cyan,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (runtimeReady) {
                        IconButton(onClick = { dispatch(QuickCodeIntent.RefreshAll) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Agents", tint = QuickCodeColors.InkMuted)
                        }
                    }
                    IconButton(onClick = { showMcpSheet = true }) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "MCP Info", tint = QuickCodeColors.InkPrimary)
                    }
                }
            }
        }

        items(state.catalog, key = { it.kind.id }) { item ->
            val statusText = when {
                item.installing -> "Installing (${item.installStage})…"
                item.kind == AgentKind.OPENCODE && item.installed ->
                    "No API key • ${shortModelName(state.openCode.activeModel)}"
                item.kind == AgentKind.ANTIGRAVITY && item.installed ->
                    if (state.agyHub.loggedIn) "Signed in • Live Voice ready" else "Installed • Sign in for Voice"
                item.installed -> item.version.ifBlank { "Installed" }
                else -> item.kind.subtitle
            }
            val selected = state.selectedAgent == item.kind

            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = if (selected) BorderStroke(1.dp, QuickCodeColors.Accent.copy(alpha = 0.6f)) else QuickCodeCardDefaults.Border,
                modifier = Modifier.clickable { sheetAgent = item.kind },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = QuickCodeSpace.CardPad, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.kind.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.installed) QuickCodeColors.Cyan else QuickCodeColors.InkMuted,
                            )
                        }

                        if (runtimeReady) {
                            if (item.installed) {
                                Button(
                                    modifier = Modifier.height(38.dp),
                                    onClick = {
                                        dispatch(QuickCodeIntent.SelectAgent(item.kind))
                                        dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                                    },
                                ) {
                                    Text(if (selected) "Open" else "Use", maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    modifier = Modifier.height(38.dp),
                                    enabled = !item.installing,
                                    onClick = { dispatch(QuickCodeIntent.InstallAgent(item.kind)) },
                                ) {
                                    Text(if (item.installing) "Wait…" else "Install", maxLines = 1)
                                }
                            }
                            IconButton(
                                modifier = Modifier.size(36.dp),
                                onClick = { sheetAgent = item.kind },
                            ) {
                                Icon(Icons.Rounded.MoreHoriz, contentDescription = "Agent Options", tint = QuickCodeColors.InkMuted)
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
                }
            }
        }
    }

    sheetAgent?.let { kind ->
        val item = state.catalog.firstOrNull { it.kind == kind }
        if (item != null) {
            AgentDetailSheet(
                item = item,
                state = state,
                onDismiss = { sheetAgent = null },
                dispatch = dispatch,
            )
        }
    }

    if (showMcpSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMcpSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Universal MCP Bridge", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Text(
                    text = "Endpoint: 127.0.0.1:${state.runtime.agentdPort}/mcp",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = QuickCodeColors.Cyan,
                )
                Text(
                    text = "Tools (${state.mcpTools.size}): " + state.mcpTools.joinToString { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
                if (state.tasks.isNotEmpty()) {
                    Text("Recent Tasks (${state.tasks.size})", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.InkPrimary)
                    state.tasks.take(4).forEach { task ->
                        Surface(
                            color = QuickCodeColors.Obsidian,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${task.agent.title} • ${task.status.uppercase()}", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Accent)
                                Text(task.prompt, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentDetailSheet(
    item: AgentCatalogItem,
    state: QuickCodeSnapshot,
    onDismiss: () -> Unit,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = QuickCodeColors.SurfaceCard,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.kind.title, style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                    Text(item.kind.subtitle, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
                }
                if (item.version.isNotBlank()) {
                    Text(item.version, style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Accent)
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
                Text("Free Models (No API Key)", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.InkPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.openCode.models.take(8).forEach { modelId ->
                        FilterChip(
                            selected = state.openCode.activeModel == modelId,
                            onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(modelId, ollamaInput)) },
                            label = { Text(modelId.removePrefix("opencode/"), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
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
                        label = { Text("Local Ollama URL") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedButton(
                        modifier = Modifier.height(44.dp),
                        onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(state.openCode.activeModel, ollamaInput)) },
                    ) {
                        Text("Sync")
                    }
                }
                Text(
                    text = if (state.openCode.ollamaModels.isNotEmpty()) {
                        "Ollama synced: ${state.openCode.ollamaModels.size} local model(s)"
                    } else {
                        "Built-in OpenCode free models active"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
            }

            if (item.installLog.isNotBlank()) {
                Surface(
                    color = QuickCodeColors.Obsidian,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(QuickCodeSpace.ControlH),
                    enabled = !item.installing,
                    onClick = { dispatch(QuickCodeIntent.InstallAgent(item.kind)) },
                ) {
                    Text(if (item.installed) "Reinstall" else "Install", maxLines = 1)
                }
                if (item.installed) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.ControlH),
                        onClick = {
                            dispatch(QuickCodeIntent.TestAgent(item.kind))
                            dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                            onDismiss()
                        },
                    ) {
                        Text("Run Check", maxLines = 1)
                    }
                    Button(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.ControlH),
                        onClick = {
                            dispatch(QuickCodeIntent.SelectAgent(item.kind))
                            dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                            onDismiss()
                        },
                    ) {
                        Text("Chat", maxLines = 1)
                    }
                }
            }
        }
    }
}
