package dev.quickcode.mobile.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

private enum class NodeFilter(val label: String) {
    ALL("All"),
    CLICKABLE("Clickable"),
    EDITABLE("Editable"),
    SENSITIVE("Sensitive"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneScreen(
    state: QuickCodeSnapshot,
    gateway: QuickCodeGateway,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var appQuery by remember { mutableStateOf("") }
    var typeText by remember { mutableStateOf("") }
    var vscreenUrl by remember { mutableStateOf(state.virtualScreen.currentUrl) }
    var nodeFilter by remember { mutableStateOf(NodeFilter.ALL) }
    var showPhoneSheet by remember { mutableStateOf(false) }

    val filteredNodes = remember(state.accessibility.nodes, nodeFilter) {
        when (nodeFilter) {
            NodeFilter.ALL -> state.accessibility.nodes
            NodeFilter.CLICKABLE -> state.accessibility.nodes.filter { it.clickable }
            NodeFilter.EDITABLE -> state.accessibility.nodes.filter { it.editable }
            NodeFilter.SENSITIVE -> state.accessibility.nodes.filter { it.isPassword }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
        verticalArrangement = Arrangement.spacedBy(QuickCodeSpace.SectionGap),
    ) {
        // 1. Primary Phone Control Card (One primary CTA + ••• Menu)
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Phone Automation",
                                style = MaterialTheme.typography.titleMedium,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = if (state.accessibility.connected) {
                                    "Connected • ${state.accessibility.foregroundPackage.ifBlank { "ready" }}"
                                } else {
                                    "Smart Accessibility control off"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.accessibility.connected) QuickCodeColors.Cyan else QuickCodeColors.Amber,
                            )
                        }
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = QuickCodeCardDefaults.Border,
                            shape = CircleShape,
                            modifier = Modifier.size(38.dp),
                        ) {
                            IconButton(onClick = { showPhoneSheet = true }) {
                                Icon(Icons.Rounded.MoreHoriz, contentDescription = "Phone Tools", tint = QuickCodeColors.InkPrimary)
                            }
                        }
                    }

                    if (!state.accessibility.connected) {
                        Text(
                            text = if (Build.VERSION.SDK_INT >= 33) {
                                "1. App Info -> ⋮ -> Allow restricted settings\n2. Enable QuickCode Smart Automation"
                            } else {
                                "Turn on QuickCode Smart Automation in Accessibility settings."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.InkMuted,
                        )
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                            onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                        ) {
                            Text("Enable Accessibility")
                        }
                    } else {
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                            onClick = { dispatch(QuickCodeIntent.RefreshPhoneScreenTree) },
                        ) {
                            Text("Inspect Active Screen")
                        }
                    }

                    state.accessibility.handoffRequired?.let { h ->
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = BorderStroke(1.dp, QuickCodeColors.Coral.copy(alpha = 0.5f)),
                            shape = QuickCodeCardDefaults.CompactShape,
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("HAND-OVER: ${h.category.title}", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Coral)
                                    OutlinedButton(
                                        modifier = Modifier.height(32.dp),
                                        onClick = { dispatch(QuickCodeIntent.ClearAccessibilityHandoff) },
                                    ) { Text("Resume", style = MaterialTheme.typography.labelSmall) }
                                }
                                Text(h.reason, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
                            }
                        }
                    }
                }
            }
        }

        // 2. Quick App Launcher Strip (0ms Layer 1)
        if (state.internalPhone.quickApps.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Quick Launch",
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.InkMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.internalPhone.quickApps.take(8).forEach { label ->
                            AssistChip(
                                onClick = { dispatch(QuickCodeIntent.LaunchAppByQuery(label)) },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                    }
                }
            }
        }

        // 3. Active VirtualDisplay Preview (shown cleanly ONLY when active)
        if (state.virtualScreen.active) {
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.Shape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("VirtualDisplay", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                                Text(
                                    text = "${state.virtualScreen.statusText} • frames=${state.virtualScreen.frameCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.Cyan,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    modifier = Modifier.height(36.dp),
                                    onClick = { dispatch(QuickCodeIntent.CaptureVirtualScreenSnapshot) },
                                ) { Text("Snap", maxLines = 1) }
                                OutlinedButton(
                                    modifier = Modifier.height(36.dp),
                                    onClick = { dispatch(QuickCodeIntent.ToggleVirtualScreen(false)) },
                                ) { Text("Stop", maxLines = 1) }
                            }
                        }
                        val bmp = remember(state.virtualScreen.frameCount, state.vscreenSnapshotSeq) {
                            gateway.latestVScreenBitmap()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "vscreen frame",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth().height(200.dp),
                            )
                        }
                    }
                }
            }
        }

        // 4. Inspected Screen Tree Nodes (when Accessibility tree is populated)
        if (state.accessibility.nodes.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NodeFilter.entries.forEach { f ->
                        FilterChip(
                            selected = nodeFilter == f,
                            onClick = { nodeFilter = f },
                            label = { Text(f.label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = QuickCodeColors.AccentDim,
                                selectedLabelColor = QuickCodeColors.Accent,
                            ),
                        )
                    }
                }
            }
            items(filteredNodes.take(20), key = { it.index }) { node ->
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.CompactShape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${node.index} ${node.label.ifBlank { node.className.substringAfterLast('.') }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = "${node.bounds} • ${if (node.editable) "edit" else if (node.clickable) "tap" else "view"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                        if (node.editable && typeText.isNotBlank()) {
                            OutlinedButton(
                                onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction("type", index = node.index, text = typeText)) },
                            ) { Text("Type") }
                        } else if (node.clickable) {
                            OutlinedButton(
                                onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction("click", index = node.index)) },
                            ) { Text("Tap") }
                        }
                    }
                }
            }
        }
    }

    // 5. Phone Actions & Diagnostics Bottom Sheet (•••)
    if (showPhoneSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPhoneSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Phone Controls & Diagnostics", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Text(
                    text = "Apps ${state.internalPhone.installedAppsCount} • Battery ${state.internalPhone.batteryPct}% • ${state.internalPhone.network} • ${state.internalPhone.resolution}",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Cyan,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Floating Overlay Orb", style = MaterialTheme.typography.bodyMedium, color = QuickCodeColors.InkPrimary)
                    Switch(
                        checked = state.accessibility.connected && state.accessibility.overlayVisible,
                        onCheckedChange = { dispatch(QuickCodeIntent.SetOverlayOrbEnabled(it)) },
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Build.VERSION.SDK_INT >= 33) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            onClick = { dispatch(QuickCodeIntent.OpenAppInfoSettings) },
                        ) { Text("App Info", maxLines = 1) }
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                    ) { Text("Settings", maxLines = 1) }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.ToggleVirtualScreen(!state.virtualScreen.active)) },
                    ) { Text(if (state.virtualScreen.active) "Stop vscreen" else "vscreen", maxLines = 1) }
                }

                if (state.accessibility.connected) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("Back" to "back", "Home" to "home", "Recents" to "recents", "Scroll" to "scroll_down").forEach { (lbl, act) ->
                            OutlinedButton(
                                modifier = Modifier.height(36.dp),
                                onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction(act)) },
                            ) { Text(lbl, maxLines = 1) }
                        }
                    }
                    OutlinedTextField(
                        value = typeText,
                        onValueChange = { typeText = it },
                        label = { Text("Text for Find->Type->Prove") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }

                HorizontalDivider(color = QuickCodeColors.SurfaceBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = appQuery,
                        onValueChange = { appQuery = it },
                        label = { Text("Open app by name/package") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                        enabled = appQuery.isNotBlank(),
                        onClick = { dispatch(QuickCodeIntent.LaunchAppByQuery(appQuery)) },
                    ) { Text("Open") }
                }

                if (state.virtualScreen.active) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = vscreenUrl,
                            onValueChange = { vscreenUrl = it },
                            label = { Text("vscreen URL") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedButton(
                            modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                            onClick = { dispatch(QuickCodeIntent.NavigateVirtualScreen(vscreenUrl)) },
                        ) { Text("Load") }
                    }
                }

                Text("Last Proof: ${state.accessibility.lastProof}", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
            }
        }
    }
}
