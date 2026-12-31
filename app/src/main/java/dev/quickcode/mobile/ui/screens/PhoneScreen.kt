package dev.quickcode.mobile.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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

@Composable
internal fun PhoneScreen(
    state: QuickCodeSnapshot,
    gateway: QuickCodeGateway,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var appQuery by remember { mutableStateOf("") }
    var typeText by remember { mutableStateOf("") }
    var vscreenUrl by remember { mutableStateOf(state.virtualScreen.currentUrl) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Layer 1: Internal Zero-Screenshot APIs
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            singleLine = true,
                        )
                        Button(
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

        // Layer 2: Real AccessibilityService Find->Act->Prove + Safety Hand-Over + Overlay Orb
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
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
                                    "Enable QuickCode Smart Automation in Android Settings"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.accessibility.connected) QuickCodeColors.Accent else QuickCodeColors.Amber,
                            )
                        }
                        if (!state.accessibility.connected) {
                            Button(onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) }) {
                                Text("Enable")
                            }
                        } else {
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.RefreshPhoneScreenTree) }) {
                                Text("Read Tree")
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
                        Surface(color = QuickCodeColors.SurfaceElevated, shape = RoundedCornerShape(12.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(
                                    text = "USER HAND-OVER REQUIRED: ${h.category.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = QuickCodeColors.Coral,
                                )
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
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction("back")) }) { Text("Back", maxLines = 1) }
                            OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction("home")) }) { Text("Home", maxLines = 1) }
                            OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction("scroll_down")) }) { Text("Scroll", maxLines = 1) }
                        }
                        OutlinedTextField(
                            value = typeText,
                            onValueChange = { typeText = it },
                            label = { Text("Text for Find->Type->Prove") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }
            }
        }

        if (state.accessibility.nodes.isNotEmpty()) {
            items(state.accessibility.nodes.take(15), key = { it.index }) { node ->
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
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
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
                        Button(onClick = { dispatch(QuickCodeIntent.ToggleVirtualScreen(!state.virtualScreen.active)) }) {
                            Text(if (state.virtualScreen.active) "Stop vscreen" else "Start vscreen")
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
                                singleLine = true,
                            )
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.NavigateVirtualScreen(vscreenUrl)) }) {
                                Text("Load")
                            }
                            OutlinedButton(onClick = { dispatch(QuickCodeIntent.CaptureVirtualScreenSnapshot) }) {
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
