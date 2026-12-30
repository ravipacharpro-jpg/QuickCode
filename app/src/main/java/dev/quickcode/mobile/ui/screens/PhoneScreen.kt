package dev.quickcode.mobile.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
fun PhoneScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val context = LocalContext.current
    var appQuery by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("3-Layer Phone Control", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = QuickCodeColors.InkPrimary)
                Text(
                    "Accessibility: ${if (state.accessibilityConnected) "CONNECTED" else "OFF"} · Launchable Apps: ${state.installedAppsCount}",
                    fontSize = 12.sp,
                    color = if (state.accessibilityConnected) QuickCodeColors.Emerald else QuickCodeColors.Amber,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) {
                        Text("Accessibility Settings")
                    }
                    OutlinedButton(onClick = { dispatch(QuickCodeIntent.RefreshPhoneState) }) {
                        Text("Refresh")
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Floating QuickCode Orb", fontWeight = FontWeight.SemiBold, color = QuickCodeColors.InkPrimary)
                        Text("Uses TYPE_ACCESSIBILITY_OVERLAY", fontSize = 11.sp, color = QuickCodeColors.InkMuted)
                    }
                    Switch(
                        checked = state.overlayBubbleEnabled,
                        onCheckedChange = { dispatch(QuickCodeIntent.ToggleOverlayBubble(it)) },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Virtual Screen (vscreen)", fontWeight = FontWeight.SemiBold, color = QuickCodeColors.InkPrimary)
                        Text("Off-screen 720x1280 display for background tasks", fontSize = 11.sp, color = QuickCodeColors.InkMuted)
                    }
                    Switch(
                        checked = state.virtualScreenActive,
                        onCheckedChange = { dispatch(QuickCodeIntent.ToggleVirtualScreen(it)) },
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Internal Layer (0-Screenshot App Launcher)", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = appQuery,
                        onValueChange = { appQuery = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("App name (e.g. chrome, settings)") },
                        singleLine = true,
                    )
                    Button(onClick = { dispatch(QuickCodeIntent.LaunchAppByQuery(appQuery)) }) {
                        Text("Open")
                    }
                }
            }
        }

        if (state.lastScreenTree.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceElevated),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Last Accessibility Screen Tree", fontWeight = FontWeight.Bold, color = QuickCodeColors.Cyan)
                    Text(state.lastScreenTree, fontSize = 11.sp, color = QuickCodeColors.InkPrimary)
                }
            }
        }
    }
}
