package dev.quickcode.mobile.data.gateway

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import dev.quickcode.mobile.data.studio.WorkspaceStudioEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoiceEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoicePersona
import dev.quickcode.mobile.data.voice.VoiceAction
import dev.quickcode.mobile.data.voice.VoiceActionRouter
import dev.quickcode.mobile.data.voice.VoiceCallCallbacks
import dev.quickcode.mobile.data.voice.VoiceContext
import dev.quickcode.mobile.domain.AgentCatalogItem
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AttachmentKind
import dev.quickcode.mobile.domain.AttachmentUi
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.DelegatedTaskUi
import dev.quickcode.mobile.domain.McpToolUi
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.domain.RoutineUi
import dev.quickcode.mobile.domain.RuntimeStatusUi
import dev.quickcode.mobile.domain.VoicePhase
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
    private val stateStore = QuickCodeStateStore(File(appContext.filesDir, "quickcode_state_v1.json"))
    private val studioEngine = WorkspaceStudioEngine(appContext, installer)
    private val voiceActionRouter = VoiceActionRouter()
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
    private val sessionEpoch = System.currentTimeMillis()
    private val voiceDelegatedTitles = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val voiceReportedTaskIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun nextMsgId(): String = "m-$sessionEpoch-${msgSeq.incrementAndGet()}"
    private fun nowHhMm(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    @Volatile private var endpoint: AgentdEndpoint? = null

    private val _snapshot = MutableStateFlow(QuickCodeSnapshot())
    val snapshot: StateFlow<QuickCodeSnapshot> = _snapshot.asStateFlow()

    init {
        restorePersistedState()
        QuickCodeAccessibilityService.updateSelfForeground(true)
        syncDiskTruth()
        refreshInternalTelemetry()
        refreshAdbShizukuState()
        refreshFiles("")
        observeFlows()
        bindOverlayCommands()
        startBootstrapFlow()
        scope.launch { pollDaemonLoop() }
    }

    private fun restorePersistedState() {
        val saved = stateStore.load()
        voice.selectOutputRoute(saved.audioRoute)
        _snapshot.update { cur ->
            cur.copy(
                selectedAgent = saved.selectedAgent,
                audioRoute = saved.audioRoute,
                chatTextSize = saved.chatTextSize,
                openCode = cur.openCode.copy(activeModel = saved.openCodeModel, mode = saved.openCodeMode),
                agyConfig = cur.agyConfig.copy(model = saved.agyModel, mode = saved.agyMode, voiceName = saved.agyVoice),
                chatMessages = saved.chatMessages,
                routines = saved.routines,
            )
        }
    }

    private fun persistStateSnapshot() {
        val cur = _snapshot.value
        scope.launch {
            stateStore.save(
                PersistedQuickCodeState(
                    selectedAgent = cur.selectedAgent,
                    openCodeModel = cur.openCode.activeModel,
                    openCodeMode = cur.openCode.mode,
                    agyModel = cur.agyConfig.model,
                    agyMode = cur.agyConfig.mode,
                    agyVoice = cur.agyConfig.voiceName,
                    chatTextSize = cur.chatTextSize,
                    audioRoute = cur.audioRoute,
                    chatMessages = cur.chatMessages,
                    routines = cur.routines,
                ),
            )
        }
    }

    fun onAppResumed() {
        appForeground.set(true)
        QuickCodeAccessibilityService.updateSelfForeground(true)
        checkClipboardForAuthRedirect()
        refreshInternalTelemetry()
        refreshAdbShizukuState()
        scope.launch { refreshDaemonState(probeVersions = false) }
    }

    fun onAppPaused() {
        appForeground.set(false)
        QuickCodeAccessibilityService.updateSelfForeground(false)
    }

    fun dispatch(intent: QuickCodeIntent) {
        when (intent) {
            is QuickCodeIntent.SelectTab -> {
                _snapshot.update { it.copy(tab = intent.tab) }
                if (voice.isRunning) {
                    scope.launch { voice.sendSetupUpdate(QuickCodeVoicePersona.buildInstructions(buildVoiceContext())) }
                }
            }
            is QuickCodeIntent.SelectStudioSection -> _snapshot.update { it.copy(studioSection = intent.section) }
            is QuickCodeIntent.SelectAgent -> {
                userPickedAgent.set(true)
                _snapshot.update { it.copy(selectedAgent = intent.agent) }
                persistStateSnapshot()
                if (voice.isRunning) {
                    scope.launch { voice.sendSetupUpdate(QuickCodeVoicePersona.buildInstructions(buildVoiceContext())) }
                }
            }
            is QuickCodeIntent.RetryBootstrap -> startBootstrapFlow()
            is QuickCodeIntent.StartAgyInstall -> scope.launch { requestInstall(AgentKind.ANTIGRAVITY) }
            is QuickCodeIntent.InstallAgent -> scope.launch { requestInstall(intent.agent) }
            is QuickCodeIntent.SetChatTextSize -> {
                _snapshot.update { it.copy(chatTextSize = intent.size) }
                persistStateSnapshot()
            }
            is QuickCodeIntent.ConfigureOpenCode -> scope.launch { configureOpenCode(intent) }
            is QuickCodeIntent.ConfigureAgy -> scope.launch { configureAgy(intent) }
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
                voice.bargeIn()
                _snapshot.update { it.copy(voicePhase = VoicePhase.INTERRUPTED, voiceStatusText = "Interrupted (<20 ms flush)") }
            }
            is QuickCodeIntent.SelectAudioRoute -> {
                voice.selectOutputRoute(intent.route)
                _snapshot.update { it.copy(audioRoute = intent.route) }
                persistStateSnapshot()
            }
            is QuickCodeIntent.SendVoiceOrAgentPrompt -> scope.launch { sendPrompt(intent.prompt) }
            is QuickCodeIntent.StopTask -> scope.launch {
                val body = JSONObject().put("task_id", intent.taskId).toString()
                runCatching { postDaemon("/api/agents/tasks/stop", body) }
                refreshDaemonState(probeVersions = false)
            }
            is QuickCodeIntent.TestAgent -> scope.launch {
                _snapshot.update { it.copy(selectedAgent = intent.agent) }
                sendPrompt("Respond briefly with OK and confirm your CLI works in this workspace.", intent.agent)
            }
            is QuickCodeIntent.ClearChat -> {
                _snapshot.update { it.copy(chatMessages = emptyList(), pendingAttachments = emptyList()) }
                persistStateSnapshot()
            }
            is QuickCodeIntent.RefreshAll -> scope.launch {
                syncDiskTruth()
                refreshInternalTelemetry()
                refreshFiles(_snapshot.value.currentDir)
                refreshDaemonState(probeVersions = true)
            }

            // Phase 2
            is QuickCodeIntent.LaunchAppByQuery -> {
                val res = internalPhone.openApp(intent.query)
                val msg = res.fold(
                    onSuccess = { "Opened ${it.label} (${it.packageName})" },
                    onFailure = { "Open failed: ${it.message}" },
                )
                _snapshot.update { it.copy(internalPhone = it.internalPhone.copy(lastLaunchResult = msg)) }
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
                svc.findActAndProve(
                    action = intent.action,
                    targetIndex = intent.index,
                    query = intent.query,
                    text = intent.text,
                )
            }
            // Phase 3 Files, Git, Attachments & Daily Routines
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
                studioEngine.writeFile(intent.relPath, intent.content).fold(
                    onSuccess = {
                        _snapshot.update { it.copy(openFilePath = intent.relPath, openFileContent = intent.content, fileStatus = "Saved ${intent.relPath}") }
                        refreshFiles(_snapshot.value.currentDir)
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
                val gs = studioEngine.gitInit()
                _snapshot.update { it.copy(git = gs) }
            }
            is QuickCodeIntent.GitCommitAll -> scope.launch {
                val gs = studioEngine.gitCommitAll(intent.message)
                _snapshot.update { it.copy(git = gs) }
            }
            is QuickCodeIntent.GitLoadDiff -> scope.launch {
                val diff = studioEngine.gitDiff()
                _snapshot.update { it.copy(gitDiffText = diff) }
            }
            is QuickCodeIntent.GitSaveRemote -> scope.launch {
                _snapshot.update { it.copy(git = it.git.copy(busy = true)) }
                val gs = studioEngine.gitConfigureGitHub(intent.remoteUrl, intent.userName, intent.userEmail, intent.token)
                _snapshot.update { it.copy(git = gs.copy(busy = false)) }
            }
            is QuickCodeIntent.GitPull -> scope.launch {
                _snapshot.update { it.copy(git = it.git.copy(busy = true)) }
                val gs = studioEngine.gitPull()
                _snapshot.update { it.copy(git = gs.copy(busy = false)) }
                refreshFiles(_snapshot.value.currentDir)
            }
            is QuickCodeIntent.GitPush -> scope.launch {
                _snapshot.update { it.copy(git = it.git.copy(busy = true)) }
                val gs = studioEngine.gitPush()
                _snapshot.update { it.copy(git = gs.copy(busy = false)) }
            }
            is QuickCodeIntent.OpenGitHubTokenPage -> {
                openUrlInBrowser("https://github.com/settings/tokens/new?scopes=repo&description=QuickCode")
            }
            is QuickCodeIntent.RefreshAdbShizuku -> refreshAdbShizukuState()
            is QuickCodeIntent.OpenShizukuApp -> internalPhone.openShizukuApp()
            is QuickCodeIntent.OpenWirelessDebugging -> internalPhone.openWirelessDebugging()
            is QuickCodeIntent.RunAdbConnect -> scope.launch { runAdbConnect(intent.address, intent.pairCode) }
            is QuickCodeIntent.InstallAdbTools -> scope.launch { installAdbInProot() }
            is QuickCodeIntent.AddAttachment -> {
                val item = AttachmentUi(
                    id = "att-${cardSeq.incrementAndGet()}",
                    label = intent.label,
                    contentOrUri = intent.contentOrUri,
                    kind = intent.kind,
                )
                _snapshot.update { cur ->
                    val filtered = cur.pendingAttachments.filterNot { it.label == item.label && it.contentOrUri == item.contentOrUri }
                    cur.copy(pendingAttachments = (filtered + item).takeLast(4))
                }
            }
            is QuickCodeIntent.RemoveAttachment -> _snapshot.update { cur ->
                cur.copy(pendingAttachments = cur.pendingAttachments.filterNot { it.id == intent.id })
            }
            is QuickCodeIntent.RunRoutine -> scope.launch { runRoutine(intent.routineId) }
            is QuickCodeIntent.AddRoutine -> {
                val cleanTitle = intent.title.trim()
                val cleanPrompt = intent.prompt.trim()
                if (cleanTitle.isNotEmpty() && cleanPrompt.isNotEmpty()) {
                    _snapshot.update { cur ->
                        cur.copy(
                            routines = cur.routines + RoutineUi(
                                id = "custom-${System.currentTimeMillis()}",
                                title = cleanTitle,
                                prompt = cleanPrompt,
                                category = intent.category.ifBlank { "Daily" },
                            ),
                        )
                    }
                    persistStateSnapshot()
                }
            }
            is QuickCodeIntent.DeleteRoutine -> {
                _snapshot.update { cur ->
                    cur.copy(routines = cur.routines.filterNot { it.id == intent.routineId })
                }
                persistStateSnapshot()
            }
            is QuickCodeIntent.UpdatePermissions -> _snapshot.update { cur ->
                if (cur.micGranted == intent.micGranted && cur.notificationsGranted == intent.notificationsGranted) {
                    cur
                } else {
                    cur.copy(micGranted = intent.micGranted, notificationsGranted = intent.notificationsGranted)
                }
            }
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

    private fun readClipboardRedirect(): String? = runCatching {
        val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return@runCatching null
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim()
            ?: return@runCatching null
        val looksLikeOAuth = text.contains("code=", ignoreCase = true) ||
            text.startsWith("http://127.0.0.1") ||
            text.startsWith("http://localhost") ||
            text.startsWith("4/")
        text.takeIf { looksLikeOAuth }
    }.getOrNull()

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
        scope.launch {
            var lastDigestSent = ""
            var lastScreenPushMs = 0L
            QuickCodeAccessibilityService.state.collect { acc ->
                val prev = _snapshot.value.accessibility
                _snapshot.update { it.copy(accessibility = acc) }
                if (voice.isRunning) {
                    val fgOrConnChanged = prev.foregroundPackage != acc.foregroundPackage || prev.connected != acc.connected
                    val digest = if (acc.connected && !acc.inSelfApp) {
                        VoiceActionRouter.formatCompactScreenDigest(acc.nodes)
                    } else {
                        ""
                    }
                    val digestChanged = digest != lastDigestSent
                    val now = System.currentTimeMillis()
                    if (fgOrConnChanged || (digestChanged && (now - lastScreenPushMs >= 750L))) {
                        lastDigestSent = digest
                        lastScreenPushMs = now
                        voice.sendSetupUpdate(QuickCodeVoicePersona.buildInstructions(buildVoiceContext()))
                    }
                }
            }
        }
    }

    private fun bindOverlayCommands() {
        QuickCodeAccessibilityService.onOverlayCommand = { cmd ->
            scope.launch {
                when {
                    cmd == "__toggle_voice__" -> toggleVoiceCall()
                    cmd.startsWith("open ", ignoreCase = true) -> dispatch(QuickCodeIntent.LaunchAppByQuery(cmd.drop(5)))
                    cmd.startsWith("tap ", ignoreCase = true) || cmd.startsWith("tap #", ignoreCase = true) -> {
                        val idx = cmd.drop(4).trim().removePrefix("#").trim().toIntOrNull()
                        if (idx != null) {
                            dispatch(QuickCodeIntent.RunAccessibilityAction("click", index = idx))
                        } else {
                            Log.w(TAG, "Overlay tap ignored: expected 'tap #N'")
                        }
                    }
                    cmd.startsWith("type ", ignoreCase = true) -> {
                        val payload = cmd.drop(5).trim()
                        val target = payload.substringBefore(' ', "").removePrefix("#").toIntOrNull()
                        val text = if (target != null) payload.substringAfter(' ', "").trim() else ""
                        if (target != null && text.isNotBlank()) {
                            dispatch(QuickCodeIntent.RunAccessibilityAction("type", index = target, text = text))
                        } else {
                            Log.w(TAG, "Overlay type ignored: expected 'type #N <text>'")
                        }
                    }
                    cmd.equals("back", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("back"))
                    cmd.equals("home", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("home"))
                    cmd.equals("recents", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("recents"))
                    cmd.equals("scroll", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("scroll_down"))
                    cmd.equals("scroll up", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("scroll_up"))
                    cmd.equals("scroll down", ignoreCase = true) -> dispatch(QuickCodeIntent.RunAccessibilityAction("scroll_down"))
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
            val s = _snapshot.value
            val busy = s.tasks.any { it.status == "running" } ||
                s.catalog.any { it.installing } ||
                s.agyHub.loginState == "pending" ||
                s.voicePhase != VoicePhase.IDLE
            delay(if (busy) 1500 else 4000)
            syncDiskTruth()
            if (endpoint != null) {
                refreshDaemonState(probeVersions = !busy)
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
        val prevChat = _snapshot.value.chatMessages
        val openCodeRaw = runCatching { getDaemon("/api/opencode/config") }.getOrNull()
        val agyCfgRaw = runCatching { getDaemon("/api/agy/config") }.getOrNull()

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
                    cur.copy(
                        catalog = catalog.ifEmpty { cur.catalog },
                        tasks = tasks,
                        chatMessages = mergedChat,
                        agyHub = cur.agyHub.copy(installed = cur.agyHub.installed || agyInstalled),
                    )
                }
                notifyVoiceForCompletedTasks(tasks)
                if (_snapshot.value.chatMessages != prevChat) {
                    persistStateSnapshot()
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
                            mode = ocJson.optString("mode", cur.openCode.mode).ifBlank { cur.openCode.mode },
                            mcpConfigured = ocJson.optBoolean("mcp_configured", cur.openCode.mcpConfigured),
                            ollamaUrl = ocJson.optString("ollama_url", cur.openCode.ollamaUrl).ifBlank { cur.openCode.ollamaUrl },
                            ollamaModels = ollamaList,
                            models = modelsList.ifEmpty { cur.openCode.models },
                            customProvider = ocJson.optString("custom_provider", cur.openCode.customProvider).ifBlank { cur.openCode.customProvider },
                            customBaseUrl = ocJson.optString("custom_base_url", cur.openCode.customBaseUrl),
                            hasCustomKey = ocJson.optBoolean("has_custom_key", cur.openCode.hasCustomKey),
                            apiKeyHint = ocJson.optString("api_key_hint", cur.openCode.apiKeyHint),
                        ),
                    )
                }
            }
        }

        if (agyCfgRaw != null) {
            runCatching {
                val j = JSONObject(agyCfgRaw)
                val modelsArr = j.optJSONArray("available_models")
                val modesArr = j.optJSONArray("available_modes")
                val voicesArr = j.optJSONArray("available_voices")
                _snapshot.update { cur ->
                    cur.copy(
                        agyConfig = cur.agyConfig.copy(
                            model = j.optString("model", cur.agyConfig.model),
                            mode = j.optString("mode", cur.agyConfig.mode).ifBlank { cur.agyConfig.mode },
                            voiceName = j.optString("voice_name", cur.agyConfig.voiceName).ifBlank { cur.agyConfig.voiceName },
                            availableModels = modelsArr?.let { a -> List(a.length()) { a.optString(it) } } ?: cur.agyConfig.availableModels,
                            availableModes = modesArr?.let { a -> List(a.length()) { a.optString(it) } }?.filter { it.isNotBlank() }?.ifEmpty { cur.agyConfig.availableModes } ?: cur.agyConfig.availableModes,
                            availableVoices = voicesArr?.let { a -> List(a.length()) { a.optString(it) } }?.filter { it.isNotBlank() }?.ifEmpty { cur.agyConfig.availableVoices } ?: cur.agyConfig.availableVoices,
                        ),
                    )
                }
            }
        }
        syncKeepAliveService()
    }

    private fun configureOpenCode(intent: QuickCodeIntent.ConfigureOpenCode) {
        val cleanModel = intent.model.trim()
        runCatching {
            val body = JSONObject()
                .put("model", cleanModel)
                .put("ollama_url", intent.ollamaUrl.trim())
                .put("mode", intent.mode.trim())
                .put("custom_provider", intent.customProvider.trim())
                .put("custom_base_url", intent.customBaseUrl.trim())
                .put("custom_api_key", intent.customApiKey.trim())
                .put("clear_custom_key", intent.clearCustomKey)
                .toString()
            postDaemon("/api/opencode/config", body)
            _snapshot.update { cur ->
                cur.copy(
                    openCode = cur.openCode.copy(
                        activeModel = cleanModel.ifBlank { cur.openCode.activeModel },
                        mode = intent.mode.ifBlank { cur.openCode.mode },
                    ),
                )
            }
            persistStateSnapshot()
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            Log.w(TAG, "OpenCode config failed: ${err.message}")
        }
    }

    private fun configureAgy(intent: QuickCodeIntent.ConfigureAgy) {
        runCatching {
            val body = JSONObject()
                .put("model", intent.model.trim())
                .put("mode", intent.mode.trim())
                .put("voice_name", intent.voiceName.trim())
                .toString()
            postDaemon("/api/agy/config", body)
            _snapshot.update { cur ->
                cur.copy(
                    agyConfig = cur.agyConfig.copy(
                        model = intent.model.trim(),
                        mode = intent.mode.ifBlank { cur.agyConfig.mode },
                        voiceName = intent.voiceName.ifBlank { cur.agyConfig.voiceName },
                    ),
                )
            }
            persistStateSnapshot()
            refreshDaemonState(probeVersions = false)
        }.onFailure { err ->
            Log.w(TAG, "Agy config failed: ${err.message}")
        }
    }

    private fun refreshAdbShizukuState() {
        val shizukuInstalled = internalPhone.isShizukuInstalled()
        val shizukuRunning = internalPhone.isShizukuRunning()
        val adbBin = listOf("usr/bin/adb", "usr/local/bin/adb")
            .any { File(installer.layout.rootfs, it).exists() }
        _snapshot.update { cur ->
            cur.copy(
                adbBridge = cur.adbBridge.copy(
                    shizukuInstalled = shizukuInstalled,
                    shizukuRunning = shizukuRunning,
                    adbInstalled = adbBin,
                ),
            )
        }
    }

    private fun installAdbInProot() {
        _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = true, adbOutput = "Installing adb inside PRoot…")) }
        runCatching {
            val body = JSONObject().put("command", "export DEBIAN_FRONTEND=noninteractive && apt-get update -qq && apt-get install -y -qq adb && adb version").toString()
            val raw = postDaemon("/api/shell/exec", body)
            val obj = JSONObject(raw)
            val out = obj.optString("output", raw).trim()
            refreshAdbShizukuState()
            _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = false, adbOutput = out.ifBlank { "adb install finished" })) }
        }.onFailure { err ->
            _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = false, adbOutput = "Install failed: ${err.message}")) }
        }
    }

    private fun runAdbConnect(address: String, pairCode: String) {
        val cleanAddr = address.trim()
        if (cleanAddr.isBlank()) {
            refreshAdbShizukuState()
            _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(adbOutput = "Enter host:port from Wireless Debugging")) }
            return
        }
        val cleanCode = pairCode.trim()
        val cmd = buildString {
            if (!File(installer.layout.rootfs, "usr/bin/adb").exists()) {
                append("echo 'adb not installed in PRoot — tap Install ADB first' && exit 1")
            } else {
                if (cleanCode.isNotBlank()) {
                    append("adb pair '").append(cleanAddr.replace("'", "")).append("' '").append(cleanCode.replace("'", "")).append("' && ")
                } else {
                    append("adb connect '").append(cleanAddr.replace("'", "")).append("' && ")
                }
                append("adb devices -l")
            }
        }
        _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = true)) }
        runCatching {
            val raw = postDaemon("/api/shell/exec", JSONObject().put("command", cmd).toString())
            val obj = JSONObject(raw)
            val out = obj.optString("output", raw).trim()
            _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = false, adbOutput = out)) }
        }.onFailure { err ->
            _snapshot.update { it.copy(adbBridge = it.adbBridge.copy(busy = false, adbOutput = "ADB error: ${err.message}")) }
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
        runCatching {
            val body = JSONObject().put("agent", kind.id).toString()
            postDaemon("/api/agents/install", body)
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
        voiceActionRouter.reset()
        voiceDelegatedTitles.clear()
        voiceReportedTaskIds.clear()
        val latestHub = _snapshot.value.agyHub
        val hubUrl = "http://127.0.0.1:${latestHub.hubPort}"
        voice.startCall(
            hubBaseUrl = hubUrl,
            csrfToken = latestHub.csrfToken,
            voiceName = _snapshot.value.agyConfig.voiceName.ifBlank { "Fola" },
            personaProvider = { QuickCodeVoicePersona.buildInstructions(buildVoiceContext()) },
            callbacks = VoiceCallCallbacks(
                onPhase = { phase, detail ->
                    _snapshot.update { it.copy(voicePhase = phase, voiceStatusText = detail) }
                },
                onUserTranscript = { text, isFinal ->
                    val clean = text.trim()
                    val statusVal = if (isFinal) "voice" else "voice-interim"
                    _snapshot.update { cur ->
                        val last = cur.chatMessages.lastOrNull()
                        val updatePrevious = last != null &&
                            last.role == ChatRole.USER &&
                            last.senderLabel == "You (Voice)" &&
                            (last.status == "voice-interim" ||
                                (!isFinal && (clean.startsWith(last.text) || last.text.startsWith(clean))))
                        val updated = when {
                            clean.isEmpty() -> cur.chatMessages
                            updatePrevious && last != null -> cur.chatMessages.dropLast(1) + last.copy(
                                text = clean,
                                timestamp = nowHhMm(),
                                status = statusVal,
                            )
                            last?.role == ChatRole.USER && last.senderLabel == "You (Voice)" && last.text == clean -> cur.chatMessages
                            else -> (cur.chatMessages + ChatMessageUi(
                                id = nextMsgId(),
                                role = ChatRole.USER,
                                senderLabel = "You (Voice)",
                                text = clean,
                                timestamp = nowHhMm(),
                                status = statusVal,
                            )).takeLast(60)
                        }
                        cur.copy(userTranscript = text, chatMessages = updated)
                    }
                    if (isFinal && clean.isNotEmpty()) {
                        persistStateSnapshot()
                        voiceActionRouter.routeUserUtterance(clean)?.let { act ->
                            scope.launch { executeVoiceAction(act) }
                        }
                    }
                },
                onAgentTranscript = { text ->
                    val clean = VoiceActionRouter.stripControlTags(text)
                    _snapshot.update { cur ->
                        val last = cur.chatMessages.lastOrNull()
                        val updated = if (clean.isNotEmpty()) {
                            if (last != null && last.role == ChatRole.ASSISTANT && last.senderLabel == "Gemini Live Voice" && last.status == "voice") {
                                val merged = when {
                                    clean.startsWith(last.text) -> clean
                                    last.text.endsWith(clean) -> last.text
                                    else -> "${last.text.trimEnd()} ${clean.trimStart()}"
                                }
                                cur.chatMessages.dropLast(1) + last.copy(text = merged, timestamp = nowHhMm())
                            } else {
                                (cur.chatMessages + ChatMessageUi(
                                    id = nextMsgId(),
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
                        cur.copy(agentTranscript = clean, chatMessages = updated)
                    }
                    val directives = voiceActionRouter.routeModelDirective(text)
                    if (directives.isNotEmpty()) {
                        scope.launch {
                            directives.forEach { act -> executeVoiceAction(act) }
                        }
                    }
                },
                onError = { err ->
                    _snapshot.update { it.copy(voicePhase = VoicePhase.IDLE, voiceStatusText = err) }
                    persistStateSnapshot()
                },
            ),
        )
    }

    private fun notifyVoiceForCompletedTasks(tasks: List<DelegatedTaskUi>) {
        if (!voice.isRunning || voiceDelegatedTitles.isEmpty()) return
        for (task in tasks) {
            val title = voiceDelegatedTitles[task.id] ?: continue
            if (task.status !in setOf("completed", "failed", "stopped")) continue
            if (!voiceReportedTaskIds.add(task.id)) continue
            val detail = (task.output.ifBlank { task.error }).ifBlank { task.status }.trim().take(650)
            voice.sendTypedTurn(
                "[TASK_RESULT] Task '$title' (${task.agent.title}) ${task.status}. Concise summary to share in voice: $detail",
            )
        }
    }

    private suspend fun executeVoiceAction(action: VoiceAction) {
        when (action) {
            is VoiceAction.OpenApp -> {
                val res = internalPhone.openApp(action.query)
                val summary = res.fold(
                    onSuccess = { "Opened ${it.label}" },
                    onFailure = { "Could not open ${action.query}: ${it.message}" },
                )
                appendSystemActionMessage(summary, ok = res.isSuccess)
                if (voice.isRunning) {
                    voice.sendSetupUpdate(QuickCodeVoicePersona.buildInstructions(buildVoiceContext()))
                }
            }
            is VoiceAction.PhoneNav -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — enable QuickCode Smart Automation in Phone tab", ok = false)
                    return
                }
                val res = svc.findActAndProve(action = action.action)
                appendSystemActionMessage(res.fold({ "Executed ${action.action}: $it" }, { it.message ?: "Action failed" }), ok = res.isSuccess)
            }
            is VoiceAction.Scroll -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — cannot scroll", ok = false)
                    return
                }
                val res = svc.findActAndProve(action = action.direction)
                appendSystemActionMessage(res.fold({ "Scrolled (${action.direction})" }, { it.message ?: "Scroll failed" }), ok = res.isSuccess)
            }
            is VoiceAction.TapText -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — cannot tap '${action.query}'", ok = false)
                    return
                }
                val (idx, q) = VoiceActionRouter.parseTargetIndex(action.query)
                val res = svc.findActAndProve(action = "click", targetIndex = idx, query = q)
                appendSystemActionMessage(res.fold({ "Tapped '${action.query}'" }, { it.message ?: "Tap failed" }), ok = res.isSuccess)
            }
            is VoiceAction.TapAt -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — cannot tap screen", ok = false)
                    return
                }
                val coords = "${action.x.toInt()},${action.y.toInt()}"
                val res = svc.findActAndProve(action = "tap_xy", query = coords)
                appendSystemActionMessage(res.fold({ "Tapped ($coords)" }, { it.message ?: "Tap failed" }), ok = res.isSuccess)
            }
            is VoiceAction.TypeText -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — cannot type into field", ok = false)
                    return
                }
                val (idx, q) = VoiceActionRouter.parseTargetIndex(action.query)
                val res = svc.findActAndProve(action = "type", targetIndex = idx, query = q, text = action.text)
                val targetDesc = action.query?.let { "'$it'" } ?: "active field"
                appendSystemActionMessage(
                    res.fold({ "Updated $targetDesc -> \"${action.text}\"" }, { it.message ?: "Type failed" }),
                    ok = res.isSuccess,
                )
            }
            is VoiceAction.ReadScreen -> {
                val svc = QuickCodeAccessibilityService.instance
                if (svc == null) {
                    appendSystemActionMessage("Accessibility off — cannot read active screen", ok = false)
                    if (voice.isRunning) {
                        voice.sendTypedTurn("[SCREEN_CONTEXT] Accessibility service is currently disabled on this Android device.")
                    }
                    return
                }
                val nodes = svc.refreshTreeInternal()
                val fg = QuickCodeAccessibilityService.state.value.foregroundPackage.ifBlank { appContext.packageName }
                val summary = nodes.filter { it.clickable || it.editable || it.label.isNotBlank() }
                    .take(10)
                    .joinToString("; ") { "#${it.index} ${it.label.take(40)} (${if (it.editable) "edit" else if (it.clickable) "tap" else "text"})" }
                    .ifBlank { "no interactive nodes visible" }
                appendSystemActionMessage("Screen ($fg): $summary", ok = true)
                if (voice.isRunning) {
                    voice.sendTypedTurn("[SCREEN_CONTEXT] Foreground=$fg. Elements: $summary")
                }
            }
            is VoiceAction.DelegateCoding -> {
                val snap = _snapshot.value
                val resolved = VoiceActionRouter.resolveTargetAgent(
                    requestedHint = "auto",
                    catalog = snap.catalog,
                    selectedAgent = snap.selectedAgent,
                    openCodeNoKeyReady = snap.openCode.noKeyReady,
                    agyLoggedIn = snap.agyHub.loggedIn,
                )
                sendPrompt(
                    prompt = action.prompt,
                    agentOverride = resolved,
                    forceAgentDelegate = true,
                    trackForVoiceFeedback = true,
                )
            }
            is VoiceAction.DelegateStructuredTask -> {
                val snap = _snapshot.value
                val resolved = VoiceActionRouter.resolveTargetAgent(
                    requestedHint = action.agentHint,
                    catalog = snap.catalog,
                    selectedAgent = snap.selectedAgent,
                    openCodeNoKeyReady = snap.openCode.noKeyReady,
                    agyLoggedIn = snap.agyHub.loggedIn,
                )
                sendPrompt(
                    prompt = action.prompt,
                    agentOverride = resolved,
                    forceAgentDelegate = true,
                    taskTitleOverride = action.title,
                    trackForVoiceFeedback = true,
                )
            }
            is VoiceAction.RunRoutine -> {
                val match = _snapshot.value.routines.firstOrNull {
                    it.title.contains(action.query, ignoreCase = true) || it.id.contains(action.query, ignoreCase = true)
                } ?: _snapshot.value.routines.firstOrNull()
                if (match != null) {
                    runRoutine(match.id)
                }
            }
        }
    }

    private fun appendSystemActionMessage(text: String, ok: Boolean) {
        _snapshot.update { cur ->
            val updated = (cur.chatMessages + ChatMessageUi(
                id = nextMsgId(),
                role = ChatRole.ASSISTANT,
                senderLabel = "Automation",
                text = text,
                timestamp = nowHhMm(),
                status = if (ok) "completed" else "failed",
            )).takeLast(60)
            cur.copy(chatMessages = updated)
        }
        persistStateSnapshot()
    }

    private fun runRoutine(routineId: String) {
        val routine = _snapshot.value.routines.firstOrNull { it.id == routineId } ?: return
        val stamped = nowHhMm()
        _snapshot.update { cur ->
            cur.copy(
                tab = QuickCodeTab.VOICE,
                routines = cur.routines.map { r -> if (r.id == routineId) r.copy(lastRunAt = stamped) else r },
            )
        }
        persistStateSnapshot()
        if (routine.id == "routine-chrome-check") {
            dispatch(QuickCodeIntent.LaunchAppByQuery("Chrome"))
            val accOn = QuickCodeAccessibilityService.state.value.connected
            appendSystemActionMessage(
                if (accOn) "Opened Chrome • Accessibility Find -> Act -> Prove active"
                else "Opened Chrome • Accessibility is currently off (enable in Phone tab for screen inspection)",
                ok = true,
            )
        } else {
            sendPrompt(routine.prompt, forceAgentDelegate = true)
        }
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

        val usableAgents = snap.catalog.filter { item ->
            when (item.kind) {
                AgentKind.OPENCODE -> item.installed || snap.openCode.noKeyReady
                AgentKind.ANTIGRAVITY -> item.installed && snap.agyHub.loggedIn
                else -> item.installed
            }
        }
        val agentsSummary = usableAgents.joinToString(", ") { item ->
            when (item.kind) {
                AgentKind.OPENCODE -> "opencode (ready, model=${snap.openCode.activeModel})"
                AgentKind.ANTIGRAVITY -> "antigravity (Google OAuth signed in)"
                else -> item.kind.id
            }
        }.ifBlank { "none ready yet — suggest installing OpenCode or signing in for Antigravity" }

        val screenDigest = if (acc.connected && !insideSelf) {
            VoiceActionRouter.formatCompactScreenDigest(acc.nodes)
        } else {
            ""
        }

        return VoiceContext(
            appPackage = selfPkg,
            foregroundAppLabel = fgLabel,
            foregroundAppPackage = fgPkg,
            lastExternalAppLabel = extLabel,
            lastExternalAppPackage = extPkg,
            activeTab = snap.tab.label,
            activeAgentTitle = snap.selectedAgent.title,
            usableAgentIds = usableAgents.map { it.kind.id },
            installedAgentsSummary = agentsSummary,
            openCodeNoKeyReady = snap.openCode.noKeyReady,
            openCodeModel = snap.openCode.activeModel,
            accessibilityEnabled = acc.connected,
            screenElementsSummary = screenDigest,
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
            if (msg.status in setOf("completed", "failed", "stopped")) return@map msg
            val task = msg.linkedTaskId?.let { taskById[it] } ?: return@map msg
            val nextText = when {
                task.output.isNotBlank() -> task.output.trim()
                task.status == "running" -> ""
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
                        text = task.output.trim(),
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

    private fun sendPrompt(
        prompt: String,
        agentOverride: AgentKind? = null,
        forceAgentDelegate: Boolean = false,
        taskTitleOverride: String? = null,
        trackForVoiceFeedback: Boolean = false,
    ) {
        val clean = prompt.trim()
        val attachments = _snapshot.value.pendingAttachments
        if (clean.isEmpty() && attachments.isEmpty()) return

        val displayUserText = buildString {
            if (!taskTitleOverride.isNullOrBlank()) {
                append("**Task Brief · ${taskTitleOverride.trim()}**\n")
            }
            if (attachments.isNotEmpty()) {
                append(attachments.joinToString(" ") { "[${it.kind.label}: ${it.label}]" })
                if (clean.isNotEmpty()) append("\n")
            }
            append(clean)
        }
        val agentPrompt = buildString {
            append(clean.ifEmpty { "Inspect the attached content and help with it." })
            if (attachments.isNotEmpty()) {
                append("\n\nAttached context:")
                attachments.forEach { att ->
                    append("\n--- ${att.label} (${att.kind.label}) ---\n")
                    append(att.contentOrUri.take(3500))
                }
            }
        }
        if (attachments.isNotEmpty()) {
            _snapshot.update { it.copy(pendingAttachments = emptyList()) }
        }

        if (!forceAgentDelegate && agentOverride == null && voice.isRunning && _snapshot.value.selectedAgent == AgentKind.ANTIGRAVITY) {
            voice.sendTypedTurn(agentPrompt)
            _snapshot.update { cur ->
                cur.copy(
                    userTranscript = displayUserText,
                    chatMessages = (cur.chatMessages + ChatMessageUi(
                        id = nextMsgId(),
                        role = ChatRole.USER,
                        senderLabel = "You",
                        text = displayUserText,
                        timestamp = nowHhMm(),
                        status = "voice",
                    )).takeLast(80),
                )
            }
            persistStateSnapshot()
            return
        }
        val selected = agentOverride ?: _snapshot.value.selectedAgent
        val target = if (agentOverride == null && !forceAgentDelegate && selected == AgentKind.ANTIGRAVITY) {
            AgentKind.ANTIGRAVITY
        } else {
            selected
        }
        val ts = nowHhMm()
        val pendingMsgId = nextMsgId()
        val senderLabel = if (taskTitleOverride != null) "Task Brief (Voice)" else "You"
        _snapshot.update { cur ->
            val userMsg = ChatMessageUi(
                id = nextMsgId(),
                role = ChatRole.USER,
                senderLabel = senderLabel,
                text = displayUserText,
                timestamp = ts,
                status = "sent",
            )
            val agentMsg = ChatMessageUi(
                id = pendingMsgId,
                role = ChatRole.ASSISTANT,
                senderLabel = target.title,
                text = "",
                timestamp = ts,
                status = "running",
            )
            cur.copy(chatMessages = (cur.chatMessages + userMsg + agentMsg).takeLast(80))
        }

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
                            .put("prompt", agentPrompt),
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
            if (trackForVoiceFeedback && parsedTaskId.isNotBlank()) {
                voiceDelegatedTitles[parsedTaskId] = taskTitleOverride?.ifBlank { clean.take(48) } ?: clean.take(48)
            }

            _snapshot.update { cur ->
                cur.copy(
                    chatMessages = cur.chatMessages.map { m ->
                        if (m.id == pendingMsgId) {
                            m.copy(
                                linkedTaskId = parsedTaskId.ifBlank { null },
                                status = "running",
                            )
                        } else {
                            m
                        }
                    },
                )
            }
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
            persistStateSnapshot()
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
