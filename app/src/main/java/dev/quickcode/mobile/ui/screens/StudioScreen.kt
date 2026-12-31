package dev.quickcode.mobile.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.StudioSection
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
internal fun StudioScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioSection.entries.forEach { sec ->
                FilterChip(
                    selected = state.studioSection == sec,
                    onClick = { dispatch(QuickCodeIntent.SelectStudioSection(sec)) },
                    label = { Text(sec.label) },
                )
            }
        }

        when (state.studioSection) {
            StudioSection.PTY -> PtySection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
            StudioSection.FILES -> FilesSection(state = state, dispatch = dispatch)
            StudioSection.GIT -> GitSection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
            StudioSection.CHANNELS -> ChannelsSection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
        }
    }
}

@Composable
private fun PtySection(state: QuickCodeSnapshot, runtimeReady: Boolean, dispatch: (QuickCodeIntent) -> Unit) {
    var cmdInput by remember { mutableStateOf("") }

    LaunchedEffect(runtimeReady) {
        if (runtimeReady && !state.pty.running) {
            dispatch(QuickCodeIntent.StartPtySession)
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (state.pty.running) "PRoot /dev/ptmx bash LIVE" else "PTY stopped",
                style = MaterialTheme.typography.titleSmall,
                color = if (state.pty.running) QuickCodeColors.Accent else QuickCodeColors.Amber,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.StartPtySession) }) { Text("Start", maxLines = 1) }
                OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = state.pty.running, onClick = { dispatch(QuickCodeIntent.SendPtyCtrlC) }) { Text("Ctrl+C", maxLines = 1) }
                OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = state.pty.running, onClick = { dispatch(QuickCodeIntent.StopPtySession) }) { Text("Kill", maxLines = 1) }
            }
        }

        Surface(
            color = QuickCodeColors.SurfaceCard,
            shape = QuickCodeCardDefaults.CompactShape,
            border = QuickCodeCardDefaults.Border,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            Text(
                text = state.pty.transcript.ifBlank { "Starting bash PTY…" },
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = QuickCodeColors.InkPrimary,
                modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("uname -a", "pwd", "ls -la /root/.local/bin", "agy --version").forEach { cmd ->
                AssistChip(
                    enabled = runtimeReady,
                    onClick = { dispatch(QuickCodeIntent.SendPtyInput(cmd)) },
                    label = { Text(cmd, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("PTY input") },
            )
            Button(
                enabled = cmdInput.isNotBlank() && runtimeReady,
                onClick = {
                    dispatch(QuickCodeIntent.SendPtyInput(cmdInput))
                    cmdInput = ""
                },
            ) {
                Text("Run")
            }
        }
    }
}

@Composable
private fun FilesSection(state: QuickCodeSnapshot, dispatch: (QuickCodeIntent) -> Unit) {
    var pathInput by remember(state.openFilePath) { mutableStateOf(state.openFilePath.ifBlank { "notes.md" }) }
    var editorContent by remember(state.openFilePath, state.openFileContent) { mutableStateOf(state.openFileContent) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "/root/workspace/${state.currentDir}",
                            style = MaterialTheme.typography.titleSmall,
                            color = QuickCodeColors.Cyan,
                        )
                        if (state.currentDir.isNotBlank()) {
                            OutlinedButton(onClick = {
                                val parent = state.currentDir.substringBeforeLast('/', "")
                                dispatch(QuickCodeIntent.ListDirectory(parent))
                            }) { Text("Up") }
                        }
                    }
                    OutlinedTextField(
                        value = pathInput,
                        onValueChange = { pathInput = it },
                        label = { Text("File path (relative)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = editorContent,
                        onValueChange = { editorContent = it },
                        label = { Text("Editor content") },
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(modifier = Modifier.weight(1f).height(42.dp), enabled = pathInput.isNotBlank(), onClick = { dispatch(QuickCodeIntent.SaveWorkspaceFile(pathInput, editorContent)) }) {
                            Text("Save", maxLines = 1)
                        }
                        OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), onClick = { dispatch(QuickCodeIntent.ListDirectory(state.currentDir)) }) {
                            Text("Refresh", maxLines = 1)
                        }
                    }
                    if (state.fileStatus.isNotBlank()) {
                        Text(text = state.fileStatus, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Accent)
                    }
                }
            }
        }

        items(state.files, key = { it.relativePath }) { entry ->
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
                            text = (if (entry.isDirectory) "[DIR] " else "") + entry.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = QuickCodeColors.InkPrimary,
                        )
                        Text(
                            text = if (entry.isDirectory) "folder" else "${entry.sizeBytes} bytes",
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.InkMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            if (entry.isDirectory) dispatch(QuickCodeIntent.ListDirectory(entry.relativePath))
                            else dispatch(QuickCodeIntent.OpenWorkspaceFile(entry.relativePath))
                        }) { Text(if (entry.isDirectory) "Open" else "Edit") }
                        OutlinedButton(onClick = { dispatch(QuickCodeIntent.DeleteWorkspaceFile(entry.relativePath)) }) { Text("Del") }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitSection(state: QuickCodeSnapshot, runtimeReady: Boolean, dispatch: (QuickCodeIntent) -> Unit) {
    var commitMsg by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.git.initialized) "Git branch: ${state.git.branch}" else "Not a Git repo",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.git.initialized) QuickCodeColors.Accent else QuickCodeColors.Amber,
                        )
                        OutlinedButton(enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.GitRefresh) }) { Text("Refresh") }
                    }
                    if (!state.git.initialized) {
                        Button(enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.GitInit) }) {
                            Text("git init main")
                        }
                    } else {
                        OutlinedTextField(
                            value = commitMsg,
                            onValueChange = { commitMsg = it },
                            label = { Text("Commit message") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(modifier = Modifier.weight(1f).height(42.dp), enabled = runtimeReady, onClick = {
                                dispatch(QuickCodeIntent.GitCommitAll(commitMsg))
                                commitMsg = ""
                            }) { Text("Commit All", maxLines = 1) }
                            OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.GitLoadDiff) }) { Text("Diff", maxLines = 1) }
                        }
                    }
                    if (state.git.lastOutput.isNotBlank()) {
                        Text(text = state.git.lastOutput, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Cyan)
                    }
                }
            }
        }

        if (state.git.porcelain.isNotEmpty()) {
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.CompactShape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("Working Tree Changes", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.Amber)
                        state.git.porcelain.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = QuickCodeColors.InkPrimary)
                        }
                    }
                }
            }
        }

        if (state.gitDiffText.isNotBlank()) {
            item {
                Surface(color = QuickCodeColors.SurfaceElevated, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = state.gitDiffText.take(2000),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkPrimary,
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                    )
                }
            }
        }

        if (state.git.logLines.isNotEmpty()) {
            item {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = QuickCodeCardDefaults.CompactShape,
                    border = QuickCodeCardDefaults.Border,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Recent Commits", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.Accent)
                        state.git.logLines.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = QuickCodeColors.InkMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelsSection(state: QuickCodeSnapshot, runtimeReady: Boolean, dispatch: (QuickCodeIntent) -> Unit) {
    var botToken by remember { mutableStateOf("") }
    var chatId by remember(state.channels.telegramChatId) { mutableStateOf(state.channels.telegramChatId) }
    var webhookUrl by remember(state.channels.webhookUrl) { mutableStateOf(state.channels.webhookUrl) }
    var alertText by remember { mutableStateOf("QuickCode build & check complete") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.Shape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Telegram & Webhook Channel Bridge (agentd)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = QuickCodeColors.InkPrimary,
                    )
                    Text(
                        text = "Telegram=${if (state.channels.telegramConfigured) "configured" else "unset"} • Webhook=${if (state.channels.webhookConfigured) "configured" else "unset"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.InkMuted,
                    )
                    OutlinedTextField(
                        value = botToken,
                        onValueChange = { botToken = it },
                        label = {
                            Text(if (state.channels.telegramConfigured) "Telegram Bot Token (saved — type to replace)" else "Telegram Bot Token")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = chatId,
                        onValueChange = { chatId = it },
                        label = { Text("Telegram Chat ID") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = webhookUrl,
                        onValueChange = { webhookUrl = it },
                        label = { Text("Webhook URL") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        enabled = runtimeReady,
                        onClick = { dispatch(QuickCodeIntent.SaveChannelConfig(botToken, chatId, webhookUrl)) },
                    ) { Text("Save Channel Config") }

                    OutlinedTextField(
                        value = alertText,
                        onValueChange = { alertText = it },
                        label = { Text("Notification Message") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.SendChannelTest("telegram", alertText)) }) {
                            Text("Telegram", maxLines = 1)
                        }
                        OutlinedButton(modifier = Modifier.weight(1f).height(42.dp), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.SendChannelTest("webhook", alertText)) }) {
                            Text("Webhook", maxLines = 1)
                        }
                    }
                    if (state.channels.lastStatus.isNotBlank()) {
                        Text(text = state.channels.lastStatus, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Cyan)
                    }
                }
            }
        }

        items(state.channels.history) { rec ->
            Surface(
                color = QuickCodeColors.SurfaceCard,
                shape = QuickCodeCardDefaults.CompactShape,
                border = QuickCodeCardDefaults.Border,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(
                        text = "${rec.channel} • ${if (rec.delivered) "DELIVERED" else "FAILED"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (rec.delivered) QuickCodeColors.Accent else QuickCodeColors.Coral,
                    )
                    Text(text = rec.text, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
                    if (rec.error.isNotBlank()) {
                        Text(text = rec.error, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Coral)
                    }
                }
            }
        }
    }
}
