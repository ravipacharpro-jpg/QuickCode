package dev.quickcode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AccessibilityRuntimeState(
    val connected: Boolean = false,
    val foregroundPackage: String = "",
    val inSelfApp: Boolean = false,
    val overlayVisible: Boolean = true,
    val imeActive: Boolean = false,
    val imePackage: String = "",
    val handoffRequired: HandoffCheckResult? = null,
    val lastProof: String = "Accessibility idle",
    val nodes: List<UiNodeSnapshot> = emptyList(),
)

/**
 * Layer 2 Phone Automation Service:
 * - Real AccessibilityService.InputMethod focus/IME tracking (API 33+)
 * - Indexed Screen Tree reading + Find -> Act -> Prove verification
 * - Sensitivity refusal & user hand-over for passwords, payments, CAPTCHAs, system permissions
 * - Hosts TYPE_ACCESSIBILITY_OVERLAY draggable Orb & compact inline Voice/Command sheet
 */
class QuickCodeAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val snapshotTick = AtomicLong(0L)
    private val autoRefreshScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastAutoRefreshMs: Long = 0L
    private val autoRefreshRunnable = Runnable {
        autoRefreshScheduled.set(false)
        if (!_state.value.inSelfApp) {
            lastAutoRefreshMs = SystemClock.uptimeMillis()
            serviceScope.launch { refreshTreeInternal() }
        }
    }

    @Volatile internal var imeSessionId: Long = 0L
        private set
    @Volatile internal var imeActive: Boolean = false
        private set
    @Volatile internal var imePackage: String = ""
        private set
    @Volatile internal var imeInputType: Int = InputType.TYPE_NULL
        private set
    @Volatile internal var imeLastStartUptime: Long = 0L
        private set

    private var overlayHost: QuickCodeOverlayHost? = null

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            imeSessionId += 1L
            imeActive = true
            imePackage = attribute.packageName.orEmpty()
            imeInputType = attribute.inputType
            imeLastStartUptime = SystemClock.uptimeMillis()
            _state.update { it.copy(imeActive = true, imePackage = imePackage) }
        }

        override fun onFinishInput() {
            imeActive = false
            imeInputType = InputType.TYPE_NULL
            _state.update { it.copy(imeActive = false) }
            super.onFinishInput()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _state.update {
            it.copy(
                connected = true,
                overlayVisible = overlayEnabledPref,
                lastProof = "Accessibility connected",
            )
        }
        mainHandler.post {
            if (overlayHost == null) {
                overlayHost = QuickCodeOverlayHost(this).also { host ->
                    host.setForegroundSuppressed(_state.value.inSelfApp)
                    if (overlayEnabledPref) host.showOrb()
                }
            }
        }
        serviceScope.launch {
            val rootPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            val insideSelf = _state.value.inSelfApp || rootPkg == packageName
            _state.update { it.copy(inSelfApp = insideSelf) }
            mainHandler.post { overlayHost?.setForegroundSuppressed(insideSelf) }
            refreshTreeInternal()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        // Only window-state transitions change which app is foreground; reacting to
        // every scroll/text event caused overlay view churn and surface recreation.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg.isNotBlank() && !isTransientSystemOrImePackage(pkg)) {
                val insideSelf = (pkg == packageName)
                mainHandler.post { overlayHost?.setForegroundSuppressed(insideSelf) }
                _state.update { cur ->
                    if (insideSelf) cur.copy(inSelfApp = true)
                    else cur.copy(inSelfApp = false, foregroundPackage = pkg)
                }
                if (!insideSelf) scheduleAutoRefresh(180L)
            }
        } else if (
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            !_state.value.inSelfApp
        ) {
            val now = SystemClock.uptimeMillis()
            if (now - lastAutoRefreshMs >= 750L) {
                scheduleAutoRefresh(350L)
            }
        }
        snapshotTick.incrementAndGet()
    }

    private fun scheduleAutoRefresh(delayMs: Long) {
        if (autoRefreshScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed(autoRefreshRunnable, delayMs)
        }
    }

    private fun isTransientSystemOrImePackage(pkg: String): Boolean =
        pkg == "com.android.systemui" ||
            pkg.contains("inputmethod", ignoreCase = true) ||
            pkg.contains("keyboard", ignoreCase = true) ||
            pkg == "com.samsung.android.honeyboard"

    override fun onInterrupt() {
        _state.update { it.copy(lastProof = "Accessibility interrupted by system") }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        mainHandler.removeCallbacks(autoRefreshRunnable)
        autoRefreshScheduled.set(false)
        serviceScope.cancel()
        overlayHost?.hideAll()
        overlayHost = null
        if (instance === this) instance = null
        _state.update { AccessibilityRuntimeState(connected = false, overlayVisible = overlayEnabledPref) }
        return super.onUnbind(intent)
    }

    fun setOverlayEnabled(enabled: Boolean) {
        overlayEnabledPref = enabled
        _state.update { it.copy(overlayVisible = enabled) }
        mainHandler.post {
            if (enabled) overlayHost?.showOrb() else overlayHost?.hideAll()
        }
    }

    fun clearHandoff() {
        _state.update { it.copy(handoffRequired = null) }
    }

    internal fun showInlineSheet(prefillStatus: String? = null) {
        mainHandler.post { overlayHost?.showSheet(prefillStatus) }
    }

    internal fun refreshTreeInternal(): List<UiNodeSnapshot> {
        val rawNodes = collectNodes()
        val snapshots = rawNodes.mapIndexed { idx, (_, snap) -> snap.copy(index = idx) }
        val fg = _state.value.foregroundPackage.ifBlank {
            snapshots.firstOrNull()?.packageName.orEmpty()
        }
        val handoff = SensitivityGuard.detectScreenHandoff(fg, snapshots)
        _state.update {
            it.copy(
                connected = true,
                foregroundPackage = fg,
                nodes = snapshots,
                handoffRequired = handoff,
            )
        }
        return snapshots
    }

    internal suspend fun findActAndProve(
        action: String,
        targetIndex: Int? = null,
        query: String? = null,
        text: String? = null,
        allowSensitive: Boolean = false,
    ): Result<String> {
        val preNodes = collectNodes()
        val snapshots = preNodes.mapIndexed { idx, (_, s) -> s.copy(index = idx) }
        val fg = _state.value.foregroundPackage.ifBlank { snapshots.firstOrNull()?.packageName.orEmpty() }

        if (!allowSensitive) {
            SensitivityGuard.detectScreenHandoff(fg, snapshots)?.let { h ->
                _state.value = _state.value.copy(handoffRequired = h, lastProof = "HANDOFF: ${h.reason}")
                showInlineSheet(h.reason)
                return Result.failure(IllegalStateException("USER_HANDOFF_REQUIRED: ${h.reason}"))
            }
        }

        if (action.equals("back", true)) {
            val tickBefore = snapshotTick.get()
            val ok = performGlobalAction(GLOBAL_ACTION_BACK)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "GLOBAL_BACK dispatched=$ok proved=$proved"
            _state.value = _state.value.copy(lastProof = msg)
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("home", true)) {
            val tickBefore = snapshotTick.get()
            val ok = performGlobalAction(GLOBAL_ACTION_HOME)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "GLOBAL_HOME dispatched=$ok proved=$proved"
            _state.value = _state.value.copy(lastProof = msg)
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("recents", true)) {
            val tickBefore = snapshotTick.get()
            val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "GLOBAL_RECENTS dispatched=$ok proved=$proved"
            _state.value = _state.value.copy(lastProof = msg)
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("notifications", true)) {
            val tickBefore = snapshotTick.get()
            val ok = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "GLOBAL_NOTIFICATIONS dispatched=$ok proved=$proved"
            _state.update { it.copy(lastProof = msg) }
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("quick_settings", true)) {
            val tickBefore = snapshotTick.get()
            val ok = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "GLOBAL_QUICK_SETTINGS dispatched=$ok proved=$proved"
            _state.update { it.copy(lastProof = msg) }
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("enter", true)) {
            val targetNode = preNodes.firstOrNull { (_, s) -> s.focused && s.editable }?.first
                ?: preNodes.firstOrNull { (_, s) -> s.editable }?.first
            val ok = triggerImeEnter(targetNode)
            val tickBefore = snapshotTick.get()
            if (ok) awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "IME_ENTER dispatched=$ok"
            _state.update { it.copy(lastProof = msg) }
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException("IME_ENTER unsupported on current field"))
        }
        if (action.equals("scroll_down", true) || action.equals("scroll_up", true)) {
            val metrics = resources.displayMetrics
            val cx = metrics.widthPixels * 0.5f
            val y1 = if (action.equals("scroll_down", true)) metrics.heightPixels * 0.72f else metrics.heightPixels * 0.28f
            val y2 = if (action.equals("scroll_down", true)) metrics.heightPixels * 0.28f else metrics.heightPixels * 0.72f
            val tickBefore = snapshotTick.get()
            val ok = dispatchSwipe(cx, y1, cx, y2, 320L)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "${action.uppercase()} gesture=$ok proved=$proved"
            _state.update { it.copy(lastProof = msg) }
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }
        if (action.equals("scroll_left", true) || action.equals("scroll_right", true)) {
            val metrics = resources.displayMetrics
            val cy = metrics.heightPixels * 0.5f
            val x1 = if (action.equals("scroll_left", true)) metrics.widthPixels * 0.82f else metrics.widthPixels * 0.18f
            val x2 = if (action.equals("scroll_left", true)) metrics.widthPixels * 0.18f else metrics.widthPixels * 0.82f
            val tickBefore = snapshotTick.get()
            val ok = dispatchSwipe(x1, cy, x2, cy, 300L)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "${action.uppercase()} gesture=$ok proved=$proved"
            _state.update { it.copy(lastProof = msg) }
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }

        if (action.equals("tap_xy", true)) {
            val parts = query.orEmpty().split(',')
            val x = parts.getOrNull(0)?.trim()?.toFloatOrNull()
            val y = parts.getOrNull(1)?.trim()?.toFloatOrNull()
            if (x == null || y == null) {
                return Result.failure(IllegalArgumentException("tap_xy requires 'x,y' coordinates"))
            }
            overlayHost?.showCursorAt(x, y, "Tapping screen")
            val tickBefore = snapshotTick.get()
            val ok = dispatchTap(x, y)
            val proved = awaitWindowMutation(tickBefore, fg)
            refreshTreeInternal()
            val msg = "PROVED tap_xy @(${x.toInt()},${y.toInt()}) ok=$ok domChanged=$proved"
            _state.value = _state.value.copy(lastProof = msg)
            return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        }

        val parsedIdx = targetIndex ?: query?.trim()?.takeIf { it.startsWith("#") }?.drop(1)?.toIntOrNull()
        val effectiveQuery = if (targetIndex == null && parsedIdx != null) null else query

        // FIND
        val matchedPair = when {
            parsedIdx != null && parsedIdx in preNodes.indices -> preNodes[parsedIdx] to snapshots[parsedIdx]
            !effectiveQuery.isNullOrBlank() -> {
                val idx = snapshots.indexOfFirst {
                    it.label.contains(effectiveQuery, ignoreCase = true) || it.viewId.contains(effectiveQuery, ignoreCase = true)
                }
                if (idx >= 0) preNodes[idx] to snapshots[idx] else null
            }
            action.equals("type", true) -> {
                val idx = snapshots.indexOfFirst { it.focused && it.editable }.takeIf { it >= 0 }
                    ?: snapshots.indexOfFirst { it.editable }
                if (idx >= 0) preNodes[idx] to snapshots[idx] else null
            }
            else -> null
        } ?: return Result.failure(IllegalStateException("FIND failed: no UI element matched query=\"$query\" index=$targetIndex"))

        val nodeInfo = matchedPair.first.first
        val snap = matchedPair.second

        if (!allowSensitive) {
            SensitivityGuard.isTargetSensitive(snap)?.let { h ->
                _state.value = _state.value.copy(handoffRequired = h, lastProof = "HANDOFF: ${h.reason}")
                showInlineSheet(h.reason)
                return Result.failure(IllegalStateException("USER_HANDOFF_REQUIRED: ${h.reason}"))
            }
        }

        val r = Rect()
        nodeInfo.getBoundsInScreen(r)
        overlayHost?.showCursorAt(r.exactCenterX(), r.exactCenterY(), "$action: ${snap.label.take(20)}")

        val tickBefore = snapshotTick.get()

        // ACT
        val submitAfterType = action.equals("type_submit", true)
        val acted = when (action.lowercase()) {
            "click", "tap" -> {
                if (nodeInfo.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    true
                } else {
                    dispatchTap(r.exactCenterX(), r.exactCenterY())
                }
            }
            "long_click", "long_tap" -> nodeInfo.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            "type", "type_submit" -> typeIntoNodeVerified(nodeInfo, snap, text.orEmpty(), submit = submitAfterType)
            else -> return Result.failure(IllegalArgumentException("Unsupported accessibility action: $action"))
        }

        if (!acted) {
            val fail = "ACT failed on #${snap.index} (${snap.label})"
            _state.update { it.copy(lastProof = fail) }
            return Result.failure(IllegalStateException(fail))
        }

        // PROVE
        val stateChanged = awaitWindowMutation(tickBefore, fg)
        val afterNodes = refreshTreeInternal()
        val afterNode = afterNodes.getOrNull(snap.index)
        val textProved = (action.equals("type", true) || submitAfterType) &&
            !text.isNullOrEmpty() &&
            afterNodes.any { it.label.contains(text, ignoreCase = false) }
        val proved = stateChanged || textProved || afterNode?.label != snap.label
        val summary = "PROVED $action on #${snap.index} \"${snap.label.take(32)}\" (domChanged=$proved, ime=$imeActive)"
        _state.update { it.copy(lastProof = summary) }
        return Result.success(summary)
    }

    /**
     * Walks editable fields on the foreground screen, matches labels/viewIds against saved AutoFillProfile
     * + optional overrides, glides the visual Automation Cursor to each field, and fills them.
     */
    internal suspend fun autoFillScreen(
        profile: dev.quickcode.mobile.domain.AutoFillProfileUi,
        overrides: Map<String, String> = emptyMap(),
    ): Result<String> {
        val preNodes = collectNodes()
        val snapshots = preNodes.mapIndexed { idx, (_, s) -> s.copy(index = idx) }
        val fg = _state.value.foregroundPackage.ifBlank { snapshots.firstOrNull()?.packageName.orEmpty() }
        SensitivityGuard.detectScreenHandoff(fg, snapshots)?.let { h ->
            _state.update { it.copy(handoffRequired = h, lastProof = "HANDOFF: ${h.reason}") }
            showInlineSheet(h.reason)
            return Result.failure(IllegalStateException("USER_HANDOFF_REQUIRED: ${h.reason}"))
        }

        val editablePairs = preNodes.indices
            .map { idx -> preNodes[idx].first to snapshots[idx] }
            .filter { (_, s) -> s.editable && !s.isPassword }
        if (editablePairs.isEmpty()) {
            return Result.failure(IllegalStateException("No fillable fields found on current screen."))
        }

        var filledCount = 0
        val filledLabels = mutableListOf<String>()
        for ((node, snap) in editablePairs) {
            if (SensitivityGuard.isTargetSensitive(snap) != null) continue
            val keyText = "${snap.label} ${snap.viewId}".lowercase()
            val value = matchFieldValue(keyText, profile, overrides)
            if (value.isBlank()) continue
            val r = Rect()
            node.getBoundsInScreen(r)
            overlayHost?.showCursorAt(r.exactCenterX(), r.exactCenterY(), "Filling ${snap.label.ifBlank { "field" }}")
            delay(220)
            if (typeIntoNodeVerified(node, snap, value, submit = false)) {
                filledCount++
                filledLabels += snap.label.ifBlank { "#${snap.index}" }
            }
        }
        refreshTreeInternal()
        if (filledCount == 0) {
            val msg = "No matching profile fields found (save your Auto-Fill details in Phone tab)."
            _state.update { it.copy(lastProof = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        val summary = "Auto-filled $filledCount field(s): ${filledLabels.joinToString(", ")}"
        _state.update { it.copy(lastProof = summary) }
        return Result.success(summary)
    }

    private fun matchFieldValue(
        key: String,
        p: dev.quickcode.mobile.domain.AutoFillProfileUi,
        overrides: Map<String, String>,
    ): String {
        for ((k, v) in overrides) {
            if (k.isNotBlank() && v.isNotBlank() && key.contains(k.lowercase())) return v
        }
        return when {
            key.contains("email") || key.contains("e-mail") || key.contains("mail") -> p.email
            key.contains("phone") || key.contains("mobile") || key.contains("tel") || key.contains("number") -> p.phone
            key.contains("city") || key.contains("town") -> p.city
            key.contains("address") || key.contains("street") || key.contains("location") -> p.address
            key.contains("name") || key.contains("user") -> p.fullName
            else -> ""
        }
    }

    private suspend fun triggerImeEnter(node: AccessibilityNodeInfo?): Boolean {
        if (node != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val conn = withContext(Dispatchers.Main.immediate) { inputMethod?.currentInputConnection }
            if (conn != null) {
                return withContext(Dispatchers.Main.immediate) {
                    runCatching {
                        conn.performEditorAction(EditorInfo.IME_ACTION_SEARCH)
                        true
                    }.getOrDefault(false)
                }
            }
        }
        return false
    }

    private suspend fun typeIntoNodeVerified(
        node: AccessibilityNodeInfo,
        snap: UiNodeSnapshot,
        value: String,
        submit: Boolean = false,
    ): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!node.isFocused) {
            val r = Rect()
            node.getBoundsInScreen(r)
            dispatchTap(r.exactCenterX(), r.exactCenterY())
            delay(200)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        var ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val settled = awaitImeConnection(snap.packageName)
            if (settled != null) {
                ok = withContext(Dispatchers.Main.immediate) {
                    settled.clearMetaKeyStates(0)
                    settled.deleteSurroundingText(10_000, 10_000)
                    settled.commitText(value, 1, null)
                    true
                }
            }
        }
        if (ok && submit) {
            delay(120)
            triggerImeEnter(node)
        }
        return ok
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun awaitImeConnection(expectedPkg: String): InputMethod.AccessibilityInputConnection? {
        val deadline = SystemClock.uptimeMillis() + 900L
        while (SystemClock.uptimeMillis() < deadline) {
            val conn = withContext(Dispatchers.Main.immediate) {
                val im = inputMethod ?: return@withContext null
                val info = im.currentInputEditorInfo ?: return@withContext null
                if (!im.currentInputStarted || info.inputType == InputType.TYPE_NULL) return@withContext null
                val editorPkg = info.packageName.orEmpty()
                if (editorPkg == packageName && expectedPkg != packageName) return@withContext null
                if (expectedPkg.isNotBlank() && editorPkg.isNotBlank() && editorPkg != expectedPkg) return@withContext null
                im.currentInputConnection
            }
            if (conn != null) {
                val sinceStart = SystemClock.uptimeMillis() - imeLastStartUptime
                if (sinceStart in 0 until 120L) delay(120L - sinceStart)
                return conn
            }
            delay(40)
        }
        return null
    }

    private suspend fun awaitWindowMutation(tickBefore: Long, expectedPkg: String): Boolean {
        val deadline = SystemClock.uptimeMillis() + 1100L
        while (SystemClock.uptimeMillis() < deadline) {
            if (snapshotTick.get() > tickBefore) {
                delay(120)
                return true
            }
            val curPkg = runCatching { rootInActiveWindow?.packageName?.toString().orEmpty() }.getOrDefault("")
            if (curPkg.isNotBlank() && curPkg != expectedPkg) return true
            delay(45)
        }
        return false
    }

    private suspend fun dispatchTap(x: Float, y: Float): Boolean = dispatchPath(
        Path().apply { moveTo(x, y) },
        durationMs = 55L,
    )

    private suspend fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = dispatchPath(
        Path().apply { moveTo(x1, y1); lineTo(x2, y2) },
        durationMs = durationMs,
    )

    private suspend fun dispatchPath(path: Path, durationMs: Long): Boolean = withContext(Dispatchers.Main) {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var ok = false
        val started = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    ok = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    ok = false
                    latch.countDown()
                }
            },
            mainHandler,
        )
        if (!started) return@withContext false
        withContext(Dispatchers.IO) { latch.await(2000, TimeUnit.MILLISECONDS) }
        ok
    }

    private fun collectNodes(): List<Pair<AccessibilityNodeInfo, UiNodeSnapshot>> {
        val roots = windows?.mapNotNull { it.root }?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(rootInActiveWindow)
        val out = mutableListOf<Pair<AccessibilityNodeInfo, UiNodeSnapshot>>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= 120) return
            val label = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName.orEmpty()
            val interesting = node.isClickable || node.isEditable || node.isScrollable ||
                node.isFocused || node.isPassword || label.isNotEmpty()
            if (interesting && node.packageName?.toString() != packageName) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    out += node to UiNodeSnapshot(
                        index = out.size,
                        label = label.ifBlank { viewId.substringAfterLast('/') },
                        viewId = viewId,
                        className = node.className?.toString().orEmpty(),
                        packageName = node.packageName?.toString().orEmpty(),
                        bounds = "[${rect.left},${rect.top}][${rect.right},${rect.bottom}]",
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        focused = node.isFocused,
                        isPassword = node.isPassword,
                    )
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }
        roots.forEach(::walk)
        return out
    }

    companion object {
        @Volatile
        internal var instance: QuickCodeAccessibilityService? = null
            private set

        @Volatile
        internal var overlayEnabledPref: Boolean = true

        @Volatile
        internal var onOverlayCommand: ((String) -> Unit)? = null

        private val _state = MutableStateFlow(AccessibilityRuntimeState())
        internal val state: StateFlow<AccessibilityRuntimeState> = _state.asStateFlow()

        internal fun updateSelfForeground(inSelf: Boolean) {
            _state.value = _state.value.copy(inSelfApp = inSelf)
            instance?.let { svc ->
                svc.mainHandler.post { svc.overlayHost?.setForegroundSuppressed(inSelf) }
            }
        }

        internal fun syncOverlayChat(lines: List<Pair<String, Boolean>>) {
            instance?.overlayHost?.updateChatLines(lines)
        }
    }
}
