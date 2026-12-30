package dev.quickcode.mobile.domain

enum class QuickCodeTab(val label: String) {
    HUB("Hub"),
    AGENTS("Agents"),
    PHONE("Phone"),
    STUDIO("Studio"),
}

enum class AgentKind(val id: String, val title: String, val subtitle: String) {
    ANTIGRAVITY("antigravity", "Antigravity", "Google OAuth + Zero-API Live Voice Hub"),
    OPENCODE("opencode", "OpenCode", "200+ providers, Ollama & local models"),
    CLAUDE("claude", "Claude Code", "Anthropic stream-json coding sessions"),
    CODEX("codex", "Codex", "OpenAI app-server & /review mode"),
    DSH("dsh", "DeepSeek Harness", "24 providers & custom endpoints"),
}

enum class VoiceMode(val label: String) {
    GEMINI_HUB("Gemini Hub (No API)"),
    ON_DEVICE("Device Voice (Instant)"),
}

enum class VoicePhase { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, INTERRUPTED }

enum class AutomationLayer { INTERNAL, ACCESSIBILITY_UI, VIRTUAL_SCREEN }

data class ActivityCard(
    val id: String,
    val title: String,
    val routeLabel: String,
    val detail: String,
    val status: String,
    val elapsedMs: Long = 0L,
    val expanded: Boolean = false,
)

data class SetupItem(
    val id: String,
    val name: String,
    val installed: Boolean,
    val required: Boolean,
)

data class ChannelConfig(
    val telegramBotToken: String = "",
    val telegramChatId: String = "",
    val webhookUrl: String = "",
    val lastResult: String = "",
)

data class QuickCodeSnapshot(
    val tab: QuickCodeTab = QuickCodeTab.HUB,
    val selectedAgent: AgentKind = AgentKind.ANTIGRAVITY,
    val voiceMode: VoiceMode = VoiceMode.ON_DEVICE,
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val hubUrl: String = "http://127.0.0.1:1235",
    val agentdUrl: String = "http://127.0.0.1:7777",
    val liveTranscript: String = "",
    val activityFeed: List<ActivityCard> = emptyList(),
    val setupItems: List<SetupItem> = emptyList(),
    val setupProgressText: String = "Tap Auto-Check to inspect environment",
    val accessibilityConnected: Boolean = false,
    val overlayBubbleEnabled: Boolean = true,
    val virtualScreenActive: Boolean = false,
    val installedAppsCount: Int = 0,
    val lastScreenTree: String = "",
    val channelConfig: ChannelConfig = ChannelConfig(),
    val workspaceFiles: List<String> = emptyList(),
    val shellOutput: String = "QuickCode local shell ready.",
    val browserUrl: String = "https://example.com",
    val browserResult: String = "",
)

sealed interface QuickCodeIntent {
    data class SelectTab(val tab: QuickCodeTab) : QuickCodeIntent
    data class SelectAgent(val agent: AgentKind) : QuickCodeIntent
    data class SelectVoiceMode(val mode: VoiceMode) : QuickCodeIntent
    data class UpdateEndpoints(val hubUrl: String, val agentdUrl: String) : QuickCodeIntent
    data object ToggleVoice : QuickCodeIntent
    data object BargeInVoice : QuickCodeIntent
    data class SubmitCommand(val text: String) : QuickCodeIntent
    data class ToggleCardExpanded(val id: String) : QuickCodeIntent
    data object RunAutoBootstrap : QuickCodeIntent
    data object RefreshPhoneState : QuickCodeIntent
    data class LaunchAppByQuery(val query: String) : QuickCodeIntent
    data class ToggleVirtualScreen(val enabled: Boolean) : QuickCodeIntent
    data class ToggleOverlayBubble(val enabled: Boolean) : QuickCodeIntent
    data class UpdateChannelConfig(val cfg: ChannelConfig) : QuickCodeIntent
    data class TestChannelAlert(val message: String) : QuickCodeIntent
    data class RunShellCommand(val command: String) : QuickCodeIntent
    data class CreateWorkspaceNote(val fileName: String, val content: String) : QuickCodeIntent
    data class UpdateBrowserUrl(val url: String) : QuickCodeIntent
    data class RecordBrowserEval(val output: String) : QuickCodeIntent
}
