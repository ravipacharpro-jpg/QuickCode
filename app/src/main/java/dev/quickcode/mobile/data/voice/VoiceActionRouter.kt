package dev.quickcode.mobile.data.voice

import dev.quickcode.mobile.data.phone.UiNodeSnapshot
import dev.quickcode.mobile.domain.AgentCatalogItem
import dev.quickcode.mobile.domain.AgentKind
import java.util.Locale

internal sealed interface VoiceAction {
    data class OpenApp(val query: String) : VoiceAction
    data class PhoneNav(val action: String) : VoiceAction
    data class Scroll(val direction: String) : VoiceAction
    data class TapText(val query: String) : VoiceAction
    data class TapAt(val x: Float, val y: Float) : VoiceAction
    data class TypeText(val query: String?, val text: String) : VoiceAction
    data object ReadScreen : VoiceAction
    data class DelegateCoding(val prompt: String) : VoiceAction
    data class DelegateStructuredTask(
        val agentHint: String,
        val title: String,
        val prompt: String,
    ) : VoiceAction
    data class RunRoutine(val query: String) : VoiceAction
}

/**
 * Deterministic router translating final voice utterances (English / Hindi / Hinglish)
 * or explicit model `[DELEGATE_TASK ...]` / `[ACTION:...]` hints into real Android
 * Accessibility, structured Coding Agent delegation, or Routine actions.
 */
internal class VoiceActionRouter {
    private var lastKey: String = ""
    private var lastDispatchMs: Long = 0L
    private val handledDirectives = LinkedHashSet<String>()

    fun routeUserUtterance(transcript: String, nowMs: Long = System.currentTimeMillis()): VoiceAction? {
        val action = parseUserUtterance(transcript) ?: return null
        val key = action.toString().lowercase(Locale.ROOT)
        if (key == lastKey && (nowMs - lastDispatchMs) < DEDUPE_WINDOW_MS) {
            return null
        }
        lastKey = key
        lastDispatchMs = nowMs
        return action
    }

    /**
     * Parses completed `[DELEGATE_TASK ...]` or `[ACTION:...]` directives from streaming
     * Gemini Live transcripts and ensures each complete directive fires only once.
     */
    fun routeModelDirective(transcript: String): List<VoiceAction> {
        val found = parseAllModelDirectives(transcript)
        if (found.isEmpty()) return emptyList()
        val fresh = mutableListOf<VoiceAction>()
        for ((sig, action) in found) {
            if (handledDirectives.add(sig)) {
                fresh += action
            }
        }
        return fresh
    }

    fun reset() {
        lastKey = ""
        lastDispatchMs = 0L
        handledDirectives.clear()
    }

    companion object {
        private const val DEDUPE_WINDOW_MS = 3500L

        private val openRegexEn = Regex("""^(?:please\s+)?(?:open|launch|start)\s+(?:the\s+)?(.+?)(?:\s+app)?[.!?]*$""", RegexOption.IGNORE_CASE)
        private val openRegexHi = Regex("""^(.+?)\s+(?:app\s+)?(?:kholo|khol\s+do|chala\s+do|open\s+karo|launch\s+karo)[.!?]*$""", RegexOption.IGNORE_CASE)
        private val tapRegex = Regex("""^(?:tap|click|press)\s+(?:on\s+)?(.+?)[.!?]*$""", RegexOption.IGNORE_CASE)
        private val delegateTagRegex = Regex(
            """\[DELEGATE_TASK(?:\s+([^\]]*))?\](.*?)\[/DELEGATE_TASK\]""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val actionTagRegex = Regex(
            """\[ACTION:(open_app|nav|scroll|tap|tap_xy|type|read_screen|delegate)\|([^\]]*)\]""",
            RegexOption.IGNORE_CASE,
        )

        fun parseUserUtterance(transcript: String): VoiceAction? {
            val clean = transcript.trim()
            if (clean.length < 4) return null
            val lower = clean.lowercase(Locale.ROOT)

            when {
                lower in setOf("go back", "back", "piche jao", "back karo") -> return VoiceAction.PhoneNav("back")
                lower in setOf("go home", "home screen", "home jao", "home karo") -> return VoiceAction.PhoneNav("home")
                lower in setOf("open recents", "recents", "recent apps") -> return VoiceAction.PhoneNav("recents")
                lower == "scroll down" || lower == "niche scroll karo" || lower == "neeche scroll karo" ->
                    return VoiceAction.Scroll("scroll_down")
                lower == "scroll up" || lower == "upar scroll karo" ->
                    return VoiceAction.Scroll("scroll_up")
                lower in setOf("what is on screen", "what's on screen", "read screen", "screen padho", "screen pe kya hai") ->
                    return VoiceAction.ReadScreen
            }

            if (lower.contains("morning brief") || lower.contains("daily brief")) {
                return VoiceAction.RunRoutine("morning brief")
            }

            if (
                lower.startsWith("run tests") ||
                lower.startsWith("run project tests") ||
                lower.startsWith("check git status") ||
                lower.startsWith("git status check") ||
                lower.startsWith("ask agent ") ||
                lower.startsWith("ask opencode ") ||
                lower.startsWith("delegate ")
            ) {
                val prompt = clean
                    .removePrefix("ask agent ")
                    .removePrefix("Ask agent ")
                    .removePrefix("ask opencode ")
                    .removePrefix("Ask opencode ")
                    .removePrefix("delegate ")
                    .removePrefix("Delegate ")
                    .trim()
                if (prompt.isNotBlank()) return VoiceAction.DelegateCoding(prompt)
            }

            openRegexEn.find(clean)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && !target.contains("?") && target.split(' ').size <= 4) {
                    return VoiceAction.OpenApp(target)
                }
            }
            openRegexHi.find(clean)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && target.split(' ').size <= 4) {
                    return VoiceAction.OpenApp(target)
                }
            }

            tapRegex.find(clean)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && target.split(' ').size <= 5) {
                    return VoiceAction.TapText(target)
                }
            }
            return null
        }

        fun parseInlineDirective(text: String): VoiceAction? =
            parseAllModelDirectives(text).firstOrNull()?.second

        fun parseAllModelDirectives(text: String): List<Pair<String, VoiceAction>> {
            val out = mutableListOf<Pair<String, VoiceAction>>()
            delegateTagRegex.findAll(text).forEach { m ->
                val attrs = m.groupValues[1]
                val body = m.groupValues[2].trim()
                if (body.isNotEmpty()) {
                    val agent = extractAttr(attrs, "agent").ifBlank { "auto" }
                    val title = extractAttr(attrs, "title").ifBlank { "Voice Task Brief" }
                    out += ("TASK:$agent:$title:$body") to VoiceAction.DelegateStructuredTask(
                        agentHint = agent,
                        title = title,
                        prompt = body,
                    )
                }
            }
            actionTagRegex.findAll(text).forEach { m ->
                val kind = m.groupValues[1].lowercase(Locale.ROOT)
                val arg = m.groupValues[2].trim()
                val action = when (kind) {
                    "open_app" -> arg.takeIf { it.isNotEmpty() }?.let { VoiceAction.OpenApp(it) }
                    "nav" -> arg.takeIf { it.isNotEmpty() }?.let { VoiceAction.PhoneNav(it) }
                    "scroll" -> arg.takeIf { it.isNotEmpty() }?.let { VoiceAction.Scroll(it) }
                    "tap" -> arg.takeIf { it.isNotEmpty() }?.let { VoiceAction.TapText(it) }
                    "tap_xy" -> parseTapAt(arg)
                    "type" -> parseTypeArg(arg)
                    "read_screen" -> VoiceAction.ReadScreen
                    "delegate" -> arg.takeIf { it.isNotEmpty() }?.let { VoiceAction.DelegateCoding(it) }
                    else -> null
                }
                if (action != null) {
                    out += ("ACT:$kind:$arg") to action
                }
            }
            return out
        }

        /** Removes control tags from assistant voice captions while preserving clean spoken text. */
        fun stripControlTags(text: String): String =
            text.replace(delegateTagRegex, "")
                .replace(actionTagRegex, "")
                .replace(Regex("""[ \t]{2,}"""), " ")
                .trim()

        /**
         * Resolves which agent should handle a voice-delegated task:
         * honors explicit hints if installed, otherwise picks the sole usable agent,
         * or falls back to currently selected / OpenCode no-key / signed-in Antigravity.
         */
        fun resolveTargetAgent(
            requestedHint: String,
            catalog: List<AgentCatalogItem>,
            selectedAgent: AgentKind,
            openCodeNoKeyReady: Boolean,
            agyLoggedIn: Boolean,
        ): AgentKind {
            val hint = requestedHint.trim().lowercase(Locale.ROOT)
            val explicit = when {
                hint == "opencode" -> AgentKind.OPENCODE
                hint == "antigravity" || hint == "agy" -> AgentKind.ANTIGRAVITY
                hint == "claude" || hint == "claude code" -> AgentKind.CLAUDE
                hint == "codex" -> AgentKind.CODEX
                hint == "dsh" || hint == "deepseek" -> AgentKind.DSH
                else -> null
            }
            if (explicit != null) {
                val cat = catalog.firstOrNull { it.kind == explicit }
                if (cat?.installed == true) return explicit
            }

            fun isUsable(item: AgentCatalogItem): Boolean = when (item.kind) {
                AgentKind.OPENCODE -> item.installed || openCodeNoKeyReady
                AgentKind.ANTIGRAVITY -> item.installed && agyLoggedIn
                else -> item.installed
            }

            val usable = catalog.filter(::isUsable).map { it.kind }
            if (usable.size == 1) return usable.first()
            if (selectedAgent in usable) return selectedAgent
            if (AgentKind.OPENCODE in usable) return AgentKind.OPENCODE
            if (AgentKind.ANTIGRAVITY in usable) return AgentKind.ANTIGRAVITY
            return usable.firstOrNull() ?: selectedAgent
        }

        fun parseTargetIndex(query: String?): Pair<Int?, String?> {
            val clean = query?.trim().orEmpty()
            if (clean.isEmpty()) return null to null
            if (clean.startsWith("#")) {
                val idx = clean.drop(1).toIntOrNull()
                if (idx != null) return idx to null
            }
            return null to clean
        }

        /**
         * Builds a compact one-line summary of interactive UI nodes with center coordinates
         * (`#idx Label [kind @x,y]`) so Live Voice can target by index, label, or coordinate cleanly.
         */
        fun formatCompactScreenDigest(nodes: List<UiNodeSnapshot>, maxItems: Int = 12): String {
            if (nodes.isEmpty()) return ""
            val seen = HashSet<String>()
            val items = mutableListOf<String>()
            val prioritized = nodes.filter { it.clickable || it.editable } +
                nodes.filter { !it.clickable && !it.editable && it.label.isNotBlank() }
            for (n in prioritized) {
                if (items.size >= maxItems) break
                val rawLabel = if (n.isPassword) "[PASSWORD]" else n.label.trim()
                if (rawLabel.isEmpty()) continue
                val cleanLabel = rawLabel.replace('\n', ' ').take(28)
                val center = parseCenterXY(n.bounds)
                val kind = when {
                    n.editable -> "edit"
                    n.clickable -> "tap"
                    else -> "text"
                }
                val dedupeKey = "$cleanLabel:$kind"
                if (!seen.add(dedupeKey)) continue
                val coordSuffix = center?.let { " @${it.first},${it.second}" }.orEmpty()
                items += "#${n.index} $cleanLabel [$kind$coordSuffix]"
            }
            return items.joinToString(" | ")
        }

        private fun parseCenterXY(bounds: String): Pair<Int, Int>? {
            val m = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""").find(bounds) ?: return null
            val l = m.groupValues[1].toIntOrNull() ?: return null
            val t = m.groupValues[2].toIntOrNull() ?: return null
            val r = m.groupValues[3].toIntOrNull() ?: return null
            val b = m.groupValues[4].toIntOrNull() ?: return null
            return ((l + r) / 2) to ((t + b) / 2)
        }

        private fun parseTapAt(raw: String): VoiceAction.TapAt? {
            val parts = raw.split(',', 'x', ' ')
                .mapNotNull { it.trim().toFloatOrNull() }
            return if (parts.size >= 2) VoiceAction.TapAt(parts[0], parts[1]) else null
        }

        private fun parseTypeArg(raw: String): VoiceAction.TypeText? {
            if (raw.isBlank()) return null
            val idx = raw.indexOf('|')
            return if (idx >= 0) {
                val field = raw.substring(0, idx).trim().ifBlank { null }
                val value = raw.substring(idx + 1).trim()
                if (value.isNotEmpty()) VoiceAction.TypeText(field, value) else null
            } else {
                VoiceAction.TypeText(query = null, text = raw.trim())
            }
        }

        private fun extractAttr(attrs: String, name: String): String {
            val r = Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
            return r.find(attrs)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
    }
}
