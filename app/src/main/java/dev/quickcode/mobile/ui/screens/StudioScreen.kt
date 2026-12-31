package dev.quickcode.mobile.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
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
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    var showDevSheet by remember { mutableStateOf(false) }
    var showEditorSheet by remember { mutableStateOf(false) }
    var editorNewMode by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Minimal Header Row (Primary Workspace Files + ••• Developer Tools)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.studioSection == StudioSection.FILES) {
                        "/root/workspace/${state.currentDir}"
                    } else {
                        "Developer • ${state.studioSection.label}"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = QuickCodeColors.InkPrimary,
                )
                Text(
                    text = if (state.git.initialized) "git: ${state.git.branch} (${state.git.porcelain.size} changed)" else "${state.files.size} items",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Cyan,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.studioSection != StudioSection.FILES) {
                    OutlinedButton(
                        modifier = Modifier.height(34.dp),
                        onClick = { dispatch(QuickCodeIntent.SelectStudioSection(StudioSection.FILES)) },
                    ) { Text("Files", style = MaterialTheme.typography.labelSmall) }
                } else {
                    if (state.currentDir.isNotBlank()) {
                        IconButton(onClick = {
                            val parent = state.currentDir.substringBeforeLast('/', "")
                            dispatch(QuickCodeIntent.ListDirectory(parent))
                        }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up", tint = QuickCodeColors.InkPrimary) }
                    }
                    IconButton(onClick = {
                        editorNewMode = true
                        showEditorSheet = true
                    }) {
                        Icon(Icons.Rounded.Add, contentDescription = "New File", tint = QuickCodeColors.Accent)
                    }
                }
                IconButton(onClick = { dispatch(QuickCodeIntent.ListDirectory(state.currentDir)) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = QuickCodeColors.InkMuted)
                }
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    border = QuickCodeCardDefaults.Border,
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp),
                ) {
                    IconButton(onClick = { showDevSheet = true }) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "Developer Tools", tint = QuickCodeColors.InkPrimary)
                    }
                }
            }
        }

        // Primary Content: Clean Project File List (or Developer sub-section only when chosen from •••)
        when (state.studioSection) {
            StudioSection.FILES -> {
                if (state.fileStatus.isNotBlank()) {
                    Text(state.fileStatus, style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Accent)
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.files.isEmpty()) {
                        item {
                            Surface(
                                color = QuickCodeColors.SurfaceCard,
                                border = QuickCodeCardDefaults.Border,
                                shape = QuickCodeCardDefaults.Shape,
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Workspace empty", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                                    Text("Create a file or ask your agent in Chat to scaffold a project here.", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
                                    Button(onClick = {
                                        editorNewMode = true
                                        showEditorSheet = true
                                    }) { Text("New File") }
                                }
                            }
                        }
                    }
                    items(state.files, key = { it.relativePath }) { entry ->
                        Surface(
                            color = QuickCodeColors.SurfaceCard,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (entry.isDirectory) {
                                    dispatch(QuickCodeIntent.ListDirectory(entry.relativePath))
                                } else {
                                    editorNewMode = false
                                    dispatch(QuickCodeIntent.OpenWorkspaceFile(entry.relativePath))
                                    showEditorSheet = true
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = if (entry.isDirectory) QuickCodeColors.Accent else QuickCodeColors.Cyan,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.bodyMedium, color = QuickCodeColors.InkPrimary)
                                    Text(
                                        text = if (entry.isDirectory) "Folder" else "${entry.sizeBytes} bytes",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkMuted,
                                    )
                                }
                                IconButton(
                                    modifier = Modifier.size(32.dp),
                                    onClick = { dispatch(QuickCodeIntent.DeleteWorkspaceFile(entry.relativePath)) },
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
            StudioSection.GIT -> GitSection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
            StudioSection.CHANNELS -> ChannelsSection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
            StudioSection.PTY -> PtySection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
        }
    }

    if (showEditorSheet) {
        var pathInput by remember(editorNewMode, state.openFilePath) {
            mutableStateOf(if (editorNewMode) "" else state.openFilePath.ifBlank { "notes.md" })
        }
        var editorContent by remember(editorNewMode, state.openFilePath, state.openFileContent) {
            mutableStateOf(if (editorNewMode) "" else state.openFileContent)
        }

        ModalBottomSheet(
            onDismissRequest = { showEditorSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("File Editor", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    label = { Text("Relative path") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = editorContent,
                    onValueChange = { editorContent = it },
                    label = { Text("Content") },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
                Button(
                    modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                    enabled = pathInput.isNotBlank(),
                    onClick = {
                        dispatch(QuickCodeIntent.SaveWorkspaceFile(pathInput, editorContent))
                        showEditorSheet = false
                    },
                ) { Text("Save File") }
            }
        }
    }

    if (showDevSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDevSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Developer Tools", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Text(
                    text = "Agents run commands autonomously. Switch here only when you need manual Git, Channels, or Advanced Console.",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.InkMuted,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StudioSection.entries.forEach { sec ->
                        val label = if (sec == StudioSection.PTY) "Console (Advanced)" else sec.label
                        FilterChip(
                            selected = state.studioSection == sec,
                            onClick = {
                                dispatch(QuickCodeIntent.SelectStudioSection(sec))
                                showDevSheet = false
                            },
                            label = { Text(label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = QuickCodeColors.AccentDim,
                                selectedLabelColor = QuickCodeColors.Accent,
                            ),
                        )
                    }
                }
            }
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
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f).height(38.dp), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.StartPtySession) }) { Text("Start", maxLines = 1) }
            OutlinedButton(modifier = Modifier.weight(1f).height(38.dp), enabled = state.pty.running, onClick = { dispatch(QuickCodeIntent.SendPtyCtrlC) }) { Text("Ctrl+C", maxLines = 1) }
            OutlinedButton(modifier = Modifier.weight(1f).height(38.dp), enabled = state.pty.running, onClick = { dispatch(QuickCodeIntent.StopPtySession) }) { Text("Kill", maxLines = 1) }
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
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Shell command") },
            )
            Button(
                enabled = cmdInput.isNotBlank() && runtimeReady,
                onClick = {
                    dispatch(QuickCodeIntent.SendPtyInput(cmdInput))
                    cmdInput = ""
                },
            ) { Text("Run") }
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
            Surface(color = QuickCodeColors.SurfaceCard, shape = QuickCodeCardDefaults.Shape, border = QuickCodeCardDefaults.Border) {
                Column(modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.git.initialized) "Branch: ${state.git.branch}" else "Not a Git repo",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.git.initialized) QuickCodeColors.Accent else QuickCodeColors.Amber,
                        )
                        OutlinedButton(enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.GitRefresh) }) { Text("Refresh") }
                    }
                    if (!state.git.initialized) {
                        Button(enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.GitInit) }) { Text("git init main") }
                    } else {
                        OutlinedTextField(
                            value = commitMsg,
                            onValueChange = { commitMsg = it },
                            label = { Text("Commit message") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                enabled = runtimeReady,
                                onClick = {
                                    dispatch(QuickCodeIntent.GitCommitAll(commitMsg))
                                    commitMsg = ""
                                },
                            ) { Text("Commit All", maxLines = 1) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                enabled = runtimeReady,
                                onClick = { dispatch(QuickCodeIntent.GitLoadDiff) },
                            ) { Text("Diff", maxLines = 1) }
                        }
                    }
                    if (state.git.lastOutput.isNotBlank()) {
                        Text(state.git.lastOutput, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Cyan)
                    }
                }
            }
        }
        if (state.gitDiffText.isNotBlank()) {
            item {
                Surface(color = QuickCodeColors.SurfaceElevated, shape = QuickCodeCardDefaults.CompactShape, border = QuickCodeCardDefaults.Border) {
                    Text(
                        text = state.gitDiffText.take(2000),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkPrimary,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }
        }
        if (state.git.logLines.isNotEmpty()) {
            item {
                Surface(color = QuickCodeColors.SurfaceCard, shape = QuickCodeCardDefaults.CompactShape, border = QuickCodeCardDefaults.Border) {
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
            Surface(color = QuickCodeColors.SurfaceCard, shape = QuickCodeCardDefaults.Shape, border = QuickCodeCardDefaults.Border) {
                Column(modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Telegram & Webhook Bridge", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                    OutlinedTextField(
                        value = botToken,
                        onValueChange = { botToken = it },
                        label = { Text(if (state.channels.telegramConfigured) "Telegram Bot Token (saved)" else "Telegram Bot Token") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(value = chatId, onValueChange = { chatId = it }, label = { Text("Telegram Chat ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = webhookUrl, onValueChange = { webhookUrl = it }, label = { Text("Webhook URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Button(
                        modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.CompactControlH),
                        enabled = runtimeReady,
                        onClick = { dispatch(QuickCodeIntent.SaveChannelConfig(botToken, chatId, webhookUrl)) },
                    ) { Text("Save Config") }
                    HorizontalDivider(color = QuickCodeColors.SurfaceBorder)
                    OutlinedTextField(value = alertText, onValueChange = { alertText = it }, label = { Text("Test Message") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.SendChannelTest("telegram", alertText)) }) { Text("Telegram") }
                        OutlinedButton(modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH), enabled = runtimeReady, onClick = { dispatch(QuickCodeIntent.SendChannelTest("webhook", alertText)) }) { Text("Webhook") }
                    }
                    if (state.channels.lastStatus.isNotBlank()) {
                        Text(state.channels.lastStatus, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Cyan)
                    }
                }
            }
        }
    }
}
