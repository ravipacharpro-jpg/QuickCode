package dev.quickcode.mobile.domain

import dev.quickcode.mobile.data.phone.AccessibilityRuntimeState
import dev.quickcode.mobile.data.studio.PtyTerminalState
import dev.quickcode.mobile.data.studio.WorkspaceFileEntry
import dev.quickcode.mobile.data.studio.WorkspaceGitStatus

enum class QuickCodeTab(val label: String) {
    VOICE("Chat"),
    PHONE("Phone"),
    STUDIO("Files"),
    AGENTS("Agents"),
}

enum class StudioSection(val label: String) {
    FILES("Files"),
    GIT("Git"),
}

enum class AttachmentKind(val label: String) {
    IMAGE("Image"),
    FILE("File"),
    SHARED_TEXT("Shared"),
}

data class AttachmentUi(
    val id: String,
    val label: String,
    val contentOrUri: String,
    val kind: AttachmentKind,
)

data class RoutineUi(
    val id: String,
    val title: String,
    val prompt: String,
    val category: String = "Daily",
    val lastRunAt: String = "",
)

enum class AgentKind(val id: String, val title: String, val subtitle: String) {
    ANTIGRAVITY("antigravity", "Antigravity (agy)", "Google OAuth + jetski-voice-proto Live Hub"),
    OPENCODE("opencode", "OpenCode", "200+ providers, Ollama & local models"),
    CLAUDE("claude", "Claude Code", "Anthropic coding CLI"),
    CODEX("codex", "Codex", "OpenAI Codex autonomous CLI"),
    DSH("dsh", "DeepSeek Harness", "Node 26 + pnpm @deepseek-ai/dsh"),
}

enum class VoicePhase { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, INTERRUPTED }

enum class ChatTextSize(val id: String, val label: String, val sp: Float, val lineHeightSp: Float) {
    COMPACT("compact", "Compact", 12.5f, 17.5f),
    DEFAULT("default", "Default", 13.5f, 19.0f),
    LARGE("large", "Large", 15.5f, 22.0f),
}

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

data class AgyAccountUi(
    val email: String,
    val addedAt: String = "",
    val active: Boolean = false,
)

data class PendingApprovalUi(
    val id: String,
    val cascadeId: String,
    val trajectoryId: String,
    val stepIndex: Int,
    val kind: String,
    val title: String,
    val reason: String,
    val detail: String = "",
    val suggestedKey: String = "",
)

data class AlwaysAllowRuleUi(
    val key: String,
    val label: String,
    val addedAt: String = "",
)

data class AutoFillProfileUi(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val city: String = "",
    val address: String = "",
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
    val accounts: List<AgyAccountUi> = emptyList(),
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
    val mode: String = "build",
    val effort: String = "medium",
    val mcpConfigured: Boolean = false,
    val ollamaUrl: String = "http://127.0.0.1:11434",
    val ollamaModels: List<String> = emptyList(),
    val models: List<String> = listOf(
        "opencode/big-pickle",
        "opencode/deepseek-v4.1-flash-free",
        "opencode/mimo-v2.6-flash-free",
        "opencode/nemotron-3.5-lightning-free",
    ),
    val customProvider: String = "openrouter",
    val customBaseUrl: String = "",
    val hasCustomKey: Boolean = false,
    val apiKeyHint: String = "",
)

data class AgyConfigUiState(
    val model: String = "",
    val mode: String = "auto",
    val effort: String = "medium",
    val voiceName: String = "Fola",
    val availableModels: List<String> = listOf("", "gemini-2.5-pro", "gemini-2.5-flash"),
    val availableModes: List<String> = listOf("auto", "accept-edits", "plan"),
    val availableVoices: List<String> = listOf("Fola", "Kore", "Aoede", "Puck", "Charon", "Fenrir"),
)

data class ChannelsUiState(
    val telegramConfigured: Boolean = false,
    val telegramChatId: String = "",
    val webhookConfigured: Boolean = false,
    val webhookUrl: String = "",
    val statusText: String = "",
)
data class AdbBridgeUiState(
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val adbInstalled: Boolean = false,
    val adbOutput: String = "",
    val busy: Boolean = false,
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

data class ChatThreadUi(
    val id: String,
    val title: String,
    val agent: AgentKind = AgentKind.OPENCODE,
    val updatedAt: String = "",
    val messages: List<ChatMessageUi> = emptyList(),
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

data class InternalPhoneUiState(
    val installedAppsCount: Int = 0,
    val batteryPct: Int = -1,
    val network: String = "",
    val resolution: String = "",
    val lastLaunchResult: String = "",
    val quickApps: List<String> = emptyList(),
)

internal data class QuickCodeSnapshot(
    val tab: QuickCodeTab = QuickCodeTab.VOICE,
    val studioSection: StudioSection = StudioSection.FILES,
    val selectedAgent: AgentKind = AgentKind.OPENCODE,
    val runtime: RuntimeStatusUi = RuntimeStatusUi(),
    val agyHub: AgyHubUiState = AgyHubUiState(),
    val agyConfig: AgyConfigUiState = AgyConfigUiState(),
    val openCode: OpenCodeUiState = OpenCodeUiState(),
    val chatTextSize: ChatTextSize = ChatTextSize.DEFAULT,
    val adbBridge: AdbBridgeUiState = AdbBridgeUiState(),
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val voiceStatusText: String = "Ready",
    val audioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val voiceMuted: Boolean = false,
    val userTranscript: String = "",
    val agentTranscript: String = "",
    val catalog: List<AgentCatalogItem> = AgentKind.entries.map { AgentCatalogItem(kind = it) },
    val tasks: List<DelegatedTaskUi> = emptyList(),
    val mcpTools: List<McpToolUi> = emptyList(),
    val chatMessages: List<ChatMessageUi> = emptyList(),
    val chatThreads: List<ChatThreadUi> = emptyList(),
    val activeThreadId: String = "thread-default",
    val userNotice: String = "",
    val internalPhone: InternalPhoneUiState = InternalPhoneUiState(),
    val accessibility: AccessibilityRuntimeState = AccessibilityRuntimeState(),
    val micGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val pendingAttachments: List<AttachmentUi> = emptyList(),
    val routines: List<RoutineUi> = emptyList(),
    val currentDir: String = "",
    val files: List<WorkspaceFileEntry> = emptyList(),
    val openFilePath: String = "",
    val openFileContent: String = "",
    val fileStatus: String = "",
    val git: WorkspaceGitStatus = WorkspaceGitStatus(),
    val gitDiffText: String = "",
    val pty: PtyTerminalState = PtyTerminalState(),
    val channels: ChannelsUiState = ChannelsUiState(),
    val pendingApprovals: List<PendingApprovalUi> = emptyList(),
    val alwaysAllowRules: List<AlwaysAllowRuleUi> = emptyList(),
    val autoFillProfile: AutoFillProfileUi = AutoFillProfileUi(),
)

sealed interface QuickCodeIntent {
    data class SelectTab(val tab: QuickCodeTab) : QuickCodeIntent
    data class SelectStudioSection(val section: StudioSection) : QuickCodeIntent
    data class SelectAgent(val agent: AgentKind) : QuickCodeIntent
    data object RetryBootstrap : QuickCodeIntent
    data object StartAgyInstall : QuickCodeIntent
    data class InstallAgent(val agent: AgentKind) : QuickCodeIntent
    data class SetChatTextSize(val size: ChatTextSize) : QuickCodeIntent
    data class ConfigureOpenCode(
        val model: String,
        val ollamaUrl: String = "",
        val mode: String = "",
        val effort: String = "",
        val customProvider: String = "",
        val customBaseUrl: String = "",
        val customApiKey: String = "",
        val clearCustomKey: Boolean = false,
    ) : QuickCodeIntent
    data class ConfigureAgy(
        val model: String = "",
        val mode: String = "",
        val voiceName: String = "",
        val effort: String = "",
    ) : QuickCodeIntent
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
    data class TestAgent(val agent: AgentKind) : QuickCodeIntent
    data object ClearChat : QuickCodeIntent
    data class NewChat(val agent: AgentKind? = null) : QuickCodeIntent
    data class SelectChatThread(val threadId: String) : QuickCodeIntent
    data class DeleteChatThread(val threadId: String) : QuickCodeIntent
    data class DeleteChatMessage(val messageId: String) : QuickCodeIntent
    data class RetryChatMessage(val messageId: String) : QuickCodeIntent
    data class ShowUserNotice(val message: String) : QuickCodeIntent
    data object ClearUserNotice : QuickCodeIntent
    data object RefreshAll : QuickCodeIntent

    // Phase 2 Phone Automation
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

    // Phase 3 Files, Git, Attachments & Daily Routines
    data class ListDirectory(val relPath: String) : QuickCodeIntent
    data class OpenWorkspaceFile(val relPath: String) : QuickCodeIntent
    data class SaveWorkspaceFile(val relPath: String, val content: String) : QuickCodeIntent
    data class DeleteWorkspaceFile(val relPath: String) : QuickCodeIntent
    data class CreateWorkspaceFolder(val relPath: String) : QuickCodeIntent
    data object GitRefresh : QuickCodeIntent
    data object GitInit : QuickCodeIntent
    data class GitCommitAll(val message: String) : QuickCodeIntent
    data object GitLoadDiff : QuickCodeIntent
    data class GitSaveRemote(val remoteUrl: String, val userName: String = "", val userEmail: String = "", val token: String = "") : QuickCodeIntent
    data class GitClone(val repoUrl: String, val targetDir: String = "") : QuickCodeIntent
    data object GitPull : QuickCodeIntent
    data object GitPush : QuickCodeIntent
    data object OpenGitHubTokenPage : QuickCodeIntent
    data object PtyStart : QuickCodeIntent
    data class PtySend(val command: String) : QuickCodeIntent
    data object PtyCtrlC : QuickCodeIntent
    data object PtyStop : QuickCodeIntent
    data class ConfigureChannels(val telegramToken: String, val telegramChatId: String, val webhookUrl: String) : QuickCodeIntent
    data object RefreshAdbShizuku : QuickCodeIntent
    data object OpenShizukuApp : QuickCodeIntent
    data object OpenWirelessDebugging : QuickCodeIntent
    data class RunAdbConnect(val address: String, val pairCode: String = "") : QuickCodeIntent
    data object InstallAdbTools : QuickCodeIntent
    data class AddAttachment(val label: String, val contentOrUri: String, val kind: AttachmentKind) : QuickCodeIntent
    data class RemoveAttachment(val id: String) : QuickCodeIntent
    data class RunRoutine(val routineId: String) : QuickCodeIntent
    data class AddRoutine(val title: String, val prompt: String, val category: String = "Daily") : QuickCodeIntent
    data class DeleteRoutine(val routineId: String) : QuickCodeIntent
    data class UpdatePermissions(val micGranted: Boolean, val notificationsGranted: Boolean) : QuickCodeIntent
    data class SwitchAgyAccount(val email: String) : QuickCodeIntent
    data class RemoveAgyAccount(val email: String) : QuickCodeIntent
    data class RespondAgyApproval(
        val cascadeId: String,
        val trajectoryId: String,
        val stepIndex: Int,
        val kind: String,
        val allow: Boolean,
        val scope: String = "once",
        val suggestedKey: String = "",
        val label: String = "",
    ) : QuickCodeIntent
    data class RemoveAlwaysAllowRule(val key: String) : QuickCodeIntent
    data class SaveAutoFillProfile(val profile: AutoFillProfileUi) : QuickCodeIntent
    data class AutoFillCurrentScreen(val extraFields: Map<String, String> = emptyMap()) : QuickCodeIntent
}
