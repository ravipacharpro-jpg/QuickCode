package dev.quickcode.mobile.data.voice

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin protobuf wire-format codec for exa.remote_agent_proxy_pb (Voice.proto).
 */
internal object VoiceProtoCodec {

    enum class SessionState(val code: Int) {
        STATE_UNSPECIFIED(0),
        STARTING(1),
        LISTENING(2),
        RETRYING(3),
        STOPPING(4),
        FAILED(5);

        companion object {
            fun fromCode(code: Int): SessionState = entries.firstOrNull { it.code == code } ?: STATE_UNSPECIFIED
        }
    }

    sealed interface ServerMessage {
        data class VoiceAudio(val pcm24kMono: ByteArray) : ServerMessage
        data class Status(
            val state: SessionState,
            val failureReason: Int,
            val message: String,
            val attempt: Int,
            val maxAttempts: Int,
            val cascadeId: String,
        ) : ServerMessage
        data class Event(val name: String) : ServerMessage
        data class VoiceTranscript(val text: String, val seq: Int, val audioMs: Int) : ServerMessage
        data class UserSpeech(val text: String, val seq: Int, val interim: Boolean) : ServerMessage
        data object ClearAudio : ServerMessage
        data class AudioTiming(val seq: Int, val audioMs: Int, val playbackSpeed: Double) : ServerMessage
    }

    fun encodeSetup(
        cascadeId: String,
        voice: String,
        sampleRateHz: Int = 16000,
        agentName: String = "",
        personaInstructions: String = "",
        asrHints: List<String> = emptyList(),
    ): ByteArray {
        val nested = ByteArrayOutputStream(256 + personaInstructions.length)
        if (cascadeId.isNotEmpty()) {
            writeTag(nested, 1, WIRE_LEN)
            writeBytes(nested, cascadeId.toByteArray(Charsets.UTF_8))
        }
        if (voice.isNotEmpty()) {
            writeTag(nested, 2, WIRE_LEN)
            writeBytes(nested, voice.toByteArray(Charsets.UTF_8))
        }
        if (sampleRateHz > 0) {
            writeTag(nested, 3, WIRE_VARINT)
            writeVarint(nested, sampleRateHz.toLong())
        }
        val cleanHints = asrHints.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanHints.isNotEmpty()) {
            // AsrHint (Setup field 13): repeated string texts = field 5
            val hintMsg = ByteArrayOutputStream(64)
            for (phrase in cleanHints) {
                writeTag(hintMsg, 5, WIRE_LEN)
                writeBytes(hintMsg, phrase.toByteArray(Charsets.UTF_8))
            }
            writeTag(nested, 13, WIRE_LEN)
            writeBytes(nested, hintMsg.toByteArray())
        }
        if (agentName.isNotEmpty()) {
            writeTag(nested, 20, WIRE_LEN)
            writeBytes(nested, agentName.toByteArray(Charsets.UTF_8))
        }
        if (personaInstructions.isNotEmpty()) {
            writeTag(nested, 21, WIRE_LEN)
            writeBytes(nested, personaInstructions.toByteArray(Charsets.UTF_8))
        }
        val payload = nested.toByteArray()
        val out = ByteArrayOutputStream(payload.size + 4)
        writeTag(out, 1, WIRE_LEN)
        writeBytes(out, payload)
        return out.toByteArray()
    }

    fun encodeMicAudio(pcm16kMono: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(pcm16kMono.size + 8)
        writeTag(out, 2, WIRE_LEN)
        writeBytes(out, pcm16kMono)
        return out.toByteArray()
    }

    fun encodeSettingsUpdate(planModel: Int? = null, playbackSpeed: Double? = null): ByteArray {
        val nested = ByteArrayOutputStream(16)
        if (planModel != null && planModel != 0) {
            writeTag(nested, 1, WIRE_VARINT)
            writeVarint(nested, planModel.toLong())
        }
        if (playbackSpeed != null) {
            writeTag(nested, 2, WIRE_FIXED64)
            writeFixed64(nested, java.lang.Double.doubleToRawLongBits(playbackSpeed))
        }
        val payload = nested.toByteArray()
        val out = ByteArrayOutputStream(payload.size + 4)
        writeTag(out, 3, WIRE_LEN)
        writeBytes(out, payload)
        return out.toByteArray()
    }

    fun encodeUserTranscript(text: String, isFinal: Boolean = true): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val nested = ByteArrayOutputStream(utf8.size + 8)
        writeTag(nested, 1, WIRE_LEN)
        writeBytes(nested, utf8)
        if (isFinal) {
            writeTag(nested, 2, WIRE_VARINT)
            writeVarint(nested, 1L)
        }
        val payload = nested.toByteArray()
        val out = ByteArrayOutputStream(payload.size + 4)
        writeTag(out, 5, WIRE_LEN)
        writeBytes(out, payload)
        return out.toByteArray()
    }

    fun decodeServerMessage(data: ByteArray): List<ServerMessage> {
        val r = Reader(data, 0, data.size)
        val results = mutableListOf<ServerMessage>()
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == WIRE_LEN -> results += ServerMessage.VoiceAudio(r.readBytes())
                field == 2 && wire == WIRE_LEN -> results += decodeStatus(r.readSlice())
                field == 4 && wire == WIRE_LEN -> results += decodeEvent(r.readSlice())
                field == 7 && wire == WIRE_LEN -> results += decodeVoiceTranscript(r.readSlice())
                field == 8 && wire == WIRE_LEN -> results += decodeUserSpeech(r.readSlice())
                field == 9 && wire == WIRE_LEN -> {
                    r.readBytes()
                    results += ServerMessage.ClearAudio
                }
                field == 10 && wire == WIRE_LEN -> results += decodeAudioTiming(r.readSlice())
                else -> r.skipField(wire)
            }
        }
        return results
    }

    private fun decodeStatus(r: Reader): ServerMessage.Status {
        var state = SessionState.STATE_UNSPECIFIED
        var failure = 0
        var message = ""
        var attempt = 0
        var maxAttempts = 0
        var cascadeId = ""
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == WIRE_VARINT -> state = SessionState.fromCode(r.readVarint().toInt())
                field == 2 && wire == WIRE_VARINT -> failure = r.readVarint().toInt()
                field == 3 && wire == WIRE_LEN -> message = r.readString()
                field == 4 && wire == WIRE_VARINT -> attempt = r.readVarint().toInt()
                field == 5 && wire == WIRE_VARINT -> maxAttempts = r.readVarint().toInt()
                field == 6 && wire == WIRE_LEN -> cascadeId = r.readString()
                else -> r.skipField(wire)
            }
        }
        return ServerMessage.Status(state, failure, message, attempt, maxAttempts, cascadeId)
    }

    private fun decodeEvent(r: Reader): ServerMessage.Event {
        var name = ""
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            if (field == 1 && wire == WIRE_LEN) {
                name = r.readString()
            } else {
                r.skipField(wire)
            }
        }
        return ServerMessage.Event(name)
    }

    private fun decodeVoiceTranscript(r: Reader): ServerMessage.VoiceTranscript {
        var text = ""
        var seq = 0
        var audioMs = 0
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == WIRE_LEN -> text = r.readString()
                field == 2 && wire == WIRE_VARINT -> seq = r.readVarint().toInt()
                field == 3 && wire == WIRE_VARINT -> audioMs = r.readVarint().toInt()
                else -> r.skipField(wire)
            }
        }
        return ServerMessage.VoiceTranscript(text, seq, audioMs)
    }

    private fun decodeUserSpeech(r: Reader): ServerMessage.UserSpeech {
        var text = ""
        var seq = 0
        var interim = false
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == WIRE_LEN -> text = r.readString()
                field == 2 && wire == WIRE_VARINT -> seq = r.readVarint().toInt()
                field == 3 && wire == WIRE_VARINT -> interim = r.readVarint() != 0L
                else -> r.skipField(wire)
            }
        }
        return ServerMessage.UserSpeech(text, seq, interim)
    }

    private fun decodeAudioTiming(r: Reader): ServerMessage.AudioTiming {
        var seq = 0
        var audioMs = 0
        var speed = 1.0
        while (!r.eof()) {
            val tag = r.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == WIRE_VARINT -> seq = r.readVarint().toInt()
                field == 2 && wire == WIRE_VARINT -> audioMs = r.readVarint().toInt()
                field == 3 && wire == WIRE_FIXED64 -> speed = java.lang.Double.longBitsToDouble(r.readFixed64())
                else -> r.skipField(wire)
            }
        }
        return ServerMessage.AudioTiming(seq, audioMs, speed)
    }

    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED64 = 1
    private const val WIRE_LEN = 2
    private const val WIRE_FIXED32 = 5

    private fun writeTag(out: ByteArrayOutputStream, field: Int, wireType: Int) {
        writeVarint(out, ((field shl 3) or wireType).toLong())
    }

    private fun writeBytes(out: ByteArrayOutputStream, bytes: ByteArray) {
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    private fun writeFixed64(out: ByteArrayOutputStream, value: Long) {
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
        out.write(buf)
    }

    private class Reader(private val data: ByteArray, start: Int, private val end: Int) {
        private var pos = start

        fun eof(): Boolean = pos >= end

        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (pos < end && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7F) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return result
        }

        fun readFixed64(): Long {
            if (pos + 8 > end) {
                pos = end
                return 0L
            }
            val v = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
            pos += 8
            return v
        }

        fun readBytes(): ByteArray {
            val len = readVarint().toInt().coerceAtLeast(0)
            val safe = minOf(len, end - pos)
            val slice = data.copyOfRange(pos, pos + safe)
            pos += safe
            return slice
        }

        fun readString(): String = String(readBytes(), Charsets.UTF_8)

        fun readSlice(): Reader {
            val len = readVarint().toInt().coerceAtLeast(0)
            val safe = minOf(len, end - pos)
            val child = Reader(data, pos, pos + safe)
            pos += safe
            return child
        }

        fun skipField(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_FIXED64 -> pos = minOf(end, pos + 8)
                WIRE_LEN -> {
                    val len = readVarint().toInt().coerceAtLeast(0)
                    pos = minOf(end, pos + len)
                }
                WIRE_FIXED32 -> pos = minOf(end, pos + 4)
                else -> pos = end
            }
        }
    }
}
