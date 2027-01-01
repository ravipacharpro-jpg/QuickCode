package dev.quickcode.mobile.data.phone

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.quickcode.mobile.MainActivity

/**
 * TYPE_ACCESSIBILITY_OVERLAY host providing:
 * 1. Draggable "QC" Floating Orb over any app.
 * 2. iCode-style Floating Bottom Chat sheet (tap bubble -> open bottom chat, swipe down to hide).
 * 3. Visual Automation Cursor overlay showing animated cursor + badge when auto-filling or tapping.
 */
internal class QuickCodeOverlayHost(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var usable = true
    private var orbView: View? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var sheetView: View? = null
    private var transcriptContainer: LinearLayout? = null
    private var transcriptScroll: ScrollView? = null
    private var sheetStatusLabel: TextView? = null
    private var cachedLines: List<Pair<String, Boolean>> = emptyList() // (text, isUser)
    private var foregroundSuppressed = false

    private var cursorView: LinearLayout? = null
    private var cursorLabelView: TextView? = null
    private var cursorDotView: View? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private val hideCursorRunnable = Runnable {
        cursorView?.let { v ->
            v.animate().alpha(0f).setDuration(220).start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showOrb() {
        if (!usable || orbView != null) return
        val orbSizePx = dp(48)
        val orb = TextView(context).apply {
            text = "QC"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#060B18"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#7AA2F7"))
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
            elevation = dp(8).toFloat()
        }

        val params = WindowManager.LayoutParams(
            orbSizePx,
            orbSizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(380)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels
        orb.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) moved = true
                    params.x = (startX - dx).coerceIn(0, (screenW - orbSizePx).coerceAtLeast(0))
                    params.y = (startY + dy).coerceIn(0, (screenH - orbSizePx).coerceAtLeast(0))
                    safeUpdate(orb, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleSheet()
                    true
                }
                else -> false
            }
        }

        if (foregroundSuppressed) {
            orb.visibility = View.INVISIBLE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (safeAdd(orb, params)) {
            orbView = orb
            orbParams = params
        }
    }

    /**
     * Opens an iCode-style Floating Bottom Chat sheet directly over the active app.
     * Swiping downward on the top handle bar smoothly slides and hides it back to the bubble.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun showSheet(prefillStatus: String? = null) {
        if (!usable) return
        if (sheetView != null) {
            prefillStatus?.let { sheetStatusLabel?.text = it }
            renderChatLines()
            return
        }

        val dm = context.resources.displayMetrics
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F50A0F1D"))
                setStroke(dp(1), Color.parseColor("#2A3550"))
            }
            elevation = dp(14).toFloat()
        }

        // Top Drag Handle Area (Swipe down to hide)
        val handleArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(6))
        }
        val dragPill = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(Color.parseColor("#64748B"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4))
        }
        handleArea.addView(dragPill)

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleText = TextView(context).apply {
            text = "QuickCode Assistant"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        val statusText = TextView(context).apply {
            text = prefillStatus ?: "Ready · Swipe down to hide"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sheetStatusLabel = statusText
        titleCol.addView(titleText)
        titleCol.addView(statusText)

        val fillBtn = TextView(context).apply {
            text = "Auto-Fill"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#16233D"))
                setStroke(dp(1), Color.parseColor("#2A3B5E"))
            }
            setOnClickListener {
                QuickCodeAccessibilityService.onOverlayCommand?.invoke("__autofill__")
                sheetStatusLabel?.text = "Auto-filling screen form…"
            }
        }
        val openAppBtn = TextView(context).apply {
            text = "Open"
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#182032"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = dp(6) }
            setOnClickListener {
                hideSheet()
                runCatching {
                    context.startActivity(
                        Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        },
                    )
                }
            }
        }
        headerRow.addView(titleCol)
        headerRow.addView(fillBtn)
        headerRow.addView(openAppBtn)

        // Swipe-down gesture on handle + header to slide & hide smoothly
        var swipeStartY = 0f
        var swipeDy = 0f
        val swipeListener = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartY = ev.rawY
                    swipeDy = 0f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    swipeDy = (ev.rawY - swipeStartY).coerceAtLeast(0f)
                    container.translationY = swipeDy
                    container.alpha = (1f - (swipeDy / dp(220).toFloat())).coerceIn(0.35f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (swipeDy > dp(64)) {
                        hideSheet()
                    } else {
                        container.animate().translationY(0f).alpha(1f).setDuration(140).start()
                    }
                    true
                }
                else -> false
            }
        }
        handleArea.setOnTouchListener(swipeListener)
        headerRow.setOnTouchListener(swipeListener)

        // Scrollable live conversation messages
        val chatCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }
        transcriptContainer = chatCol
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(155),
            )
            addView(chatCol)
        }
        transcriptScroll = scroll

        // Composer Row (Rounded Input + Voice + Send)
        val composerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#11192C"))
                setStroke(dp(1), Color.parseColor("#24304A"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }

        val input = EditText(context).apply {
            hint = "Tell QuickCode what to do..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 14f
            background = null
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_SEND
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun sendCurrent() {
            val cmd = input.text?.toString()?.trim().orEmpty()
            if (cmd.isEmpty()) return
            input.setText("")
            appendLocalLine(cmd, isUser = true)
            QuickCodeAccessibilityService.onOverlayCommand?.invoke(cmd)
            sheetStatusLabel?.text = "Working…"
        }

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrent()
                true
            } else {
                false
            }
        }

        val voiceBtn = TextView(context).apply {
            text = "Mic"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#192642"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { rightMargin = dp(6) }
            setOnClickListener {
                QuickCodeAccessibilityService.onOverlayCommand?.invoke("__toggle_voice__")
                sheetStatusLabel?.text = "Toggled Live Voice"
            }
        }

        val sendBtn = TextView(context).apply {
            text = "Send"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#060B18"))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#7AA2F7"))
            }
            setOnClickListener { sendCurrent() }
        }

        composerRow.addView(input)
        composerRow.addView(voiceBtn)
        composerRow.addView(sendBtn)

        container.addView(handleArea)
        container.addView(headerRow)
        container.addView(scroll)
        container.addView(composerRow)

        val params = WindowManager.LayoutParams(
            (dm.widthPixels - dp(16)).coerceAtLeast(dp(280)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(12)
        }

        if (safeAdd(container, params)) {
            sheetView = container
            renderChatLines()
        }
    }

    fun updateChatLines(lines: List<Pair<String, Boolean>>) {
        cachedLines = lines.takeLast(8)
        mainHandler.post { renderChatLines() }
    }

    private fun appendLocalLine(text: String, isUser: Boolean) {
        cachedLines = (cachedLines + (text to isUser)).takeLast(8)
        renderChatLines()
    }

    private fun renderChatLines() {
        val col = transcriptContainer ?: return
        col.removeAllViews()
        if (cachedLines.isEmpty()) {
            val hint = TextView(context).apply {
                text = "Tap Send or Mic to control this phone, fill forms, or code."
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(4), dp(12), dp(4), dp(8))
            }
            col.addView(hint)
            return
        }
        for ((text, isUser) in cachedLines) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(6) }
            }
            val tv = TextView(context).apply {
                this.text = formatOverlayPreviewText(text).take(260)
                textSize = 12.5f
                setTextColor(Color.parseColor(if (isUser) "#F8FAFC" else "#CBD5E1"))
                setPadding(dp(10), dp(6), dp(10), dp(6))
                if (isUser) {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(Color.parseColor("#1D2942"))
                    }
                }
            }
            row.addView(tv)
            col.addView(row)
        }
        transcriptScroll?.post { transcriptScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    /**
     * Visual animated automation cursor gliding over screen coordinates when filling forms or tapping.
     */
    fun showCursorAt(screenX: Float, screenY: Float, actionLabel: String) {
        if (!usable) return
        mainHandler.post {
            mainHandler.removeCallbacks(hideCursorRunnable)
            val dm = context.resources.displayMetrics
            val targetX = (screenX.toInt() - dp(12)).coerceIn(0, (dm.widthPixels - dp(48)).coerceAtLeast(0))
            val targetY = (screenY.toInt() - dp(12)).coerceIn(0, (dm.heightPixels - dp(48)).coerceAtLeast(0))

            if (cursorView == null) {
                val root = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val dot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#AA38BDF8"))
                        setStroke(dp(2), Color.parseColor("#F8FAFC"))
                    }
                    elevation = dp(10).toFloat()
                }
                val pill = TextView(context).apply {
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#F8FAFC"))
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(Color.parseColor("#E60C1426"))
                        setStroke(dp(1), Color.parseColor("#38BDF8"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { leftMargin = dp(6) }
                }
                root.addView(dot)
                root.addView(pill)

                val p = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = targetX
                    y = targetY
                }
                if (safeAdd(root, p)) {
                    cursorView = root
                    cursorDotView = dot
                    cursorLabelView = pill
                    cursorParams = p
                }
            }

            cursorLabelView?.text = actionLabel.take(32)
            cursorParams?.let { p ->
                p.x = targetX
                p.y = targetY
                cursorView?.let { v ->
                    v.alpha = 1f
                    safeUpdate(v, p)
                }
            }
            cursorDotView?.apply {
                scaleX = 0.75f
                scaleY = 0.75f
                animate().scaleX(1.15f).scaleY(1.15f).setDuration(180).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }.start()
            }
            mainHandler.postDelayed(hideCursorRunnable, 1600L)
        }
    }

    fun setForegroundSuppressed(suppressed: Boolean) {
        if (foregroundSuppressed == suppressed && sheetView == null) return
        foregroundSuppressed = suppressed
        if (suppressed && sheetView != null) {
            hideSheet()
        }
        val orb = orbView ?: return
        val params = orbParams ?: return
        // Keep View.VISIBLE at all times and toggle alpha + FLAG_NOT_TOUCHABLE instead
        // of View.INVISIBLE/GONE, which triggered 121x121 BLASTBufferQueue / RenderProxy churn.
        orb.visibility = if (suppressed) View.INVISIBLE else View.VISIBLE
        orb.alpha = if (suppressed) 0f else 1f
        params.alpha = if (suppressed) 0f else 1f
        params.flags = if (suppressed) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        safeUpdate(orb, params)
    }

    fun toggleSheet() {
        if (sheetView == null) showSheet() else hideSheet()
    }

    fun hideSheet() {
        sheetView?.let { safeRemove(it) }
        sheetView = null
        transcriptContainer = null
        transcriptScroll = null
        sheetStatusLabel = null
    }

    fun hideAll() {
        mainHandler.removeCallbacks(hideCursorRunnable)
        hideSheet()
        cursorView?.let { safeRemove(it) }
        cursorView = null
        cursorLabelView = null
        cursorDotView = null
        cursorParams = null
        orbView?.let { safeRemove(it) }
        orbView = null
        orbParams = null
        foregroundSuppressed = false
    }

    private fun safeAdd(view: View, params: WindowManager.LayoutParams): Boolean {
        return try {
            windowManager.addView(view, params)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Overlay addView revoked/failed: ${t.message}")
            usable = false
            false
        }
    }

    private fun safeUpdate(view: View, params: WindowManager.LayoutParams) {
        if (!usable || !view.isAttachedToWindow) return
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun safeRemove(view: View) {
        runCatching { windowManager.removeViewImmediate(view) }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private fun formatOverlayPreviewText(raw: String): String =
        raw.replace(Regex("""\[([^\]\n]+)\]\(([^)\s]+)\)"""), "$1")
            .replace("```", "")
            .replace("**", "")
            .replace("`", "")
            .trim()

    private companion object {
        const val TAG = "QuickCodeOverlay"
    }
}
