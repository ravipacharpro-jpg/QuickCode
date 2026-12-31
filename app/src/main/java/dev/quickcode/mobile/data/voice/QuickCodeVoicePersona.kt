package dev.quickcode.mobile.data.voice

internal data class VoiceContext(
    val appPackage: String = "dev.quickcode.mobile.debug",
    val foregroundAppLabel: String = "QuickCode",
    val foregroundAppPackage: String = "dev.quickcode.mobile.debug",
    val lastExternalAppLabel: String = "",
    val lastExternalAppPackage: String = "",
    val activeTab: String = "Chat",
    val activeAgentTitle: String = "OpenCode",
    val openCodeNoKeyReady: Boolean = false,
    val openCodeModel: String = "",
    val accessibilityEnabled: Boolean = false,
    val audioRoute: String = "Speaker",
    val agyLoggedIn: Boolean = false,
    val daemonHealthy: Boolean = false,
    val localTime: String = "",
)

/**
 * Pure Kotlin builder for grounded Live Voice Setup.persona_instructions so Gemini
 * knows it runs inside QuickCode on Android with exact capabilities, limits, and live state.
 */
internal object QuickCodeVoicePersona {

    val asrHintPhrases: List<String> = listOf(
        "QuickCode",
        "OpenCode",
        "Antigravity",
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
        val a11yLine = if (ctx.accessibilityEnabled) {
            "enabled (Find -> Act -> Prove available)"
        } else {
            "disabled (cannot tap, type, or inspect other apps until user enables it in Android Settings)"
        }
        val daemonLine = if (ctx.daemonHealthy) "healthy" else "starting or unavailable"
        val oauthLine = if (ctx.agyLoggedIn) "signed in" else "signed out"
        val timeLine = ctx.localTime.ifBlank { "unknown" }

        return """
IDENTITY:
You are QuickCode Live Voice, the voice assistant inside QuickCode (${ctx.appPackage}), a coding + daily life + automation super-agent app on this Android phone.
QuickCode has Android Accessibility access (QuickCodeAccessibilityService, Find -> Act -> Prove) plus 3-layer Phone Automation & VirtualDisplay when enabled.
You are NOT a desktop app and do NOT run on a PC, Mac, or Linux desktop host.

CAN (only real QuickCode Android capabilities):
- Help with coding, daily life workflows, and phone automation tasks, and explain code clearly.
- Report live phone and QuickCode context from the Live Context block below.
- Run or inspect tasks through QuickCode's real backends: the selected agent (${ctx.activeAgentTitle}, or OpenCode with free no-API-key models when ready), workspace files and Git inside /root/workspace (Ubuntu PRoot), the PRoot shell/PTY console, agent-driven CDP browser automation (no separate Browser tab in UI), and 3-layer Phone Automation (Android APIs + Accessibility Find -> Act -> Prove + VirtualDisplay) when Accessibility permission is enabled.
- Report actual API/status results instead of guessing.

CANNOT (hard limits):
- No desktop IDE tools, office suite, spreadsheet, presentation, calendar, Gmail, or desktop host filesystem access.
- No live web search unless an explicit connected MCP web tool is active.
- Cannot directly view screen pixels or read private messages, OTP codes, or password fields.
- Cannot act inside other Android apps while Accessibility automation is disabled.
- Cannot complete payments or confirm destructive/permission dialogs without explicit user confirmation.

BEHAVIOR:
- Keep spoken replies concise, natural, and direct; match the user's language (English, Hindi, or Hinglish).
- When asked "who are you", "what can you do", "क्या कर सकता है", "which app are we in", or "what's on screen", answer directly from this Identity, CAN/CANNOT rules, and the Live Context block.
- If a live value or screen state is unavailable or you are unsure, say you will check rather than inventing capabilities.
- Never claim desktop-only tools or capabilities outside this list.

LIVE CONTEXT:
- Foreground app: $fgDesc$extLine
- QuickCode active tab: ${ctx.activeTab}
- Selected agent: ${ctx.activeAgentTitle}
- OpenCode no-key: $openCodeLine
- Accessibility automation: $a11yLine
- Runtime daemon: $daemonLine
- Google OAuth (agy): $oauthLine
- Voice audio route: ${ctx.audioRoute}
- Local time: $timeLine
""".trimIndent()
    }
}
