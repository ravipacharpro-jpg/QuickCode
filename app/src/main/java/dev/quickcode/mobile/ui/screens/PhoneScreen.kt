package dev.quickcode.mobile.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AutoFillProfileUi
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
    onRequestPermissions: () -> Unit = {},
) {
    var appQuery by remember { mutableStateOf("") }
    var showLaunchSheet by remember { mutableStateOf(false) }
    var showRoutineSheet by remember { mutableStateOf(false) }
    var showAdbSheet by remember { mutableStateOf(false) }
    var adbAddr by remember { mutableStateOf("127.0.0.1:5555") }
    var adbPairCode by remember { mutableStateOf("") }
    var routineTitle by remember { mutableStateOf("") }
    var routinePrompt by remember { mutableStateOf("") }

    val openCodeReady = state.catalog.firstOrNull { it.kind == AgentKind.OPENCODE }?.installed == true || state.openCode.noKeyReady

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
        verticalArrangement = Arrangement.spacedBy(QuickCodeSpace.SectionGap),
    ) {
        // 1. Phone Automation Card (Clean Apple Settings Group)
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
                                    "Connected · ${state.accessibility.foregroundPackage.ifBlank { "ready" }}"
                                } else {
                                    "Accessibility control off"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.accessibility.connected) QuickCodeColors.Cyan else QuickCodeColors.Amber,
                            )
                        }
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            border = QuickCodeCardDefaults.Border,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { showLaunchSheet = true },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreHoriz,
                                    contentDescription = "Launch App",
                                    tint = QuickCodeColors.InkPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.6f), thickness = 0.5.dp)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Floating Assistant Orb", style = MaterialTheme.typography.bodyMedium, color = QuickCodeColors.InkPrimary)
                            Text("Shown when using other apps", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
                        }
                        Switch(
                            checked = state.accessibility.connected && state.accessibility.overlayVisible,
                            onCheckedChange = { dispatch(QuickCodeIntent.SetOverlayOrbEnabled(it)) },
                        )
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
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                        ) {
                            Text("Enable Accessibility", maxLines = 1)
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Back" to "back", "Home" to "home", "Recents" to "recents").forEach { (label, act) ->
                                OutlinedButton(
                                    modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    onClick = { dispatch(QuickCodeIntent.RunAccessibilityAction(act)) },
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }

                    if (state.accessibility.lastProof.isNotBlank()) {
                        Text(
                            text = "Last: ${state.accessibility.lastProof}",
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.InkMuted,
                        )
                    }
                }
            }
        }

        // 2. Unified System Readiness Checklist (Apple Settings Inset Group)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "SYSTEM READINESS",
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.InkMuted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.Shape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ReadinessRow(
                            title = "Microphone",
                            subtitle = if (state.micGranted) "Granted for Live Voice" else "Required for voice calls",
                            ready = state.micGranted,
                            actionLabel = "Allow",
                            onAction = onRequestPermissions,
                        )
                        Hairline()
                        ReadinessRow(
                            title = "Notifications",
                            subtitle = if (state.notificationsGranted) "Active background alerts" else "Needed for background calls",
                            ready = state.notificationsGranted,
                            actionLabel = "Allow",
                            onAction = onRequestPermissions,
                        )
                        Hairline()
                        ReadinessRow(
                            title = "Accessibility Control",
                            subtitle = if (state.accessibility.connected) "Find -> Act -> Prove active" else "Needed to control other apps",
                            ready = state.accessibility.connected,
                            actionLabel = "Enable",
                            onAction = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                        )
                        Hairline()
                        ReadinessRow(
                            title = "Coding Runtime & Agent",
                            subtitle = if (state.runtime.phase == BootstrapPhase.READY && openCodeReady) {
                                "PRoot + OpenCode ready"
                            } else {
                                state.runtime.message
                            },
                            ready = state.runtime.phase == BootstrapPhase.READY && openCodeReady,
                            actionLabel = "Agents",
                            onAction = { dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.AGENTS)) },
                        )
                        Hairline()
                        ReadinessRow(
                            title = "Google Live Voice",
                            subtitle = if (state.agyHub.loggedIn) state.agyHub.email.ifBlank { "Google OAuth connected" } else "Sign in for Gemini Live Voice",
                            ready = state.agyHub.loggedIn,
                            actionLabel = "Sign In",
                            onAction = {
                                dispatch(QuickCodeIntent.StartGoogleLogin)
                                dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                            },
                        )
                    }
                }
            }
        }

        // 2B. Local Bridge: Shizuku (Zero-Wi-Fi) & Wireless ADB
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "LOCAL SHELL & ADB BRIDGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.InkMuted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.Shape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ReadinessRow(
                            title = "Shizuku (No-Wi-Fi Local)",
                            subtitle = when {
                                state.adbBridge.shizukuRunning -> "Binder active · Works without Wi-Fi or PC"
                                state.adbBridge.shizukuInstalled -> "Installed · Open Shizuku to start service"
                                else -> "Not installed · Accessibility fallback active"
                            },
                            ready = state.adbBridge.shizukuRunning,
                            actionLabel = if (state.adbBridge.shizukuInstalled) "Open" else "Get",
                            onAction = { dispatch(QuickCodeIntent.OpenShizukuApp) },
                        )
                        Hairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = QuickCodeSpace.CardPad, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (state.adbBridge.adbInstalled) QuickCodeColors.Accent else QuickCodeColors.Amber),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Wireless ADB", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                                Text(
                                    text = if (state.adbBridge.adbInstalled) {
                                        state.adbBridge.adbOutput.ifBlank { "adb binary ready · Requires Wi-Fi / Hotspot" }
                                    } else {
                                        "Tap Connect to install adb or open Wireless Debugging"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuickCodeColors.InkMuted,
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                onClick = {
                                    dispatch(QuickCodeIntent.RefreshAdbShizuku)
                                    showAdbSheet = true
                                },
                            ) {
                                Text("Connect", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // 3. Daily Life & Coding Routines (Apple Shortcuts Style)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "DAILY & CODING ROUTINES",
                        style = MaterialTheme.typography.labelSmall,
                        color = QuickCodeColors.InkMuted,
                    )
                    Surface(
                        color = QuickCodeColors.AccentDim,
                        border = BorderStroke(0.75.dp, QuickCodeColors.Accent.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable { showRoutineSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = QuickCodeColors.Accent, modifier = Modifier.size(14.dp))
                            Text("New", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Accent)
                        }
                    }
                }

                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.Shape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        state.routines.forEachIndexed { idx, routine ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = QuickCodeSpace.CardPad, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = routine.category.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = QuickCodeColors.Cyan,
                                        )
                                        if (routine.lastRunAt.isNotBlank()) {
                                            Text(
                                                text = "· ${routine.lastRunAt}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = QuickCodeColors.InkMuted,
                                            )
                                        }
                                    }
                                    Text(
                                        text = routine.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = QuickCodeColors.InkPrimary,
                                    )
                                    Text(
                                        text = routine.prompt,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = QuickCodeColors.InkMuted,
                                        maxLines = 2,
                                    )
                                }

                                Surface(
                                    color = QuickCodeColors.AccentDim,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clickable { dispatch(QuickCodeIntent.RunRoutine(routine.id)) },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Run Routine", tint = QuickCodeColors.Accent, modifier = Modifier.size(18.dp))
                                    }
                                }

                                if (!routine.id.startsWith("routine-")) {
                                    IconButton(
                                        modifier = Modifier.size(32.dp),
                                        onClick = { dispatch(QuickCodeIntent.DeleteRoutine(routine.id)) },
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Routine", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (idx < state.routines.lastIndex) Hairline()
                        }
                    }
                }
            }
        }

        // 4. Cursor Auto-Fill Profile & Saved Always-Allow Permissions
        item {
            var afName by remember(state.autoFillProfile.fullName) { mutableStateOf(state.autoFillProfile.fullName) }
            var afEmail by remember(state.autoFillProfile.email) { mutableStateOf(state.autoFillProfile.email) }
            var afPhone by remember(state.autoFillProfile.phone) { mutableStateOf(state.autoFillProfile.phone) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "AUTO-FILL FORM PROFILE",
                    style = MaterialTheme.typography.labelSmall,
                    color = QuickCodeColors.InkMuted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.Shape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Used by Cursor Auto-Fill in the floating bubble or voice.",
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.InkMuted,
                        )
                        OutlinedTextField(
                            value = afName,
                            onValueChange = { afName = it },
                            label = { Text("Full Name") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = afEmail,
                            onValueChange = { afEmail = it },
                            label = { Text("Email") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = afPhone,
                            onValueChange = { afPhone = it },
                            label = { Text("Phone") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.CompactControlH),
                            onClick = {
                                dispatch(
                                    QuickCodeIntent.SaveAutoFillProfile(
                                        state.autoFillProfile.copy(fullName = afName, email = afEmail, phone = afPhone),
                                    ),
                                )
                            },
                        ) { Text("Save Auto-Fill Profile", maxLines = 1) }
                    }
                }
            }
        }

        if (state.alwaysAllowRules.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ALWAYS-ALLOW PERMISSIONS",
                        style = MaterialTheme.typography.labelSmall,
                        color = QuickCodeColors.InkMuted,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        shape = QuickCodeCardDefaults.Shape,
                        border = QuickCodeCardDefaults.Border,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            state.alwaysAllowRules.forEachIndexed { idx, rule ->
                                if (idx > 0) Hairline()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = QuickCodeSpace.CardPad, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(rule.label.ifBlank { rule.key }, style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                                        Text(rule.key, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                                    }
                                    IconButton(onClick = { dispatch(QuickCodeIntent.RemoveAlwaysAllowRule(rule.key)) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Revoke", tint = QuickCodeColors.Coral)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // App Launcher & Settings Sheet (•••)
    if (showLaunchSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLaunchSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("App Launcher & Settings", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Text(
                    text = "Apps ${state.internalPhone.installedAppsCount} · Battery ${state.internalPhone.batteryPct}% · ${state.internalPhone.network}",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Cyan,
                )

                if (state.internalPhone.quickApps.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.internalPhone.quickApps.take(8).forEach { label ->
                            AssistChip(
                                onClick = {
                                    dispatch(QuickCodeIntent.LaunchAppByQuery(label))
                                    showLaunchSheet = false
                                },
                                label = { Text(label, maxLines = 1) },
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
                        label = { Text("Open app by name or package") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        modifier = Modifier.height(QuickCodeSpace.ControlH),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        enabled = appQuery.isNotBlank(),
                        onClick = {
                            dispatch(QuickCodeIntent.LaunchAppByQuery(appQuery))
                            appQuery = ""
                            showLaunchSheet = false
                        },
                    ) { Text("Open", maxLines = 1) }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Build.VERSION.SDK_INT >= 33) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            onClick = { dispatch(QuickCodeIntent.OpenAppInfoSettings) },
                        ) { Text("App Info", maxLines = 1) }
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        onClick = { dispatch(QuickCodeIntent.OpenAccessibilitySettings) },
                    ) { Text("Accessibility Settings", maxLines = 1) }
                }
            }
        }
    }

    // ADB & Shizuku Local Bridge Sheet
    if (showAdbSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAdbSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("ADB & Shizuku Bridge", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Text(
                    text = "Android Wireless ADB requires Wi-Fi or Hotspot. Without Wi-Fi/PC, use Shizuku + QuickCode Accessibility.",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.OpenWirelessDebugging) },
                    ) { Text("Wireless Debug", maxLines = 1) }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.OpenShizukuApp) },
                    ) { Text("Open Shizuku", maxLines = 1) }
                }
                if (!state.adbBridge.adbInstalled) {
                    Button(
                        modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                        enabled = state.runtime.phase == BootstrapPhase.READY && !state.adbBridge.busy,
                        onClick = { dispatch(QuickCodeIntent.InstallAdbTools) },
                    ) { Text(if (state.adbBridge.busy) "Installing adb…" else "Install ADB in PRoot") }
                } else {
                    OutlinedTextField(
                        value = adbAddr,
                        onValueChange = { adbAddr = it },
                        label = { Text("host:port (e.g. 127.0.0.1:41235)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = adbPairCode,
                        onValueChange = { adbPairCode = it },
                        label = { Text("Pairing code (leave empty for adb connect)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                        enabled = state.runtime.phase == BootstrapPhase.READY && !state.adbBridge.busy,
                        onClick = { dispatch(QuickCodeIntent.RunAdbConnect(adbAddr, adbPairCode)) },
                    ) { Text(if (adbPairCode.isNotBlank()) "Pair Device" else "Connect ADB") }
                }
                if (state.adbBridge.adbOutput.isNotBlank()) {
                    Text(
                        text = state.adbBridge.adbOutput,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.Cyan,
                    )
                }
            }
        }
    }

    // Add Custom Routine Sheet
    if (showRoutineSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRoutineSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("New Daily or Coding Routine", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                OutlinedTextField(
                    value = routineTitle,
                    onValueChange = { routineTitle = it },
                    label = { Text("Title (e.g. Evening Repo Check)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = routinePrompt,
                    onValueChange = { routinePrompt = it },
                    label = { Text("What should the agent do?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                )
                Button(
                    modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    enabled = routineTitle.isNotBlank() && routinePrompt.isNotBlank(),
                    onClick = {
                        dispatch(QuickCodeIntent.AddRoutine(routineTitle, routinePrompt))
                        routineTitle = ""
                        routinePrompt = ""
                        showRoutineSheet = false
                    },
                ) {
                    Spacer(Modifier.width(4.dp))
                    Text("Save Routine", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ReadinessRow(
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = QuickCodeSpace.CardPad, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ready) QuickCodeColors.Accent else QuickCodeColors.Amber),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted, maxLines = 1)
        }
        if (ready) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = "Ready", tint = QuickCodeColors.Cyan, modifier = Modifier.size(18.dp))
        } else {
            OutlinedButton(
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                onClick = onAction,
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Hairline() {
    HorizontalDivider(
        color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.55f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(horizontal = QuickCodeSpace.CardPad),
    )
}
