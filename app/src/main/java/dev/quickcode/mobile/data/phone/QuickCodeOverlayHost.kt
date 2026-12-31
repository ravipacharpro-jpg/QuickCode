package dev.quickcode.mobile.data.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * TYPE_ACCESSIBILITY_OVERLAY host displaying a draggable QuickCode Orb over any app
 * plus an expandable compact inline Voice/Command sheet & User Hand-Over alert.
 */
internal class QuickCodeOverlayHost(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var usable = true
    private var orbView: View? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var sheetView: View? = null
    private var statusLabel: TextView? = null
    private var foregroundSuppressed = false

    @SuppressLint("ClickableViewAccessibility")
    fun showOrb() {
        if (!usable || orbView != null) return
        val orbSizePx = dp(48)
        val orb = TextView(context).apply {
            text = "QC"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#060B18"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#7AA2F7"))
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
            elevation = dp(6).toFloat()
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
                    // Gravity.END measures x inward from right edge, so dragging right subtracts dx.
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
            orb.alpha = 0f
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (safeAdd(orb, params)) {
            orbView = orb
            orbParams = params
        }
    }

    fun showSheet(prefillStatus: String? = null) {
        if (!usable) return
        if (sheetView != null) {
            prefillStatus?.let { statusLabel?.text = it }
            return
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F00C121E"))
                setStroke(dp(1), Color.parseColor("#7AA2F7"))
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "QuickCode Overlay"
            textSize = 15f
            setTextColor(Color.parseColor("#F8FAFC"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = Button(context).apply {
            text = "Hide"
            setTextColor(Color.parseColor("#94A3B8"))
            setOnClickListener { hideSheet() }
        }
        headerRow.addView(title)
        headerRow.addView(closeBtn)

        val stView = TextView(context).apply {
            text = prefillStatus ?: QuickCodeAccessibilityService.state.value.lastProof
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(6), 0, dp(8))
        }
        statusLabel = stView

        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        listOf("Back" to "back", "Home" to "home", "Recents" to "recents").forEach { (label, cmd) ->
            val btn = Button(context).apply {
                text = label
                textSize = 11f
                setTextColor(Color.parseColor("#F8FAFC"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    QuickCodeAccessibilityService.onOverlayCommand?.invoke(cmd)
                    stView.text = "Sent: $cmd"
                }
            }
            quickRow.addView(btn)
        }

        val input = EditText(context).apply {
            hint = "Command (open Chrome / tap #3 / ask agent)..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#F8FAFC"))
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val runBtn = Button(context).apply {
            text = "Run"
            setTextColor(Color.parseColor("#7AA2F7"))
            setOnClickListener {
                val cmd = input.text?.toString()?.trim().orEmpty()
                if (cmd.isNotEmpty()) {
                    QuickCodeAccessibilityService.onOverlayCommand?.invoke(cmd)
                    stView.text = "Dispatched: $cmd"
                    input.setText("")
                }
            }
        }
        val voiceBtn = Button(context).apply {
            text = "Voice / Barge-In"
            setTextColor(Color.parseColor("#38BDF8"))
            setOnClickListener {
                QuickCodeAccessibilityService.onOverlayCommand?.invoke("__toggle_voice__")
                stView.text = "Toggled Voice Hub"
            }
        }
        actionRow.addView(runBtn)
        actionRow.addView(voiceBtn)

        container.addView(headerRow)
        container.addView(stView)
        container.addView(quickRow)
        container.addView(input)
        container.addView(actionRow)

        val dm = context.resources.displayMetrics
        val params = WindowManager.LayoutParams(
            (dm.widthPixels * 0.9f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }

        if (safeAdd(container, params)) {
            sheetView = container
        }
    }

    fun setForegroundSuppressed(suppressed: Boolean) {
        if (foregroundSuppressed == suppressed) return
        foregroundSuppressed = suppressed
        val orb = orbView ?: return
        val params = orbParams ?: return
        if (sheetView == null) {
            // Keep View.VISIBLE at all times and toggle alpha + FLAG_NOT_TOUCHABLE instead
            // of View.INVISIBLE/GONE, which triggered 121x121 BLASTBufferQueue / RenderProxy churn.
            orb.alpha = if (suppressed) 0f else 1f
            params.flags = if (suppressed) {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            safeUpdate(orb, params)
        }
    }

    fun toggleSheet() {
        if (sheetView == null) showSheet() else hideSheet()
    }

    fun hideSheet() {
        sheetView?.let { safeRemove(it) }
        sheetView = null
        statusLabel = null
    }

    fun hideAll() {
        hideSheet()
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

    private companion object {
        const val TAG = "QuickCodeOverlay"
    }
}
