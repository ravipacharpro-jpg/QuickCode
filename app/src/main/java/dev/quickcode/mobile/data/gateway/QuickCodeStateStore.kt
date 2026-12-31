package dev.quickcode.mobile.data.gateway

import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.RoutineUi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class PersistedQuickCodeState(
    val selectedAgent: AgentKind = AgentKind.OPENCODE,
    val openCodeModel: String = "opencode/big-pickle",
    val openCodeMode: String = "build",
    val agyModel: String = "",
    val agyMode: String = "auto",
    val agyVoice: String = "Fola",
    val chatTextSize: ChatTextSize = ChatTextSize.DEFAULT,
    val audioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val chatMessages: List<ChatMessageUi> = emptyList(),
    val routines: List<RoutineUi> = defaultRoutines(),
) {
    companion object {
        fun defaultRoutines(): List<RoutineUi> = listOf(
            RoutineUi(
                id = "routine-morning-brief",
                title = "Daily Workspace & Phone Brief",
                prompt = "Summarize workspace git status, files in /root/workspace, and current phone automation readiness briefly.",
                category = "Daily",
            ),
            RoutineUi(
                id = "routine-run-tests",
                title = "Run Project Tests",
                prompt = "Inspect /root/workspace and run the project's test suite, then report concise pass/fail results.",
                category = "Coding",
            ),
            RoutineUi(
                id = "routine-git-sync",
                title = "Git Status & Diff Summary",
                prompt = "Check git status and summarize any uncommitted changes cleanly.",
                category = "Coding",
            ),
            RoutineUi(
                id = "routine-chrome-check",
                title = "Open Chrome for Quick Check",
                prompt = "Open Chrome on the phone and confirm accessibility status.",
                category = "Automation",
            ),
        )
    }
}

/**
 * Atomic JSON store persisting chat history, agent/model preferences, and daily routines
 * across app restarts so context is never lost on Android process death.
 */
internal class QuickCodeStateStore(private val file: File) {

    @Synchronized
    fun load(): PersistedQuickCodeState {
        if (!file.isFile || file.length() == 0L) return PersistedQuickCodeState()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val agentId = root.optString("selected_agent", AgentKind.OPENCODE.id)
            val agent = AgentKind.entries.firstOrNull { it.id == agentId } ?: AgentKind.OPENCODE
            val model = root.optString("opencode_model", "opencode/big-pickle").ifBlank { "opencode/big-pickle" }
            val ocMode = root.optString("opencode_mode", "build").let { if (it == "plan") "plan" else "build" }
            val agyModel = root.optString("agy_model", "")
            val agyMode = root.optString("agy_mode", "auto").let { if (it in setOf("auto", "accept-edits", "plan")) it else "auto" }
            val agyVoice = root.optString("agy_voice", "Fola").ifBlank { "Fola" }
            val textSizeId = root.optString("chat_text_size", ChatTextSize.DEFAULT.id)
            val textSize = ChatTextSize.entries.firstOrNull { it.id == textSizeId } ?: ChatTextSize.DEFAULT
            val routeName = root.optString("audio_route", AudioOutputRoute.SPEAKER.name)
            val route = AudioOutputRoute.entries.firstOrNull { it.name == routeName } ?: AudioOutputRoute.SPEAKER

            val msgsArr = root.optJSONArray("chat_messages") ?: JSONArray()
            val seenMsgIds = HashSet<String>()
            val msgs = buildList {
                for (i in 0 until msgsArr.length()) {
                    val o = msgsArr.optJSONObject(i) ?: continue
                    val roleName = o.optString("role", ChatRole.USER.name)
                    val role = ChatRole.entries.firstOrNull { it.name == roleName } ?: ChatRole.USER
                    val text = o.optString("text", "")
                    val err = o.optString("error", "")
                    if (text.isBlank() && err.isBlank()) continue
                    val rawId = o.optString("id", "restored-$i").ifBlank { "restored-$i" }
                    val uniqueId = if (seenMsgIds.add(rawId)) rawId else "${rawId}_$i"
                    val status = o.optString("status", "")
                    val restoredLinkedId = if (status in setOf("completed", "failed", "stopped", "voice", "sent", "")) {
                        null
                    } else {
                        o.optString("linked_task_id", "").ifBlank { null }
                    }
                    add(
                        ChatMessageUi(
                            id = uniqueId,
                            role = role,
                            senderLabel = o.optString("sender_label", if (role == ChatRole.USER) "You" else "Assistant"),
                            text = text,
                            timestamp = o.optString("timestamp", ""),
                            status = status,
                            error = err,
                            linkedTaskId = restoredLinkedId,
                        ),
                    )
                }
            }.takeLast(60)

            val routinesArr = root.optJSONArray("routines")
            val routines = if (routinesArr != null && routinesArr.length() > 0) {
                buildList {
                    for (i in 0 until routinesArr.length()) {
                        val o = routinesArr.optJSONObject(i) ?: continue
                        val title = o.optString("title", "").trim()
                        val prompt = o.optString("prompt", "").trim()
                        if (title.isEmpty() || prompt.isEmpty()) continue
                        add(
                            RoutineUi(
                                id = o.optString("id", "routine-$i"),
                                title = title,
                                prompt = prompt,
                                category = o.optString("category", "Daily"),
                                lastRunAt = o.optString("last_run_at", ""),
                            ),
                        )
                    }
                }.ifEmpty { PersistedQuickCodeState.defaultRoutines() }
            } else {
                PersistedQuickCodeState.defaultRoutines()
            }

            PersistedQuickCodeState(
                selectedAgent = agent,
                openCodeModel = model,
                openCodeMode = ocMode,
                agyModel = agyModel,
                agyMode = agyMode,
                agyVoice = agyVoice,
                chatTextSize = textSize,
                audioRoute = route,
                chatMessages = msgs,
                routines = routines,
            )
        }.getOrDefault(PersistedQuickCodeState())
    }

    @Synchronized
    fun save(state: PersistedQuickCodeState) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
                .put("selected_agent", state.selectedAgent.id)
                .put("opencode_model", state.openCodeModel)
                .put("opencode_mode", state.openCodeMode)
                .put("agy_model", state.agyModel)
                .put("agy_mode", state.agyMode)
                .put("agy_voice", state.agyVoice)
                .put("chat_text_size", state.chatTextSize.id)
                .put("audio_route", state.audioRoute.name)

            val msgsArr = JSONArray()
            state.chatMessages
                .filterNot { it.status == "running" }
                .takeLast(60)
                .forEach { m ->
                    msgsArr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("role", m.role.name)
                            .put("sender_label", m.senderLabel)
                            .put("text", m.text)
                            .put("timestamp", m.timestamp)
                            .put("status", m.status)
                            .put("error", m.error)
                            .put("linked_task_id", m.linkedTaskId.orEmpty()),
                    )
                }
            root.put("chat_messages", msgsArr)

            val routinesArr = JSONArray()
            state.routines.forEach { r ->
                routinesArr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("title", r.title)
                        .put("prompt", r.prompt)
                        .put("category", r.category)
                        .put("last_run_at", r.lastRunAt),
                )
            }
            root.put("routines", routinesArr)

            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
