package dev.quickcode.mobile

import dev.quickcode.mobile.data.voice.QuickCodeVoicePersona
import dev.quickcode.mobile.data.voice.VoiceContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCodeVoicePersonaTest {

    @Test
    fun personaContainsAndroidQuickCodeForegroundAndGroundedLimits() {
        val instructions = QuickCodeVoicePersona.buildInstructions(
            VoiceContext(
                appPackage = "dev.quickcode.mobile.debug",
                foregroundAppLabel = "Chrome",
                foregroundAppPackage = "com.android.chrome",
                activeTab = "Chat",
                activeAgentTitle = "OpenCode",
                usableAgentIds = listOf("opencode", "antigravity"),
                installedAgentsSummary = "opencode (no-key ready), antigravity (Google OAuth ready)",
                openCodeNoKeyReady = true,
                openCodeModel = "opencode/deepseek-v4.1-flash-free",
                accessibilityEnabled = true,
                screenElementsSummary = "#0 Search [edit @300,150] | #1 Go [tap @600,150]",
                audioRoute = "Speaker",
                agyLoggedIn = true,
                daemonHealthy = true,
                localTime = "16:25",
                installedAppNames = listOf("Telegram", "Chrome", "Settings"),
            ),
        )

        assertTrue(instructions.contains("Android"))
        assertTrue(instructions.contains("QuickCode"))
        assertTrue(instructions.contains("coding"))
        assertTrue(instructions.contains("daily life"))
        assertTrue(instructions.contains("automation"))
        assertTrue(instructions.contains("Accessibility"))
        assertTrue(instructions.contains("agent-driven CDP browser automation"))
        assertTrue(instructions.contains("Chrome (com.android.chrome)"))
        assertTrue(instructions.contains("CAN ("))
        assertTrue(instructions.contains("CANNOT ("))
        assertTrue(instructions.contains("opencode/deepseek-v4.1-flash-free"))
        assertTrue(instructions.contains("Usable worker agents"))
        assertTrue(instructions.contains("DELEGATE_TASK"))
        assertTrue(instructions.contains("Live screen elements: #0 Search [edit @300,150]"))
        assertTrue(instructions.contains("Installed launcher apps on this phone: Telegram, Chrome, Settings"))
        assertTrue(instructions.contains("IMPORTANT EXECUTION RULE"))
        assertTrue(instructions.contains("[ACTION:shell|"))

        assertFalse(instructions.contains("Docs", ignoreCase = true))
        assertFalse(instructions.contains("Sheets", ignoreCase = true))
        assertFalse(instructions.contains("workstation", ignoreCase = true))
    }

    @Test
    fun personaReflectsDisabledAccessibility() {
        val instructions = QuickCodeVoicePersona.buildInstructions(
            VoiceContext(
                foregroundAppLabel = "QuickCode",
                foregroundAppPackage = "dev.quickcode.mobile.debug",
                accessibilityEnabled = false,
            ),
        )

        assertTrue(instructions.contains("Accessibility automation: disabled"))
        assertTrue(instructions.contains("QuickCode (dev.quickcode.mobile.debug)"))
        assertTrue(instructions.contains("coding"))
        assertTrue(instructions.contains("daily life"))
        assertTrue(instructions.contains("automation"))
        assertFalse(instructions.contains("Docs", ignoreCase = true))
        assertFalse(instructions.contains("Sheets", ignoreCase = true))
        assertFalse(instructions.contains("workstation", ignoreCase = true))
    }
}
