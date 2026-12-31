package dev.quickcode.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.remember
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
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.ui.screens.AgentsScreen
import dev.quickcode.mobile.ui.screens.HubScreen
import dev.quickcode.mobile.ui.screens.PhoneScreen
import dev.quickcode.mobile.ui.screens.StudioScreen
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@Composable
internal fun QuickCodeRoot(
    gateway: QuickCodeGateway,
    onRequestPermissions: () -> Unit = {},
    onPickPhoto: () -> Unit = {},
    onPickFile: () -> Unit = {},
) {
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
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = QuickCodeSpace.ScreenH),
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
                        border = BorderStroke(0.75.dp, dotColor.copy(alpha = 0.35f)),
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
                    Box(modifier = Modifier.padding(start = QuickCodeSpace.ScreenH, end = QuickCodeSpace.ScreenH, bottom = 10.dp)) {
                        BootstrapBanner(
                            runtime = state.runtime,
                            onRetry = { gateway.dispatch(QuickCodeIntent.RetryBootstrap) },
                        )
                    }
                }
                HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.65f), thickness = 0.5.dp)
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(QuickCodeColors.Obsidian)
                    .navigationBarsPadding(),
            ) {
                HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.65f), thickness = 0.5.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuickCodeTab.entries.forEach { tab ->
                        val selected = state.tab == tab
                        val icon = when (tab) {
                            QuickCodeTab.VOICE -> Icons.Rounded.ChatBubbleOutline
                            QuickCodeTab.PHONE -> Icons.Rounded.Smartphone
                            QuickCodeTab.STUDIO -> Icons.Rounded.FolderOpen
                            QuickCodeTab.AGENTS -> Icons.Rounded.AutoAwesome
                        }
                        val tint = if (selected) QuickCodeColors.Accent else QuickCodeColors.InkMuted
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { gateway.dispatch(QuickCodeIntent.SelectTab(tab)) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                modifier = Modifier.size(22.dp),
                                tint = tint,
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = tint,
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
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            when (state.tab) {
                QuickCodeTab.VOICE -> HubScreen(
                    state = state,
                    dispatch = gateway::dispatch,
                    onPickPhoto = onPickPhoto,
                    onPickFile = onPickFile,
                    onRequestPermissions = onRequestPermissions,
                )
                QuickCodeTab.PHONE -> PhoneScreen(
                    state = state,
                    dispatch = gateway::dispatch,
                    onRequestPermissions = onRequestPermissions,
                )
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
