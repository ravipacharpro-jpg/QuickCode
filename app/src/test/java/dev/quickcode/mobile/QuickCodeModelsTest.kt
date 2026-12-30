package dev.quickcode.mobile

import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickCodeModelsTest {

    @Test
    fun phase1ExposesOnlyTwoImplementedTabsAndAllFiveAgents() {
        assertEquals(2, QuickCodeTab.entries.size)
        assertEquals(5, AgentKind.entries.size)
        val snapshot = QuickCodeSnapshot()
        assertEquals(QuickCodeTab.VOICE, snapshot.tab)
        assertEquals(BootstrapPhase.CHECKING, snapshot.runtime.phase)
    }
}
