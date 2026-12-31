package dev.quickcode.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.domain.RuntimeStatusUi
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.ui.screens.AgentsScreen
import dev.quickcode.mobile.ui.screens.BrowserScreen
import dev.quickcode.mobile.ui.screens.HubScreen
import dev.quickcode.mobile.ui.screens.PhoneScreen
import dev.quickcode.mobile.ui.screens.StudioScreen
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@Composable
internal fun QuickCodeRoot(gateway: QuickCodeGateway) {
    val state by gateway.snapshot.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(QuickCodeColors.Void),
        containerColor = QuickCodeColors.Void,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(QuickCodeColors.Obsidian)
                    .statusBarsPadding()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.tab.label.let { if (it == "Chat") "QuickCode" else it },
                        style = MaterialTheme.typography.titleLarge,
                        color = QuickCodeColors.InkPrimary,
                    )

                    val inCall = state.voicePhase != VoicePhase.IDLE
                    val isReady = state.runtime.phase == BootstrapPhase.READY && state.runtime.daemonHealthy
                    val dotColor = when {
                        inCall -> QuickCodeColors.Cyan
                        isReady -> QuickCodeColors.Accent
                        state.runtime.phase == BootstrapPhase.FAILED -> QuickCodeColors.Coral
                        else -> QuickCodeColors.Amber
                    }
                    val statusLabel = when {
                        inCall -> "Live Voice"
                        isReady -> "Ready"
                        state.runtime.phase == BootstrapPhase.READY -> "Reconnecting"
                        state.runtime.phase == BootstrapPhase.FAILED -> "Error"
                        else -> "Starting"
                    }
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f)),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = dotColor,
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(QuickCodeColors.Obsidian)
                    .navigationBarsPadding(),
            ) {
                HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.7f), thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuickCodeTab.entries.forEach { tab ->
                        val selected = state.tab == tab
                        val icon = when (tab) {
                            QuickCodeTab.VOICE -> Icons.Rounded.ChatBubbleOutline
                            QuickCodeTab.PHONE -> Icons.Rounded.Smartphone
                            QuickCodeTab.BROWSER -> Icons.Rounded.Language
                            QuickCodeTab.STUDIO -> Icons.Rounded.FolderOpen
                            QuickCodeTab.AGENTS -> Icons.Rounded.AutoAwesome
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) QuickCodeColors.AccentDim.copy(alpha = 0.85f) else Color.Transparent)
                                .clickable { gateway.dispatch(QuickCodeIntent.SelectTab(tab)) }
                                .padding(vertical = 7.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                modifier = Modifier.size(20.dp),
                                tint = if (selected) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(QuickCodeColors.Void)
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
        color = QuickCodeColors.SurfaceCard,
        border = QuickCodeCardDefaults.GlowBorder,
        shape = QuickCodeCardDefaults.CompactShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (runtime.phase == BootstrapPhase.FAILED) {
                Text(
                    text = runtime.error.ifBlank { runtime.message },
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Coral,
                )
                Button(onClick = onRetry) {
                    Text("Retry Setup")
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
                    color = QuickCodeColors.Accent,
                    trackColor = QuickCodeColors.SurfaceElevated,
                )
            }
        }
    }
}
