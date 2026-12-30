package dev.quickcode.mobile.data.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.quickcode.mobile.domain.VoiceMode
import dev.quickcode.mobile.domain.VoicePhase
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Dual-mode Live Voice Engine:
 * - GEMINI_HUB: Connects to Google-authenticated `agy --hub /voice/ws` (no API key)
 *   streaming 16 kHz PCM mic frames and playing 24 kHz audio with <20 ms barge-in stop.
 * - ON_DEVICE: Zero-config Android SpeechRecognizer + TTS with instant barge-in
 *   so live voice works immediately on first app launch.
 */
class QuickCodeVoiceEngine(private val context: Context) {
    private val app = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var hubJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private val speakingFlag = AtomicBoolean(false)

    private val wsClient by lazy {
        HttpClient(OkHttp) {
            install(WebSockets)
        }
    }

    fun initTts() {
        if (tts != null) return
        mainHandler.post {
            tts = TextToSpeech(app) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.forLanguageTag("hi-IN")
                }
            }
        }
    }

    fun start(
        mode: VoiceMode,
        hubBaseUrl: String,
        onPhase: (VoicePhase) -> Unit,
        onTranscript: (String, Boolean) -> Unit,
        onError: (String) -> Unit,
    ) {
        stop()
        when (mode) {
            VoiceMode.GEMINI_HUB -> startHubSession(hubBaseUrl, onPhase, onTranscript, onError)
            VoiceMode.ON_DEVICE -> startDeviceRecognition(onPhase, onTranscript, onError)
        }
    }

    private fun startHubSession(
        hubBaseUrl: String,
        onPhase: (VoicePhase) -> Unit,
        onTranscript: (String, Boolean) -> Unit,
        onError: (String) -> Unit,
    ) {
        onPhase(VoicePhase.CONNECTING)
        val wsUrl = hubBaseUrl.trimEnd('/')
            .replaceFirst("http://", "ws://")
            .replaceFirst("https://", "wss://") + "/voice/ws"

        hubJob = scope.launch {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val prevMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            try {
                wsClient.webSocket(wsUrl) {
                    onPhase(VoicePhase.LISTENING)
                    val micJob = launch { streamMicPcm { bytes -> send(Frame.Binary(true, bytes)) } }
                    for (frame in incoming) {
                        when (frame) {
                            is Frame.Text -> {
                                val msg = frame.readText()
                                if (msg.isNotBlank()) onTranscript(msg, false)
                            }
                            is Frame.Binary -> {
                                onPhase(VoicePhase.SPEAKING)
                                playPcmChunk(frame.readBytes())
                            }
                            else -> Unit
                        }
                    }
                    micJob.cancel()
                }
            } catch (t: Throwable) {
                onError("Hub /voice/ws unreachable (${t.message}). Using Device Voice or start agy hub.")
                onPhase(VoicePhase.IDLE)
            } finally {
                am.mode = prevMode
                releaseTrack()
            }
        }
    }

    @Suppress("MissingPermission")
    private suspend fun streamMicPcm(onChunk: suspend (ByteArray) -> Unit) {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(1280)

        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        val aec = if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
        } else {
            null
        }
        val buf = ByteArray(1280) // 40 ms @ 16 kHz mono
        try {
            record.startRecording()
            while (scope.isActive && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = record.read(buf, 0, buf.size)
                if (read > 0) onChunk(buf.copyOf(read))
            }
        } finally {
            aec?.release()
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun playPcmChunk(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val track = activeTrack ?: AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(24_000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bytes.size.coerceAtLeast(4800))
            .build().also {
                it.play()
                activeTrack = it
            }
        speakingFlag.set(true)
        track.write(bytes, 0, bytes.size)
    }

    private fun startDeviceRecognition(
        onPhase: (VoicePhase) -> Unit,
        onTranscript: (String, Boolean) -> Unit,
        onError: (String) -> Unit,
    ) {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                onError("Android speech recognition service is unavailable on this device.")
                onPhase(VoicePhase.IDLE)
                return@post
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(app)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = onPhase(VoicePhase.LISTENING)
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = onPhase(VoicePhase.THINKING)
                override fun onError(error: Int) {
                    onError("Speech recognizer error ($error)")
                    onPhase(VoicePhase.IDLE)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) onTranscript(text, false)
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isNotBlank()) onTranscript(text, true) else onPhase(VoicePhase.IDLE)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            }
            sr.startListening(intent)
        }
    }

    fun speak(text: String, onDone: () -> Unit) {
        if (!ttsReady || text.isBlank()) {
            onDone()
            return
        }
        val id = UUID.randomUUID().toString()
        speakingFlag.set(true)
        mainHandler.post {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    speakingFlag.set(false)
                    onDone()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    speakingFlag.set(false)
                    onDone()
                }
            })
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        }
    }

    /** Instant <20 ms barge-in: mutes/flushes AudioTrack and stops TTS immediately. */
    fun bargeIn() {
        speakingFlag.set(false)
        mainHandler.post { tts?.stop() }
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
        }
    }

    fun stop() {
        bargeIn()
        hubJob?.cancel()
        hubJob = null
        releaseTrack()
        mainHandler.post {
            recognizer?.destroy()
            recognizer = null
        }
    }

    private fun releaseTrack() {
        runCatching {
            activeTrack?.stop()
            activeTrack?.release()
        }
        activeTrack = null
    }
}
