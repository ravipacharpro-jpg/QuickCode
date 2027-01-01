package dev.quickcode.mobile.data.gateway

import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.AutoFillProfileUi
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.ChatThreadUi
import dev.quickcode.mobile.domain.RoutineUi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class PersistedQuickCodeState(
    val selectedAgent: AgentKind = AgentKind.OPENCODE,
    val hasExplicitAgent: Boolean = false,
    val openCodeModel: String = "opencode/big-pickle",
    val openCodeMode: String = "build",
    val agyModel: String = "",
    val agyMode: String = "auto",
    val agyVoice: String = "Fola",
    val chatTextSize: ChatTextSize = ChatTextSize.DEFAULT,
    val audioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val activeThreadId: String = "thread-default",
    val chatThreads: List<ChatThreadUi> = emptyList(),
    val chatMessages: List<ChatMessageUi> = emptyList(),
    val routines: List<RoutineUi> = defaultRoutines(),
    val autoFillProfile: AutoFillProfileUi = AutoFillProfileUi(),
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
            val agentId = root.optString("selected_agent", "")
            val hasExplicit = root.optBoolean("has_explicit_agent", agentId.isNotBlank())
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

            val legacyMsgs = decodeMessages(root.optJSONArray("chat_messages"))
            val threadsArr = root.optJSONArray("chat_threads")
            val decodedThreads = if (threadsArr != null && threadsArr.length() > 0) {
                buildList {
                    for (i in 0 until threadsArr.length()) {
                        val to = threadsArr.optJSONObject(i) ?: continue
                        val tid = to.optString("id", "thread-$i").ifBlank { "thread-$i" }
                        val tAgentId = to.optString("agent", agent.id)
                        val tAgent = AgentKind.entries.firstOrNull { it.id == tAgentId } ?: agent
                        add(
                            ChatThreadUi(
                                id = tid,
                                title = to.optString("title", "New Chat").ifBlank { "New Chat" },
                                agent = tAgent,
                                updatedAt = to.optString("updated_at", ""),
                                messages = decodeMessages(to.optJSONArray("messages")),
                            ),
                        )
                    }
                }.take(20)
            } else if (legacyMsgs.isNotEmpty()) {
                val firstTitle = legacyMsgs.firstOrNull { it.role == ChatRole.USER }?.text?.trim()?.take(36)?.ifBlank { "Previous Chat" } ?: "Previous Chat"
                listOf(
                    ChatThreadUi(
                        id = "thread-default",
                        title = firstTitle,
                        agent = agent,
                        updatedAt = legacyMsgs.lastOrNull()?.timestamp.orEmpty(),
                        messages = legacyMsgs,
                    ),
                )
            } else {
                emptyList()
            }
            val activeTid = root.optString("active_thread_id", "")
                .takeIf { id -> id.isNotBlank() && decodedThreads.any { it.id == id } }
                ?: decodedThreads.firstOrNull()?.id
                ?: "thread-default"
            val activeMsgs = decodedThreads.firstOrNull { it.id == activeTid }?.messages ?: legacyMsgs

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

            val afObj = root.optJSONObject("autofill_profile")
            val autoFill = if (afObj != null) {
                AutoFillProfileUi(
                    fullName = afObj.optString("full_name", ""),
                    email = afObj.optString("email", ""),
                    phone = afObj.optString("phone", ""),
                    city = afObj.optString("city", ""),
                    address = afObj.optString("address", ""),
                )
            } else {
                AutoFillProfileUi()
            }

            PersistedQuickCodeState(
                selectedAgent = agent,
                hasExplicitAgent = hasExplicit,
                openCodeModel = model,
                openCodeMode = ocMode,
                agyModel = agyModel,
                agyMode = agyMode,
                agyVoice = agyVoice,
                chatTextSize = textSize,
                audioRoute = route,
                activeThreadId = activeTid,
                chatThreads = decodedThreads,
                chatMessages = activeMsgs,
                routines = routines,
                autoFillProfile = autoFill,
            )
        }.getOrDefault(PersistedQuickCodeState())
    }

    private fun decodeMessages(arr: JSONArray?): List<ChatMessageUi> {
        if (arr == null) return emptyList()
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val roleName = o.optString("role", ChatRole.USER.name)
                val role = ChatRole.entries.firstOrNull { it.name == roleName } ?: ChatRole.USER
                val text = o.optString("text", "")
                val err = o.optString("error", "")
                if (text.isBlank() && err.isBlank()) continue
                val rawId = o.optString("id", "restored-$i").ifBlank { "restored-$i" }
                val uniqueId = if (seen.add(rawId)) rawId else "${rawId}_$i"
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
        }.takeLast(120)
    }

    private fun encodeMessages(msgs: List<ChatMessageUi>): JSONArray {
        val out = JSONArray()
        msgs.filterNot { it.status == "running" }
            .takeLast(120)
            .forEach { m ->
                out.put(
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
        return out
    }

    @Synchronized
    fun save(state: PersistedQuickCodeState) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
                .put("selected_agent", state.selectedAgent.id)
                .put("has_explicit_agent", state.hasExplicitAgent)
                .put("opencode_model", state.openCodeModel)
                .put("opencode_mode", state.openCodeMode)
                .put("agy_model", state.agyModel)
                .put("agy_mode", state.agyMode)
                .put("agy_voice", state.agyVoice)
                .put("chat_text_size", state.chatTextSize.id)
                .put("audio_route", state.audioRoute.name)
                .put("active_thread_id", state.activeThreadId)

            root.put("chat_messages", encodeMessages(state.chatMessages))
            val threadsArr = JSONArray()
            state.chatThreads.take(20).forEach { th ->
                threadsArr.put(
                    JSONObject()
                        .put("id", th.id)
                        .put("title", th.title)
                        .put("agent", th.agent.id)
                        .put("updated_at", th.updatedAt)
                        .put("messages", encodeMessages(th.messages)),
                )
            }
            root.put("chat_threads", threadsArr)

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
            root.put(
                "autofill_profile",
                JSONObject()
                    .put("full_name", state.autoFillProfile.fullName)
                    .put("email", state.autoFillProfile.email)
                    .put("phone", state.autoFillProfile.phone)
                    .put("city", state.autoFillProfile.city)
                    .put("address", state.autoFillProfile.address),
            )

            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
