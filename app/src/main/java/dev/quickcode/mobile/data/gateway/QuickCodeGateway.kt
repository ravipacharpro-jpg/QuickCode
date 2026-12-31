package dev.quickcode.mobile.data.gateway

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import dev.quickcode.mobile.data.browser.WebViewCdpEngine
import dev.quickcode.mobile.data.phone.HostMcpBridgeServer
import dev.quickcode.mobile.data.phone.InternalPhoneEngine
import dev.quickcode.mobile.data.phone.QuickCodeAccessibilityService
import dev.quickcode.mobile.data.phone.VirtualScreenManager
import dev.quickcode.mobile.data.runtime.AgentdEndpoint
import dev.quickcode.mobile.data.runtime.AgentdSupervisor
import dev.quickcode.mobile.data.runtime.BootstrapState
import dev.quickcode.mobile.data.runtime.QuickCodeSessionService
import dev.quickcode.mobile.data.runtime.RuntimeBootstrapInstaller
import dev.quickcode.mobile.data.studio.ProotPtyTerminal
import dev.quickcode.mobile.data.studio.WorkspaceStudioEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoiceEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoicePersona
import dev.quickcode.mobile.data.voice.VoiceCallCallbacks
import dev.quickcode.mobile.data.voice.VoiceContext
import dev.quickcode.mobile.domain.AgentCatalogItem
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AgyHubUiState
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChannelDeliveryUi
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.DelegatedTaskUi
import dev.quickcode.mobile.domain.McpToolUi
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.RuntimeStatusUi
import dev.quickcode.mobile.domain.VoicePhase
import dev.quickcode.mobile.domain.WorkedToolCard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified Phase 1 + 2 + 3 Gateway with single-source-of-truth runtime detection,
 * non-blocking polling, OAuth clipboard hand-over assistance, and reverse MCP bridge.
 */
internal class QuickCodeGateway(
    context: Context,
    private val installer: RuntimeBootstrapInstaller = RuntimeBootstrapInstaller(context),
    private val voice: QuickCodeVoiceEngine = QuickCodeVoiceEngine(context),
    val internalPhone: InternalPhoneEngine = InternalPhoneEngine(context),
    val virtualScreen: VirtualScreenManager = VirtualScreenManager(context),
    val browserEngine: WebViewCdpEngine = WebViewCdpEngine(),
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ptyTerminal = ProotPtyTerminal(installer, scope)
    private val studioEngine = WorkspaceStudioEngine(installer)
    private val hostBridge = HostMcpBridgeServer(internalPhone, virtualScreen, browserEngine)
    private val bridgePort = hostBridge.ensureStarted()
    private val supervisor = AgentdSupervisor(
        installer = installer,
        scope = scope,
        bridgeUrl = "http://127.0.0.1:$bridgePort",
        bridgeToken = hostBridge.token,
    )
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val autoProvisionedAgy = AtomicBoolean(false)
    private val autoProvisionedOpenCode = AtomicBoolean(false)
    private val userPickedAgent = AtomicBoolean(false)
    private val appForeground = AtomicBoolean(true)
    private val cardSeq = AtomicLong(0L)
    private val msgSeq = AtomicLong(0L)
    private fun nowHhMm(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    @Volatile private var endpoint: AgentdEndpoint? = null

    private val _snapshot = MutableStateFlow(QuickCodeSnapshot())
    val snapshot: StateFlow<QuickCodeSnapshot> = _snapshot.asStateFlow()

    init {
        syncDiskTruth()
        refreshInternalTelemetry()
        refreshFiles("")
        observeFlows()
        bindOverlayCommands()
        startBootstrapFlow()
        scope.launch { pollDaemonLoop() }
    }

    fun latestVScreenBitmap(): Bitmap? = virtualScreen.latestFrameBitmap()

    fun onAppResumed() {
        appForeground.set(true)
        QuickCodeAccessibilityService.updateSelfForeground(true)
        checkClipboardForAuthRedirect()
        refreshInternalTelemetry()
        scope.launch { refreshDaemonState(probeVersions = false) }
    }

    fun onAppPaused() {
        appForeground.set(false)
        QuickCodeAccessibilityService.updateSelfForeground(false)
    }

    fun dispatch(intent: QuickCodeIntent) {
        when (intent) {
            is QuickCodeIntent.SelectTab -> _snapshot.update { it.copy(tab = intent.tab) }
            is QuickCodeIntent.SelectStudioSection -> _snapshot.update { it.copy(studioSection = intent.section) }
            is QuickCodeIntent.SelectAgent -> {
                userPickedAgent.set(true)
                _snapshot.update { it.copy(selectedAgent = intent.agent) }
            }
            is QuickCodeIntent.RetryBootstrap -> startBootstrapFlow()
            is QuickCodeIntent.StartAgyInstall -> scope.launch { requestInstall(AgentKind.ANTIGRAVITY) }
            is QuickCodeIntent.InstallAgent -> scope.launch { requestInstall(intent.agent) }
            is QuickCodeIntent.ConfigureOpenCode -> scope.launch { configureOpenCode(intent.model, intent.ollamaUrl) }
            is QuickCodeIntent.StartGoogleLogin -> scope.launch { startGoogleOAuth() }
            is QuickCodeIntent.ReopenGoogleLoginUrl -> {
                val url = _snapshot.value.agyHub.loginUrl
                if (url.startsWith("https://")) openUrlInBrowser(url)
            }
            is QuickCodeIntent.SubmitGoogleAuthInput -> scope.launch { submitGoogleAuthCode(intent.input) }
            is QuickCodeIntent.PasteClipboardLogin -> {
                val clip = readClipboardRedirect()
                if (!clip.isNullOrBlank()) {
                    scope.launch { submitGoogleAuthCode(clip) }
                } else {
                    _snapshot.update {
                        it.copy(agyHub = it.agyHub.copy(loginError = "No redirect URL or code in clipboard yet. Copy the address bar URL or code from Chrome first."))
                    }
                }
            }
            is QuickCodeIntent.LogoutGoogle -> scope.launch { logoutGoogle() }
            is QuickCodeIntent.StartAgyHub -> scope.launch {
                runCatching { postDaemon("/api/agy/hub/start", "{}") }
                refreshDaemonState(probeVersions = false)
            }
            is QuickCodeIntent.StopAgyHub -> scope.launch {
                voice.stopCall()
                runCatching { postDaemon("/api/agy/hub/stop", "{}") }
                refreshDaemonState(probeVersions = false)
            }
            is QuickCodeIntent.ToggleVoiceCall -> scope.launch { toggleVoiceCall() }
            is QuickCodeIntent.ToggleVoiceMute -> {
                val next = !_snapshot.value.voiceMuted
                voice.setMuted(next)
                _snapshot.update { it.copy(voiceMuted = next) }
            }
            is QuickCodeIntent.BargeInVoice -> {
                val t0 = System.currentTimeMillis()
                voice.bargeIn()
                val elapsed = System.currentTimeMillis() - t0
                _snapshot.update { it.copy(voicePhase = VoicePhase.INTERRUPTED, voiceStatusText = "Interrupted (<20 ms flush)") }
                recordWorked("Voice Barge-In", "voice.clear_audio", "Done", elapsed, "Local AudioTrack flushed + playback generation incremented")
            }
            is QuickCodeIntent.SelectAudioRoute -> {
                voice.selectOutputRoute(intent.route)
                _snapshot.update { it.copy(audioRoute = intent.route) }
            }
            is QuickCodeIntent.SendVoiceOrAgentPrompt -> scope.launch { sendPrompt(intent.prompt) }
            is QuickCodeIntent.StopTask -> scope.launch {
                val body = JSONObject().put("task_id", intent.taskId).toString()
                runCatching { postDaemon("/api/agents/tasks/stop", body) }
                refreshDaemonState(probeVersions = false)
            }
            is QuickCodeIntent.ToggleWorkedCard -> _snapshot.update { cur ->
                cur.copy(workedCards = cur.workedCards.map { if (it.id == intent.id) it.copy(expanded = !it.expanded) else it })
            }
            is QuickCodeIntent.SetVoiceConsoleExpanded -> _snapshot.update { it.copy(voiceConsoleExpanded = intent.expanded) }
            is QuickCodeIntent.TestAgent -> scope.launch {
                _snapshot.update { it.copy(selectedAgent = intent.agent) }
                sendPrompt("Respond briefly with OK and confirm your CLI works in this workspace.", intent.agent)
            }
            is QuickCodeIntent.ClearChat -> _snapshot.update { it.copy(chatMessages = emptyList(), workedCards = emptyList()) }
            is QuickCodeIntent.RefreshAll -> scope.launch {
                syncDiskTruth()
                refreshInternalTelemetry()
                refreshFiles(_snapshot.value.currentDir)
                refreshDaemonState(probeVersions = true)
            }

            // Phase 2
            is QuickCodeIntent.LaunchAppByQuery -> {
                val t0 = System.currentTimeMillis()
                val res = internalPhone.openApp(intent.query)
                val elapsed = System.currentTimeMillis() - t0
                val msg = res.fold(
                    onSuccess = { "Opened ${it.label} (${it.packageName})" },
                    onFailure = { "Open failed: ${it.message}" },
                )
                _snapshot.update { it.copy(internalPhone = it.internalPhone.copy(lastLaunchResult = msg)) }
                recordWorked("Open ${intent.query}", "phone.internal.open_app", if (res.isSuccess) "Done" else "Error", elapsed, msg)
                refreshInternalTelemetry()
            }
            is QuickCodeIntent.OpenAccessibilitySettings -> internalPhone.openAccessibilitySettings()
            is QuickCodeIntent.OpenAppInfoSettings -> internalPhone.openAppInfoSettings()
            is QuickCodeIntent.ClearAccessibilityHandoff -> QuickCodeAccessibilityService.instance?.clearHandoff()
            is QuickCodeIntent.SetOverlayOrbEnabled -> {
                if (!QuickCodeAccessibilityService.state.value.connected) {
                    internalPhone.openAccessibilitySettings()
                } else {
                    QuickCodeAccessibilityService.overlayEnabledPref = intent.enabled
                    QuickCodeAccessibilityService.instance?.setOverlayEnabled(intent.enabled)
                    _snapshot.update { it.copy(accessibility = it.accessibility.copy(overlayVisible = intent.enabled)) }
                }
            }
            is QuickCodeIntent.RefreshPhoneScreenTree -> scope.launch {
                QuickCodeAccessibilityService.instance?.refreshTreeInternal()
            }
            is QuickCodeIntent.RunAccessibilityAction -> scope.launch {
                val svc = QuickCodeAccessibilityService.instance ?: return@launch
                val t0 = System.currentTimeMillis()
                val res = svc.findActAndProve(
                    action = intent.action,
                    targetIndex = intent.index,
                    query = intent.query,
                    text = intent.text,
                )
                recordWorked(
                    "Phone ${intent.action}",
                    "phone.accessibility.${intent.action}",
                    if (res.isSuccess) "Proved" else "Blocked",
                    System.currentTimeMillis() - t0,
                    res.fold({ it }, { it.message.orEmpty() }),
                )
            }
            is QuickCodeIntent.ToggleVirtualScreen -> scope.launch {
                val t0 = System.currentTimeMillis()
                if (intent.enabled) {
                    val res = virtualScreen.start()
                    recordWorked("Start vscreen", "phone.vscreen.start", if (res.isSuccess) "Active" else "Failed", System.currentTimeMillis() - t0, res.fold({ "displayId=${it.displayId}" }, { it.message.orEmpty() }))
                } else {
                    virtualScreen.stop()
                    recordWorked("Stop vscreen", "phone.vscreen.stop", "Done", System.currentTimeMillis() - t0, "Released virtual display")
                }
            }
            is QuickCodeIntent.NavigateVirtualScreen -> virtualScreen.navigate(intent.url)
            is QuickCodeIntent.CaptureVirtualScreenSnapshot -> scope.launch {
                virtualScreen.captureSnapshotFile()
                _snapshot.update { it.copy(vscreenSnapshotSeq = it.vscreenSnapshotSeq + 1L) }
            }
            is QuickCodeIntent.BrowserNavigate -> browserEngine.navigate(intent.url)
            is QuickCodeIntent.BrowserEvaluate -> scope.launch {
                val t0 = System.currentTimeMillis()
                val res = browserEngine.evaluate(intent.expression)
                recordWorked("CDP Eval", "browser.eval", if (res.isSuccess) "Done" else "Error", System.currentTimeMillis() - t0, res.fold({ it }, { it.message.orEmpty() }))
            }
            is QuickCodeIntent.BrowserDomSnapshot -> scope.launch {
                val t0 = System.currentTimeMillis()
                val res = browserEngine.domSnapshot()
                recordWorked("CDP DOM", "browser.dom", if (res.isSuccess) "Done" else "Error", System.currentTimeMillis() - t0, res.fold({ it }, { it.message.orEmpty() }))
            }
            is QuickCodeIntent.BrowserCdpScreenshot -> scope.launch {
                val t0 = System.currentTimeMillis()
                val res = browserEngine.captureScreenshotBase64()
                recordWorked("CDP Screenshot", "browser.screenshot", if (res.isSuccess) "Done" else "Error", System.currentTimeMillis() - t0, res.fold({ "${it.length} b64 chars" }, { it.message.orEmpty() }))
            }

            // Phase 3
            is QuickCodeIntent.StartPtySession -> scope.launch { ptyTerminal.ensureStarted() }
            is QuickCodeIntent.SendPtyInput -> scope.launch {
                ptyTerminal.ensureStarted()
                ptyTerminal.writeLine(intent.line)
            }
            is QuickCodeIntent.SendPtyCtrlC -> ptyTerminal.sendCtrlC()
            is QuickCodeIntent.StopPtySession -> ptyTerminal.stop()
            is QuickCodeIntent.ListDirectory -> refreshFiles(intent.relPath)
            is QuickCodeIntent.OpenWorkspaceFile -> {
                studioEngine.readFile(intent.relPath).fold(
                    onSuccess = { text ->
                        _snapshot.update { it.copy(openFilePath = intent.relPath, openFileContent = text, fileStatus = "Opened ${intent.relPath}") }
                    },
                    onFailure = { err ->
                        _snapshot.update { it.copy(fileStatus = "Open failed: ${err.message}") }
                    },
                )
            }
            is QuickCodeIntent.SaveWorkspaceFile -> {
                val t0 = System.currentTimeMillis()
                studioEngine.writeFile(intent.relPath, intent.content).fold(
                    onSuccess = {
                        _snapshot.update { it.copy(openFilePath = intent.relPath, openFileContent = intent.content, fileStatus = "Saved ${intent.relPath}") }
                        refreshFiles(_snapshot.value.currentDir)
                        recordWorked("Save ${intent.relPath}", "studio.file.write", "Saved", System.currentTimeMillis() - t0, "${intent.content.length} chars")
                    },
                    onFailure = { err ->
                        _snapshot.update { it.copy(fileStatus = "Save error: ${err.message}") }
                    },
                )
            }
            is QuickCodeIntent.DeleteWorkspaceFile -> {
                studioEngine.deleteEntry(intent.relPath)
                _snapshot.update { it.copy(fileStatus = "Deleted ${intent.relPath}") }
                refreshFiles(_snapshot.value.currentDir)
            }
            is QuickCodeIntent.GitRefresh -> scope.launch {
                val gs = studioEngine.inspectGit()
                _snapshot.update { it.copy(git = gs) }
            }
            is QuickCodeIntent.GitInit -> scope.launch {
                val t0 = System.currentTimeMillis()
                val gs = studioEngine.gitInit()
                _snapshot.update { it.copy(git = gs) }
                recordWorked("Git Init", "studio.git.init", "Done", System.currentTimeMillis() - t0, gs.lastOutput)
            }
            is QuickCodeIntent.GitCommitAll -> scope.launch {
                val t0 = System.currentTimeMillis()
                val gs = studioEngine.gitCommitAll(intent.message)
                _snapshot.update { it.copy(git = gs) }
                recordWorked("Git Commit", "studio.git.commit", "Done", System.currentTimeMillis() - t0, gs.lastOutput)
            }
            is QuickCodeIntent.GitLoadDiff -> scope.launch {
                val diff = studioEngine.gitDiff()
                _snapshot.update { it.copy(gitDiffText = diff) }
            }
            is QuickCodeIntent.SaveChannelConfig -> scope.launch { saveChannelConfig(intent.botToken, intent.chatId, intent.webhookUrl) }
            is QuickCodeIntent.SendChannelTest -> scope.launch { sendChannelTest(intent.channel, intent.text) }
        }
    }

    private fun diskBinaryPath(kind: AgentKind): File? {
        val rootfs = installer.layout.rootfs
        val candidates = when (kind) {
            AgentKind.ANTIGRAVITY -> listOf("root/.local/bin/agy", "usr/local/bin/agy")
            AgentKind.OPENCODE -> listOf("root/.local/bin/opencode", "root/.opencode/bin/opencode", "usr/local/bin/opencode")
            AgentKind.CLAUDE -> listOf("root/.local/bin/claude", "usr/local/bin/claude")
            AgentKind.CODEX -> listOf("root/.local/bin/codex", "usr/local/bin/codex")
            AgentKind.DSH -> listOf("root/.local/bin/dsh", "usr/local/bin/dsh")
        }
        return candidates.map { File(rootfs, it) }.firstOrNull { it.exists() }
    }

    /** Single source of truth from rootfs binaries & OAuth token files so UI never shows false "missing". */
    private fun syncDiskTruth() {
        val agyBin = diskBinaryPath(AgentKind.ANTIGRAVITY)
        val oauthTok = listOf(
            File(installer.layout.rootfs, "root/.gemini/antigravity-cli/antigravity-oauth-token-unified"),
            File(installer.layout.rootfs, "root/.gemini/quickcode/antigravity-oauth-token-unified"),
            File(installer.layout.rootfs, "root/.gemini/jetski-standalone-oauth-token-unified"),
            File(installer.layout.rootfs, "root/.gemini/jetski-standalone-oauth-token"),
        ).firstOrNull { it.isFile && it.length() > 0L }

        _snapshot.update { cur ->
            val updatedCat = cur.catalog.map { item ->
                val disk = diskBinaryPath(item.kind)
                if (disk != null && !item.installed) {
                    item.copy(installed = true, binaryPath = "/" + disk.relativeTo(installer.layout.rootfs).path)
                } else {
                    item
                }
            }
            cur.copy(
                catalog = updatedCat,
                agyHub = cur.agyHub.copy(
                    installed = cur.agyHub.installed || (agyBin != null),
                    loggedIn = cur.agyHub.loggedIn || (oauthTok != null),
                ),
            )
        }
    }

    private fun readClipboardRedirect(): String? {
        val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return null
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim()
            ?: return null
        val looksLikeOAuth = text.contains("code=", ignoreCase = true) ||
            text.startsWith("http://127.0.0.1") ||
            text.startsWith("http://localhost") ||
            text.startsWith("4/")
        return text.takeIf { looksLikeOAuth }
    }

    private fun checkClipboardForAuthRedirect() {
        val hint = readClipboardRedirect().orEmpty()
        if (hint.isNotEmpty()) {
            _snapshot.update { it.copy(agyHub = it.agyHub.copy(clipboardRedirectHint = hint)) }
        }
    }

    private fun openUrlInBrowser(url: String) {
        runCatching {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(viewIntent)
        }.onFailure { err ->
            _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginError = "Could not open browser: ${err.message}")) }
        }
    }

    private fun observeFlows() {
        scope.launch { QuickCodeAccessibilityService.state.collect { acc -> _snapshot.update { it.copy(accessibility = acc) } } }
        scope.launch { virtualScreen.state.collect { vs -> _snapshot.update { it.copy(virtualScreen = vs) } } }
        scope.launch { browserEngine.state.collect { br -> _snapshot.update { it.copy(browser = br) } } }
        scope.launch { ptyTerminal.state.collect { pt -> _snapshot.update { it.copy(pty = pt) } } }
    }

    private fun bindOverlayCommands() {
        QuickCodeAccessibilityService.onOverlayCommand = { cmd ->
            scope.launch {
                when {
                    cmd == "__toggle_voice__" -> toggleVoiceCall()
                    cmd.startsWith("open ", ignoreCase = true) -> dispatch(QuickCodeIntent.LaunchAppByQuery(cmd.drop(5)))
                    cmd.startsWith("tap #", ignoreCase = true) -> {
                        val idx = cmd.drop(5).trim().toIntOrNull()
                        if (idx != null) dispatch(QuickCodeIntent.RunAccessibilityAction("click", index = idx))
                    }
                    cmd.equals("back", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("back"))
                    cmd.equals("home", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("home"))
                    cmd.equals("recents", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("recents"))
                    cmd.equals("scroll", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("scroll_down"))
                    else -> sendPrompt(cmd)
                }
            }
        }
    }

    private fun refreshInternalTelemetry() {
        val t = internalPhone.telemetryJson()
        val preferred = listOf("Settings", "Chrome", "Camera", "Files", "Clock", "Messages", "Gallery", "Phone")
        val apps = runCatching {
            internalPhone.listLaunchableApps()
                .map { it.label }
                .distinct()
                .sortedWith(compareBy<String> { lbl ->
                    val idx = preferred.indexOfFirst { lbl.equals(it, ignoreCase = true) || lbl.contains(it, ignoreCase = true) }
                    if (idx >= 0) idx else 100
                }.thenBy { it.lowercase() })
                .take(12)
        }.getOrDefault(emptyList())
        _snapshot.update {
            it.copy(
                internalPhone = it.internalPhone.copy(
                    installedAppsCount = t.optInt("installed_apps_count"),
                    batteryPct = t.optInt("battery_pct", -1),
                    network = t.optString("network", ""),
                    resolution = "${t.optInt("width_px")}x${t.optInt("height_px")}",
                    quickApps = apps,
                ),
            )
        }
    }

    private fun refreshFiles(relDir: String) {
        val entries = runCatching { studioEngine.listEntries(relDir) }.getOrDefault(emptyList())
        _snapshot.update { it.copy(currentDir = relDir, files = entries) }
    }

    private fun recordWorked(
        title: String,
        toolName: String,
        status: String,
        elapsedMs: Long,
        detail: String,
        linkedTaskId: String? = null,
    ) {
        val card = WorkedToolCard(
            id = "w-${cardSeq.incrementAndGet()}",
            title = title,
            toolName = toolName,
            status = status,
            elapsedMs = elapsedMs,
            detail = detail,
            timestamp = nowHhMm(),
            linkedTaskId = linkedTaskId,
        )
        _snapshot.update { it.copy(workedCards = (listOf(card) + it.workedCards).take(25)) }
    }

    private fun startBootstrapFlow() {
        scope.launch {
            installer.installOrRepair().collect { st ->
                when (st) {
                    is BootstrapState.Checking -> updateRuntime(BootstrapPhase.CHECKING, "Checking Ubuntu PRoot runtime…", 0.05f)
                    is BootstrapState.Downloading -> {
                        val frac = if (st.totalBytes > 0) (st.receivedBytes.toFloat() / st.totalBytes).coerceIn(0f, 1f) else 0f
                        val mbDone = st.receivedBytes / (1024 * 1024)
                        val mbTotal = (st.totalBytes / (1024 * 1024)).coerceAtLeast(1)
                        updateRuntime(BootstrapPhase.DOWNLOADING, "${st.message} ($mbDone / $mbTotal MB)", frac * 0.45f)
                    }
                    is BootstrapState.Installing -> {
                        val frac = if (st.total > 0) (st.done.toFloat() / st.total).coerceIn(0f, 1f) else 0.5f
                        updateRuntime(BootstrapPhase.EXTRACTING, st.message, 0.45f + frac * 0.45f)
                    }
                    is BootstrapState.Failed -> {
                        _snapshot.update {
                            it.copy(
                                runtime = it.runtime.copy(
                                    phase = BootstrapPhase.FAILED,
                                    message = st.message,
                                    error = st.message,
                                ),
                            )
                        }
                    }
                    is BootstrapState.Ready -> {
                        syncDiskTruth()
                        updateRuntime(BootstrapPhase.STARTING_DAEMON, "Booting quickcode-agentd inside ${st.releaseName}…", 0.92f)
                        bootSupervisor(st.releaseName)
                    }
                }
            }
        }
    }

    private fun updateRuntime(phase: BootstrapPhase, message: String, progress: Float) {
        _snapshot.update {
            it.copy(
                runtime = it.runtime.copy(
                    phase = phase,
                    message = message,
                    progress = progress,
                    error = "",
                ),
            )
        }
    }

    private suspend fun bootSupervisor(releaseName: String) {
        runCatching { supervisor.ensureRunning() }.onSuccess { ep ->
            endpoint = ep
            _snapshot.update {
                it.copy(
                    runtime = RuntimeStatusUi(
                        phase = BootstrapPhase.READY,
                        daemonHealthy = true,
                        message = "$releaseName + quickcode-agentd active",
                        progress = 1f,
                        releaseName = releaseName,
                        agentdPort = ep.port,
                        agentdTokenHint = ep.token.take(8) + "…",
                    ),
                )
            }
            syncDiskTruth()
            refreshDaemonState(probeVersions = true)
            fetchMcpTools()
            val gs = studioEngine.inspectGit()
            _snapshot.update { it.copy(git = gs) }

            val agyOnDisk = diskBinaryPath(AgentKind.ANTIGRAVITY) != null
            val agyInstalled = agyOnDisk || (_snapshot.value.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }?.installed == true)
            if (!agyInstalled && autoProvisionedAgy.compareAndSet(false, true)) {
                requestInstall(AgentKind.ANTIGRAVITY)
            }
            val ocOnDisk = diskBinaryPath(AgentKind.OPENCODE) != null
            val ocInstalled = ocOnDisk || (_snapshot.value.catalog.firstOrNull { it.kind == AgentKind.OPENCODE }?.installed == true)
            if (!ocInstalled && autoProvisionedOpenCode.compareAndSet(false, true)) {
                requestInstall(AgentKind.OPENCODE)
            }
        }.onFailure { err ->
            _snapshot.update {
                it.copy(
                    runtime = it.runtime.copy(
                        phase = BootstrapPhase.FAILED,
                        daemonHealthy = false,
                        message = err.message ?: "agentd boot failed",
                        error = err.message ?: "agentd boot failed",
                    ),
                )
            }
        }
    }

    private suspend fun pollDaemonLoop() {
        while (true) {
            delay(2000)
            syncDiskTruth()
            if (endpoint != null) {
                refreshDaemonState(probeVersions = true)
            }
        }
    }

    private fun refreshDaemonState(probeVersions: Boolean) {
        endpoint ?: return

        val agentsRaw = runCatching { getDaemon("/api/agents" + if (probeVersions) "?probe=1" else "") }.getOrNull()
        _snapshot.update { cur ->
            if (cur.runtime.phase == BootstrapPhase.READY && cur.runtime.daemonHealthy != (agentsRaw != null)) {
                cur.copy(runtime = cur.runtime.copy(daemonHealthy = agentsRaw != null))
            } else {
                cur
            }
        }
        val hubRaw = runCatching { getDaemon("/api/agy/hub/status") }.getOrNull()
        val loginRaw = runCatching { getDaemon("/api/agy/auth/login") }.getOrNull()
        val channelsRaw = runCatching { getDaemon("/api/channels/config") }.getOrNull()
        val openCodeRaw = runCatching { getDaemon("/api/opencode/config") }.getOrNull()

        if (agentsRaw != null) {
            runCatching {
                val agentsJson = JSONObject(agentsRaw)
                val catArr = agentsJson.optJSONArray("catalog") ?: JSONArray()
                val jobsArr = agentsJson.optJSONArray("jobs") ?: JSONArray()
                val tasksArr = agentsJson.optJSONArray("tasks") ?: JSONArray()

                val jobByKind = mutableMapOf<String, JSONObject>()
                for (i in 0 until jobsArr.length()) {
                    val j = jobsArr.getJSONObject(i)
                    jobByKind[j.optString("agent")] = j
                }

                val catalog = buildList {
                    for (i in 0 until catArr.length()) {
                        val obj = catArr.getJSONObject(i)
                        val kindStr = obj.optString("kind")
                        val kind = AgentKind.entries.firstOrNull { it.id == kindStr } ?: continue
                        val job = jobByKind[kindStr]
                        val disk = diskBinaryPath(kind)
                        val installed = obj.optBoolean("installed", false) || (disk != null)
                        val binPath = obj.optString("binary_path", "").ifBlank {
                            disk?.let { "/" + it.relativeTo(installer.layout.rootfs).path }.orEmpty()
                        }
                        add(
                            AgentCatalogItem(
                                kind = kind,
                                installed = installed,
                                binaryPath = binPath,
                                version = obj.optString("version", ""),
                                installing = job?.optBoolean("running", false) == true,
                                installStage = job?.optString("stage", "") ?: "",
                                installLog = job?.optString("log", "") ?: "",
                            ),
                        )
                    }
                }

                val tasks = buildList {
                    for (i in 0 until tasksArr.length()) {
                        val t = tasksArr.getJSONObject(i)
                        val kind = AgentKind.entries.firstOrNull { it.id == t.optString("agent") } ?: continue
                        add(
                            DelegatedTaskUi(
                                id = t.optString("id"),
                                agent = kind,
                                prompt = t.optString("prompt"),
                                status = t.optString("status"),
                                output = t.optString("output", ""),
                                error = t.optString("error", ""),
                            ),
                        )
                    }
                }.reversed()

                _snapshot.update { cur ->
                    val agyInstalled = catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }?.installed == true
                    val mergedChat = syncTasksIntoChat(cur.chatMessages, tasks)
                    val mergedWorked = syncTasksIntoWorked(cur.workedCards, tasks)
                    cur.copy(
                        catalog = catalog.ifEmpty { cur.catalog },
                        tasks = tasks,
                        chatMessages = mergedChat,
                        workedCards = mergedWorked,
                        agyHub = cur.agyHub.copy(installed = cur.agyHub.installed || agyInstalled),
                    )
                }
            }
        }

        if (hubRaw != null || loginRaw != null) {
            runCatching {
                val hubJson = hubRaw?.let(::JSONObject)
                val loginJson = loginRaw?.let(::JSONObject)
                _snapshot.update { cur ->
                    val agyDisk = diskBinaryPath(AgentKind.ANTIGRAVITY) != null
                    val agyCat = cur.catalog.firstOrNull { it.kind == AgentKind.ANTIGRAVITY }?.installed == true
                    val prev = cur.agyHub
                    val installed = (hubJson?.optBoolean("installed", false) == true) || agyDisk || agyCat || prev.installed
                    cur.copy(
                        agyHub = prev.copy(
                            installed = installed,
                            running = hubJson?.optBoolean("running", prev.running) ?: prev.running,
                            hubPort = hubJson?.optInt("hub_port", prev.hubPort) ?: prev.hubPort,
                            csrfToken = hubJson?.optString("csrf_token", prev.csrfToken) ?: prev.csrfToken,
                            voiceReady = hubJson?.optBoolean("voice_ready", prev.voiceReady) ?: prev.voiceReady,
                            voiceState = hubJson?.optString("voice_state", prev.voiceState) ?: prev.voiceState,
                            loggedIn = hubJson?.optBoolean("logged_in", prev.loggedIn) ?: prev.loggedIn,
                            email = hubJson?.optString("email", prev.email) ?: prev.email,
                            loginState = loginJson?.optString("state", prev.loginState) ?: prev.loginState,
                            loginUrl = loginJson?.optString("action_url", prev.loginUrl)?.ifBlank { prev.loginUrl } ?: prev.loginUrl,
                            loginError = loginJson?.optString("error", prev.loginError) ?: prev.loginError,
                            lastError = hubJson?.optString("last_error", prev.lastError) ?: prev.lastError,
                        ),
                    )
                }
            }
        }

        if (channelsRaw != null) {
            runCatching {
                val chJson = JSONObject(channelsRaw)
                val histArr = chJson.optJSONArray("history") ?: JSONArray()
                val hist = buildList {
                    for (i in 0 until histArr.length()) {
                        val item = histArr.getJSONObject(i)
                        add(
                            ChannelDeliveryUi(
                                channel = item.optString("channel"),
                                text = item.optString("text"),
                                delivered = item.optBoolean("delivered", false),
                                error = item.optString("error", ""),
                            ),
                        )
                    }
                }.reversed()
                _snapshot.update { cur ->
                    cur.copy(
                        channels = cur.channels.copy(
                            telegramConfigured = chJson.optBoolean("telegram_configured", false),
                            telegramChatId = chJson.optString("telegram_chat_id", ""),
                            webhookConfigured = chJson.optBoolean("webhook_configured", false),
                            webhookUrl = chJson.optString("webhook_url", ""),
                            recentCount = chJson.optInt("recent_count", 0),
                            history = hist,
                        ),
                    )
                }
            }
        }
        if (openCodeRaw != null) {
            runCatching {
                val ocJson = JSONObject(openCodeRaw)
                val modelsArr = ocJson.optJSONArray("models") ?: JSONArray()
                val ollamaArr = ocJson.optJSONArray("ollama_models") ?: JSONArray()
                val modelsList = List(modelsArr.length()) { modelsArr.optString(it) }.filter { it.isNotBlank() }
                val ollamaList = List(ollamaArr.length()) { ollamaArr.optString(it) }.filter { it.isNotBlank() }
                _snapshot.update { cur ->
                    val autoSelect = if (!userPickedAgent.get()) {
                        when {
                            cur.agyHub.loggedIn -> AgentKind.ANTIGRAVITY
                            ocJson.optBoolean("no_key_ready", false) -> AgentKind.OPENCODE
                            else -> cur.selectedAgent
                        }
                    } else {
                        cur.selectedAgent
                    }
                    cur.copy(
                        selectedAgent = autoSelect,
                        openCode = cur.openCode.copy(
                            noKeyReady = ocJson.optBoolean("no_key_ready", cur.openCode.noKeyReady),
                            activeModel = ocJson.optString("active_model", cur.openCode.activeModel).ifBlank { cur.openCode.activeModel },
                            mcpConfigured = ocJson.optBoolean("mcp_configured", cur.openCode.mcpConfigured),
                            ollamaUrl = ocJson.optString("ollama_url", cur.openCode.ollamaUrl).ifBlank { cur.openCode.ollamaUrl },
                            ollamaModels = ollamaList,
                            models = modelsList.ifEmpty { cur.openCode.models },
                        ),
                    )
                }
            }
        }
        syncKeepAliveService()
    }

    private fun configureOpenCode(model: String, ollamaUrl: String) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val body = JSONObject()
                .put("model", model.trim())
                .put("ollama_url", ollamaUrl.trim())
                .toString()
            val raw = postDaemon("/api/opencode/config", body)
            recordWorked("OpenCode Model -> $model", "opencode.config", "Active", System.currentTimeMillis() - t0, raw)
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            recordWorked("OpenCode Config", "opencode.config", "Failed", System.currentTimeMillis() - t0, err.message.orEmpty())
        }
    }

    private fun syncKeepAliveService() {
        val s = _snapshot.value
        val activeCall = s.voicePhase != VoicePhase.IDLE
        val activeInstall = s.catalog.any { it.installing }
        val activeLogin = s.agyHub.loginBusy || (s.agyHub.loginState == "pending" && !s.agyHub.loggedIn)
        val activeTask = s.tasks.any { it.status == "running" }
        val needAlive = activeCall || activeInstall || activeLogin || activeTask
        val label = when {
            activeCall -> "Gemini Live Voice call active"
            activeLogin -> "Waiting for Google Sign-In hand-over"
            activeInstall -> "Installing agent CLI in PRoot"
            activeTask -> "Running delegated MCP agent task"
            else -> ""
        }
        QuickCodeSessionService.sync(appContext, active = needAlive, wantsMic = activeCall, status = label)
    }

    private fun syncTasksIntoWorked(existing: List<WorkedToolCard>, tasks: List<DelegatedTaskUi>): List<WorkedToolCard> {
        if (tasks.isEmpty()) return existing
        val taskById = tasks.associateBy { it.id }
        return existing.map { w ->
            val task = w.linkedTaskId?.let { taskById[it] } ?: return@map w
            val nextStatus = when (task.status) {
                "completed" -> "Done"
                "failed" -> "Failed"
                "stopped" -> "Stopped"
                "running" -> "Running"
                else -> w.status
            }
            val extra = listOfNotNull(
                w.detail.takeIf { it.isNotBlank() },
                task.output.takeIf { it.isNotBlank() }?.let { "Output:\n${it.take(800)}" },
                task.error.takeIf { it.isNotBlank() }?.let { "Error:\n${it.take(800)}" },
            ).distinct().joinToString("\n\n")
            w.copy(status = nextStatus, detail = if (task.status == "running") w.detail else extra)
        }
    }

    private fun saveChannelConfig(botToken: String, chatId: String, webhookUrl: String) {
        runCatching {
            val payload = JSONObject()
                .put("telegram_bot_token", botToken)
                .put("telegram_chat_id", chatId)
                .put("webhook_url", webhookUrl)
                .toString()
            postDaemon("/api/channels/config", payload)
            _snapshot.update { it.copy(channels = it.channels.copy(lastStatus = "Channel config saved in agentd")) }
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            _snapshot.update { it.copy(channels = it.channels.copy(lastStatus = "Save error: ${err.message}")) }
        }
    }

    private fun sendChannelTest(channel: String, text: String) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val payload = JSONObject().put("channel", channel).put("text", text).toString()
            val raw = postDaemon("/api/channels/send", payload)
            _snapshot.update { it.copy(channels = it.channels.copy(lastStatus = "Delivered to $channel")) }
            recordWorked("Channel $channel", "channel_send", "Delivered", System.currentTimeMillis() - t0, raw)
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            _snapshot.update { it.copy(channels = it.channels.copy(lastStatus = "Delivery error: ${err.message}")) }
            recordWorked("Channel $channel", "channel_send", "Failed", System.currentTimeMillis() - t0, err.message.orEmpty())
        }
    }

    private fun fetchMcpTools() {
        runCatching {
            val reqBody = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/list")
                .toString()
            val raw = postDaemon("/mcp", reqBody)
            val root = JSONObject(raw)
            val toolsArr = root.optJSONObject("result")?.optJSONArray("tools") ?: return
            val tools = buildList {
                for (i in 0 until toolsArr.length()) {
                    val item = toolsArr.getJSONObject(i)
                    add(McpToolUi(name = item.optString("name"), description = item.optString("description")))
                }
            }
            _snapshot.update { it.copy(mcpTools = tools) }
        }
    }

    private fun requestInstall(kind: AgentKind) {
        _snapshot.update { cur ->
            cur.copy(
                catalog = cur.catalog.map { item ->
                    if (item.kind == kind) item.copy(installing = true, installStage = "starting", installLog = "Requesting installer for ${kind.id}…") else item
                },
            )
        }
        val t0 = System.currentTimeMillis()
        runCatching {
            val body = JSONObject().put("agent", kind.id).toString()
            val raw = postDaemon("/api/agents/install", body)
            recordWorked("Install ${kind.id}", "installers.start", "Started", System.currentTimeMillis() - t0, raw)
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            val msg = err.message ?: "Install request failed"
            _snapshot.update { cur ->
                cur.copy(
                    catalog = cur.catalog.map { item ->
                        if (item.kind == kind) item.copy(installing = false, installStage = "failed", installLog = msg) else item
                    },
                )
            }
            recordWorked("Install ${kind.id}", "installers.start", "Failed", System.currentTimeMillis() - t0, msg)
        }
    }

    private fun startGoogleOAuth() {
        _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginBusy = true, loginError = "")) }
        runCatching {
            val raw = postDaemon("/api/agy/auth/login", "{}")
            val obj = JSONObject(raw)
            val actionUrl = obj.optString("action_url", "")
            _snapshot.update {
                it.copy(
                    agyHub = it.agyHub.copy(
                        loginBusy = false,
                        loginState = obj.optString("state", "pending"),
                        loginUrl = actionUrl,
                        loginError = obj.optString("error", ""),
                    ),
                )
            }
            if (actionUrl.startsWith("https://")) {
                openUrlInBrowser(actionUrl)
            } else if (obj.optString("error", "").isBlank()) {
                _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginError = "agy login started without browser URL — retry once")) }
            }
        }.onFailure { err ->
            _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginBusy = false, loginError = err.message ?: "Login start failed")) }
        }
    }

    private fun submitGoogleAuthCode(input: String) {
        _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginBusy = true, loginError = "")) }
        runCatching {
            val body = JSONObject().put("input", input.trim()).toString()
            postDaemon("/api/agy/auth/complete", body)
            postDaemon("/api/agy/hub/start", "{}")
            _snapshot.update {
                it.copy(
                    agyHub = it.agyHub.copy(
                        loginBusy = false,
                        clipboardRedirectHint = "",
                        loginError = "",
                    ),
                )
            }
            recordWorked("Google OAuth + agy --hub", "agy.auth.complete", "Active", 0L, "OAuth token verified and agy --hub started")
            refreshDaemonState(probeVersions = true)
        }.onFailure { err ->
            _snapshot.update { it.copy(agyHub = it.agyHub.copy(loginBusy = false, loginError = err.message ?: "Authorization failed")) }
        }
    }

    private fun logoutGoogle() {
        voice.stopCall()
        runCatching { postDaemon("/api/agy/auth/logout", "{}") }
        refreshDaemonState(probeVersions = false)
    }

    private suspend fun toggleVoiceCall() {
        if (voice.isRunning || _snapshot.value.voicePhase != VoicePhase.IDLE) {
            voice.stopCall()
            _snapshot.update { it.copy(voicePhase = VoicePhase.IDLE, voiceStatusText = "Call ended") }
            return
        }
        syncDiskTruth()
        val hub = _snapshot.value.agyHub
        if (!hub.installed) {
            requestInstall(AgentKind.ANTIGRAVITY)
            _snapshot.update { it.copy(voiceStatusText = "Installing agy CLI first…") }
            return
        }
        if (!hub.loggedIn) {
            _snapshot.update { it.copy(voiceStatusText = "User hand-over needed: Complete Google Sign-In below") }
            return
        }
        val currentHubUrl = "http://127.0.0.1:${hub.hubPort}"
        _snapshot.update { it.copy(voicePhase = VoicePhase.CONNECTING, voiceStatusText = "Checking agy voice service…") }
        val alreadyHealthy = voice.isHubHealthyQuick(currentHubUrl, hub.csrfToken)
        if (!alreadyHealthy && (!hub.running || !hub.voiceReady)) {
            _snapshot.update { it.copy(voicePhase = VoicePhase.CONNECTING, voiceStatusText = "Starting agy --hub…") }
            runCatching { postDaemon("/api/agy/hub/start", "{}") }
            refreshDaemonState(probeVersions = false)
        }
        val latestHub = _snapshot.value.agyHub
        val hubUrl = "http://127.0.0.1:${latestHub.hubPort}"
        voice.startCall(
            hubBaseUrl = hubUrl,
            csrfToken = latestHub.csrfToken,
            personaProvider = { QuickCodeVoicePersona.buildInstructions(buildVoiceContext()) },
            callbacks = VoiceCallCallbacks(
                onPhase = { phase, detail ->
                    _snapshot.update { it.copy(voicePhase = phase, voiceStatusText = detail) }
                },
                onUserTranscript = { text, _ ->
                    _snapshot.update { cur ->
                        val clean = text.trim()
                        val updated = if (clean.isNotEmpty() && cur.chatMessages.lastOrNull()?.let { it.role == ChatRole.USER && it.status == "voice" && it.text == clean } != true) {
                            (cur.chatMessages + ChatMessageUi(
                                id = "m-${msgSeq.incrementAndGet()}",
                                role = ChatRole.USER,
                                senderLabel = "You (Voice)",
                                text = clean,
                                timestamp = nowHhMm(),
                                status = "voice",
                            )).takeLast(60)
                        } else {
                            cur.chatMessages
                        }
                        cur.copy(userTranscript = text, chatMessages = updated)
                    }
                },
                onAgentTranscript = { text ->
                    _snapshot.update { cur ->
                        val clean = text.trim()
                        val last = cur.chatMessages.lastOrNull()
                        val updated = if (clean.isNotEmpty()) {
                            if (last != null && last.role == ChatRole.ASSISTANT && last.senderLabel == "Gemini Live Voice" && last.status == "voice") {
                                cur.chatMessages.dropLast(1) + last.copy(text = clean, timestamp = nowHhMm())
                            } else {
                                (cur.chatMessages + ChatMessageUi(
                                    id = "m-${msgSeq.incrementAndGet()}",
                                    role = ChatRole.ASSISTANT,
                                    senderLabel = "Gemini Live Voice",
                                    text = clean,
                                    timestamp = nowHhMm(),
                                    status = "voice",
                                )).takeLast(60)
                            }
                        } else {
                            cur.chatMessages
                        }
                        cur.copy(agentTranscript = text, chatMessages = updated)
                    }
                },
                onError = { err ->
                    _snapshot.update { it.copy(voicePhase = VoicePhase.IDLE, voiceStatusText = err) }
                },
            ),
        )
    }

    private fun resolveAppLabel(pkg: String): String {
        if (pkg.isBlank()) return ""
        if (pkg == appContext.packageName) return "QuickCode"
        return runCatching {
            val pm = appContext.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString().trim()
        }.getOrDefault("").ifBlank { pkg }
    }

    private fun buildVoiceContext(): VoiceContext {
        val snap = _snapshot.value
        val acc = QuickCodeAccessibilityService.state.value
        val selfPkg = appContext.packageName
        val insideSelf = appForeground.get() || acc.inSelfApp
        val extPkg = acc.foregroundPackage.takeIf { it.isNotBlank() && it != selfPkg }.orEmpty()
        val extLabel = resolveAppLabel(extPkg)
        val fgPkg = if (insideSelf || extPkg.isBlank()) selfPkg else extPkg
        val fgLabel = if (insideSelf || extPkg.isBlank()) "QuickCode" else extLabel
        return VoiceContext(
            appPackage = selfPkg,
            foregroundAppLabel = fgLabel,
            foregroundAppPackage = fgPkg,
            lastExternalAppLabel = extLabel,
            lastExternalAppPackage = extPkg,
            activeTab = snap.tab.label,
            activeAgentTitle = snap.selectedAgent.title,
            openCodeNoKeyReady = snap.openCode.noKeyReady,
            openCodeModel = snap.openCode.activeModel,
            accessibilityEnabled = acc.connected,
            audioRoute = snap.audioRoute.label,
            agyLoggedIn = snap.agyHub.loggedIn,
            daemonHealthy = snap.runtime.daemonHealthy,
            localTime = nowHhMm(),
        )
    }

    private fun syncTasksIntoChat(existing: List<ChatMessageUi>, tasks: List<DelegatedTaskUi>): List<ChatMessageUi> {
        if (tasks.isEmpty()) return existing
        val taskById = tasks.associateBy { it.id }
        val updated = existing.map { msg ->
            val task = msg.linkedTaskId?.let { taskById[it] } ?: return@map msg
            val nextText = when {
                task.output.isNotBlank() -> task.output.trim()
                task.status == "running" -> "Working on task (${task.agent.id})…"
                task.status == "stopped" -> "Task stopped."
                task.error.isNotBlank() -> "Task ended with an error."
                else -> msg.text
            }
            msg.copy(
                text = nextText,
                status = task.status,
                error = task.error,
            )
        }.toMutableList()

        // Ensure tasks triggered from MCP/Agents tab also appear in chat timeline
        val linkedIds = updated.mapNotNull { it.linkedTaskId }.toSet()
        for (task in tasks.asReversed()) {
            if (task.id !in linkedIds) {
                updated.add(
                    ChatMessageUi(
                        id = "tu-${task.id}",
                        role = ChatRole.USER,
                        senderLabel = "You",
                        text = task.prompt,
                        timestamp = nowHhMm(),
                        status = "delegated",
                    ),
                )
                updated.add(
                    ChatMessageUi(
                        id = "ta-${task.id}",
                        role = ChatRole.ASSISTANT,
                        senderLabel = task.agent.title,
                        text = task.output.ifBlank { if (task.status == "running") "Working on task (${task.agent.id})…" else "" },
                        timestamp = nowHhMm(),
                        status = task.status,
                        error = task.error,
                        linkedTaskId = task.id,
                    ),
                )
            }
        }
        return updated.takeLast(80)
    }

    private fun sendPrompt(prompt: String, agentOverride: AgentKind? = null) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        if (agentOverride == null && voice.isRunning && _snapshot.value.selectedAgent == AgentKind.ANTIGRAVITY) {
            voice.sendTypedTurn(clean)
            _snapshot.update { cur ->
                cur.copy(
                    userTranscript = clean,
                    chatMessages = (cur.chatMessages + ChatMessageUi(
                        id = "m-${msgSeq.incrementAndGet()}",
                        role = ChatRole.USER,
                        senderLabel = "You",
                        text = clean,
                        timestamp = nowHhMm(),
                        status = "voice",
                    )).takeLast(80),
                )
            }
            return
        }
        val target = agentOverride ?: _snapshot.value.selectedAgent
        val ts = nowHhMm()
        val pendingMsgId = "m-${msgSeq.incrementAndGet()}"
        _snapshot.update { cur ->
            val userMsg = ChatMessageUi(
                id = "m-${msgSeq.incrementAndGet()}",
                role = ChatRole.USER,
                senderLabel = "You",
                text = clean,
                timestamp = ts,
                status = "sent",
            )
            val agentMsg = ChatMessageUi(
                id = pendingMsgId,
                role = ChatRole.ASSISTANT,
                senderLabel = target.title,
                text = "Dispatching via /mcp to ${target.id}…",
                timestamp = ts,
                status = "running",
            )
            cur.copy(chatMessages = (cur.chatMessages + userMsg + agentMsg).takeLast(80))
        }

        val t0 = System.currentTimeMillis()
        val rpc = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", System.currentTimeMillis())
            .put("method", "tools/call")
            .put(
                "params",
                JSONObject()
                    .put("name", "agent_delegate")
                    .put(
                        "arguments",
                        JSONObject()
                            .put("agent", target.id)
                            .put("workspace", "/root/workspace")
                            .put("prompt", clean),
                    ),
            )
            .toString()
        runCatching {
            val raw = postDaemon("/mcp", rpc)
            val parsedTaskId = runCatching {
                val root = JSONObject(raw)
                val rpcErr = root.optJSONObject("error")?.optString("message").orEmpty()
                if (rpcErr.isNotBlank()) error(rpcErr)
                val contentArr = root.optJSONObject("result")?.optJSONArray("content")
                val txt = contentArr?.optJSONObject(0)?.optString("text").orEmpty()
                JSONObject(txt).optString("id", "")
            }.getOrDefault("")

            _snapshot.update { cur ->
                cur.copy(
                    chatMessages = cur.chatMessages.map { m ->
                        if (m.id == pendingMsgId) {
                            m.copy(
                                linkedTaskId = parsedTaskId.ifBlank { null },
                                text = "Running ${target.id} (${parsedTaskId.ifBlank { "queued" }})…",
                                status = "running",
                            )
                        } else {
                            m
                        }
                    },
                )
            }
            recordWorked(
                title = "Delegate -> ${target.id}",
                toolName = "agent_delegate",
                status = if (parsedTaskId.isNotBlank()) "Running" else "Queued",
                elapsedMs = System.currentTimeMillis() - t0,
                detail = raw,
                linkedTaskId = parsedTaskId.ifBlank { null },
            )
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            val errMsg = err.message ?: "MCP delegation failed"
            _snapshot.update { cur ->
                cur.copy(
                    chatMessages = cur.chatMessages.map { m ->
                        if (m.id == pendingMsgId) m.copy(text = "Delegation failed", status = "failed", error = errMsg) else m
                    },
                )
            }
            recordWorked("Delegate -> ${target.id}", "agent_delegate", "Failed", System.currentTimeMillis() - t0, errMsg)
        }
    }

    private fun getDaemon(path: String): String {
        val ep = endpoint ?: error("agentd not running")
        val req = Request.Builder()
            .url(ep.baseUrl + path)
            .header("Authorization", "Bearer ${ep.token}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $body")
            return body
        }
    }

    private fun postDaemon(path: String, jsonBody: String): String {
        val ep = endpoint ?: error("agentd not running")
        val req = Request.Builder()
            .url(ep.baseUrl + path)
            .header("Authorization", "Bearer ${ep.token}")
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $body")
            return body
        }
    }

    private companion object {
        const val TAG = "QuickCodeGateway"
    }
}
