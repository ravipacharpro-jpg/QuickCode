package dev.quickcode.mobile

import dev.quickcode.mobile.data.browser.CdpProtocolClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class CdpProtocolTest {

    @Test
    fun webSocketFrameRoundTripsJsonPayload() {
        val sample = """{"id":1,"method":"Runtime.evaluate","params":{"expression":"document.title"}}"""
        val out = ByteArrayOutputStream()
        CdpProtocolClient.writeWsTextFrame(out, sample)
        val decoded = CdpProtocolClient.readWsTextFrame(ByteArrayInputStream(out.toByteArray()))
        assertEquals(sample, decoded)
    }
}
