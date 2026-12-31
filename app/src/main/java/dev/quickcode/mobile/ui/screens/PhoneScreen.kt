package dev.quickcode.mobile.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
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
        // Layer 1: Internal Zero-Screenshot APIs + Quick App Launcher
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
                    Text(
                        text = "Layer 1 • Internal APIs (0 ms, No Screenshot)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = QuickCodeColors.InkPrimary,
                    )
                    Text(
                        text = "Apps: ${state.internalPhone.installedAppsCount} • Battery: ${state.internalPhone.batteryPct}% • Net: ${state.internalPhone.network} • ${state.internalPhone.resolution}",
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.InkMuted,
                    )
                    if (state.internalPhone.quickApps.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            state.internalPhone.quickApps.forEach { label ->
                                AssistChip(
                                    onClick = { dispatch(QuickCodeIntent.LaunchAppByQuery(label)) },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = appQuery,
                            onValueChange = { appQuery = it },
                            label = { Text("App name or package") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true,
                        )
                        Button(
                            modifier = Modifier.height(QuickCodeSpace.ControlH),
                            enabled = appQuery.isNotBlank(),
                            onClick = { dispatch(QuickCodeIntent.LaunchAppByQuery(appQuery)) },
                        ) {
                            Text("Open")
                        }
                    }
                    if (state.internalPhone.lastLaunchResult.isNotBlank()) {
                        Text(
                            text = state.internalPhone.lastLaunchResult,
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Accent,
                        )
                    }
                }
            }
        }

        // Layer 2: Real AccessibilityService Find->Act->Prove + Setup Checklist + Overlay Orb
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
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Layer 2 • Accessibility Find->Act->Prove",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = if (state.accessibility.connected) {
                                    "Connected • fg=${state.accessibility.foregroundPackage.ifBlank { "quickcode" }} • IME=${state.accessibility.imeActive}"
                                } else {
                                    "Turn on QuickCode Smart Automation below"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.accessibility.connected) QuickCodeColors.Accent else QuickCodeColors.Amber,
                            )
                        }
                        if (state.accessibility.connected) {
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                onClick = { dispatch(QuickCodeIntent.RefreshPhoneScreenTree) },
                            ) {
                                Text("Read Tree")
                            }
                        }
                    }

                    if (!state.accessibility.connected) {
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (Build.VERSION.SDK_INT >= 33) {
                                        "1) Allow Restricted Settings (App Info -> ⋮ menu)\n2) Turn On 'QuickCode Smart Automation' in Accessibility"
                                    } else {
                                        "Turn On 'QuickCode Smart Automation' in Android Accessibility Settings"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkMuted,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        OutlinedButton(
                                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                            onClick = { dispatch(QuickCodeIntent.OpenAppInfoSettings) },
                                        ) {
                                            Text("App Info", maxLines = 1)
                                        }
                                    }
                                    Button(
                                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                        onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                                    ) {
                                        Text("Accessibility", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Floating Overlay Orb & Sheet (over any app)",
                                style = MaterialTheme.typography.bodySmall,
                                color = QuickCodeColors.InkPrimary,
                            )
                            if (!state.accessibility.connected) {
                                Text(
                                    text = "Enable Accessibility above first to allow overlay window",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = QuickCodeColors.InkMuted,
                                )
                            }
                        }
                        Switch(
                            checked = state.accessibility.connected && state.accessibility.overlayVisible,
                            onCheckedChange = { dispatch(QuickCodeIntent.SetOverlayOrbEnabled(it)) },
                        )
                    }

                    state.accessibility.handoffRequired?.let { h ->
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = BorderStroke(1.dp, QuickCodeColors.Coral.copy(alpha = 0.5f)),
                            shape = QuickCodeCardDefaults.CompactShape,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "HAND-OVER: ${h.category.title}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = QuickCodeColors.Coral,
                                    )
                                    OutlinedButton(
                                        modifier = Modifier.height(34.dp),
                                        onClick = { dispatch(QuickCodeIntent.ClearAccessibilityHandoff) },
                                    ) {
                                        Text("Resume", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Text(
                                    text = h.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkPrimary,
                                )
                            }
                        }
                    }

                    Text(
                        text = "Last Proof: ${state.accessibility.lastProof}",
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.Cyan,
                    )

                    if (state.accessibility.connected) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "Back" to "back",
                                "Home" to "home",
                                "Recents" to "recents",
                                "Scroll ↓" to "scroll_down",
                                "Scroll ↑" to "scroll_up",
                            ).forEach { (label, act) ->
                                OutlinedButton(
                                    modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                    onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction(act)) },
                                ) { Text(label, maxLines = 1) }
                            }
                        }
                        OutlinedTextField(
                            value = typeText,
                            onValueChange = { typeText = it },
                            label = { Text("Text for Find->Type->Prove") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true,
                        )
                    }
                }
            }
        }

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
                            label = { Text("${f.label}", maxLines = 1) },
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
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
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
                                text = "${node.bounds} • click=${node.clickable} edit=${node.editable} pwd=${node.isPassword}",
                                style = MaterialTheme.typography.labelSmall,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                        if (node.editable) {
                            OutlinedButton(
                                enabled = typeText.isNotBlank(),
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

        // VirtualDisplay (vscreen)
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
                            Text(
                                text = "VirtualDisplay (vscreen)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = QuickCodeColors.InkPrimary,
                            )
                            Text(
                                text = "${state.virtualScreen.statusText} • frames=${state.virtualScreen.frameCount}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.virtualScreen.active) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                            )
                        }
                        Button(
                            modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                            onClick = { dispatch(QuickCodeIntent.ToggleVirtualScreen(!state.virtualScreen.active)) },
                        ) {
                            Text(if (state.virtualScreen.active) "Stop" else "Start vscreen")
                        }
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
                                label = { Text("Off-screen URL") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                            )
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                onClick = { dispatch(QuickCodeIntent.NavigateVirtualScreen(vscreenUrl)) },
                            ) {
                                Text("Load")
                            }
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                onClick = { dispatch(QuickCodeIntent.CaptureVirtualScreenSnapshot) },
                            ) {
                                Text("Snap")
                            }
                        }
                        val bmp = remember(state.virtualScreen.frameCount, state.vscreenSnapshotSeq) {
                            gateway.latestVScreenBitmap()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "vscreen frame preview",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth().height(220.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
