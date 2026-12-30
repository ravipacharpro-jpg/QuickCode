package dev.quickcode.mobile.data.studio

import dev.quickcode.mobile.data.runtime.NativeProcess
import dev.quickcode.mobile.data.runtime.RuntimeBootstrapInstaller
import dev.quickcode.mobile.data.runtime.SpawnedPtySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class PtyTerminalState(
    val running: Boolean = false,
    val transcript: String = "PTY session not started. Start session or run command once Ubuntu PRoot is ready.",
    val exitCode: Int? = null,
)

/**
 * Real /dev/ptmx PTY terminal session running `/bin/bash -il` inside Ubuntu 24.04.5 PRoot.
 */
internal class ProotPtyTerminal(
    private val installer: RuntimeBootstrapInstaller,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(PtyTerminalState())
    val state: StateFlow<PtyTerminalState> = _state.asStateFlow()

    @Volatile private var session: SpawnedPtySession? = null
    private val buffer = StringBuilder()

    fun ensureStarted() {
        synchronized(lock) {
            if (session != null && session?.exited == false) return
            if (!installer.isInstalled()) return

            val stubPort = installer.dnsCoordinator.ensureStarted()
            installer.dnsCoordinator.syncResolvConf()
            val argv = installer.layout.prootCommand(
                guestCommand = listOf("/bin/bash", "-il"),
                guestEnv = mapOf("PS1" to "quickcode:\\w\\$ "),
            )
            val spawned = NativeProcess.startPty(
                argv = argv,
                environment = installer.layout.hostEnvironment(stubPort),
                workingDirectory = installer.layout.runtimeRoot.absolutePath,
                rows = 30,
                cols = 64,
            )
            session = spawned
            _state.value = PtyTerminalState(running = true, transcript = "", exitCode = null)

            scope.launch(Dispatchers.IO) {
                val readBuf = ByteArray(4096)
                try {
                    while (true) {
                        val n = spawned.streamIn.read(readBuf)
                        if (n <= 0) break
                        val chunk = stripAnsiAndNormalize(String(readBuf, 0, n, Charsets.UTF_8))
                        appendTranscript(chunk)
                    }
                } catch (_: Throwable) {
                } finally {
                    val code = runCatching { spawned.waitFor() }.getOrDefault(-1)
                    synchronized(lock) {
                        if (session === spawned) session = null
                    }
                    _state.value = _state.value.copy(running = false, exitCode = code)
                }
            }
        }
    }

    fun writeLine(command: String) {
        if (session == null || session?.exited == true) ensureStarted()
        val s = session ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                s.streamOut.write((command + "\n").toByteArray(Charsets.UTF_8))
                s.streamOut.flush()
            }
        }
    }

    fun sendCtrlC() {
        val s = session ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                s.streamOut.write(byteArrayOf(0x03))
                s.streamOut.flush()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            session?.close()
            session = null
            _state.value = _state.value.copy(running = false)
        }
    }

    private fun appendTranscript(chunk: String) {
        synchronized(buffer) {
            buffer.append(chunk)
            if (buffer.length > MAX_CHARS) {
                buffer.delete(0, buffer.length - (MAX_CHARS / 2))
            }
            _state.value = _state.value.copy(transcript = buffer.toString())
        }
    }

    companion object {
        private const val MAX_CHARS = 32_768
        private val ansiRegex = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]|\u001B\][^\u0007\u001B]*(?:\u0007|\u001B\\)""")

        internal fun stripAnsiAndNormalize(raw: String): String =
            raw.replace(ansiRegex, "").replace("\r\n", "\n").replace("\r", "\n")
    }
}
