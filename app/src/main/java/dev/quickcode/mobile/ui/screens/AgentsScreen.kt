package dev.quickcode.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
internal fun AgentsScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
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
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.RefreshAll) }) {
                                Text("Refresh")
                            }
                        }
                    }

                    if (state.mcpTools.isNotEmpty()) {
                        Text(
                            text = "Active MCP Tools: " + state.mcpTools.joinToString { it.name },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Emerald,
                        )
                    }
                }
            }
        }

        items(state.catalog, key = { it.kind.id }) { item ->
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = if (item.installed) QuickCodeCardDefaults.GlowBorder else QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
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
                        Text(
                            text = when {
                                item.installing -> item.installStage.uppercase()
                                item.installed -> item.version.ifBlank { "INSTALLED" }
                                else -> "NOT INSTALLED"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (item.installed) QuickCodeColors.Emerald else QuickCodeColors.Amber,
                        )
                    }

                    if (item.binaryPath.isNotBlank()) {
                        Text(
                            text = item.binaryPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Cyan,
                        )
                    }

                    if (item.installing) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = QuickCodeColors.Emerald,
                        )
                    }

                    if (item.installLog.isNotBlank()) {
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = item.installLog.lines().takeLast(6).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkMuted,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }

                    if (runtimeReady) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !item.installing,
                                onClick = { dispatch(QuickCodeIntent.InstallAgent(item.kind)) },
                            ) {
                                Text(if (item.installed) "Reinstall / Update" else "Install")
                            }
                            if (item.installed) {
                                OutlinedButton(
                                    onClick = {
                                        dispatch(QuickCodeIntent.SelectAgent(item.kind))
                                        dispatch(QuickCodeIntent.SelectTab(dev.quickcode.mobile.domain.QuickCodeTab.VOICE))
                                    },
                                ) {
                                    Text("Use in Hub")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
