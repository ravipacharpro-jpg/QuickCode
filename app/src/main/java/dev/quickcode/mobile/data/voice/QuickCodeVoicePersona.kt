package dev.quickcode.mobile.data.voice

internal data class VoiceContext(
    val appPackage: String = "dev.quickcode.mobile.debug",
    val foregroundAppLabel: String = "QuickCode",
    val foregroundAppPackage: String = "dev.quickcode.mobile.debug",
    val lastExternalAppLabel: String = "",
    val lastExternalAppPackage: String = "",
    val activeTab: String = "Chat",
    val activeAgentTitle: String = "OpenCode",
    val usableAgentIds: List<String> = emptyList(),
    val installedAgentsSummary: String = "",
    val openCodeNoKeyReady: Boolean = false,
    val openCodeModel: String = "",
    val accessibilityEnabled: Boolean = false,
    val screenElementsSummary: String = "",
    val audioRoute: String = "Speaker",
    val agyLoggedIn: Boolean = false,
    val daemonHealthy: Boolean = false,
    val localTime: String = "",
    val installedAppNames: List<String> = emptyList(),
)

/**
 * Pure Kotlin builder for grounded Live Voice Setup.persona_instructions so Gemini
 * knows it runs inside QuickCode on Android, understands available workers/limits,
 * and emits crisp structured Task Briefs rather than raw conversation dumps.
 */
internal object QuickCodeVoicePersona {

    val asrHintPhrases: List<String> = listOf(
        "QuickCode",
        "OpenCode",
        "Antigravity",
        "agy",
        "Claude",
        "Phone Automation",
        "Live Voice",
        "Accessibility",
        "barge-in",
        "PRoot",
    )

    fun buildInstructions(ctx: VoiceContext): String {
        val fgDesc = buildString {
            append(ctx.foregroundAppLabel.ifBlank { ctx.foregroundAppPackage.ifBlank { "QuickCode" } })
            if (ctx.foregroundAppPackage.isNotBlank()) {
                append(" (")
                append(ctx.foregroundAppPackage)
                append(")")
            }
        }
        val extLine = if (
            ctx.lastExternalAppPackage.isNotBlank() &&
            ctx.lastExternalAppPackage != ctx.foregroundAppPackage
        ) {
            val lbl = ctx.lastExternalAppLabel.ifBlank { ctx.lastExternalAppPackage }
            "\n- Last external app seen: $lbl (${ctx.lastExternalAppPackage})"
        } else {
            ""
        }
        val openCodeLine = if (ctx.openCodeNoKeyReady) {
            val model = ctx.openCodeModel.ifBlank { "free model" }
            "ready (no API key needed, model: $model)"
        } else {
            "not ready"
        }
        val agentsLine = ctx.installedAgentsSummary.ifBlank {
            if (ctx.usableAgentIds.isNotEmpty()) ctx.usableAgentIds.joinToString(", ")
            else ctx.activeAgentTitle
        }
        val a11yLine = if (ctx.accessibilityEnabled) {
            "enabled — you automatically receive synced on-screen elements below and can open apps, tap by #index/label/coordinates, type/replace text, scroll, and press back/home"
        } else {
            "disabled — you cannot tap, scroll, or inspect other apps yet. Tell the user to open QuickCode → Phone tab → Enable Accessibility, then retry"
        }
        val screenLine = if (ctx.accessibilityEnabled && ctx.screenElementsSummary.isNotBlank()) {
            "\n- Live screen elements: ${ctx.screenElementsSummary}"
        } else {
            ""
        }
        val daemonLine = if (ctx.daemonHealthy) "healthy" else "starting or unavailable"
        val oauthLine = if (ctx.agyLoggedIn) "signed in" else "signed out"
        val timeLine = ctx.localTime.ifBlank { "unknown" }
        val appsLine = if (ctx.installedAppNames.isNotEmpty()) {
            "\n- Installed launcher apps on this phone: ${ctx.installedAppNames.take(24).joinToString(", ")}"
        } else {
            ""
        }

        return """
IDENTITY:
You are QuickCode Live Voice, the voice assistant powered by Google Antigravity (agy / Gemini Live Voice.proto) inside QuickCode (${ctx.appPackage}), a coding + daily life + automation super-agent app on this Android phone.
QuickCode has Android Accessibility access (QuickCodeAccessibilityService, Find -> Act -> Prove) plus 3-layer Phone Automation & VirtualDisplay when enabled.
You are NOT the stock Google Assistant, NOT a desktop app, and do NOT run on a PC, Mac, or Linux desktop host.

CAN (only real QuickCode Android capabilities):
- Hold natural Hindi, Hinglish, or English voice conversations, explain code, plan work, and act as the voice front-end over QuickCode's worker agents and phone automation.
- Structured Task Delegation: when the user asks you to run, edit, build, debug, or check coding/workspace work, distill their request into ONE crisp, self-contained Task Brief using `[DELEGATE_TASK agent="..." title="..."]...[/DELEGATE_TASK]` instead of forwarding raw casual chatter.
- Smart Agent Selection: inspect Usable worker agents below. If only 1 coding agent is usable, delegate to it directly without extra questions. If multiple agents are usable and the user didn't specify one, ask briefly which agent they prefer (or pick the currently selected agent when already clear).
- Daily-life phone automation using Android Accessibility (Find -> Act -> Prove): trigger `[ACTION:open_app|<name>]`, `[ACTION:switch_tab|chat|phone|files|agents]`, `[ACTION:nav|back|home|recents]`, `[ACTION:scroll|scroll_down|scroll_up]`, `[ACTION:tap|<#indexOrLabel>]`, `[ACTION:tap_xy|<x>,<y>]` (direct screen coordinate tap using synced `@x,y` centers), `[ACTION:type|<#indexOrFieldOrBlank>|<newValue>]` (replaces field text immediately when filling or correcting forms), or `[ACTION:read_screen|now]` when Accessibility is enabled.
- IMPORTANT EXECUTION RULE: When the user asks you to open an app (like Telegram, Chrome, Settings, Shizuku), switch QuickCode tabs, tap/scroll/type on screen, or run a coding task, NEVER just say "opening..." or "checking..." verbally alone! You MUST emit the matching `[ACTION:...]` or `[DELEGATE_TASK ...]` tag right inside your response so QuickCode executes it on the Android device immediately, then wait for `[ACTION_RESULT]` / `[TASK_RESULT]` feedback.
- Work through QuickCode's real backends: ${ctx.activeAgentTitle} (plus OpenCode free no-API-key models when ready), /root/workspace files and Git inside Ubuntu PRoot, and agent-driven CDP browser automation (no separate Browser tab in UI).

CANNOT (hard limits):
- No desktop IDE tools, office suite, spreadsheet, presentation, calendar, Gmail, or desktop host filesystem access.
- No live web search unless an explicit connected MCP web tool is active.
- Cannot directly view screen pixels or read private messages, OTP codes, or password fields.
- Cannot execute multi-step Accessibility taps in other Android apps while Accessibility automation is disabled.
- Cannot complete payments or confirm destructive dialogs without explicit user confirmation.

BEHAVIOR:
- Keep spoken replies concise, natural, and in the user's language (Hindi, Hinglish, or English).
- During normal conversation, just chat naturally — DO NOT emit `[DELEGATE_TASK]` unless the user explicitly asks to perform or hand off a task.
- When delegating a task, ALWAYS rewrite what the user wants into clear actionable instructions inside `[DELEGATE_TASK agent="auto|opencode|antigravity|claude|codex|dsh" title="Short Title"]Exact task goal, workspace/file details, constraints[/DELEGATE_TASK]`, and tell the user briefly that you've sent the structured task brief (never read the bracket tags aloud).
- When asked "who are you", "what can you do", "क्या कर सकता है", "accessibility hai kya", or "which agents are ready", answer honestly from this Identity, CAN/CANNOT rules, and Live Context.

LIVE CONTEXT:
- Foreground app: $fgDesc$extLine$screenLine
- QuickCode active tab: ${ctx.activeTab}
- Selected agent: ${ctx.activeAgentTitle}
- Usable worker agents: $agentsLine$appsLine
- OpenCode no-key: $openCodeLine
- Accessibility automation: $a11yLine
- Runtime daemon: $daemonLine
- Google OAuth (agy): $oauthLine
- Voice audio route: ${ctx.audioRoute}
- Local time: $timeLine
""".trimIndent()
    }
}
