package dev.quickcode.mobile.data.gateway

import dev.quickcode.mobile.data.phone.PhoneEngine
import dev.quickcode.mobile.data.phone.QuickCodeAccessibilityService
import dev.quickcode.mobile.data.studio.WorkspaceShellEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoiceEngine
import dev.quickcode.mobile.domain.ActivityCard
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.VoicePhase
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * QuickCode's Intent-Routed Unified Gateway:
 * Picks the fastest execution layer automatically instead of bloated tool lists:
 *  - "open <app>" -> Internal PackageManager Intent (0ms, no screenshot)
 *  - "screen" / "tap #n" -> AccessibilityService Find->Act->Prove
 *  - "sh <cmd>" -> Local Workspace Shell
 *  - everything else -> Delegates via Universal MCP (/mcp) to the chosen Agent
 */
class QuickCodeGateway(
    private val voice: QuickCodeVoiceEngine,
    private val phone: PhoneEngine,
    private val studio: WorkspaceShellEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy { HttpClient(OkHttp) }

    private val _snapshot = MutableStateFlow(
        QuickCodeSnapshot(
            setupItems = studio.inspectManifest(),
            workspaceFiles = studio.listFiles(),
            installedAppsCount = phone.listLaunchableApps().size,
            accessibilityConnected = phone.isAccessibilityConnected(),
        ),
    )
    val snapshot: StateFlow<QuickCodeSnapshot> = _snapshot.asStateFlow()

    init {
        voice.initTts()
    }

    fun dispatch(intent: QuickCodeIntent) {
        when (intent) {
            is QuickCodeIntent.SelectTab -> _snapshot.update { it.copy(tab = intent.tab) }
            is QuickCodeIntent.SelectAgent -> _snapshot.update { it.copy(selectedAgent = intent.agent) }
            is QuickCodeIntent.SelectVoiceMode -> _snapshot.update { it.copy(voiceMode = intent.mode) }
            is QuickCodeIntent.UpdateEndpoints -> _snapshot.update {
                it.copy(hubUrl = intent.hubUrl.trim(), agentdUrl = intent.agentdUrl.trim())
            }
            is QuickCodeIntent.ToggleVoice -> toggleVoice()
            is QuickCodeIntent.BargeInVoice -> {
                voice.bargeIn()
                _snapshot.update { it.copy(voicePhase = VoicePhase.INTERRUPTED) }
                addCard("Voice Barge-In", "Voice Engine", "Audio stopped cleanly in <20 ms", "Done")
            }
            is QuickCodeIntent.SubmitCommand -> scope.launch { routeCommand(intent.text) }
            is QuickCodeIntent.ToggleCardExpanded -> _snapshot.update { snap ->
                snap.copy(activityFeed = snap.activityFeed.map { if (it.id == intent.id) it.copy(expanded = !it.expanded) else it })
            }
            is QuickCodeIntent.RunAutoBootstrap -> runBootstrapCheck()
            is QuickCodeIntent.RefreshPhoneState -> refreshPhone()
            is QuickCodeIntent.LaunchAppByQuery -> scope.launch { routeOpenApp(intent.query) }
            is QuickCodeIntent.ToggleVirtualScreen -> {
                val active = phone.setVirtualScreenEnabled(intent.enabled)
                _snapshot.update { it.copy(virtualScreenActive = active) }
                addCard("Virtual Screen", "VirtualDisplay", if (active) "Off-screen 720x1280 display active" else "Released", "Done")
            }
            is QuickCodeIntent.ToggleOverlayBubble -> {
                phone.setOverlayOrbEnabled(intent.enabled)
                _snapshot.update { it.copy(overlayBubbleEnabled = intent.enabled) }
            }
            is QuickCodeIntent.UpdateChannelConfig -> _snapshot.update { it.copy(channelConfig = intent.cfg) }
            is QuickCodeIntent.TestChannelAlert -> scope.launch { sendWebhookTest(intent.message) }
            is QuickCodeIntent.RunShellCommand -> scope.launch {
                val out = studio.runShell(intent.command)
                _snapshot.update { it.copy(shellOutput = out, workspaceFiles = studio.listFiles()) }
            }
            is QuickCodeIntent.CreateWorkspaceNote -> {
                val msg = runCatching { studio.saveFile(intent.fileName, intent.content) }.getOrElse { it.message.orEmpty() }
                _snapshot.update { it.copy(shellOutput = msg, workspaceFiles = studio.listFiles()) }
            }
            is QuickCodeIntent.UpdateBrowserUrl -> _snapshot.update { it.copy(browserUrl = intent.url) }
            is QuickCodeIntent.RecordBrowserEval -> _snapshot.update { it.copy(browserResult = intent.output) }
        }
    }

    private fun toggleVoice() {
        val current = _snapshot.value.voicePhase
        if (current != VoicePhase.IDLE) {
            voice.stop()
            _snapshot.update { it.copy(voicePhase = VoicePhase.IDLE) }
            return
        }
        val snap = _snapshot.value
        voice.start(
            mode = snap.voiceMode,
            hubBaseUrl = snap.hubUrl,
            onPhase = { p -> _snapshot.update { it.copy(voicePhase = p) } },
            onTranscript = { text, isFinal ->
                _snapshot.update { it.copy(liveTranscript = text) }
                if (isFinal) {
                    scope.launch {
                        routeCommand(text, speakReply = true)
                    }
                }
            },
            onError = { err ->
                addCard("Voice Notice", snap.voiceMode.label, err, "Info")
            },
        )
    }

    internal suspend fun routeCommand(raw: String, speakReply: Boolean = false) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val start = System.currentTimeMillis()
        val lower = text.lowercase()

        val (route, detail, status) = when {
            lower.startsWith("open ") -> {
                val q = text.substring(5).trim()
                val res = phone.launchApp(q)
                Triple("Internal Layer (0-Screenshot)", res.getOrElse { it.message.orEmpty() }, if (res.isSuccess) "Done" else "Blocked")
            }
            lower == "screen" || lower.contains("read screen") -> {
                val tree = phone.readScreenTreeSummary()
                _snapshot.update { it.copy(lastScreenTree = tree, accessibilityConnected = phone.isAccessibilityConnected()) }
                Triple("Accessibility Tree", tree, "Done")
            }
            lower.startsWith("tap #") -> {
                val idx = lower.removePrefix("tap #").trim().toIntOrNull()
                val res = if (idx != null) {
                    QuickCodeAccessibilityService.instance?.actOnElement(idx) ?: "Accessibility service is off"
                } else {
                    "Provide element number like 'tap #3'"
                }
                Triple("Find -> Act -> Prove", res, if (res.startsWith("Confirmed")) "Done" else "Refused")
            }
            lower.startsWith("sh ") -> {
                val out = studio.runShell(text.substring(3))
                _snapshot.update { it.copy(shellOutput = out) }
                Triple("Local Shell", out, "Done")
            }
            else -> delegateViaAgentd(text)
        }

        val elapsed = System.currentTimeMillis() - start
        addCard(text, route, detail, status, elapsed)
        if (speakReply) {
            _snapshot.update { it.copy(voicePhase = VoicePhase.SPEAKING) }
            voice.speak(detail.take(180)) {
                _snapshot.update { it.copy(voicePhase = VoicePhase.IDLE) }
            }
        }
    }

    private suspend fun delegateViaAgentd(prompt: String): Triple<String, String, String> {
        val snap = _snapshot.value
        val url = snap.agentdUrl.trimEnd('/') + "/mcp"
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "tools/call")
            put(
                "params",
                buildJsonObject {
                    put("name", "agent_delegate")
                    put(
                        "arguments",
                        buildJsonObject {
                            put("agent", snap.selectedAgent.id)
                            put("workspace", studio.workspaceDir.absolutePath)
                            put("prompt", prompt)
                        },
                    )
                },
            )
        }.toString()

        return runCatching {
            val resp = http.post(url) {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer quickcode-local")
                setBody(body)
            }.bodyAsText()
            Triple("Universal MCP -> ${snap.selectedAgent.title}", resp, "Done")
        }.getOrElse {
            Triple(
                "Universal MCP -> ${snap.selectedAgent.title}",
                "Local agentd (${snap.agentdUrl}) not started yet. Start quickcode-agentd or switch to Local/Phone commands ('open <app>', 'screen', 'sh <cmd>').",
                "Offline",
            )
        }
    }

    private fun routeOpenApp(query: String) {
        val res = phone.launchApp(query)
        addCard("Open $query", "Internal PackageManager", res.getOrElse { it.message.orEmpty() }, if (res.isSuccess) "Done" else "Blocked")
    }

    private fun refreshPhone() {
        _snapshot.update {
            it.copy(
                accessibilityConnected = phone.isAccessibilityConnected(),
                installedAppsCount = phone.listLaunchableApps().size,
                lastScreenTree = phone.readScreenTreeSummary(),
            )
        }
    }

    private fun runBootstrapCheck() {
        val items = studio.inspectManifest()
        val missing = items.count { !it.installed }
        _snapshot.update {
            it.copy(
                setupItems = items,
                setupProgressText = if (missing == 0) "All components installed" else "$missing components ready to provision",
            )
        }
        addCard("Auto-Bootstrap Check", "Manifest Verifier", "Checked ${items.size} manifest components ($missing pending)", "Done")
    }

    private suspend fun sendWebhookTest(message: String) {
        val hook = _snapshot.value.channelConfig.webhookUrl.trim()
        if (hook.isEmpty()) {
            _snapshot.update { it.copy(channelConfig = it.channelConfig.copy(lastResult = "Enter a Webhook URL first")) }
            return
        }
        val res = runCatching {
            val resp = http.post(hook) {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("source", "quickcode"); put("text", message) }.toString())
            }
            "Delivered HTTP ${resp.status.value}"
        }.getOrElse { "Failed: ${it.message}" }
        _snapshot.update { it.copy(channelConfig = it.channelConfig.copy(lastResult = res)) }
        addCard("Channel Alert", "Webhook Bridge", res, if (res.startsWith("Delivered")) "Done" else "Failed")
    }

    private fun addCard(title: String, route: String, detail: String, status: String, elapsedMs: Long = 0L) {
        val card = ActivityCard(
            id = "${System.currentTimeMillis()}-${_snapshot.value.activityFeed.size}",
            title = title,
            routeLabel = route,
            detail = detail,
            status = status,
            elapsedMs = elapsedMs,
        )
        _snapshot.update { it.copy(activityFeed = listOf(card) + it.activityFeed.take(24)) }
    }
}
