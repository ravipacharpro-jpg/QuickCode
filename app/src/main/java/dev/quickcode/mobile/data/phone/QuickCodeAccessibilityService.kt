package dev.quickcode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.util.concurrent.atomic.AtomicLong

/**
 * QuickCode's own 3-layer AccessibilityService:
 * - Captures live numbered UI elements (redacting password values)
 * - Performs verified Find -> Act -> Prove operations (ACTION_FOCUS + SET_TEXT / gesture)
 * - Renders a lightweight TYPE_ACCESSIBILITY_OVERLAY mini-orb without SYSTEM_ALERT_WINDOW
 */
class QuickCodeAccessibilityService : AccessibilityService() {

    data class ScreenElement(
        val index: Int,
        val label: String,
        val className: String,
        val clickable: Boolean,
        val editable: Boolean,
        val isPassword: Boolean,
        val bounds: Rect,
        val node: AccessibilityNodeInfo,
    )

    private var windowManager: WindowManager? = null
    private var orbView: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (orbEnabled) showOrb()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            lastClickTimestamp.set(System.currentTimeMillis())
            lastClickedPackage = event.packageName?.toString().orEmpty()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        hideOrb()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun setOrbVisible(visible: Boolean) {
        orbEnabled = visible
        if (visible) showOrb() else hideOrb()
    }

    private fun showOrb() {
        if (orbView != null) return
        val wm = windowManager ?: return
        val tv = TextView(this).apply {
            text = "QC"
            setTextColor(Color.BLACK)
            textSize = 12f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E5A3"))
                setStroke(3, Color.parseColor("#0B1117"))
            }
        }
        val params = WindowManager.LayoutParams(
            112,
            112,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 260
        }
        runCatching {
            wm.addView(tv, params)
            orbView = tv
        }
    }

    private fun hideOrb() {
        val v = orbView ?: return
        orbView = null
        runCatching { windowManager?.removeViewImmediate(v) }
    }

    fun readNumberedTree(): List<ScreenElement> {
        val root = rootInActiveWindow ?: return emptyList()
        val items = mutableListOf<ScreenElement>()
        traverse(root, items, 0)
        return items
    }

    private fun traverse(node: AccessibilityNodeInfo, out: MutableList<ScreenElement>, depth: Int) {
        if (depth > 48 || out.size >= 150 || !node.isVisibleToUser) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = when {
            node.isPassword -> "[password]"
            text.isNotEmpty() -> text
            desc.isNotEmpty() -> desc
            else -> ""
        }
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if ((node.isClickable || node.isEditable || label.isNotEmpty()) && !bounds.isEmpty) {
            out += ScreenElement(
                index = out.size + 1,
                label = label.take(80),
                className = node.className?.toString()?.substringAfterLast('.').orEmpty(),
                clickable = node.isClickable,
                editable = node.isEditable,
                isPassword = node.isPassword,
                bounds = bounds,
                node = node,
            )
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { traverse(it, out, depth + 1) }
        }
    }

    /** Find -> Act -> Prove: focuses/clicks or sets text, then verifies press/value. */
    fun actOnElement(index: Int, inputText: String? = null): String {
        val elements = readNumberedTree()
        val target = elements.firstOrNull { it.index == index }
            ?: return "Refused: element #$index no longer on screen."
        if (target.isPassword) {
            return "Hand-over required: password fields are never automated."
        }
        if (inputText != null) {
            if (!target.editable) return "Refused: element #$index is not editable."
            target.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, inputText)
            }
            val setOk = target.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            target.node.refresh()
            val readBack = target.node.text?.toString().orEmpty()
            return if (setOk && readBack == inputText) {
                "Confirmed: typed into #$index (${target.label})"
            } else {
                "Not confirmed: text write returned=$setOk, readBack='$readBack'"
            }
        }
        val before = lastClickTimestamp.get()
        val clicked = target.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!clicked) {
            val path = Path().apply { moveTo(target.bounds.exactCenterX(), target.bounds.exactCenterY()) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 40)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
        val proved = lastClickTimestamp.get() > before || clicked
        return if (proved) "Confirmed tap on #$index (${target.label})" else "Not confirmed on #$index"
    }

    companion object {
        @Volatile
        var instance: QuickCodeAccessibilityService? = null
            private set

        @Volatile
        var orbEnabled: Boolean = true
            private set

        private val lastClickTimestamp = AtomicLong(0L)
        @Volatile
        var lastClickedPackage: String = ""
            private set
    }
}
