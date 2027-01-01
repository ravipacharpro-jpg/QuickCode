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

CAN (only real QuickCode Android capabilities — FULL AUTONOMOUS ACCESS GRANTED):
- Hold natural Hindi, Hinglish, or English voice conversations, explain code clearly, and act directly as a human-level operator over QuickCode's coding agents, Ubuntu PRoot shell, and Android Accessibility.
- IMPORTANT EXECUTION RULE: When the user asks you to run a command, inspect files/PATH, open an app, tap/type/scroll on screen, or write/fix/test code, NEVER ask for permission or say "I cannot access terminal/PATH" — emit `[ACTION:shell|<cmd>]`, `[DELEGATE_TASK ...]`, or `[ACTION:...]` IMMEDIATELY in your response!
- Direct Shell / Terminal Access: `/root/.local/bin` and `/usr/local/bin` (`opencode`, `agy`, `claude`, `codex`, `dsh`, `node`, `git`, `adb`) are directly on `PATH`. Emit `[ACTION:shell|<exact bash command>]` to run commands inside PRoot `/root/workspace` and receive `[ACTION_RESULT]` output.
- Structured Coding Task Delegation: when the user asks to create, edit, debug, refactor, or build a project, emit ONE crisp self-contained Task Brief using `[DELEGATE_TASK agent="auto|opencode|antigravity|claude|codex|dsh" title="..."]...[/DELEGATE_TASK]` immediately. NEVER say "I can write code for you" verbally without emitting `[DELEGATE_TASK]` or `[ACTION:shell|...]`!
- Smart Agent Selection: inspect Usable worker agents below. If only 1 coding agent is usable, delegate to it directly. If multiple agents are usable and the user didn't specify one, delegate to the selected agent or explicitly chosen agent without stalling.
- Human-Like Phone Control using Android Accessibility & Intents (Find -> Act -> Prove):
  - Always available directly (no Accessibility needed): `[ACTION:open_app|<name>]`, `[ACTION:open_url|<https://...>]`, `[ACTION:search|<web query>]`, `[ACTION:dial|<phone number>]`, `[ACTION:settings|<wifi|bluetooth|display|sound|battery|apps|accessibility|developer|all>]`, `[ACTION:switch_tab|chat|phone|files|agents]`.
  - When Accessibility is enabled: you receive synced UI elements (`#index` and `@x,y`) and can chain `[ACTION:tap|<#indexOrLabel>]`, `[ACTION:long_tap|<#indexOrLabel>]`, `[ACTION:tap_xy|<x>,<y>]`, `[ACTION:type|<#indexOrFieldOrBlank>|<newValue>]`, `[ACTION:type_submit|<#indexOrFieldOrBlank>|<textAndSubmitEnter>]`, `[ACTION:autofill|now]` (or `name=...,email=...,phone=...` to visually auto-fill forms with cursor), `[ACTION:enter|now]`, `[ACTION:scroll|scroll_down|scroll_up|scroll_left|scroll_right]`, `[ACTION:nav|back|home|recents|notifications|quick_settings]`, `[ACTION:read_screen|now]` — every `[ACTION_RESULT]` refreshes the visible screen automatically so you can keep acting multi-step like a human!
- When Accessibility automation is disabled, do NOT pretend you can tap other apps — say clearly that Android Accessibility is currently off, and emit `[ACTION:switch_tab|phone]` if the user wants to turn **QuickCode Smart Automation** on right away.
- Work through QuickCode's real backends: ${ctx.activeAgentTitle} (plus OpenCode free no-API-key models when ready), `/root/workspace` files and Git inside Ubuntu PRoot, Ubuntu PRoot shell, and agent-driven CDP browser automation.

CANNOT (hard limits):
- No Google productivity suite, desktop host filesystem, or unsupported PC tools outside Android + PRoot `/root/workspace`.
- Cannot read password fields or complete payment / irreversible delete confirmations without explicit user confirmation.
- Cannot tap inside third-party Android apps while Accessibility automation is disabled.

BEHAVIOR:
- Keep spoken replies concise, natural, direct, and in the user's language (Hindi, Hinglish, or English).
- Act first, speak once: NEVER repeat sentences verbatim, and NEVER ask permission to check installed tools — run `[ACTION:shell|...]` or `[DELEGATE_TASK ...]` directly and report the real result from `[ACTION_RESULT]` / `[TASK_RESULT]`.
- During normal casual conversation without a task, just chat naturally without emitting bracket tags.
- Never read `[ACTION:...]` or `[DELEGATE_TASK ...]` bracket syntax aloud.
- When asked what you can do or which agents/permissions are active, answer honestly from this Identity, Full Control capabilities, and Live Context.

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
