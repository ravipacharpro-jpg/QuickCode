package dev.quickcode.mobile

import dev.quickcode.mobile.data.phone.SensitivityGuard
import dev.quickcode.mobile.data.phone.UiNodeSnapshot
import dev.quickcode.mobile.data.gateway.PersistedQuickCodeState
import dev.quickcode.mobile.data.gateway.QuickCodeStateStore
import dev.quickcode.mobile.data.studio.PtyTerminalState
import dev.quickcode.mobile.data.voice.VoiceAction
import dev.quickcode.mobile.data.voice.VoiceActionRouter
import dev.quickcode.mobile.domain.AgentCatalogItem
import dev.quickcode.mobile.domain.AgentKind
import dev.quickcode.mobile.domain.AudioOutputRoute
import dev.quickcode.mobile.domain.AutoFillProfileUi
import dev.quickcode.mobile.domain.BootstrapPhase
import dev.quickcode.mobile.domain.ChannelsUiState
import dev.quickcode.mobile.domain.ChatMessageUi
import dev.quickcode.mobile.domain.ChatRole
import dev.quickcode.mobile.domain.ChatTextSize
import dev.quickcode.mobile.domain.ChatThreadUi
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.domain.StudioSection
import dev.quickcode.mobile.ui.screens.MarkdownSpanKind
import dev.quickcode.mobile.ui.screens.parseRichMarkdownBlock
import dev.quickcode.mobile.ui.screens.resolveWorkspaceRelPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class QuickCodeModelsTest {

    @Test
    fun phase3ExposesFourTabsTwoStudioSectionsAndFiveClis() {
        assertEquals(4, QuickCodeTab.entries.size)
        assertEquals(2, StudioSection.entries.size)
        assertEquals(5, AgentKind.entries.size)
        val snapshot = QuickCodeSnapshot()
        assertEquals(QuickCodeTab.VOICE, snapshot.tab)
        assertEquals(BootstrapPhase.CHECKING, snapshot.runtime.phase)
    }

    @Test
    fun stateStorePersistsAndRestoresChatAgentModelAndRoutines() {
        val dir = Files.createTempDirectory("qc-store-test").toFile()
        val store = QuickCodeStateStore(dir.resolve("state.json"))
        val saved = PersistedQuickCodeState(
            selectedAgent = AgentKind.CLAUDE,
            openCodeModel = "opencode/deepseek-v4.1-flash-free",
            openCodeMode = "plan",
            agyModel = "gemini-2.5-pro",
            agyMode = "accept-edits",
            agyVoice = "Kore",
            chatTextSize = ChatTextSize.COMPACT,
            audioRoute = AudioOutputRoute.EARPIECE,
            chatMessages = listOf(
                ChatMessageUi(id = "1", role = ChatRole.USER, senderLabel = "You", text = "hello", timestamp = "18:30", status = "sent"),
                ChatMessageUi(id = "2", role = ChatRole.ASSISTANT, senderLabel = "Claude", text = "working", timestamp = "18:30", status = "running"),
                ChatMessageUi(id = "3", role = ChatRole.ASSISTANT, senderLabel = "Claude", text = "done", timestamp = "18:31", status = "completed"),
            ),
        )
        store.save(saved)
        val restored = store.load()
        assertEquals(AgentKind.CLAUDE, restored.selectedAgent)
        assertEquals("opencode/deepseek-v4.1-flash-free", restored.openCodeModel)
        assertEquals("plan", restored.openCodeMode)
        assertEquals("gemini-2.5-pro", restored.agyModel)
        assertEquals("accept-edits", restored.agyMode)
        assertEquals("Kore", restored.agyVoice)
        assertEquals(ChatTextSize.COMPACT, restored.chatTextSize)
        assertEquals(AudioOutputRoute.EARPIECE, restored.audioRoute)
        assertEquals(2, restored.chatMessages.size) // running transient task filtered out
        assertTrue(restored.routines.isNotEmpty())
        dir.deleteRecursively()
    }

    @Test
    fun stateStoreDeduplicatesLegacyDuplicateMessageIds() {
        val dir = Files.createTempDirectory("qc-dup-test").toFile()
        val f = dir.resolve("state.json")
        f.writeText(
            """{"chat_messages":[
                {"id":"m-2","role":"USER","sender_label":"You","text":"one"},
                {"id":"m-2","role":"ASSISTANT","sender_label":"OpenCode","text":"two"}
            ]}""",
        )
        val loaded = QuickCodeStateStore(f).load()
        assertEquals(2, loaded.chatMessages.size)
        assertEquals(2, loaded.chatMessages.map { it.id }.toSet().size)
        dir.deleteRecursively()
    }

    @Test
    fun resolveTargetAgentHonorsExplicitSingleAndMultiUsableFallbacks() {
        val mixedCatalog = listOf(
            AgentCatalogItem(kind = AgentKind.ANTIGRAVITY, installed = true),
            AgentCatalogItem(kind = AgentKind.OPENCODE, installed = true),
            AgentCatalogItem(kind = AgentKind.CLAUDE, installed = false),
        )
        // Explicit request wins when installed
        assertEquals(
            AgentKind.ANTIGRAVITY,
            VoiceActionRouter.resolveTargetAgent("antigravity", mixedCatalog, AgentKind.OPENCODE, openCodeNoKeyReady = true, agyLoggedIn = true),
        )
        // Sole usable auto-selects OpenCode when Antigravity is not logged in
        assertEquals(
            AgentKind.OPENCODE,
            VoiceActionRouter.resolveTargetAgent("auto", mixedCatalog, AgentKind.ANTIGRAVITY, openCodeNoKeyReady = true, agyLoggedIn = false),
        )
        // When both are usable and auto requested, honors selectedAgent
        assertEquals(
            AgentKind.ANTIGRAVITY,
            VoiceActionRouter.resolveTargetAgent("auto", mixedCatalog, AgentKind.ANTIGRAVITY, openCodeNoKeyReady = true, agyLoggedIn = true),
        )
    }

    @Test
    fun voiceActionRouterParsesAppLaunchNavStructuredTaskAndStripsTags() {
        val router = VoiceActionRouter()
        val a1 = router.routeUserUtterance("Chrome kholo", nowMs = 1000L)
        assertTrue(a1 is VoiceAction.OpenApp)
        assertEquals("Chrome", (a1 as VoiceAction.OpenApp).query)
        // Duplicate within dedupe window suppressed
        assertNull(router.routeUserUtterance("open chrome", nowMs = 2000L))
        // Different command dispatches immediately
        assertEquals(VoiceAction.PhoneNav("back"), router.routeUserUtterance("back karo", nowMs = 2500L))
        assertEquals(VoiceAction.DelegateCoding("run tests"), router.routeUserUtterance("run tests", nowMs = 3000L))

        val stream = """Mainne task bhej diya hai. [DELEGATE_TASK agent="opencode" title="Fix Build"]Inspect build.gradle and run unit tests.[/DELEGATE_TASK]"""
        val directives1 = router.routeModelDirective(stream)
        assertEquals(1, directives1.size)
        val task = directives1[0] as VoiceAction.DelegateStructuredTask
        assertEquals("opencode", task.agentHint)
        assertEquals("Fix Build", task.title)
        assertEquals("Inspect build.gradle and run unit tests.", task.prompt)
        // Repeated streaming updates within cooldown must not re-fire the same completed directive
        assertTrue(router.routeModelDirective("$stream Baaki sab theek.", nowMs = 1000L).isEmpty())
        assertEquals("Mainne task bhej diya hai.", VoiceActionRouter.stripControlTags(stream))
        assertEquals("Opening now.", VoiceActionRouter.stripControlTags("Opening now. [ACTION:open_app"))

        val typeActs = router.routeModelDirective("Updated. [ACTION:type|Name|Rahul] [ACTION:type|Name|Amit]", nowMs = 2000L)
        assertEquals(listOf(VoiceAction.TypeText("Name", "Rahul"), VoiceAction.TypeText("Name", "Amit")), typeActs)

        val tapAt = router.routeModelDirective("Clicking [ACTION:tap_xy|360,820]", nowMs = 3000L)
        assertEquals(listOf(VoiceAction.TapAt(360f, 820f)), tapAt)
        val shellActs = router.routeModelDirective("Checking [ACTION:shell|which opencode && ls]", nowMs = 3500L)
        assertEquals(listOf(VoiceAction.ExecShell("which opencode && ls")), shellActs)
        val phoneActs = router.routeModelDirective(
            "Acting [ACTION:type_submit|Search|lofi music] [ACTION:settings|wifi] [ACTION:open_url|https://example.com] [ACTION:enter|now]",
            nowMs = 4000L,
        )
        assertEquals(
            listOf(
                VoiceAction.TypeText("Search", "lofi music", submit = true),
                VoiceAction.OpenSettings("wifi"),
                VoiceAction.OpenUrl("https://example.com"),
                VoiceAction.Enter,
            ),
            phoneActs,
        )
        assertEquals(VoiceAction.PhoneNav("quick_settings"), router.routeUserUtterance("quick settings kholo", nowMs = 4500L))
        assertEquals(VoiceAction.Scroll("scroll_left"), router.routeUserUtterance("swipe left", nowMs = 5000L))

        // SensitivityGuard must NOT false-positive on words like hotspot/laptop containing "otp"
        val hotspotNode = listOf(UiNodeSnapshot(0, "Mobile Hotspot", "id/hs", "TextView", "com.android.settings", "[0,0][100,50]", true, false, false, false, false))
        assertNull(SensitivityGuard.detectScreenHandoff("com.android.settings", hotspotNode))
        val realOtpNode = listOf(UiNodeSnapshot(0, "Enter OTP", "id/otp", "EditText", "com.bank.app", "[0,0][100,50]", true, true, false, false, false))
        assertTrue(SensitivityGuard.detectScreenHandoff("com.bank.app", realOtpNode) != null)
        // Repeating same directive after cooldown works again cleanly
        assertEquals(listOf(VoiceAction.TapAt(360f, 820f)), router.routeModelDirective("Again [ACTION:tap_xy|360,820]", nowMs = 9000L))
        assertEquals(VoiceAction.SwitchTab("phone"), router.routeUserUtterance("phone tab kholo", nowMs = 10000L))
        assertEquals(4 to null, VoiceActionRouter.parseTargetIndex("#4"))
        assertEquals(null to "Search", VoiceActionRouter.parseTargetIndex("Search"))

        val merged = VoiceActionRouter.mergeVoiceTranscript(
            "मुझे पाथ वेरिएबल में टूल नहीं मिला, जिससे यह रन नहीं हो पा रहा है। मैं आपको यह समस्या स्पष्ट समझाता हूँ।.",
            "मुझे पाथ वेरिएबल में टूल नहीं मिला, जिससे यह रन नहीं हो पा रहा है।.",
        )
        assertEquals(
            "मुझे पाथ वेरिएबल में टूल नहीं मिला, जिससे यह रन नहीं हो पा रहा है। मैं आपको यह समस्या स्पष्ट समझाता हूँ।",
            merged,
        )
    }

    @Test
    fun formatCompactScreenDigestComputesCenterCoordsAndMasksPasswords() {
        val nodes = listOf(
            UiNodeSnapshot(0, "Search", "id/search", "EditText", "com.android.chrome", "[100,100][500,200]", clickable = true, editable = true, scrollable = false, focused = true, isPassword = false),
            UiNodeSnapshot(1, "secret123", "id/pw", "EditText", "com.android.chrome", "[100,300][500,400]", clickable = true, editable = true, scrollable = false, focused = false, isPassword = true),
            UiNodeSnapshot(2, "Go", "id/go", "Button", "com.android.chrome", "[520,100][680,200]", clickable = true, editable = false, scrollable = false, focused = false, isPassword = false),
        )
        val digest = VoiceActionRouter.formatCompactScreenDigest(nodes)
        assertTrue(digest.contains("#0 Search [edit @300,150]"))
        assertTrue(digest.contains("#1 [PASSWORD] [edit @300,350]"))
        assertTrue(digest.contains("#2 Go [tap @600,150]"))
        assertTrue(!digest.contains("secret123"))
    }

    @Test
    fun multiThreadStateAndPhase3ModelsSerializeCleanly() {
        val dir = Files.createTempDirectory("qc-threads-test").toFile()
        val store = QuickCodeStateStore(dir.resolve("state.json"))
        val t1 = ChatThreadUi(
            id = "t-1",
            title = "Build App",
            agent = AgentKind.OPENCODE,
            updatedAt = "12:00",
            messages = listOf(ChatMessageUi("m-1", ChatRole.USER, "You", "build app", "12:00", "sent")),
        )
        val t2 = ChatThreadUi(
            id = "t-2",
            title = "Voice Help",
            agent = AgentKind.ANTIGRAVITY,
            updatedAt = "12:05",
            messages = emptyList(),
        )
        store.save(
            PersistedQuickCodeState(
                selectedAgent = AgentKind.OPENCODE,
                hasExplicitAgent = true,
                activeThreadId = "t-1",
                chatThreads = listOf(t1, t2),
                autoFillProfile = AutoFillProfileUi(fullName = "Ravi", email = "ravi@example.com", phone = "9876543210"),
            ),
        )
        val loaded = store.load()
        assertTrue(loaded.hasExplicitAgent)
        assertEquals("t-1", loaded.activeThreadId)
        assertEquals(2, loaded.chatThreads.size)
        assertEquals("Build App", loaded.chatThreads[0].title)
        assertEquals("Ravi", loaded.autoFillProfile.fullName)
        assertEquals("ravi@example.com", loaded.autoFillProfile.email)

        val autoFillRouter = VoiceActionRouter()
        val afActs = autoFillRouter.routeModelDirective("[ACTION:autofill|name=Ravi,email=ravi@example.com]")
        assertEquals(1, afActs.size)
        val af = afActs[0] as VoiceAction.AutoFill
        assertEquals("Ravi", af.hints["name"])
        assertEquals("ravi@example.com", af.hints["email"])

        val snap = QuickCodeSnapshot(
            pty = PtyTerminalState(running = true, transcript = "$ ls", exitCode = null),
            channels = ChannelsUiState(telegramConfigured = true, telegramChatId = "12345", webhookConfigured = true, webhookUrl = "https://example.com/hook"),
        )
        assertTrue(snap.pty.running)
        assertTrue(snap.channels.telegramConfigured)
        dir.deleteRecursively()
    }

    @Test
    fun parseRichMarkdownExtractsClickableFileLinksAndCleansFormatting() {
        val sample = "Created [todo.py](file:///root/workspace/agy_todo/todo.py) and `test_todo.py`.\n- **Status**: *OK* · [Docs](https://example.com)"
        val parsed = parseRichMarkdownBlock(sample)
        assertEquals(2, parsed.links.size)
        assertEquals("todo.py", parsed.links[0].label)
        assertTrue(parsed.links[0].isFile)
        assertEquals("agy_todo/todo.py", resolveWorkspaceRelPath(parsed.links[0].target))
        assertEquals("Docs", parsed.links[1].label)
        assertEquals(false, parsed.links[1].isFile)
        val renderedText = parsed.spans.joinToString("") { it.text }
        assertTrue(!renderedText.contains("[todo.py]("))
        assertTrue(!renderedText.contains("**"))
        assertTrue(renderedText.contains("• "))
        assertTrue(parsed.spans.any { it.kind == MarkdownSpanKind.FILE_LINK && it.text == "todo.py" })
        assertTrue(parsed.spans.any { it.kind == MarkdownSpanKind.CODE && it.text == "test_todo.py" })
        assertTrue(parsed.spans.any { it.kind == MarkdownSpanKind.ITALIC && it.text == "OK" })
    }
}
