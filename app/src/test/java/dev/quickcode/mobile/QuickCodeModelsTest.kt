package dev.quickcode.mobile

import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoiceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCodeModelsTest {
    @Test
    fun `all five coding agents are present in lineup`() {
        val ids = AgentKind.entries.map { it.id }
        assertEquals(listOf("antigravity", "opencode", "claude", "codex", "dsh"), ids)
    }

    @Test
    fun `default snapshot starts on hub with instant device voice ready`() {
        val snap = QuickCodeSnapshot()
        assertEquals(VoiceMode.ON_DEVICE, snap.voiceMode)
        assertTrue(snap.overlayBubbleEnabled)
    }
}
