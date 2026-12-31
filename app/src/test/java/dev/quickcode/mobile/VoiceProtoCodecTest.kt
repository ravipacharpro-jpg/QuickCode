package dev.quickcode.mobile

import dev.quickcode.mobile.data.voice.QuickCodeVoiceEngine
import dev.quickcode.mobile.data.voice.VoiceProtoCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class VoiceProtoCodecTest {

    @Test
    fun encodeMicAudioUsesField2WireLen() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val encoded = VoiceProtoCodec.encodeMicAudio(pcm)
        assertArrayEquals(byteArrayOf(0x12, 0x04, 1, 2, 3, 4), encoded)
    }

    @Test
    fun encodeUserTranscriptRoundTripsWireTags() {
        val bytes = VoiceProtoCodec.encodeUserTranscript("hello world", isFinal = true)
        // field 5 wire 2 = 0x2A
        assertEquals(0x2A, bytes[0].toInt() and 0xFF)
    }

    @Test
    fun decodeServerMessageHandlesAudioStatusTranscriptAndClearAudio() {
        val payload = ByteArrayOutputStream()
        // 1: voice_audio (field 1, LEN=4)
        payload.write(byteArrayOf(0x0A, 0x04, 10, 20, 30, 40))
        // 2: status { state=LISTENING(2), message="ok" }
        val statusInner = byteArrayOf(0x08, 0x02, 0x1A, 0x02, 'o'.code.toByte(), 'k'.code.toByte())
        payload.write(0x12)
        payload.write(statusInner.size)
        payload.write(statusInner)
        // 9: clear_audio (field 9, LEN=0) -> tag (9<<3)|2 = 0x4A
        payload.write(byteArrayOf(0x4A, 0x00))
        // unknown field 15 (setup) skipped cleanly: (15<<3)|2 = 0x7A
        payload.write(byteArrayOf(0x7A, 0x02, 0x01, 0x02))
        // 7: voice_transcript { text="hi", seq=3 } -> tag 0x3A
        val trInner = byteArrayOf(0x0A, 0x02, 'h'.code.toByte(), 'i'.code.toByte(), 0x10, 0x03)
        payload.write(0x3A)
        payload.write(trInner.size)
        payload.write(trInner)

        val decoded = VoiceProtoCodec.decodeServerMessage(payload.toByteArray())
        assertEquals(4, decoded.size)
        assertTrue(decoded[0] is VoiceProtoCodec.ServerMessage.VoiceAudio)
        val status = decoded[1] as VoiceProtoCodec.ServerMessage.Status
        assertEquals(VoiceProtoCodec.SessionState.LISTENING, status.state)
        assertEquals("ok", status.message)
        assertTrue(decoded[2] is VoiceProtoCodec.ServerMessage.ClearAudio)
        val transcript = decoded[3] as VoiceProtoCodec.ServerMessage.VoiceTranscript
        assertEquals("hi", transcript.text)
        assertEquals(3, transcript.seq)
    }

    @Test
    fun encodeSettingsUpdateEncodesDoublePlaybackSpeed() {
        val bytes = VoiceProtoCodec.encodeSettingsUpdate(planModel = 7, playbackSpeed = 1.25)
        // outer tag field 3 wire 2 = 0x1A
        assertEquals(0x1A, bytes[0].toInt() and 0xFF)
        val bits = ByteBuffer.wrap(bytes, bytes.size - 8, 8).order(ByteOrder.LITTLE_ENDIAN).double
        assertEquals(1.25, bits, 0.0001)
    }

    @Test
    fun encodeSetupMatchesGoldenWireBytes() {
        val encoded = VoiceProtoCodec.encodeSetup(
            cascadeId = "probe",
            voice = "Fola",
            sampleRateHz = 16000,
            agentName = "QuickCode Live Voice",
            personaInstructions = "You are QuickCode voice assistant on Android.",
        )
        val b64 = Base64.getEncoder().encodeToString(encoded)
        assertEquals(
            "ClcKBXByb2JlEgRGb2xhGIB9ogEUUXVpY2tDb2RlIExpdmUgVm9pY2WqAS1Zb3UgYXJlIFF1aWNrQ29kZSB2b2ljZSBhc3Npc3RhbnQgb24gQW5kcm9pZC4=",
            b64,
        )
    }

    @Test
    fun buildInitialFramesPlacesSetupFirstBeforePreRollMicAudio() {
        val preRoll = ByteArray(1000) { (it and 0x7F).toByte() }
        val frames = QuickCodeVoiceEngine.buildInitialFrames(
            cascadeId = "cid-1",
            voiceName = "Fola",
            sampleRateHz = 16000,
            agentName = QuickCodeVoiceEngine.AGENT_NAME,
            personaInstructions = "Android QuickCode grounded context",
            preRollPcm = preRoll,
            micChunkBytes = 640,
        )
        assertEquals(3, frames.size)
        // Frame 0: VoiceClientMessage.setup (field 1, wire 2 = 0x0A)
        assertEquals(0x0A, frames[0][0].toInt() and 0xFF)
        // Frames 1..2: VoiceClientMessage.mic_audio (field 2, wire 2 = 0x12)
        assertEquals(0x12, frames[1][0].toInt() and 0xFF)
        assertEquals(0x12, frames[2][0].toInt() and 0xFF)
    }
}
