package dev.quickcode.mobile.domain

import dev.quickcode.mobile.data.browser.BrowserUiState
import dev.quickcode.mobile.data.phone.AccessibilityRuntimeState
import dev.quickcode.mobile.data.phone.VirtualScreenState
import dev.quickcode.mobile.data.studio.PtyTerminalState
import dev.quickcode.mobile.data.studio.WorkspaceFileEntry
import dev.quickcode.mobile.data.studio.WorkspaceGitStatus

enum class QuickCodeTab(val label: String) {
    VOICE("Chat"),
    PHONE("Phone"),
    BROWSER("Browser"),
    STUDIO("Files"),
    AGENTS("Agents"),
}

enum class StudioSection(val label: String) {
    FILES("Files"),
    GIT("Git"),
    CHANNELS("Channels"),
    PTY("Console"),
}

enum class AgentKind(val id: String, val title: String, val subtitle: String) {
    ANTIGRAVITY("antigravity", "Antigravity (agy)", "Google OAuth + jetski-voice-proto Live Hub"),
    OPENCODE("opencode", "OpenCode", "200+ providers, Ollama & local models"),
    CLAUDE("claude", "Claude Code", "Anthropic coding CLI"),
    CODEX("codex", "Codex", "OpenAI Codex autonomous CLI"),
    DSH("dsh", "DeepSeek Harness", "Node 26 + pnpm @deepseek-ai/dsh"),
}

enum class VoicePhase { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, INTERRUPTED }

enum class AudioOutputRoute(val label: String) {
    SPEAKER("Speaker"),
    EARPIECE("Earpiece"),
    BLUETOOTH("Bluetooth"),
}

enum class BootstrapPhase {
    CHECKING,
    DOWNLOADING,
    EXTRACTING,
    CONFIGURING,
    STARTING_DAEMON,
    READY,
    FAILED,
}

data class RuntimeStatusUi(
    val phase: BootstrapPhase = BootstrapPhase.CHECKING,
    val daemonHealthy: Boolean = false,
    val message: String = "Inspecting Ubuntu PRoot environment…",
    val progress: Float = 0f,
    val releaseName: String = "",
    val agentdPort: Int = 0,
    val agentdTokenHint: String = "",
    val error: String = "",
)

data class AgyHubUiState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val hubPort: Int = 1235,
    val csrfToken: String = "",
    val voiceReady: Boolean = false,
    val voiceState: String = "stopped",
    val loggedIn: Boolean = false,
    val email: String = "",
    val loginState: String = "idle",
    val loginUrl: String = "",
    val loginError: String = "",
    val loginBusy: Boolean = false,
    val clipboardRedirectHint: String = "",
    val lastError: String = "",
)

data class AgentCatalogItem(
    val kind: AgentKind,
    val installed: Boolean = false,
    val binaryPath: String = "",
    val version: String = "",
    val installing: Boolean = false,
    val installStage: String = "",
    val installLog: String = "",
)

data class OpenCodeUiState(
    val noKeyReady: Boolean = false,
    val activeModel: String = "opencode/big-pickle",
    val mcpConfigured: Boolean = false,
    val ollamaUrl: String = "http://127.0.0.1:11434",
    val ollamaModels: List<String> = emptyList(),
    val models: List<String> = listOf(
        "opencode/big-pickle",
        "opencode/deepseek-v4.1-flash-free",
        "opencode/mimo-v2.6-flash-free",
        "opencode/nemotron-3.5-lightning-free",
    ),
)

enum class ChatRole { USER, ASSISTANT }

data class ChatMessageUi(
    val id: String,
    val role: ChatRole,
    val senderLabel: String,
    val text: String,
    val timestamp: String,
    val status: String = "",
    val error: String = "",
    val linkedTaskId: String? = null,
)

data class DelegatedTaskUi(
    val id: String,
    val agent: AgentKind,
    val prompt: String,
    val status: String,
    val output: String = "",
    val error: String = "",
)

data class McpToolUi(
    val name: String,
    val description: String,
)

data class WorkedToolCard(
    val id: String,
    val title: String,
    val toolName: String,
    val status: String,
    val elapsedMs: Long,
    val detail: String,
    val timestamp: String = "",
    val linkedTaskId: String? = null,
    val expanded: Boolean = false,
)

data class InternalPhoneUiState(
    val installedAppsCount: Int = 0,
    val batteryPct: Int = -1,
    val network: String = "",
    val resolution: String = "",
    val lastLaunchResult: String = "",
    val quickApps: List<String> = emptyList(),
)

data class ChannelDeliveryUi(
    val channel: String,
    val text: String,
    val delivered: Boolean,
    val error: String,
)

data class ChannelBridgeUiState(
    val telegramConfigured: Boolean = false,
    val telegramChatId: String = "",
    val webhookConfigured: Boolean = false,
    val webhookUrl: String = "",
    val recentCount: Int = 0,
    val lastStatus: String = "",
    val history: List<ChannelDeliveryUi> = emptyList(),
)

internal data class QuickCodeSnapshot(
    val tab: QuickCodeTab = QuickCodeTab.VOICE,
    val studioSection: StudioSection = StudioSection.FILES,
    val selectedAgent: AgentKind = AgentKind.OPENCODE,
    val runtime: RuntimeStatusUi = RuntimeStatusUi(),
    val agyHub: AgyHubUiState = AgyHubUiState(),
    val openCode: OpenCodeUiState = OpenCodeUiState(),
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val voiceStatusText: String = "Ready",
    val audioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val voiceMuted: Boolean = false,
    val userTranscript: String = "",
    val agentTranscript: String = "",
    val catalog: List<AgentCatalogItem> = AgentKind.entries.map { AgentCatalogItem(kind = it) },
    val tasks: List<DelegatedTaskUi> = emptyList(),
    val mcpTools: List<McpToolUi> = emptyList(),
    val workedCards: List<WorkedToolCard> = emptyList(),
    val chatMessages: List<ChatMessageUi> = emptyList(),
    val voiceConsoleExpanded: Boolean = false,
    val internalPhone: InternalPhoneUiState = InternalPhoneUiState(),
    val accessibility: AccessibilityRuntimeState = AccessibilityRuntimeState(),
    val virtualScreen: VirtualScreenState = VirtualScreenState(),
    val vscreenSnapshotSeq: Long = 0L,
    val browser: BrowserUiState = BrowserUiState(),
    val pty: PtyTerminalState = PtyTerminalState(),
    val currentDir: String = "",
    val files: List<WorkspaceFileEntry> = emptyList(),
    val openFilePath: String = "",
    val openFileContent: String = "",
    val fileStatus: String = "",
    val git: WorkspaceGitStatus = WorkspaceGitStatus(),
    val gitDiffText: String = "",
    val channels: ChannelBridgeUiState = ChannelBridgeUiState(),
)

sealed interface QuickCodeIntent {
    data class SelectTab(val tab: QuickCodeTab) : QuickCodeIntent
    data class SelectStudioSection(val section: StudioSection) : QuickCodeIntent
    data class SelectAgent(val agent: AgentKind) : QuickCodeIntent
    data object RetryBootstrap : QuickCodeIntent
    data object StartAgyInstall : QuickCodeIntent
    data class InstallAgent(val agent: AgentKind) : QuickCodeIntent
    data class ConfigureOpenCode(val model: String, val ollamaUrl: String = "") : QuickCodeIntent
    data object StartGoogleLogin : QuickCodeIntent
    data object ReopenGoogleLoginUrl : QuickCodeIntent
    data class SubmitGoogleAuthInput(val input: String) : QuickCodeIntent
    data object PasteClipboardLogin : QuickCodeIntent
    data object LogoutGoogle : QuickCodeIntent
    data object StartAgyHub : QuickCodeIntent
    data object StopAgyHub : QuickCodeIntent
    data object ToggleVoiceCall : QuickCodeIntent
    data object ToggleVoiceMute : QuickCodeIntent
    data object BargeInVoice : QuickCodeIntent
    data class SelectAudioRoute(val route: AudioOutputRoute) : QuickCodeIntent
    data class SendVoiceOrAgentPrompt(val prompt: String) : QuickCodeIntent
    data class StopTask(val taskId: String) : QuickCodeIntent
    data class ToggleWorkedCard(val id: String) : QuickCodeIntent
    data class SetVoiceConsoleExpanded(val expanded: Boolean) : QuickCodeIntent
    data class TestAgent(val agent: AgentKind) : QuickCodeIntent
    data object ClearChat : QuickCodeIntent
    data object RefreshAll : QuickCodeIntent

    // Phase 2 Phone Automation + VirtualDisplay + Browser CDP
    data class LaunchAppByQuery(val query: String) : QuickCodeIntent
    data object OpenAccessibilitySettings : QuickCodeIntent
    data object OpenAppInfoSettings : QuickCodeIntent
    data object ClearAccessibilityHandoff : QuickCodeIntent
    data class SetOverlayOrbEnabled(val enabled: Boolean) : QuickCodeIntent
    data object RefreshPhoneScreenTree : QuickCodeIntent
    data class RunAccessibilityAction(
        val action: String,
        val index: Int? = null,
        val query: String? = null,
        val text: String? = null,
    ) : QuickCodeIntent
    data class ToggleVirtualScreen(val enabled: Boolean) : QuickCodeIntent
    data class NavigateVirtualScreen(val url: String) : QuickCodeIntent
    data object CaptureVirtualScreenSnapshot : QuickCodeIntent
    data class BrowserNavigate(val url: String) : QuickCodeIntent
    data class BrowserEvaluate(val expression: String) : QuickCodeIntent
    data object BrowserDomSnapshot : QuickCodeIntent
    data object BrowserCdpScreenshot : QuickCodeIntent

    // Phase 3 PTY, Files, Git, Channels
    data object StartPtySession : QuickCodeIntent
    data class SendPtyInput(val line: String) : QuickCodeIntent
    data object SendPtyCtrlC : QuickCodeIntent
    data object StopPtySession : QuickCodeIntent
    data class ListDirectory(val relPath: String) : QuickCodeIntent
    data class OpenWorkspaceFile(val relPath: String) : QuickCodeIntent
    data class SaveWorkspaceFile(val relPath: String, val content: String) : QuickCodeIntent
    data class DeleteWorkspaceFile(val relPath: String) : QuickCodeIntent
    data object GitRefresh : QuickCodeIntent
    data object GitInit : QuickCodeIntent
    data class GitCommitAll(val message: String) : QuickCodeIntent
    data object GitLoadDiff : QuickCodeIntent
    data class SaveChannelConfig(val botToken: String, val chatId: String, val webhookUrl: String) : QuickCodeIntent
    data class SendChannelTest(val channel: String, val text: String) : QuickCodeIntent
}
