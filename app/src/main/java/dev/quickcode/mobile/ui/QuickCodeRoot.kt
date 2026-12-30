package dev.quickcode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.domain.RuntimeStatusUi
import dev.quickcode.mobile.ui.screens.AgentsScreen
import dev.quickcode.mobile.ui.screens.BrowserScreen
import dev.quickcode.mobile.ui.screens.HubScreen
import dev.quickcode.mobile.ui.screens.PhoneScreen
import dev.quickcode.mobile.ui.screens.StudioScreen
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
internal fun QuickCodeRoot(gateway: QuickCodeGateway) {
    val state by gateway.snapshot.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(QuickCodeColors.Obsidian),
        containerColor = QuickCodeColors.Obsidian,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(QuickCodeColors.SurfaceCard)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "QuickCode",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = QuickCodeColors.InkPrimary,
                        )
                        Text(
                            text = if (state.runtime.phase == BootstrapPhase.READY) {
                                "${state.runtime.releaseName} • agentd :${state.runtime.agentdPort}"
                            } else {
                                state.runtime.message
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.InkMuted,
                        )
                    }

                    val dotColor = when (state.runtime.phase) {
                        BootstrapPhase.READY -> QuickCodeColors.Emerald
                        BootstrapPhase.FAILED -> QuickCodeColors.Coral
                        else -> QuickCodeColors.Amber
                    }
                    Surface(
                        color = QuickCodeColors.SurfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = state.runtime.phase.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.InkPrimary,
                            )
                        }
                    }
                }

                if (state.runtime.phase != BootstrapPhase.READY) {
                    BootstrapBanner(
                        runtime = state.runtime,
                        onRetry = { gateway.dispatch(QuickCodeIntent.RetryBootstrap) },
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.navigationBarsPadding(),
                containerColor = QuickCodeColors.SurfaceCard,
            ) {
                QuickCodeTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = state.tab == tab,
                        onClick = { gateway.dispatch(QuickCodeIntent.SelectTab(tab)) },
                        icon = {
                            val icon = when (tab) {
                                QuickCodeTab.VOICE -> Icons.Rounded.GraphicEq
                                QuickCodeTab.PHONE -> Icons.Rounded.Smartphone
                                QuickCodeTab.BROWSER -> Icons.Rounded.Language
                                QuickCodeTab.STUDIO -> Icons.Rounded.Terminal
                                QuickCodeTab.AGENTS -> Icons.Rounded.Memory
                            }
                            Icon(imageVector = icon, contentDescription = tab.label)
                        },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (state.tab) {
                QuickCodeTab.VOICE -> HubScreen(state = state, dispatch = gateway::dispatch)
                QuickCodeTab.PHONE -> PhoneScreen(state = state, gateway = gateway, dispatch = gateway::dispatch)
                QuickCodeTab.BROWSER -> BrowserScreen(state = state, gateway = gateway, dispatch = gateway::dispatch)
                QuickCodeTab.STUDIO -> StudioScreen(state = state, dispatch = gateway::dispatch)
                QuickCodeTab.AGENTS -> AgentsScreen(state = state, dispatch = gateway::dispatch)
            }
        }
    }
}

@Composable
private fun BootstrapBanner(runtime: RuntimeStatusUi, onRetry: () -> Unit) {
    Surface(
        color = QuickCodeColors.SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (runtime.phase == BootstrapPhase.FAILED) {
                Text(
                    text = runtime.error.ifBlank { runtime.message },
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Coral,
                )
                Button(onClick = onRetry) {
                    Text("Retry Auto-Bootstrap")
                }
            } else {
                Text(
                    text = runtime.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkPrimary,
                )
                LinearProgressIndicator(
                    progress = { runtime.progress.coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = QuickCodeColors.Emerald,
                )
            }
        }
    }
}
