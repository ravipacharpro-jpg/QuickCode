package dev.quickcode.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AttachmentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HubScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
    onPickPhoto: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onRequestPermissions: () -> Unit = {},
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    var promptText by remember { mutableStateOf("") }
    var oauthCodeInput by remember { mutableStateOf("") }
    var showControlSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var prevImeVisible by remember { mutableStateOf(false) }
    var prevListHeightPx by remember { mutableIntStateOf(0) }
    var forceScrollTick by remember { mutableIntStateOf(0) }

    val hub = state.agyHub
    val agyCat = state.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }
    val selectedCat = state.catalog.firstOrNull { it.kind == state.selectedAgent }
    val openCodeInstalled = state.catalog.firstOrNull { it.kind == AgentKind.OPENCODE }?.installed == true
    val agyInstalled = hub.installed || agyCat?.installed == true
    val runtimeReady = state.runtime.phase == BootstrapPhase.READY
    val inCall = state.voicePhase != VoicePhase.IDLE
    val hasPendingAuth = runtimeReady && agyInstalled && !hub.loggedIn &&
        (hub.loginState == "pending" || hub.loginUrl.isNotBlank() || hub.clipboardRedirectHint.isNotBlank() || hub.loginBusy || hub.loginError.isNotBlank())

    fun handleChatTarget(rawTarget: String) {
        val target = rawTarget.trim()
        val relPath = resolveWorkspaceRelPath(target)
        when {
            relPath != null -> {
                dispatch(QuickCodeIntent.OpenWorkspaceFile(relPath))
                dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.STUDIO))
            }
            target.startsWith("http://") || target.startsWith("https://") -> {
                runCatching { uriHandler.openUri(target) }
                    .onFailure { dispatch(QuickCodeIntent.ShowUserNotice("Could not open link")) }
            }
            target.startsWith("file://") || target.startsWith("/") -> {
                val displayPath = target.removePrefix("file://")
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("File Path", displayPath))
                dispatch(QuickCodeIntent.ShowUserNotice("Copied path: $displayPath"))
            }
        }
    }

    LaunchedEffect(state.userNotice) {
        if (state.userNotice.isNotBlank()) {
            kotlinx.coroutines.delay(2600)
            dispatch(QuickCodeIntent.ClearUserNotice)
        }
    }

    val lastMsg = state.chatMessages.lastOrNull()
    val imeVisible = imeBottomPx > 0
    LaunchedEffect(
        state.chatMessages.size,
        state.activeThreadId,
        lastMsg?.id,
        lastMsg?.text?.length ?: 0,
        lastMsg?.status,
        imeVisible,
        forceScrollTick,
    ) {
        val count = state.chatMessages.size
        val imeJustOpened = imeVisible && !prevImeVisible
        prevImeVisible = imeVisible
        if (count > 0) {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = lastVisible >= count - 3 || count <= 3 || imeJustOpened || forceScrollTick > 0
            if (nearBottom) {
                runCatching { listState.scrollToItem(count - 1, 100_000) }
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        dispatch(QuickCodeIntent.ShowUserNotice("Copied to clipboard"))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = state.userNotice.isNotBlank()) {
            Surface(
                color = QuickCodeColors.SurfaceElevated,
                border = BorderStroke(0.75.dp, QuickCodeColors.Cyan.copy(alpha = 0.45f)),
                shape = QuickCodeCardDefaults.CompactShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp),
            ) {
                Text(
                    text = state.userNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Cyan,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        // Active Voice Call Card (shown ONLY during active call)
        AnimatedVisibility(visible = inCall) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = BorderStroke(0.75.dp, QuickCodeColors.Accent.copy(alpha = 0.55f)),
                shape = QuickCodeCardDefaults.Shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceOrb(phase = state.voicePhase, enabled = true, onClick = { dispatch(QuickCodeIntent.ToggleVoiceCall) })
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(state.voicePhase.name, style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Accent)
                            if (state.voiceStatusText.isNotBlank() && !state.voiceStatusText.equals(state.voicePhase.name, ignoreCase = true)) {
                                Text(state.voiceStatusText, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted, maxLines = 2)
                            }
                        }
                        IconButton(modifier = Modifier.size(36.dp), onClick = { dispatch(QuickCodeIntent.BargeInVoice) }) {
                            Icon(Icons.Rounded.PanTool, contentDescription = "Barge-in", tint = QuickCodeColors.Cyan)
                        }
                        IconButton(modifier = Modifier.size(36.dp), onClick = { dispatch(QuickCodeIntent.ToggleVoiceMute) }) {
                            Icon(
                                imageVector = if (state.voiceMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = "Mute",
                                tint = if (state.voiceMuted) QuickCodeColors.Coral else QuickCodeColors.InkPrimary,
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioOutputRoute.entries.forEach { route ->
                            FilterChip(
                                selected = state.audioRoute == route,
                                onClick = { dispatch(QuickCodeIntent.SelectAudioRoute(route)) },
                                label = { Text(route.label, maxLines = 1) },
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

        // Compact Hand-Over Card ONLY when Google Sign-In is actively pending
        AnimatedVisibility(visible = hasPendingAuth) {
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = BorderStroke(0.75.dp, QuickCodeColors.Amber.copy(alpha = 0.5f)),
                shape = QuickCodeCardDefaults.Shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(QuickCodeSpace.CardPad),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = QuickCodeColors.Amber, modifier = Modifier.size(16.dp))
                        Text("Complete Google Sign-In", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.Amber)
                    }
                    if (hub.loginBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = QuickCodeColors.Accent)
                    }
                    if (hub.clipboardRedirectHint.isNotBlank()) {
                        Button(
                            modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            onClick = { dispatch(QuickCodeIntent.PasteClipboardLogin) },
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Paste Detected Redirect & Finish", maxLines = 1)
                        }
                    }
                    OutlinedTextField(
                        value = oauthCodeInput,
                        onValueChange = { oauthCodeInput = it },
                        label = { Text("Redirect URL or code") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            enabled = oauthCodeInput.isNotBlank() && !hub.loginBusy,
                            onClick = {
                                dispatch(QuickCodeIntent.SubmitGoogleAuthInput(oauthCodeInput))
                                oauthCodeInput = ""
                            },
                        ) { Text("Finish", maxLines = 1) }
                        OutlinedButton(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            onClick = { dispatch(QuickCodeIntent.ReopenGoogleLoginUrl) },
                        ) { Text("Chrome", maxLines = 1) }
                    }
                    if (hub.loginError.isNotBlank()) {
                        Text(hub.loginError, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                    }
                }
            }
        }

        // Compact single readiness nudge if selected agent isn't installed or Mic missing for Live Voice
        if (runtimeReady && !state.micGranted && agyInstalled) {
            Surface(
                color = QuickCodeColors.SurfaceElevated,
                border = QuickCodeCardDefaults.Border,
                shape = QuickCodeCardDefaults.CompactShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp)
                    .clickable(onClick = onRequestPermissions),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Microphone access needed for Live Voice", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
                    Text("Allow", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.Accent)
                }
            }
        }

        // 2. Generous Apple Chat Canvas
        if (state.chatMessages.isEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "How can I help?",
                            style = MaterialTheme.typography.titleLarge,
                            color = QuickCodeColors.InkPrimary,
                        )
                        Text(
                            text = "Tap an agent to activate or pick a quick prompt",
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.InkMuted,
                        )
                    }
                }
                item {
                    val starterAgents = AgentKind.entries.filter { k ->
                        state.catalog.firstOrNull { it.kind == k }?.installed == true
                    }.ifEmpty { listOf(AgentKind.OPENCODE, AgentKind.ANTIGRAVITY) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        starterAgents.take(2).forEach { agent ->
                            val isSelected = state.selectedAgent == agent
                            val sub = when (agent) {
                                AgentKind.OPENCODE -> "${state.openCode.mode.replaceFirstChar { it.uppercase() }} · ${shortModelName(state.openCode.activeModel)}"
                                AgentKind.ANTIGRAVITY -> if (hub.loggedIn) "Signed in · Voice" else "Sign in for Voice"
                                else -> "CLI Ready"
                            }
                            Surface(
                                color = if (isSelected) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceCard,
                                border = BorderStroke(
                                    if (isSelected) 1.dp else 0.75.dp,
                                    if (isSelected) QuickCodeColors.Accent else QuickCodeColors.SurfaceBorder,
                                ),
                                shape = QuickCodeCardDefaults.Shape,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = if (agent == AgentKind.ANTIGRAVITY) "Antigravity" else agent.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isSelected) QuickCodeColors.Accent else QuickCodeColors.InkPrimary,
                                            maxLines = 1,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelected) QuickCodeColors.Cyan else QuickCodeColors.SurfaceBorder),
                                        )
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                items(
                    listOf(
                        "Inspect workspace & check git status",
                        "Run project tests and fix any errors",
                        "List installed CLI tools & check phone screen",
                    ),
                ) { suggestion ->
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = runtimeReady) {
                                dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(suggestion))
                            },
                    ) {
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = state.chatTextSize.sp.sp,
                                lineHeight = state.chatTextSize.lineHeightSp.sp,
                            ),
                            color = QuickCodeColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { sz ->
                        val count = state.chatMessages.size
                        if (prevListHeightPx > 0 && sz.height < prevListHeightPx && count > 0) {
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            if (lastVisible >= count - 3 || count <= 3) {
                                listScope.launch {
                                    runCatching { listState.scrollToItem(count - 1, 100_000) }
                                }
                            }
                        }
                        prevListHeightPx = sz.height
                    },
                contentPadding = PaddingValues(horizontal = QuickCodeSpace.ScreenH, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(state.chatMessages, key = { it.id }) { msg ->
                    ChatBubbleItem(
                        message = msg,
                        textSize = state.chatTextSize,
                        showOpenCodeRecovery = openCodeInstalled && (
                            msg.error.contains("opencode", ignoreCase = true) ||
                                (msg.error.contains("authentication", ignoreCase = true) && !msg.error.contains("agy", ignoreCase = true) && !msg.error.contains("google", ignoreCase = true))
                            ),
                        showGoogleLoginRecovery = msg.error.contains("agy login", ignoreCase = true) ||
                            msg.error.contains("google", ignoreCase = true) ||
                            (msg.error.contains("authentication", ignoreCase = true) && state.selectedAgent == AgentKind.ANTIGRAVITY),
                        onGoogleLogin = { dispatch(QuickCodeIntent.StartGoogleLogin) },
                        onSwitchOpenCode = { dispatch(QuickCodeIntent.SelectAgent(AgentKind.OPENCODE)) },
                        onFixError = { errTxt ->
                            dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt("Fix this error cleanly and verify:\n$errTxt"))
                        },
                        onCopy = { copyToClipboard("QuickCode", listOf(msg.text, msg.error).filter { it.isNotBlank() }.joinToString("\n")) },
                        onCopyCode = { snippet -> copyToClipboard("QuickCode Snippet", snippet) },
                        onOpenTarget = ::handleChatTarget,
                        onStop = { msg.linkedTaskId?.let { dispatch(QuickCodeIntent.StopTask(it)) } },
                        onRetry = { dispatch(QuickCodeIntent.RetryChatMessage(msg.id)) },
                        onDelete = { dispatch(QuickCodeIntent.DeleteChatMessage(msg.id)) },
                    )
                }
            }
        }

        // @ Workspace File Popup
        val atToken = promptText.substringAfterLast('@', "")
        val showAtPopup = '@' in promptText && !promptText.endsWith(' ') && state.files.isNotEmpty()
        if (showAtPopup) {
            val matchedFiles = state.files
                .filter { !it.isDirectory && (atToken.isBlank() || it.name.contains(atToken, ignoreCase = true)) }
                .take(4)
            if (matchedFiles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matchedFiles.forEach { entry ->
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable {
                                val prefix = promptText.substringBeforeLast('@')
                                promptText = "$prefix@${entry.relativePath} "
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = QuickCodeColors.Accent, modifier = Modifier.size(13.dp))
                                Text(entry.name, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkPrimary)
                            }
                        }
                    }
                }
            }
        }

        // / Slash Quick Commands Popup
        if (promptText.startsWith("/") && promptText.length <= 16) {
            val commands = listOf(
                "/test" to "Run the project test suite in /root/workspace and summarize results.",
                "/git" to "Inspect git status and uncommitted diff in /root/workspace.",
                "/fix" to "Check recent errors in /root/workspace and fix them.",
                "/explain" to "Explain the architecture of the current workspace concisely.",
            ).filter { it.first.startsWith(promptText.trim(), ignoreCase = true) }
            if (commands.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    commands.forEach { (cmd, expanded) ->
                        Surface(
                            color = QuickCodeColors.AccentDim,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable { promptText = expanded },
                        ) {
                            Text(
                                text = cmd,
                                style = MaterialTheme.typography.labelMedium,
                                color = QuickCodeColors.Accent,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3. Pending Attachments Strip (if any attached via + or Android Share Sheet)
        if (state.pendingAttachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(QuickCodeColors.Obsidian)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.pendingAttachments.forEach { att ->
                    Surface(
                        color = QuickCodeColors.AccentDim,
                        border = BorderStroke(0.75.dp, QuickCodeColors.Accent.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = QuickCodeColors.Accent, modifier = Modifier.size(13.dp))
                            Text(att.label, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkPrimary, maxLines = 1)
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove attachment",
                                tint = QuickCodeColors.InkMuted,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { dispatch(QuickCodeIntent.RemoveAttachment(att.id)) },
                            )
                        }
                    }
                }
            }
        }

        // Install Agent inline bar if user currently has an uninstalled agent chosen
        if (runtimeReady && selectedCat?.installed == false && !selectedCat.installing) {
            Surface(
                color = QuickCodeColors.SurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { dispatch(QuickCodeIntent.InstallAgent(state.selectedAgent)) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${state.selectedAgent.title} not installed",
                        style = MaterialTheme.typography.bodySmall,
                        color = QuickCodeColors.Amber,
                    )
                    Text(
                        text = "Install",
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.Accent,
                    )
                }
            }
        }

        // 4. AntiGem Two-Tier Floating Composer (Mode Strip + Input + [+ | Agent·Model | Voice | Send])
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(QuickCodeColors.Void)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Sleek Mode + Model Effort + Scrollable Active-Agent Models Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.selectedAgent == AgentKind.OPENCODE) {
                    val isPlan = state.openCode.mode == "plan"
                    Surface(
                        color = if (isPlan) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceCard,
                        border = BorderStroke(0.75.dp, if (isPlan) QuickCodeColors.Accent else QuickCodeColors.SurfaceBorder),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable {
                            val next = if (isPlan) "build" else "plan"
                            dispatch(QuickCodeIntent.ConfigureOpenCode(model = state.openCode.activeModel, mode = next))
                        },
                    ) {
                        Text(
                            text = if (isPlan) "Plan" else "Build",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPlan) QuickCodeColors.Accent else QuickCodeColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                } else if (state.selectedAgent == AgentKind.ANTIGRAVITY) {
                    val agyMode = state.agyConfig.mode
                    Surface(
                        color = QuickCodeColors.SurfaceCard,
                        border = QuickCodeCardDefaults.Border,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable {
                            val modes = state.agyConfig.availableModes.ifEmpty { listOf("auto", "accept-edits", "plan") }
                            val idx = modes.indexOf(agyMode)
                            val next = modes[(idx + 1) % modes.size]
                            dispatch(QuickCodeIntent.ConfigureAgy(state.agyConfig.model, next, state.agyConfig.voiceName, state.agyConfig.effort))
                        },
                    ) {
                        Text(
                            text = agyMode,
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                }

                // Active model efficiency / reasoning effort toggle (Low / Med / High)
                if (state.selectedAgent == AgentKind.OPENCODE || state.selectedAgent == AgentKind.ANTIGRAVITY) {
                    val curEffort = if (state.selectedAgent == AgentKind.OPENCODE) state.openCode.effort else state.agyConfig.effort
                    val effortLabel = when (curEffort) {
                        "low" -> "Low"
                        "high" -> "High"
                        else -> "Med"
                    }
                    val nextEffort = when (curEffort) {
                        "low" -> "medium"
                        "medium" -> "high"
                        else -> "low"
                    }
                    Surface(
                        color = if (curEffort == "high") QuickCodeColors.Violet.copy(alpha = 0.16f) else QuickCodeColors.SurfaceCard,
                        border = BorderStroke(0.75.dp, if (curEffort == "high") QuickCodeColors.Violet else QuickCodeColors.SurfaceBorder),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable {
                            if (state.selectedAgent == AgentKind.OPENCODE) {
                                dispatch(QuickCodeIntent.ConfigureOpenCode(model = state.openCode.activeModel, mode = state.openCode.mode, effort = nextEffort))
                            } else {
                                dispatch(QuickCodeIntent.ConfigureAgy(state.agyConfig.model, state.agyConfig.mode, state.agyConfig.voiceName, nextEffort))
                            }
                        },
                    ) {
                        Text(
                            text = "Effort · $effortLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (curEffort == "high") QuickCodeColors.Violet else QuickCodeColors.InkMuted,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                // Horizontally scrollable models for whichever agent is currently active
                if (state.selectedAgent == AgentKind.OPENCODE) {
                    state.openCode.models.take(10).forEach { m ->
                        val active = state.openCode.activeModel == m
                        Surface(
                            color = if (active) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceCard,
                            border = BorderStroke(0.75.dp, if (active) QuickCodeColors.Accent else QuickCodeColors.SurfaceBorder),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable {
                                dispatch(QuickCodeIntent.ConfigureOpenCode(model = m, mode = state.openCode.mode))
                            },
                        ) {
                            Text(
                                text = shortModelName(m),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                } else if (state.selectedAgent == AgentKind.ANTIGRAVITY) {
                    state.agyConfig.availableModels.forEach { m ->
                        val active = state.agyConfig.model == m
                        Surface(
                            color = if (active) QuickCodeColors.AccentDim else QuickCodeColors.SurfaceCard,
                            border = BorderStroke(0.75.dp, if (active) QuickCodeColors.Accent else QuickCodeColors.SurfaceBorder),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable {
                                dispatch(QuickCodeIntent.ConfigureAgy(m, state.agyConfig.mode, state.agyConfig.voiceName, state.agyConfig.effort))
                            },
                        ) {
                            Text(
                                text = m.ifBlank { "Auto" },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) QuickCodeColors.Accent else QuickCodeColors.InkMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = QuickCodeCardDefaults.Border,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clipToBounds(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val composerStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = state.chatTextSize.sp.sp,
                            lineHeight = state.chatTextSize.lineHeightSp.sp,
                        )
                        if (promptText.isEmpty()) {
                            Text(
                                text = "Reply to ${state.selectedAgent.title}, @file, or /cmd…",
                                style = composerStyle,
                                color = QuickCodeColors.InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = promptText,
                            onValueChange = { promptText = it },
                            textStyle = composerStyle.copy(color = QuickCodeColors.InkPrimary),
                            cursorBrush = SolidColor(QuickCodeColors.Accent),
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(32.dp)
                                .clickable(enabled = runtimeReady) { showAttachSheet = true },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Attach",
                                    tint = QuickCodeColors.InkPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        Surface(
                            color = QuickCodeColors.SurfaceElevated,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .clickable { showControlSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = if (state.selectedAgent == AgentKind.OPENCODE) {
                                        "OpenCode · ${shortModelName(state.openCode.activeModel)}"
                                    } else {
                                        state.selectedAgent.title
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = QuickCodeColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 170.dp),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Switch Model",
                                    tint = QuickCodeColors.InkMuted,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        if (runtimeReady && agyInstalled) {
                            Surface(
                                color = if (inCall) QuickCodeColors.Coral else QuickCodeColors.SurfaceElevated,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clickable {
                                        if (hub.loggedIn) dispatch(QuickCodeIntent.ToggleVoiceCall)
                                        else showControlSheet = true
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (inCall) Icons.Rounded.CallEnd else Icons.Rounded.Mic,
                                        contentDescription = "Live Voice",
                                        tint = if (inCall) QuickCodeColors.Void else QuickCodeColors.Accent,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }

                        val runningTaskId = state.tasks.firstOrNull { it.status == "running" }?.id
                        val canSend = (promptText.isNotBlank() || state.pendingAttachments.isNotEmpty()) && runtimeReady
                        if (!canSend && runningTaskId != null) {
                            Surface(
                                color = QuickCodeColors.Coral.copy(alpha = 0.2f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clickable { dispatch(QuickCodeIntent.StopTask(runningTaskId)) },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = QuickCodeColors.Coral, modifier = Modifier.size(17.dp))
                                }
                            }
                        } else {
                            Surface(
                                color = if (canSend) QuickCodeColors.Accent else QuickCodeColors.SurfaceElevated,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clickable(enabled = canSend) {
                                        dispatch(QuickCodeIntent.SendVoiceOrAgentPrompt(promptText))
                                        promptText = ""
                                        forceScrollTick++
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowUpward,
                                        contentDescription = "Send",
                                        tint = if (canSend) QuickCodeColors.Void else QuickCodeColors.InkMuted,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Attach Photos (Gallery 1-click) & Files Sheet
    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Attach to Chat", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = QuickCodeColors.AccentDim,
                        border = BorderStroke(0.75.dp, QuickCodeColors.Accent.copy(alpha = 0.45f)),
                        shape = QuickCodeCardDefaults.Shape,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                showAttachSheet = false
                                onPickPhoto()
                            },
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = QuickCodeColors.Accent, modifier = Modifier.size(22.dp))
                            Text("Photos", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkPrimary)
                            Text("Pick from gallery", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                        }
                    }

                    Surface(
                        color = QuickCodeColors.Obsidian,
                        border = QuickCodeCardDefaults.Border,
                        shape = QuickCodeCardDefaults.Shape,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                showAttachSheet = false
                                onPickFile()
                            },
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = QuickCodeColors.Cyan, modifier = Modifier.size(22.dp))
                            Text("Files", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkPrimary)
                            Text("Docs & code files", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                        }
                    }
                }

                val workspaceFiles = state.files.filterNot { it.isDirectory }.take(6)
                if (workspaceFiles.isNotEmpty()) {
                    Text("Workspace Files", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                    workspaceFiles.forEach { entry ->
                        Surface(
                            color = QuickCodeColors.Obsidian,
                            border = QuickCodeCardDefaults.Border,
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    dispatch(
                                        QuickCodeIntent.AddAttachment(
                                            label = entry.name,
                                            contentOrUri = "Workspace file path: /root/workspace/${entry.relativePath}",
                                            kind = AttachmentKind.FILE,
                                        ),
                                    )
                                    showAttachSheet = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = QuickCodeColors.Cyan, modifier = Modifier.size(16.dp))
                                Text(entry.relativePath, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkPrimary)
                            }
                        }
                    }
                }
            }
        }
    }

    // 5. Unified Assistant, Text Size & Voice Settings Bottom Sheet
    if (showControlSheet) {
        var showCustomKeyEditor by remember { mutableStateOf(false) }
        var ocProvider by remember(state.openCode.customProvider) { mutableStateOf(state.openCode.customProvider.ifBlank { "openrouter" }) }
        var ocModelInput by remember(state.openCode.activeModel) { mutableStateOf(state.openCode.activeModel) }
        var ocBaseUrl by remember(state.openCode.customBaseUrl) { mutableStateOf(state.openCode.customBaseUrl) }
        var ocApiKey by remember { mutableStateOf("") }

        ModalBottomSheet(
            onDismissRequest = { showControlSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Assistant & Voice", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)

                // Installed Agents Only
                val installedAgents = AgentKind.entries.filter { k ->
                    state.catalog.firstOrNull { it.kind == k }?.installed == true
                }.ifEmpty { listOf(state.selectedAgent) }

                Text("Installed Agents", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    installedAgents.forEach { agent ->
                        FilterChip(
                            selected = state.selectedAgent == agent,
                            onClick = { dispatch(QuickCodeIntent.SelectAgent(agent)) },
                            label = { Text("● ${agent.title}", maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = QuickCodeColors.AccentDim,
                                selectedLabelColor = QuickCodeColors.Accent,
                            ),
                        )
                    }
                }

                if (state.selectedAgent == AgentKind.OPENCODE && openCodeInstalled) {
                    Text("Models", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.openCode.models.take(8).forEach { m ->
                            FilterChip(
                                selected = state.openCode.activeModel == m,
                                onClick = { dispatch(QuickCodeIntent.ConfigureOpenCode(model = m, mode = state.openCode.mode)) },
                                label = { Text(m.removePrefix("opencode/"), maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }

                    Surface(
                        color = QuickCodeColors.Obsidian,
                        border = QuickCodeCardDefaults.Border,
                        shape = QuickCodeCardDefaults.CompactShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showCustomKeyEditor = !showCustomKeyEditor },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (state.openCode.hasCustomKey) {
                                    "Custom Key · ${state.openCode.customProvider} (${state.openCode.apiKeyHint})"
                                } else {
                                    "Custom API Key (Optional)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.openCode.hasCustomKey) QuickCodeColors.Cyan else QuickCodeColors.InkPrimary,
                            )
                            Text(if (showCustomKeyEditor) "Hide" else "Configure", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Accent)
                        }
                    }

                    if (showCustomKeyEditor) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("openrouter", "openai", "anthropic", "google", "deepseek", "custom").forEach { prov ->
                                FilterChip(
                                    selected = ocProvider == prov,
                                    onClick = { ocProvider = prov },
                                    label = { Text(prov, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = QuickCodeColors.AccentDim,
                                        selectedLabelColor = QuickCodeColors.Accent,
                                    ),
                                )
                            }
                        }
                        if (ocProvider == "custom") {
                            OutlinedTextField(
                                value = ocBaseUrl,
                                onValueChange = { ocBaseUrl = it },
                                label = { Text("OpenAI-compatible Base URL") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                        }
                        OutlinedTextField(
                            value = ocModelInput,
                            onValueChange = { ocModelInput = it },
                            label = { Text("Model ID (e.g. openai/gpt-4o, anthropic/claude-sonnet-4)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = ocApiKey,
                            onValueChange = { ocApiKey = it },
                            label = { Text("API Key (${state.openCode.apiKeyHint.ifBlank { "paste key" }})") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                enabled = ocApiKey.isNotBlank() || ocModelInput.isNotBlank(),
                                onClick = {
                                    dispatch(
                                        QuickCodeIntent.ConfigureOpenCode(
                                            model = ocModelInput.ifBlank { state.openCode.activeModel },
                                            mode = state.openCode.mode,
                                            customProvider = ocProvider,
                                            customBaseUrl = ocBaseUrl,
                                            customApiKey = ocApiKey,
                                        ),
                                    )
                                    ocApiKey = ""
                                    showCustomKeyEditor = false
                                },
                            ) { Text("Save") }
                            if (state.openCode.hasCustomKey) {
                                OutlinedButton(
                                    modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                    onClick = {
                                        dispatch(QuickCodeIntent.ConfigureOpenCode(model = state.openCode.activeModel, clearCustomKey = true))
                                        showCustomKeyEditor = false
                                    },
                                ) { Text("Clear") }
                            }
                        }
                    }
                }

                if (state.selectedAgent == AgentKind.ANTIGRAVITY && agyInstalled) {
                    Text("Antigravity Mode & Model", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.agyConfig.availableModes.forEach { m ->
                            FilterChip(
                                selected = state.agyConfig.mode == m,
                                onClick = { dispatch(QuickCodeIntent.ConfigureAgy(state.agyConfig.model, m, state.agyConfig.voiceName)) },
                                label = { Text(m, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.agyConfig.availableModels.forEach { m ->
                            FilterChip(
                                selected = state.agyConfig.model == m,
                                onClick = { dispatch(QuickCodeIntent.ConfigureAgy(m, state.agyConfig.mode, state.agyConfig.voiceName)) },
                                label = { Text(m.ifBlank { "Auto Model" }, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                    Text("Voice Preset", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.agyConfig.availableVoices.forEach { v ->
                            FilterChip(
                                selected = state.agyConfig.voiceName == v,
                                onClick = { dispatch(QuickCodeIntent.ConfigureAgy(state.agyConfig.model, state.agyConfig.mode, v)) },
                                label = { Text(v, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = QuickCodeColors.AccentDim,
                                    selectedLabelColor = QuickCodeColors.Accent,
                                ),
                            )
                        }
                    }
                }

                HorizontalDivider(color = QuickCodeColors.SurfaceBorder.copy(alpha = 0.7f), thickness = 0.5.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Gemini Live Voice", style = MaterialTheme.typography.titleSmall, color = QuickCodeColors.InkPrimary)
                        Text(
                            text = when {
                                !agyInstalled -> "Install agy CLI in Agents"
                                !hub.loggedIn -> "Sign in with Google for Voice.proto"
                                hub.voiceReady -> "Ready (${hub.email.ifBlank { "Google OAuth" }})"
                                else -> "Signed in · Ready to connect"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = QuickCodeColors.Cyan,
                        )
                    }
                    if (agyInstalled && !hub.loggedIn) {
                        Button(
                            modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            onClick = {
                                dispatch(QuickCodeIntent.StartGoogleLogin)
                                showControlSheet = false
                            },
                        ) { Text("Sign In", maxLines = 1) }
                    } else if (agyInstalled && hub.loggedIn) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                onClick = {
                                    dispatch(QuickCodeIntent.ToggleVoiceCall)
                                    showControlSheet = false
                                },
                            ) { Text(if (inCall) "End" else "Call", maxLines = 1) }
                            OutlinedButton(
                                modifier = Modifier.height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                onClick = { dispatch(QuickCodeIntent.LogoutGoogle) },
                            ) { Text("Logout", maxLines = 1) }
                        }
                    }
                }

                if (agyInstalled && hub.loggedIn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Google Accounts", style = MaterialTheme.typography.labelMedium, color = QuickCodeColors.InkMuted)
                        Text(
                            text = "+ Add Account",
                            style = MaterialTheme.typography.labelSmall,
                            color = QuickCodeColors.Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    dispatch(QuickCodeIntent.StartGoogleLogin)
                                    showControlSheet = false
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    if (hub.accounts.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            hub.accounts.forEach { acc ->
                                FilterChip(
                                    selected = acc.active,
                                    onClick = {
                                        if (!acc.active) dispatch(QuickCodeIntent.SwitchAgyAccount(acc.email))
                                    },
                                    label = {
                                        Text(
                                            text = if (acc.active) "✓ ${acc.email}" else acc.email,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = QuickCodeColors.AccentDim,
                                        selectedLabelColor = QuickCodeColors.Accent,
                                    ),
                                )
                            }
                        }
                    }
                }

                if (state.chatMessages.isNotEmpty()) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth().height(QuickCodeSpace.ControlH),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        onClick = {
                            dispatch(QuickCodeIntent.ClearChat)
                            showControlSheet = false
                        },
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Clear Conversation", maxLines = 1)
                    }
                }
            }
        }
    }

    // 6. Old Chats History & New Chat Sheet
    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Conversations", style = MaterialTheme.typography.titleMedium, color = QuickCodeColors.InkPrimary)
                    Button(
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        onClick = {
                            dispatch(QuickCodeIntent.NewChat())
                            showHistorySheet = false
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Chat", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }

                if (state.chatThreads.isEmpty()) {
                    Text("No saved conversations yet.", style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.InkMuted)
                } else {
                    state.chatThreads.forEach { thread ->
                        val active = thread.id == state.activeThreadId
                        Surface(
                            color = if (active) QuickCodeColors.AccentDim else QuickCodeColors.Obsidian,
                            border = BorderStroke(0.75.dp, if (active) QuickCodeColors.Accent else QuickCodeColors.SurfaceBorder),
                            shape = QuickCodeCardDefaults.CompactShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    dispatch(QuickCodeIntent.SelectChatThread(thread.id))
                                    showHistorySheet = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = thread.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = QuickCodeColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${thread.agent.title} · ${thread.messages.size} msgs" + if (thread.updatedAt.isNotBlank()) " · ${thread.updatedAt}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkMuted,
                                        maxLines = 1,
                                    )
                                }
                                if (state.chatThreads.size > 1 || thread.messages.isNotEmpty()) {
                                    IconButton(
                                        modifier = Modifier.size(30.dp),
                                        onClick = { dispatch(QuickCodeIntent.DeleteChatThread(thread.id)) },
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete thread", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessageUi,
    textSize: ChatTextSize,
    showOpenCodeRecovery: Boolean,
    showGoogleLoginRecovery: Boolean,
    onGoogleLogin: () -> Unit,
    onSwitchOpenCode: () -> Unit,
    onFixError: (String) -> Unit,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onOpenTarget: (String) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val isUser = message.role == ChatRole.USER

    // AntiGem-style live step/progress pill while task runs (shows live streamed line when available!)
    if (!isUser && message.status == "running" && message.error.isBlank()) {
        val pulse = rememberInfiniteTransition(label = "work")
        val dotAlpha by pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "dotAlpha",
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(QuickCodeColors.Cyan.copy(alpha = dotAlpha)),
                    )
                    Text(
                        text = "${message.senderLabel} · Working",
                        style = MaterialTheme.typography.labelMedium,
                        color = QuickCodeColors.InkMuted,
                    )
                }
                if (message.linkedTaskId != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(QuickCodeColors.Coral.copy(alpha = 0.14f))
                            .clickable(onClick = onStop)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text("Stop", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Coral)
                    }
                }
            }
            if (message.text.isNotBlank()) {
                Surface(
                    color = QuickCodeColors.SurfaceCard,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = message.text.takeLast(900),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = QuickCodeColors.InkMuted,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
        return
    }

    if (isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                color = QuickCodeColors.SurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.widthIn(min = 56.dp, max = 310.dp),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = textSize.sp.sp,
                        lineHeight = textSize.lineHeightSp.sp,
                    ),
                    color = QuickCodeColors.InkPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        return
    }

    // AntiGem Editorial Assistant Stream (borderless, crisp spacing, inline action header)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                message.status == "failed" -> QuickCodeColors.Coral
                                message.senderLabel == "Automation" -> QuickCodeColors.Emerald
                                else -> QuickCodeColors.Accent
                            },
                        ),
                )
                Text(
                    text = message.senderLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = QuickCodeColors.InkMuted,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (message.status.isNotBlank() && message.status !in setOf("completed", "voice")) {
                    Text(
                        text = "· ${message.status.replaceFirstChar { it.uppercase() }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.status == "failed") QuickCodeColors.Coral else QuickCodeColors.Amber,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (message.status == "failed") {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Retry",
                        tint = QuickCodeColors.Accent,
                        modifier = Modifier.size(15.dp).clickable(onClick = onRetry),
                    )
                }
                if (message.text.isNotBlank() || message.error.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy message",
                        tint = QuickCodeColors.InkMuted.copy(alpha = 0.75f),
                        modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                    )
                }
            }
        }

        if (message.text.isNotBlank()) {
            FormattedChatText(
                raw = message.text,
                textSize = textSize,
                baseColor = QuickCodeColors.InkPrimary,
                onCopyCode = onCopyCode,
                onOpenTarget = onOpenTarget,
            )
        }

        if (message.error.isNotBlank()) {
            Surface(
                color = Color(0xFF28121B),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message.error, style = MaterialTheme.typography.bodySmall, color = QuickCodeColors.Coral)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            onClick = { onFixError(message.error) },
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Fix with AI", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        if (showGoogleLoginRecovery) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                onClick = onGoogleLogin,
                            ) { Text("Sign in Google", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        } else if (showOpenCodeRecovery) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                onClick = onSwitchOpenCode,
                            ) { Text("Use OpenCode", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormattedChatText(
    raw: String,
    textSize: ChatTextSize,
    baseColor: Color,
    onCopyCode: (String) -> Unit,
    onOpenTarget: (String) -> Unit,
) {
    val segments = remember(raw) {
        val out = mutableListOf<Triple<Boolean, String, String>>()
        val parts = raw.split("```")
        parts.forEachIndexed { idx, chunk ->
            if (idx % 2 == 1) {
                val trimmed = chunk.trimStart('\r', '\n')
                val firstNl = trimmed.indexOf('\n')
                val lang = if (firstNl in 1..18 && trimmed.substring(0, firstNl).all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                    trimmed.substring(0, firstNl)
                } else {
                    "code"
                }
                val codeBody = if (lang != "code" && firstNl > 0) {
                    trimmed.substring(firstNl + 1).trimEnd()
                } else {
                    trimmed.trimEnd()
                }
                if (codeBody.isNotEmpty()) out += Triple(true, lang, codeBody)
            } else {
                val clean = chunk.trim()
                if (clean.isNotEmpty()) out += Triple(false, "", clean)
            }
        }
        out
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { (isCode, lang, chunk) ->
            if (isCode) {
                Surface(
                    color = QuickCodeColors.Obsidian,
                    border = QuickCodeCardDefaults.Border,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(QuickCodeColors.SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(lang, style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.InkMuted)
                            Row(
                                modifier = Modifier.clickable { onCopyCode(chunk) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code", tint = QuickCodeColors.InkMuted, modifier = Modifier.size(13.dp))
                                Text("Copy", style = MaterialTheme.typography.labelSmall, color = QuickCodeColors.Accent)
                            }
                        }
                        if (lang == "diff") {
                            val diffAnnotated = remember(chunk) {
                                buildAnnotatedString {
                                    chunk.lines().forEachIndexed { idx, ln ->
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
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (textSize.sp - 1f).coerceAtLeast(11f).sp,
                                    lineHeight = (textSize.lineHeightSp - 1.5f).coerceAtLeast(15f).sp,
                                ),
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
                            )
                        } else {
                            Text(
                                text = chunk,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (textSize.sp - 1f).coerceAtLeast(11f).sp,
                                    lineHeight = (textSize.lineHeightSp - 1.5f).coerceAtLeast(15f).sp,
                                ),
                                color = QuickCodeColors.Cyan,
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
                            )
                        }
                    }
                }
            } else {
                val parsed = remember(chunk) { parseRichMarkdownBlock(chunk) }
                val annotated = remember(parsed) {
                    buildAnnotatedString {
                        parsed.spans.forEach { span ->
                            when (span.kind) {
                                MarkdownSpanKind.PLAIN -> append(span.text)
                                MarkdownSpanKind.BOLD -> withStyle(
                                    SpanStyle(fontWeight = FontWeight.SemiBold, color = QuickCodeColors.InkPrimary),
                                ) { append(span.text) }
                                MarkdownSpanKind.ITALIC -> withStyle(
                                    SpanStyle(fontStyle = FontStyle.Italic, color = QuickCodeColors.InkPrimary),
                                ) { append(span.text) }
                                MarkdownSpanKind.CODE -> withStyle(
                                    SpanStyle(
                                        fontFamily = FontFamily.Monospace,
                                        color = QuickCodeColors.Cyan,
                                        background = QuickCodeColors.SurfaceElevated,
                                    ),
                                ) { append(" ${span.text} ") }
                                MarkdownSpanKind.FILE_LINK -> {
                                    val style = SpanStyle(
                                        color = QuickCodeColors.Cyan,
                                        fontWeight = FontWeight.Medium,
                                        background = QuickCodeColors.SurfaceElevated,
                                        textDecoration = TextDecoration.Underline,
                                    )
                                    withLink(
                                        LinkAnnotation.Clickable(
                                            tag = span.target,
                                            styles = TextLinkStyles(style = style),
                                        ) { onOpenTarget(span.target) },
                                    ) { append(" ${span.text} ") }
                                }
                                MarkdownSpanKind.WEB_LINK -> {
                                    val style = SpanStyle(
                                        color = QuickCodeColors.Accent,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = TextDecoration.Underline,
                                    )
                                    withLink(
                                        LinkAnnotation.Clickable(
                                            tag = span.target,
                                            styles = TextLinkStyles(style = style),
                                        ) { onOpenTarget(span.target) },
                                    ) { append(span.text) }
                                }
                            }
                        }
                    }
                }
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = textSize.sp.sp,
                        lineHeight = textSize.lineHeightSp.sp,
                    ),
                    color = baseColor,
                )
                if (parsed.links.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        parsed.links.forEach { link ->
                            Surface(
                                color = QuickCodeColors.SurfaceElevated,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (link.isFile) QuickCodeColors.Cyan.copy(alpha = 0.45f) else QuickCodeColors.Accent.copy(alpha = 0.45f),
                                ),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.clickable { onOpenTarget(link.target) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = if (link.isFile) Icons.Rounded.Description else Icons.Rounded.OpenInBrowser,
                                        contentDescription = null,
                                        tint = if (link.isFile) QuickCodeColors.Cyan else QuickCodeColors.Accent,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = link.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QuickCodeColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 180.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal enum class MarkdownSpanKind { PLAIN, BOLD, ITALIC, CODE, FILE_LINK, WEB_LINK }

internal data class MarkdownSpan(
    val text: String,
    val kind: MarkdownSpanKind,
    val target: String = "",
)

internal data class ParsedLinkChip(
    val label: String,
    val target: String,
    val isFile: Boolean,
)

internal data class ParsedRichBlock(
    val spans: List<MarkdownSpan>,
    val links: List<ParsedLinkChip>,
)

internal fun resolveWorkspaceRelPath(rawTarget: String): String? {
    val clean = rawTarget.trim().removePrefix("file://").substringBefore("#").substringBefore("?")
    val wsMarker = "/root/workspace/"
    val androidWsMarker = "/files/runtime/workspace/"
    return when {
        clean.startsWith(wsMarker) -> clean.removePrefix(wsMarker).trimStart('/').takeIf { it.isNotEmpty() }
        clean.contains(androidWsMarker) -> clean.substringAfter(androidWsMarker).trimStart('/').takeIf { it.isNotEmpty() }
        else -> null
    }
}

private val mdTokenRegex = Regex(
    """\[([^\]\n]+)\]\(((?:file://|https?://|/root/)[^\s)]+)\)|`([^`\n]+)`|\*\*([^*\n]+)\*\*|(?<!\*)\*([^*\n]+)\*(?!\*)|(https?://[^\s<>)\]]+)""",
)

internal fun parseRichMarkdownBlock(chunk: String): ParsedRichBlock {
    val normalized = chunk.lines()
        .filterNot { line ->
            val t = line.trim()
            t.startsWith("|") && t.all { it == '|' || it == '-' || it == ':' || it == ' ' }
        }
        .joinToString("\n") { line ->
            val trimmed = line.trimStart()
            val indent = line.take(line.length - trimmed.length)
            when {
                trimmed.startsWith("#### ") -> "**${trimmed.removePrefix("#### ").trim()}**"
                trimmed.startsWith("### ") -> "**${trimmed.removePrefix("### ").trim()}**"
                trimmed.startsWith("## ") -> "**${trimmed.removePrefix("## ").trim()}**"
                trimmed.startsWith("# ") -> "**${trimmed.removePrefix("# ").trim()}**"
                trimmed.startsWith("- ") -> "$indent• ${trimmed.removePrefix("- ")}"
                trimmed.startsWith("* ") -> "$indent• ${trimmed.removePrefix("* ")}"
                trimmed.startsWith("|") && trimmed.endsWith("|") ->
                    trimmed.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ·  ")
                else -> line
            }
        }

    val spans = mutableListOf<MarkdownSpan>()
    val links = mutableListOf<ParsedLinkChip>()
    val seenTargets = HashSet<String>()
    var cursor = 0

    for (m in mdTokenRegex.findAll(normalized)) {
        if (m.range.first > cursor) {
            spans += MarkdownSpan(normalized.substring(cursor, m.range.first), MarkdownSpanKind.PLAIN)
        }
        val linkLabel = m.groupValues[1]
        val linkTarget = m.groupValues[2]
        val codeText = m.groupValues[3]
        val boldText = m.groupValues[4]
        val italicText = m.groupValues[5]
        val bareUrl = m.groupValues[6]

        when {
            linkLabel.isNotEmpty() && linkTarget.isNotEmpty() -> {
                val isFile = linkTarget.startsWith("file://") || linkTarget.startsWith("/")
                val cleanLabel = linkLabel.trim().trim('`')
                spans += MarkdownSpan(
                    text = cleanLabel,
                    kind = if (isFile) MarkdownSpanKind.FILE_LINK else MarkdownSpanKind.WEB_LINK,
                    target = linkTarget,
                )
                if (seenTargets.add(linkTarget)) {
                    links += ParsedLinkChip(label = cleanLabel, target = linkTarget, isFile = isFile)
                }
            }
            codeText.isNotEmpty() -> {
                spans += MarkdownSpan(codeText, MarkdownSpanKind.CODE)
            }
            boldText.isNotEmpty() -> {
                spans += MarkdownSpan(boldText, MarkdownSpanKind.BOLD)
            }
            italicText.isNotEmpty() -> {
                spans += MarkdownSpan(italicText, MarkdownSpanKind.ITALIC)
            }
            bareUrl.isNotEmpty() -> {
                val cleanedUrl = bareUrl.trimEnd('.', ',', ';', ':')
                spans += MarkdownSpan(cleanedUrl, MarkdownSpanKind.WEB_LINK, target = cleanedUrl)
                if (seenTargets.add(cleanedUrl)) {
                    val hostLabel = cleanedUrl.removePrefix("https://").removePrefix("http://").take(28)
                    links += ParsedLinkChip(label = hostLabel, target = cleanedUrl, isFile = false)
                }
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < normalized.length) {
        spans += MarkdownSpan(normalized.substring(cursor), MarkdownSpanKind.PLAIN)
    }
    return ParsedRichBlock(spans = spans, links = links)
}

internal fun shortModelName(raw: String): String {
    val clean = raw.removePrefix("opencode/").trim()
    return when {
        clean.startsWith("deepseek-v4.1") -> "DeepSeek 4.1"
        clean.startsWith("mimo-v2.6") -> "MiMo 2.6"
        clean.startsWith("nemotron-3.5") -> "Nemotron 3.5"
        clean.startsWith("big-pickle") -> "Big Pickle"
        else -> clean.removeSuffix("-free").let { if (it.length <= 16) it else it.take(15) + "…" }
    }
}

@Composable
private fun VoiceOrb(phase: VoicePhase, enabled: Boolean, onClick: () -> Unit) {
    val active = phase != VoicePhase.IDLE
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(950), RepeatMode.Reverse),
        label = "pulse",
    )
    val ringColor = when (phase) {
        VoicePhase.LISTENING, VoicePhase.SPEAKING -> QuickCodeColors.Accent
        VoicePhase.CONNECTING, VoicePhase.THINKING -> QuickCodeColors.Violet
        VoicePhase.INTERRUPTED -> QuickCodeColors.Coral
        VoicePhase.IDLE -> if (enabled) QuickCodeColors.Cyan else QuickCodeColors.SurfaceBorder
    }
    val orbBrush = when (phase) {
        VoicePhase.LISTENING, VoicePhase.SPEAKING -> Brush.radialGradient(
            listOf(QuickCodeColors.Accent, QuickCodeColors.Violet.copy(alpha = 0.45f), QuickCodeColors.Obsidian),
        )
        VoicePhase.CONNECTING, VoicePhase.THINKING -> Brush.radialGradient(listOf(QuickCodeColors.Violet, QuickCodeColors.SurfaceElevated))
        VoicePhase.INTERRUPTED -> Brush.radialGradient(listOf(QuickCodeColors.Coral, QuickCodeColors.SurfaceElevated))
        VoicePhase.IDLE -> Brush.radialGradient(listOf(Color(0xFF17223B), QuickCodeColors.Void))
    }

    Box(
        modifier = Modifier
            .size(52.dp)
            .scale(if (active) pulse else 1f)
            .clip(CircleShape)
            .border(1.5.dp, ringColor.copy(alpha = 0.7f), CircleShape)
            .background(orbBrush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (active) Icons.Rounded.Mic else Icons.Rounded.Call,
            contentDescription = phase.name,
            tint = if (enabled) QuickCodeColors.InkPrimary else QuickCodeColors.InkMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}
