package dev.quickcode.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.PendingApprovalUi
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
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val inCall = state.voicePhase != VoicePhase.IDLE
    val isReady = state.runtime.phase == BootstrapPhase.READY && state.runtime.daemonHealthy
    val dotColor = when {
        inCall -> QuickCodeColors.Cyan
        isReady -> QuickCodeColors.Emerald
        state.runtime.phase == BootstrapPhase.FAILED -> QuickCodeColors.Coral
        else -> QuickCodeColors.Amber
    }
    val statusLabel = when {
        inCall -> "Live Voice"
        isReady -> "Ready"
        state.runtime.phase == BootstrapPhase.READY -> "Syncing"
        state.runtime.phase == BootstrapPhase.FAILED -> "Error"
        else -> "Starting"
    }
    val activeThreadTitle = state.chatThreads.firstOrNull { it.id == state.activeThreadId }?.title
        ?.takeIf { it.isNotBlank() && it != "New Chat" } ?: "QuickCode"

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = QuickCodeColors.Obsidian,
                drawerContentColor = QuickCodeColors.InkPrimary,
                modifier = Modifier.width(296.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("QuickCode", style = MaterialTheme.typography.titleLarge, color = QuickCodeColors.InkPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                            Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = dotColor)
                        }
                    }

                    Button(
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        onClick = {
                            gateway.dispatch(QuickCodeIntent.NewChat())
                            drawerScope.launch { drawerState.close() }
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("New Chat", style = MaterialTheme.typography.labelMedium)
                    }

                    // AntiGem-style compact workspace shortcut + section list
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        QuickCodeTab.entries.forEach { tab ->
                            val selected = state.tab == tab
                            val icon = when (tab) {
                                QuickCodeTab.VOICE -> Icons.Rounded.ChatBubbleOutline
                                QuickCodeTab.PHONE -> Icons.Rounded.Smartphone
                                QuickCodeTab.STUDIO -> Icons.Rounded.FolderOpen
                                QuickCodeTab.AGENTS -> Icons.Rounded.AutoAwesome
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) QuickCodeColors.AccentDim else QuickCodeColors.Obsidian)
                                    .clickable {
                                        gateway.dispatch(QuickCodeIntent.SelectTab(tab))
                                        drawerScope.launch { drawerState.close() }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (selected) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                                )
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) QuickCodeColors.InkPrimary else QuickCodeColors.InkMuted,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.65f), thickness = 0.5.dp)
                    Text("Conversations", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted, modifier = Modifier.padding(horizontal = 4.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.chatThreads.forEach { thread ->
                            val active = thread.id == state.activeThreadId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) QuickCodeColors.SurfaceElevated else QuickCodeColors.Obsidian)
                                    .clickable {
                                        gateway.dispatch(QuickCodeIntent.SelectChatThread(thread.id))
                                        drawerScope.launch { drawerState.close() }
                                    }
                                    .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = thread.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = QuickCodeColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${thread.agent.title} · ${thread.messages.size} msgs",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkMuted,
                                        maxLines = 1,
                                    )
                                }
                                if (state.chatThreads.size > 1 || thread.messages.isNotEmpty()) {
                                    IconButton(
                                        modifier = Modifier.size(28.dp),
                                        onClick = { gateway.dispatch(QuickCodeIntent.DeleteChatThread(thread.id)) },
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete thread", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.65f), thickness = 0.5.dp)

                    // Drawer Display Settings (kept out of inline Agent Switcher sheet)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Chat Text Size", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted, modifier = Modifier.padding(horizontal = 4.dp))
                        Surface(
                            color = QuickCodeColors.Void,
                            border = QuickCodeCardDefaults.Border,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ChatTextSize.entries.forEach { sz ->
                                    val selected = state.chatTextSize == sz
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(if (selected) QuickCodeColors.AccentDim else Color.Transparent)
                                            .clickable { gateway.dispatch(QuickCodeIntent.SetChatTextSize(sz)) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = sz.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(QuickCodeColors.Void),
            containerColor = QuickCodeColors.Void,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(QuickCodeColors.Void)
                        .statusBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Open Drawer", tint = QuickCodeColors.InkPrimary)
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { drawerScope.launch { drawerState.open() } },
                        ) {
                            Text(
                                text = if (state.tab == QuickCodeTab.VOICE) activeThreadTitle else state.tab.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = QuickCodeColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Compact workspace + readiness indicator pill (AntiGem header style)
                        Surface(
                            color = QuickCodeColors.SurfaceCard,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable { gateway.dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.STUDIO)) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                                Text(
                                    text = state.currentDir.ifBlank { "workspace" }.substringAfterLast('/'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = QuickCodeColors.InkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        IconButton(onClick = { gateway.dispatch(QuickCodeIntent.NewChat()) }) {
                            Icon(Icons.Rounded.EditNote, contentDescription = "New Chat", tint = QuickCodeColors.InkPrimary)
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
                    state.pendingApprovals.firstOrNull()?.let { approval ->
                        Box(modifier = Modifier.padding(start = QuickCodeSpace.ScreenH, end = QuickCodeSpace.ScreenH, bottom = 10.dp)) {
                            ApprovalBanner(
                                approval = approval,
                                onRespond = { allow, scope ->
                                    gateway.dispatch(
                                        QuickCodeIntent.RespondAgyApproval(
                                            cascadeId = approval.cascadeId,
                                            trajectoryId = approval.trajectoryId,
                                            stepIndex = approval.stepIndex,
                                            kind = approval.kind,
                                            allow = allow,
                                            scope = scope,
                                            suggestedKey = approval.suggestedKey,
                                            label = approval.title,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                    HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.45f), thickness = 0.5.dp)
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

@Composable
private fun ApprovalBanner(
    approval: PendingApprovalUi,
    onRespond: (allow: Boolean, scope: String) -> Unit,
) {
    Surface(
        color = QuickCodeColors.SurfaceCard,
        border = BorderStroke(1.dp, QuickCodeColors.Amber.copy(alpha = 0.7f)),
        shape = QuickCodeCardDefaults.CompactShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Permission: ${approval.title}",
                style = MaterialTheme.typography.titleSmall,
                color = QuickCodeColors.Amber,
            )
            Text(
                text = approval.reason,
                style = MaterialTheme.typography.bodySmall,
                color = QuickCodeColors.InkPrimary,
            )
            if (approval.detail.isNotBlank()) {
                Text(
                    text = approval.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.Cyan,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    onClick = { onRespond(false, "once") },
                ) { Text("Deny", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Coral) }
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    onClick = { onRespond(true, "once") },
                ) { Text("Allow Once", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                Button(
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = QuickCodeColors.Accent),
                    onClick = { onRespond(true, "always") },
                ) { Text("Always Allow", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
            }
        }
    }
}
