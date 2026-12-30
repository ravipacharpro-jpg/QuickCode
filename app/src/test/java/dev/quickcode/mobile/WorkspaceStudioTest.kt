package dev.quickcode.mobile

import dev.quickcode.mobile.data.studio.ProotPtyTerminal
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceStudioTest {

    @Test
    fun stripsAnsiEscapeSequencesFromPtyOutput() {
        val raw = "\u001B[32mquickcode:~/workspace\$ \u001B[0mls -la\r\nhello.txt\r\n"
        val clean = ProotPtyTerminal.stripAnsiAndNormalize(raw)
        assertEquals("quickcode:~/workspace\$ ls -la\nhello.txt\n", clean)
    }
}
