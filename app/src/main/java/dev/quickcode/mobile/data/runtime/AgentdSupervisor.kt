package dev.quickcode.mobile.data.runtime

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class AgentdEndpoint(val port: Int, val token: String) {
    val baseUrl: String get() = "http://127.0.0.1:$port"
}

internal sealed interface AgentdLifecycle {
    data object Stopped : AgentdLifecycle
    data object Starting : AgentdLifecycle
    data class Running(val endpoint: AgentdEndpoint) : AgentdLifecycle
    data class Failed(val message: String) : AgentdLifecycle
}

/**
 * Supervises quickcode-agentd inside PRoot Ubuntu 24.04.5 with a per-boot random 256-bit Bearer token.
 */
internal class AgentdSupervisor(
    private val installer: RuntimeBootstrapInstaller,
    private val scope: CoroutineScope,
    private val bridgeUrl: String = "",
    private val bridgeToken: String = "",
) {
    private val layout = installer.layout
    private val startMutex = Mutex()
    private val procLock = Any()

    private val _state = MutableStateFlow<AgentdLifecycle>(AgentdLifecycle.Stopped)
    val state: StateFlow<AgentdLifecycle> = _state.asStateFlow()

    @Volatile private var process: SpawnedGuestProcess? = null

    suspend fun ensureRunning(): AgentdEndpoint = startMutex.withLock {
        val current = _state.value
        val proc = process
        if (current is AgentdLifecycle.Running && proc != null && !proc.exited) {
            return@withLock current.endpoint
        }

        check(installer.isInstalled()) { "Install Ubuntu PRoot runtime first" }
        _state.value = AgentdLifecycle.Starting

        return try {
            val ep = launchSupervisor()
            _state.value = AgentdLifecycle.Running(ep)
            ep
        } catch (t: Throwable) {
            stopLocked()
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Could not start quickcode-agentd"
            _state.value = AgentdLifecycle.Failed(msg)
            throw t
        }
    }

    suspend fun stop() {
        stopLocked()
        _state.value = AgentdLifecycle.Stopped
    }

    private suspend fun launchSupervisor(): AgentdEndpoint {
        stopLocked()
        withContext(Dispatchers.IO) {
            installer.ensureBundledAgentd()
            installer.dnsCoordinator.syncResolvConf()
        }
        val stubPort = installer.dnsCoordinator.ensureStarted()

        val token = generateToken()
        val guestCmd = buildList {
            add("/usr/local/bin/quickcode-agentd")
            add("--bind"); add("127.0.0.1")
            add("--port"); add("0")
            add("--home"); add("/root")
            add("--root"); add("/")
            add("--workspace"); add("/root/workspace")
            if (bridgeUrl.isNotBlank()) {
                add("--bridge-url"); add(bridgeUrl)
            }
        }
        val guestEnv = buildMap {
            put("QUICKCODE_AGENTD_TOKEN", token)
            if (bridgeToken.isNotBlank()) put("QUICKCODE_BRIDGE_TOKEN", bridgeToken)
        }
        val argv = layout.prootCommand(
            guestCommand = guestCmd,
            guestEnv = guestEnv,
        )

        val spawned = NativeProcess.start(
            argv = argv,
            environment = layout.hostEnvironment(stubPort),
            workingDirectory = layout.runtimeRoot.absolutePath,
        )
        synchronized(procLock) {
            process = spawned
        }

        val readyPort = CompletableDeferred<Int>()
        val recentLines = mutableListOf<String>()

        scope.launch(Dispatchers.IO) {
            try {
                BufferedReader(InputStreamReader(spawned.output)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.contains("error", ignoreCase = true) || line.contains("panic", ignoreCase = true) || line.contains("failed", ignoreCase = true)) {
                            Log.w(TAG, "[agentd] $line")
                        }
                        synchronized(recentLines) {
                            recentLines.add(line)
                            if (recentLines.size > 40) recentLines.removeAt(0)
                        }
                        if (line.startsWith("READY port=")) {
                            val parsed = line.removePrefix("READY port=").trim().toIntOrNull()
                            if (parsed != null && parsed in 1..65535) {
                                readyPort.complete(parsed)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                val exit = runCatching { spawned.waitFor() }.getOrDefault(-1)
                if (!readyPort.isCompleted) {
                    val tail = synchronized(recentLines) { recentLines.joinToString(" | ") }
                    readyPort.completeExceptionally(
                        IllegalStateException("quickcode-agentd exited early ($exit): $tail"),
                    )
                }
                synchronized(procLock) {
                    if (process === spawned) {
                        process = null
                        if (_state.value is AgentdLifecycle.Running) {
                            _state.value = AgentdLifecycle.Stopped
                        }
                    }
                }
            }
        }

        val port = withTimeoutOrNull(15_000L) { readyPort.await() }
            ?: run {
                stopLocked()
                val tail = synchronized(recentLines) { recentLines.joinToString(" | ") }
                error("Timed out waiting for quickcode-agentd READY port ($tail)")
            }
        return AgentdEndpoint(port = port, token = token)
    }

    private suspend fun stopLocked() {
        val p = synchronized(procLock) {
            val old = process
            process = null
            old
        }
        if (p != null) {
            runCatching { p.sendSigTerm() }
            delay(150)
            runCatching { p.destroy() }
        }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "AgentdSupervisor"
    }
}
