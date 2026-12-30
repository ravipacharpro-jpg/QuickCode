package dev.quickcode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.ui.screens.AgentsScreen
import dev.quickcode.mobile.ui.screens.HubScreen
import dev.quickcode.mobile.ui.screens.PhoneScreen
import dev.quickcode.mobile.ui.screens.StudioScreen
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
fun QuickCodeRoot(gateway: QuickCodeGateway) {
    val state by gateway.snapshot.collectAsState()

    Scaffold(
        containerColor = QuickCodeColors.Obsidian,
        topBar = {
            Surface(color = QuickCodeColors.Obsidian) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(QuickCodeColors.Emerald, QuickCodeColors.Cyan),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("QC", color = QuickCodeColors.Obsidian, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                        }
                        Column {
                            Text("QuickCode", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = QuickCodeColors.InkPrimary)
                            Text(
                                "${state.selectedAgent.title} · ${state.voiceMode.label}",
                                fontSize = 11.sp,
                                color = QuickCodeColors.InkMuted,
                            )
                        }
                    }
                    Surface(
                        color = QuickCodeColors.SurfaceElevated,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = state.voicePhase.name,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = QuickCodeColors.Emerald,
                        )
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = QuickCodeColors.SurfaceCard) {
                QuickCodeTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        QuickCodeTab.HUB -> Icons.Rounded.GraphicEq
                        QuickCodeTab.AGENTS -> Icons.Rounded.Hub
                        QuickCodeTab.PHONE -> Icons.Rounded.PhoneAndroid
                        QuickCodeTab.STUDIO -> Icons.Rounded.Code
                    }
                    NavigationBarItem(
                        selected = state.tab == tab,
                        onClick = { gateway.dispatch(QuickCodeIntent.SelectTab(tab)) },
                        icon = { Icon(icon, contentDescription = tab.label) },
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
                QuickCodeTab.HUB -> HubScreen(state, gateway::dispatch)
                QuickCodeTab.AGENTS -> AgentsScreen(state, gateway::dispatch)
                QuickCodeTab.PHONE -> PhoneScreen(state, gateway::dispatch)
                QuickCodeTab.STUDIO -> StudioScreen(state, gateway::dispatch)
            }
        }
    }
}
