package dev.quickcode.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import dev.quickcode.mobile.domain.AttachmentKind
import dev.quickcode.mobile.domain.QuickCodeTab
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    var showEditorSheet by remember { mutableStateOf(false) }
    var editorNewMode by remember { mutableStateOf(false) }
    var showFolderSheet by remember { mutableStateOf(false) }
    var showPtySheet by remember { mutableStateOf(false) }

    if (!showEditorSheet) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = QuickCodeSpace.ScreenH, vertical = QuickCodeSpace.ScreenV),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        // Apple Segmented Picker (Files | Git) + Compact Action Icons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = QuickCodeCardDefaults.Border,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StudioSection.entries.forEach { sec ->
                        val active = state.studioSection == sec
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) QuickCodeColors.AccentDim else Color.Transparent)
                                .clickable { dispatch(QuickCodeIntent.SelectStudioSection(sec)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = sec.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.studioSection == StudioSection.FILES) {
                    if (state.currentDir.isNotBlank()) {
                        IconButton(
                            modifier = Modifier.size(36.dp),
                            onClick = {
                                val parent = state.currentDir.substringBeforeLast('/', "")
                                dispatch(QuickCodeIntent.ListDirectory(parent))
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up", tint = QuickCodeColors.InkPrimary)
                        }
                    }
                    IconButton(
                        modifier = Modifier.size(36.dp),
                        onClick = { showFolderSheet = true },
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New Folder", tint = QuickCodeColors.Cyan)
                    }
                    IconButton(
                        modifier = Modifier.size(36.dp),
                        onClick = {
                            editorNewMode = true
                            showEditorSheet = true
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "New File", tint = QuickCodeColors.Accent)
                    }
                }
                IconButton(
                    modifier = Modifier.size(36.dp),
                    onClick = {
                        showPtySheet = true
                        if (!state.pty.running && runtimeReady) dispatch(QuickCodeIntent.PtyStart)
                    },
                ) {
                    Icon(
                        Icons.Rounded.Terminal,
                        contentDescription = "Terminal",
                        tint = if (state.pty.running) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                    )
                }
                IconButton(
                    modifier = Modifier.size(36.dp),
                    onClick = {
                        if (state.studioSection == StudioSection.GIT) dispatch(QuickCodeIntent.GitRefresh)
                        else dispatch(QuickCodeIntent.ListDirectory(state.currentDir))
                    },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = QuickCodeColors.InkMuted)
                }
            }
        }

        // Workspace Path + Git Summary Strip
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "/root/workspace/${state.currentDir}".trimEnd('/'),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = QuickCodeColors.InkPrimary,
            )
            Text(
                text = if (state.git.initialized) "git: ${state.git.branch} (${state.git.porcelain.size} changed)" else "${state.files.size} items",
                style = MaterialTheme.typography.labelSmall,
                color = QuickCodeColors.Cyan,
            )
        }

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
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Workspace empty", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                                    Text(
                                        text = "Create a file or ask your agent in Chat to scaffold a project here.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = QuickCodeColors.InkMuted,
                                    )
                                    Button(
                                        modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                        onClick = {
                                            editorNewMode = true
                                            showEditorSheet = true
                                        },
                                    ) { Text("Create File") }
                                }
                            }
                        }
                    }
                    items(state.files, key = { it.relativePath }) { entry ->
                        Surface(
                            color = QuickCodeColors.SurfaceCard,
                            border = if (state.openFilePath == entry.relativePath) BorderStroke(0.75.dp, QuickCodeColors.Accent.copy(alpha = 0.6f)) else QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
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
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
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
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            StudioSection.GIT -> GitSection(state = state, runtimeReady = runtimeReady, dispatch = dispatch)
        }
        }
    } else {
        var pathInput by remember(state.openFilePath, editorNewMode) {
            mutableStateOf(
                if (editorNewMode) {
                    if (state.currentDir.isBlank()) "hello.txt" else "${state.currentDir}/hello.txt"
                } else {
                    state.openFilePath
                },
            )
        }
        var editorContent by remember(state.openFilePath, state.openFileContent, editorNewMode) {
            mutableStateOf(if (editorNewMode) "" else state.openFileContent)
        }
        val codeScroll = rememberScrollState()

        LaunchedEffect(state.openFileContent, state.openFilePath) {
            if (!editorNewMode && state.openFilePath == pathInput) {
                editorContent = state.openFileContent
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(QuickCodeColors.Void)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Full-Screen IDE Editor Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(modifier = Modifier.size(36.dp), onClick = { showEditorSheet = false }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close Editor", tint = QuickCodeColors.InkPrimary)
                }
                if (editorNewMode) {
                    OutlinedTextField(
                        value = pathInput,
                        onValueChange = { pathInput = it },
                        label = { Text("File path") },
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        singleLine = true,
                    )
                } else {
                    Text(
                        text = pathInput.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkPrimary,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        maxLines = 1,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        onClick = {
                            dispatch(QuickCodeIntent.AddAttachment(pathInput.substringAfterLast('/'), editorContent, AttachmentKind.FILE))
                            dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
                            showEditorSheet = false
                        },
                    ) { Text("Ask AI", style = MaterialTheme.typography.labelSmall) }
                    Button(
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        enabled = pathInput.isNotBlank(),
                        onClick = {
                            dispatch(QuickCodeIntent.SaveWorkspaceFile(pathInput, editorContent))
                            showEditorSheet = false
                        },
                    ) { Text("Save", style = MaterialTheme.typography.labelSmall) }
                }
            }

            // Monospace Line-Numbered Editor Canvas
            Surface(
                color = QuickCodeColors.Obsidian,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                val lines = remember(editorContent) { editorContent.lines().size.coerceAtLeast(1) }
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(codeScroll)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = (1..lines).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkMuted.copy(alpha = 0.55f),
                    )
                    BasicTextField(
                        value = editorContent,
                        onValueChange = { editorContent = it },
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            color = QuickCodeColors.InkPrimary,
                        ),
                        cursorBrush = SolidColor(QuickCodeColors.Accent),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Mobile Coding Keyboard Accessory Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("  " to "Tab", "{" to "{", "}" to "}", "(" to "(", ")" to ")", "[" to "[", "]" to "]", "/" to "/", ";" to ";", "=" to "=", "\"" to "\"", "_" to "_").forEach { (ins, lbl) ->
                    Surface(
                        color = QuickCodeColors.SurfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { editorContent += ins },
                    ) {
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = QuickCodeColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }

    if (showFolderSheet) {
        var folderName by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showFolderSheet = false },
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
                Text("New Folder", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name inside current directory") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Button(
                    modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        dispatch(QuickCodeIntent.CreateWorkspaceFolder(folderName))
                        showFolderSheet = false
                    },
                ) { Text("Create Folder") }
            }
        }
    }

    if (showPtySheet) {
        var shellCmd by remember { mutableStateOf("") }
        val ptyScroll = rememberScrollState()
        LaunchedEffect(state.pty.transcript) {
            ptyScroll.animateScrollTo(ptyScroll.maxValue)
        }
        ModalBottomSheet(
            onDismissRequest = { showPtySheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PRoot Terminal", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                    Text(
                        text = if (state.pty.running) "LIVE" else "STOPPED",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.pty.running) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                    )
                }
                Surface(
                    color = QuickCodeColors.Obsidian,
                    border = QuickCodeCardDefaults.Border,
                    shape = QuickCodeCardDefaults.CompactShape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 240.dp),
                ) {
                    val cleanedPty = remember(state.pty.transcript) {
                        state.pty.transcript.lines()
                            .filterNot { it.startsWith("groups: cannot find name for group ID") }
                            .joinToString("\n")
                    }
                    Text(
                        text = cleanedPty,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(ptyScroll)
                            .padding(10.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("ls -la", "git status", "opencode --version").forEach { preset ->
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable(enabled = runtimeReady) {
                                if (!state.pty.running) dispatch(QuickCodeIntent.PtyStart)
                                dispatch(QuickCodeIntent.PtySend(preset))
                            },
                        ) {
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = QuickCodeColors.Cyan,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = shellCmd,
                    onValueChange = { shellCmd = it },
                    label = { Text("Shell command (e.g. ls -la, git status)") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        enabled = runtimeReady && shellCmd.isNotBlank(),
                        onClick = {
                            if (!state.pty.running) dispatch(QuickCodeIntent.PtyStart)
                            dispatch(QuickCodeIntent.PtySend(shellCmd))
                            shellCmd = ""
                        },
                    ) { Text("Run") }
                    OutlinedButton(
                        modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                        enabled = state.pty.running,
                        onClick = { dispatch(QuickCodeIntent.PtyCtrlC) },
                    ) { Text("Ctrl+C") }
                    OutlinedButton(
                        modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                        enabled = runtimeReady,
                        onClick = {
                            if (state.pty.running) dispatch(QuickCodeIntent.PtyStop) else dispatch(QuickCodeIntent.PtyStart)
                        },
                    ) { Text(if (state.pty.running) "Stop" else "Start") }
                }
            }
        }
    }
}

@Composable
private fun GitSection(state: QuickCodeSnapshot, runtimeReady: Boolean, dispatch: (QuickCodeIntent) -> Unit) {
    val context = LocalContext.current
    var commitMsg by remember { mutableStateOf("") }
    var remoteUrl by remember(state.git.remoteUrl) { mutableStateOf(state.git.remoteUrl) }
    var userName by remember(state.git.userName) { mutableStateOf(state.git.userName) }
    var userEmail by remember(state.git.userEmail) { mutableStateOf(state.git.userEmail) }
    var cloneUrl by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf("") }
    var showGitHubCard by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(color = QuickCodeColors.SurfaceCard, shape = QuickCodeCardDefaults.Shape, border = QuickCodeCardDefaults.Border) {
                Column(modifier = Modifier.fillMaxWidth().padding(QuickCodeSpace.CardPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.git.initialized) "Branch: ${state.git.branch}" else "Not a Git repo",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (state.git.initialized) QuickCodeColors.Accent else QuickCodeColors.Amber,
                            )
                            if (state.git.remoteUrl.isNotBlank()) {
                                Text(
                                    text = state.git.remoteUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = QuickCodeColors.InkMuted,
                                    maxLines = 1,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                onClick = { showGitHubCard = !showGitHubCard },
                            ) { Text(if (state.git.hasToken) "GitHub ●" else "GitHub") }
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                enabled = runtimeReady,
                                onClick = { dispatch(QuickCodeIntent.GitRefresh) },
                            ) { Text("Refresh") }
                        }
                    }

                    if (showGitHubCard) {
                        Surface(
                            color = QuickCodeColors.Obsidian,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("GitHub Connect", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.InkPrimary)
                                OutlinedTextField(
                                    value = remoteUrl,
                                    onValueChange = { remoteUrl = it },
                                    label = { Text("HTTPS Repo URL") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = userName,
                                        onValueChange = { userName = it },
                                        label = { Text("Author Name") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                    OutlinedTextField(
                                        value = userEmail,
                                        onValueChange = { userEmail = it },
                                        label = { Text("Author Email") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                }
                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = { tokenInput = it },
                                    label = { Text(if (state.git.hasToken) "Personal Token (saved encrypted)" else "Personal Access Token") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        onClick = { dispatch(QuickCodeIntent.OpenGitHubTokenPage) },
                                    ) { Text("Get Token", maxLines = 1) }
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        onClick = {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                            if (clip.isNotBlank()) tokenInput = clip
                                        },
                                    ) { Text("Paste", maxLines = 1) }
                                    Button(
                                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        enabled = runtimeReady && !state.git.busy && (remoteUrl.isNotBlank() || tokenInput.isNotBlank() || userName.isNotBlank() || userEmail.isNotBlank()),
                                        onClick = {
                                            dispatch(
                                                QuickCodeIntent.GitSaveRemote(
                                                    remoteUrl = remoteUrl,
                                                    userName = userName,
                                                    userEmail = userEmail,
                                                    token = tokenInput,
                                                ),
                                            )
                                            tokenInput = ""
                                        },
                                    ) { Text("Connect", maxLines = 1) }
                                }
                                HorizontalDivider(color = QuickCodeColors.SurfaceBorder)
                                Text("Clone Repo into Subfolder", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = cloneUrl,
                                        onValueChange = { cloneUrl = it },
                                        label = { Text("https://github.com/org/repo.git") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                    Button(
                                        modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                        enabled = runtimeReady && !state.git.busy && cloneUrl.isNotBlank(),
                                        onClick = {
                                            dispatch(QuickCodeIntent.GitClone(cloneUrl))
                                            cloneUrl = ""
                                        },
                                    ) { Text("Clone") }
                                }
                            }
                        }
                    }

                    if (!state.git.initialized) {
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                            enabled = runtimeReady,
                            onClick = { dispatch(QuickCodeIntent.GitInit) },
                        ) { Text("git init main") }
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
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                enabled = runtimeReady && !state.git.busy,
                                onClick = {
                                    dispatch(QuickCodeIntent.GitCommitAll(commitMsg))
                                    commitMsg = ""
                                },
                            ) { Text("Commit", maxLines = 1) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                enabled = runtimeReady && !state.git.busy,
                                onClick = { dispatch(QuickCodeIntent.GitLoadDiff) },
                            ) { Text("Diff", maxLines = 1) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                enabled = runtimeReady && !state.git.busy && state.git.remoteUrl.isNotBlank(),
                                onClick = { dispatch(QuickCodeIntent.GitPull) },
                            ) { Text("Pull", maxLines = 1) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                enabled = runtimeReady && !state.git.busy && state.git.remoteUrl.isNotBlank(),
                                onClick = { dispatch(QuickCodeIntent.GitPush) },
                            ) { Text("Push", maxLines = 1) }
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
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Uncommitted Diff", style = MaterialTheme.typography.labelLarge, color = QuickCodeColors.Accent)
                            OutlinedButton(
                                modifier = Modifier.height(30.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("git-diff", state.gitDiffText))
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text(" Copy", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        val diffAnnotated = remember(state.gitDiffText) {
                            buildAnnotatedString {
                                state.gitDiffText.take(8000).lines().forEachIndexed { idx, ln ->
                                    val bg = when {
                                        ln.startsWith("+") && !ln.startsWith("+++") -> QuickCodeColors.Emerald.copy(alpha = 0.14f)
                                        ln.startsWith("-") && !ln.startsWith("---") -> QuickCodeColors.Coral.copy(alpha = 0.14f)
                                        else -> Color.Transparent
                                    }
                                    val fg = when {
                                        ln.startsWith("+") -> QuickCodeColors.Emerald
                                        ln.startsWith("-") -> QuickCodeColors.Coral
                                        ln.startsWith("@@") -> QuickCodeColors.Accent
                                        else -> QuickCodeColors.InkPrimary
                                    }
                                    withStyle(SpanStyle(color = fg, background = bg)) {
                                        append(if (idx > 0) "\n$ln" else ln)
                                    }
                                }
                            }
                        }
                        Text(
                            text = diffAnnotated,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
        if (state.git.logLines.isNotEmpty()) {
            item {
                Surface(color = QuickCodeColors.SurfaceCard, shape = QuickCodeCardDefaults.CompactShape, border = QuickCodeCardDefaults.Border) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
