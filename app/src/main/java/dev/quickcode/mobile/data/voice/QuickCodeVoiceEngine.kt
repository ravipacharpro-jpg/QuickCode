package dev.quickcode.mobile.data.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.VoicePhase
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

internal data class VoiceCallCallbacks(
    val onPhase: (VoicePhase, String) -> Unit,
    val onUserTranscript: (String, Boolean) -> Unit,
    val onAgentTranscript: (String) -> Unit,
    val onError: (String) -> Unit,
)

/**
 * Full-duplex Google-OAuth Live Voice call engine speaking binary Voice.proto frames over
 * agy --hub (/voice/ws, Sec-WebSocket-Protocol: jetski-voice-proto).
 *
 * Audio pipeline:
 * - AudioManager.MODE_IN_COMMUNICATION + USAGE_VOICE_COMMUNICATION
 * - 16 kHz mono PCM AudioRecord (VOICE_COMMUNICATION) with AcousticEchoCanceler + NoiseSuppressor ON, AGC OFF
 * - 600 ms pre-roll ring buffer (19,200 bytes) drained into WebSocket once open
 * - 24 kHz -> 48 kHz linear upsample AudioTrack with atomic generation counter & <20 ms flush on clear_audio / barge-in
 */
internal class QuickCodeVoiceEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    // Finite timeout client for REST probes (/voice/health, StartCascade) so a stalled socket never blocks CONNECTING forever.
    private val rpcClient = wsClient.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val wsReadyForLiveMic = AtomicBoolean(false)
    private val playGen = AtomicInteger(0)
    private val activeWs = AtomicReference<WebSocket?>(null)
    private val playQueue = LinkedBlockingQueue<Pair<Int, ByteArray>>()

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var aec: AcousticEchoCanceler? = null
    @Volatile private var ns: NoiseSuppressor? = null
    @Volatile private var agc: AutomaticGainControl? = null
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var recordThread: Thread? = null
    @Volatile private var playThread: Thread? = null
    @Volatile private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    @Volatile private var hasSavedAudioMode: Boolean = false
    @Volatile private var outputRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER
    @Volatile private var activeCascadeId: String = ""
    @Volatile private var activeVoiceName: String = "Fola"
    @Volatile private var lastPersonaSent: String = ""

    val isRunning: Boolean get() = running.get()

    suspend fun isHubHealthyQuick(hubBaseUrl: String, csrfToken: String): Boolean = withContext(Dispatchers.IO) {
        val base = hubBaseUrl.trimEnd('/')
        val req = Request.Builder()
            .url("$base/voice/health")
            .apply { if (csrfToken.isNotBlank()) header("x-codeium-csrf-token", csrfToken) }
            .get()
            .build()
        runCatching {
            rpcClient.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(1500, TimeUnit.MILLISECONDS)
                .callTimeout(2000, TimeUnit.MILLISECONDS)
                .build()
                .newCall(req)
                .execute()
                .use { it.code == 200 }
        }.getOrDefault(false)
    }

    suspend fun probeHealth(hubBaseUrl: String, csrfToken: String): Result<String> = withContext(Dispatchers.IO) {
        val base = hubBaseUrl.trimEnd('/')
        val deadlineNs = System.nanoTime() + 8_000_000_000L
        var attempt = 0
        while (System.nanoTime() < deadlineNs) {
            attempt++
            val req = Request.Builder()
                .url("$base/voice/health")
                .apply { if (csrfToken.isNotBlank()) header("x-codeium-csrf-token", csrfToken) }
                .get()
                .build()
            val res = runCatching {
                rpcClient.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val body = resp.body.string()
                    code to body
                }
            }
            if (res.isSuccess) {
                val (code, body) = res.getOrThrow()
                if (code == 200) return@withContext Result.success(body)
                if (code == 404 && attempt >= 4) {
                    return@withContext Result.failure(IllegalStateException("Voice endpoint unavailable on this agy build (404)"))
                }
            }
            val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) break
            delay(minOf(350L, remainingMs))
        }
        Result.failure(IllegalStateException("agy voice hub health check timed out (8s)"))
    }

    private suspend fun createCascadeConversation(hubBaseUrl: String, csrfToken: String): String? = withContext(Dispatchers.IO) {
        val base = hubBaseUrl.trimEnd('/')
        val body = """{"source":1}""".toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url("$base/exa.language_server_pb.LanguageServerService/StartCascade")
            .header("Content-Type", "application/json")
            .apply { if (csrfToken.isNotBlank()) header("x-codeium-csrf-token", csrfToken) }
            .post(body)
            .build()
        runCatching {
            rpcClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                org.json.JSONObject(resp.body.string()).optString("cascadeId").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    suspend fun startCall(
        hubBaseUrl: String,
        csrfToken: String,
        voiceName: String = "Fola",
        conversationId: String = UUID.randomUUID().toString(),
        personaProvider: () -> String = { "" },
        callbacks: VoiceCallCallbacks,
    ) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            callbacks.onError("Microphone permission required — allow Audio in Android Settings")
            callbacks.onPhase(VoicePhase.IDLE, "Mic permission required")
            return
        }
        stopCall()
        running.set(true)
        wsReadyForLiveMic.set(false)
        callbacks.onPhase(VoicePhase.CONNECTING, "Waiting for /voice/health…")

        val health = probeHealth(hubBaseUrl, csrfToken)
        if (health.isFailure) {
            running.set(false)
            val err = health.exceptionOrNull()?.message ?: "agy voice hub unavailable"
            callbacks.onError(err)
            callbacks.onPhase(VoicePhase.IDLE, err)
            return
        }

        callbacks.onPhase(VoicePhase.CONNECTING, "Creating voice session…")
        val activeCid = createCascadeConversation(hubBaseUrl, csrfToken) ?: conversationId
        activeCascadeId = activeCid
        activeVoiceName = voiceName
        lastPersonaSent = ""

        callbacks.onPhase(VoicePhase.CONNECTING, "Opening Voice.proto socket…")
        configureAudioRouting(outputRoute)
        startPlayerThread()
        val preRollBuffer = PreRollRingBuffer(PRE_ROLL_BYTES)
        startRecorderThread(preRollBuffer, callbacks)

        val wsBase = hubBaseUrl.trimEnd('/')
            .replaceFirst("http://", "ws://")
            .replaceFirst("https://", "wss://")
        val wsUrl = "$wsBase/voice/ws?conversation_id=$activeCid&sample_rate=$MIC_SAMPLE_RATE&voice=$voiceName"

        val req = Request.Builder()
            .url(wsUrl)
            .header("Sec-WebSocket-Protocol", "jetski-voice-proto")
            .header("User-Agent", "QuickCode-Android-Voice")
            .apply { if (csrfToken.isNotBlank()) header("x-codeium-csrf-token", csrfToken) }
            .build()

        val ws = wsClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!running.get()) {
                        webSocket.close(1000, "cancelled")
                        return
                    }
                    activeWs.set(webSocket)
                    callbacks.onPhase(VoicePhase.LISTENING, "Live Voice active (jetski-voice-proto)")
                    val persona = runCatching { personaProvider() }.getOrDefault("")
                    val preRoll = preRollBuffer.drain()
                    val initialFrames = buildInitialFrames(
                        cascadeId = activeCid,
                        voiceName = voiceName,
                        sampleRateHz = MIC_SAMPLE_RATE,
                        agentName = AGENT_NAME,
                        personaInstructions = persona,
                        preRollPcm = preRoll,
                        asrHints = QuickCodeVoicePersona.asrHintPhrases,
                    )
                    lastPersonaSent = persona
                    Log.i(TAG, "Setup frame queued (bytes=${initialFrames.firstOrNull()?.size ?: 0}, preRollFrames=${maxOf(0, initialFrames.size - 1)})")
                    for (frame in initialFrames) {
                        webSocket.send(frame.toByteString())
                    }
                    wsReadyForLiveMic.set(true)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleServerPacket(bytes.toByteArray(), callbacks)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "WebSocket failure", t)
                    if (running.get()) {
                        callbacks.onError(t.message ?: "Live voice socket error")
                        stopCall()
                        callbacks.onPhase(VoicePhase.IDLE, "Disconnected")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (running.get()) {
                        stopCall()
                        callbacks.onPhase(VoicePhase.IDLE, "Call ended ($code)")
                    }
                }
            },
        )
        activeWs.set(ws)
    }

    fun sendSetupUpdate(personaInstructions: String): Boolean {
        if (!running.get() || !wsReadyForLiveMic.get()) return false
        if (personaInstructions == lastPersonaSent) return false
        val ws = activeWs.get() ?: return false
        val cid = activeCascadeId
        if (cid.isBlank()) return false
        val frame = VoiceProtoCodec.encodeSetup(
            cascadeId = cid,
            voice = activeVoiceName,
            sampleRateHz = MIC_SAMPLE_RATE,
            agentName = AGENT_NAME,
            personaInstructions = personaInstructions,
            asrHints = QuickCodeVoicePersona.asrHintPhrases,
        )
        val ok = ws.send(frame.toByteString())
        if (ok) {
            lastPersonaSent = personaInstructions
        }
        return ok
    }

    fun sendTypedTurn(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val ws = activeWs.get() ?: return
        val encoded = VoiceProtoCodec.encodeUserTranscript(clean, isFinal = true)
        ws.send(encoded.toByteString())
    }

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
    }

    fun selectOutputRoute(route: AudioOutputRoute) {
        outputRoute = route
        if (running.get()) {
            configureAudioRouting(route)
        }
    }

    /**
     * <20ms local + protocol barge-in: increments generation counter, clears queued PCM,
     * and pauses+flushes+restarts AudioTrack immediately.
     */
    fun bargeIn() {
        playGen.incrementAndGet()
        playQueue.clear()
        val track = audioTrack ?: return
        runCatching {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.pause()
                track.flush()
                track.play()
            }
        }
    }

    fun stopCall() {
        running.set(false)
        wsReadyForLiveMic.set(false)
        bargeIn()
        activeWs.getAndSet(null)?.let { ws ->
            runCatching { ws.close(1000, "stopped") }
        }
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null

        recordThread?.interrupt()
        recordThread = null
        playThread?.interrupt()
        playThread = null

        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        activeCascadeId = ""
        lastPersonaSent = ""
        restoreAudioRouting()
    }

    private fun handleServerPacket(raw: ByteArray, callbacks: VoiceCallCallbacks) {
        val msgs = runCatching { VoiceProtoCodec.decodeServerMessage(raw) }.getOrNull().orEmpty()
        for (msg in msgs) {
            when (msg) {
                is VoiceProtoCodec.ServerMessage.VoiceAudio -> {
                    val gen = playGen.get()
                    if (msg.pcm24kMono.isNotEmpty()) {
                        callbacks.onPhase(VoicePhase.SPEAKING, "Gemini speaking")
                        val upsampled = upsample24kTo48k(msg.pcm24kMono)
                        playQueue.offer(gen to upsampled)
                    }
                }
                is VoiceProtoCodec.ServerMessage.ClearAudio -> {
                    bargeIn()
                    callbacks.onPhase(VoicePhase.INTERRUPTED, "Barge-in (<20 ms flush)")
                }
                is VoiceProtoCodec.ServerMessage.UserSpeech -> {
                    if (msg.text.isNotBlank()) {
                        callbacks.onUserTranscript(msg.text, !msg.interim)
                    }
                }
                is VoiceProtoCodec.ServerMessage.VoiceTranscript -> {
                    if (msg.text.isNotBlank()) {
                        callbacks.onAgentTranscript(msg.text)
                    }
                }
                is VoiceProtoCodec.ServerMessage.Status -> {
                    val phase = when (msg.state) {
                        VoiceProtoCodec.SessionState.STARTING, VoiceProtoCodec.SessionState.RETRYING -> VoicePhase.CONNECTING
                        VoiceProtoCodec.SessionState.LISTENING -> VoicePhase.LISTENING
                        VoiceProtoCodec.SessionState.STOPPING, VoiceProtoCodec.SessionState.FAILED -> VoicePhase.IDLE
                        else -> VoicePhase.THINKING
                    }
                    callbacks.onPhase(phase, msg.message.ifBlank { msg.state.name })
                    if (msg.state == VoiceProtoCodec.SessionState.FAILED) {
                        callbacks.onError(msg.message.ifBlank { "Voice session failed (${msg.failureReason})" })
                        stopCall()
                    }
                }
                is VoiceProtoCodec.ServerMessage.Event,
                is VoiceProtoCodec.ServerMessage.AudioTiming -> Unit
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRecorderThread(preRoll: PreRollRingBuffer, callbacks: VoiceCallCallbacks) {
        val minBuf = AudioRecord.getMinBufferSize(
            MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(MIC_CHUNK_BYTES * 4)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            callbacks.onError("AudioRecord initialization failed")
            return
        }
        audioRecord = recorder
        val sid = recorder.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
        }
        if (AutomaticGainControl.isAvailable()) {
            agc = AutomaticGainControl.create(sid)?.apply { enabled = false }
        }

        recorder.startRecording()
        recordThread = Thread({
            val buf = ByteArray(MIC_CHUNK_BYTES)
            while (running.get() && !Thread.currentThread().isInterrupted) {
                val n = runCatching { recorder.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (n <= 0) {
                    runCatching { Thread.sleep(20) }
                    continue
                }
                val frame = if (n == buf.size) buf.copyOf() else buf.copyOf(n)
                if (muted.get()) continue
                val ws = activeWs.get()
                if (ws == null || !wsReadyForLiveMic.get()) {
                    preRoll.push(frame)
                } else {
                    val encoded = VoiceProtoCodec.encodeMicAudio(frame)
                    ws.send(encoded.toByteString())
                }
            }
        }, "QuickCode-VoiceMic").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun startPlayerThread() {
        val minBuf = AudioTrack.getMinBufferSize(
            PLAY_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(PLAY_SLICE_BYTES * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(PLAY_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track

        playThread = Thread({
            while (running.get() && !Thread.currentThread().isInterrupted) {
                val item = runCatching { playQueue.poll(100, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                val (gen, pcm) = item
                if (gen != playGen.get()) continue
                var off = 0
                while (off < pcm.size && gen == playGen.get() && running.get()) {
                    val chunk = minOf(PLAY_SLICE_BYTES, pcm.size - off)
                    track.write(pcm, off, chunk)
                    off += chunk
                }
            }
        }, "QuickCode-VoicePlay").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun configureAudioRouting(route: AudioOutputRoute) {
        val am = audioManager ?: return
        if (!hasSavedAudioMode) {
            previousAudioMode = am.mode
            hasSavedAudioMode = true
        }
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wantTypes = when (route) {
                AudioOutputRoute.SPEAKER -> listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                AudioOutputRoute.EARPIECE -> listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
                AudioOutputRoute.BLUETOOTH -> listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            val dev = am.availableCommunicationDevices.firstOrNull { it.type in wantTypes }
            if (dev != null) am.setCommunicationDevice(dev)
        } else {
            @Suppress("DEPRECATION")
            if (route == AudioOutputRoute.BLUETOOTH) {
                runCatching { am.startBluetoothSco() }
                am.isBluetoothScoOn = true
                am.isSpeakerphoneOn = false
            } else {
                runCatching {
                    am.isBluetoothScoOn = false
                    am.stopBluetoothSco()
                }
                am.isSpeakerphoneOn = route == AudioOutputRoute.SPEAKER
            }
        }
    }

    private fun restoreAudioRouting() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
            }
        }
        if (hasSavedAudioMode) {
            runCatching { am.mode = previousAudioMode }
            hasSavedAudioMode = false
        }
    }

    /** Linear 24 kHz -> 48 kHz mono PCM16 upsampler. */
    private fun upsample24kTo48k(src: ByteArray): ByteArray {
        val sampleCount = src.size / 2
        if (sampleCount == 0) return ByteArray(0)
        val inBuf = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(sampleCount * 4)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        var prev = inBuf.getShort(0).toInt()
        for (i in 0 until sampleCount) {
            val cur = inBuf.getShort(i * 2).toInt()
            val mid = ((prev + cur) / 2).toShort()
            outBuf.putShort(cur.toShort())
            val next = if (i + 1 < sampleCount) inBuf.getShort((i + 1) * 2).toInt() else cur
            outBuf.putShort(((cur + next) / 2).toShort())
            prev = cur
            if (i == 0) {
                outBuf.putShort(0, cur.toShort())
                outBuf.putShort(2, mid)
            }
        }
        return out
    }

    private class PreRollRingBuffer(private val capacityBytes: Int) {
        private val lock = Any()
        private val buf = ByteArray(capacityBytes)
        private var writePos = 0
        private var filled = 0

        fun push(chunk: ByteArray) {
            synchronized(lock) {
                for (b in chunk) {
                    buf[writePos] = b
                    writePos = (writePos + 1) % capacityBytes
                    if (filled < capacityBytes) filled++
                }
            }
        }

        fun drain(): ByteArray = synchronized(lock) {
            if (filled == 0) return@synchronized ByteArray(0)
            val result = ByteArray(filled)
            val start = (writePos - filled + capacityBytes) % capacityBytes
            val firstPart = minOf(filled, capacityBytes - start)
            System.arraycopy(buf, start, result, 0, firstPart)
            if (filled > firstPart) {
                System.arraycopy(buf, 0, result, firstPart, filled - firstPart)
            }
            filled = 0
            writePos = 0
            result
        }
    }

    internal companion object {
        const val TAG = "QuickCodeLiveVoice"
        const val AGENT_NAME = "QuickCode"
        const val MIC_SAMPLE_RATE = 16_000
        const val PLAY_SAMPLE_RATE = 48_000
        const val MIC_CHUNK_BYTES = 640 // 20 ms at 16 kHz mono PCM16
        const val PRE_ROLL_BYTES = 19_200 // 600 ms at 16 kHz mono PCM16
        const val PLAY_SLICE_BYTES = 1920 // 20 ms at 48 kHz mono PCM16

        /**
         * Builds the initial WebSocket binary frames in strict wire order:
         * frame 0 is always VoiceClientMessage.Setup, followed by pre-roll MicAudio chunks.
         */
        fun buildInitialFrames(
            cascadeId: String,
            voiceName: String,
            sampleRateHz: Int,
            agentName: String,
            personaInstructions: String,
            preRollPcm: ByteArray,
            micChunkBytes: Int = MIC_CHUNK_BYTES,
            asrHints: List<String> = emptyList(),
        ): List<ByteArray> {
            val frames = ArrayList<ByteArray>(1 + (preRollPcm.size + micChunkBytes - 1) / micChunkBytes)
            frames += VoiceProtoCodec.encodeSetup(
                cascadeId = cascadeId,
                voice = voiceName,
                sampleRateHz = sampleRateHz,
                agentName = agentName,
                personaInstructions = personaInstructions,
                asrHints = asrHints,
            )
            var offset = 0
            while (offset < preRollPcm.size) {
                val end = minOf(offset + micChunkBytes, preRollPcm.size)
                frames += VoiceProtoCodec.encodeMicAudio(preRollPcm.copyOfRange(offset, end))
                offset = end
            }
            return frames
        }
    }
}
