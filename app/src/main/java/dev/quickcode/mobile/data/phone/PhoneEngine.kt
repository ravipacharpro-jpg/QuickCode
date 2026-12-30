package dev.quickcode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.graphics.PixelFormat

/**
 * Combines QuickCode's 3-Layer Phone Control:
 * 1. Internal Layer: Zero-screenshot app discovery & Intent launching.
 * 2. UI Layer: Delegates to QuickCodeAccessibilityService (Find -> Act -> Prove).
 * 3. Virtual Screen Layer: Off-screen VirtualDisplay surface for non-intrusive background tasks.
 */
class PhoneEngine(private val context: Context) {
    private val app = context.applicationContext
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    fun isAccessibilityConnected(): Boolean = QuickCodeAccessibilityService.instance != null

    fun setOverlayOrbEnabled(enabled: Boolean): Boolean {
        QuickCodeAccessibilityService.instance?.setOrbVisible(enabled)
        return enabled
    }

    fun listLaunchableApps(): List<Pair<String, String>> {
        val pm = app.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolved.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            label to pkg
        }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    }

    fun launchApp(query: String): Result<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return Result.failure(IllegalArgumentException("App name cannot be empty"))
        val apps = listLaunchableApps()
        val exact = apps.filter { it.first.lowercase() == q || it.second.lowercase() == q }
        val matches = if (exact.isNotEmpty()) exact else apps.filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
        if (matches.isEmpty()) return Result.failure(IllegalStateException("No installed app matches '$query'"))
        if (matches.size > 1 && exact.isEmpty()) {
            val candidates = matches.take(5).joinToString(", ") { "${it.first} (${it.second})" }
            return Result.failure(IllegalStateException("Ambiguous app '$query': $candidates"))
        }
        val (label, pkg) = matches.first()
        val launchIntent = app.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return Result.failure(IllegalStateException("$label has no launch activity"))
        app.startActivity(launchIntent)
        return Result.success("Launched $label ($pkg) via Internal Intent")
    }

    fun readScreenTreeSummary(): String {
        val svc = QuickCodeAccessibilityService.instance
            ?: return "Accessibility service is off. Enable 'QuickCode Smart Automation' in Android Settings."
        val items = svc.readNumberedTree()
        if (items.isEmpty()) return "No readable UI elements on active window."
        return items.take(40).joinToString("\n") { el ->
            val flags = buildList {
                if (el.clickable) add("tap")
                if (el.editable) add("edit")
                if (el.isPassword) add("pwd")
            }.joinToString(",")
            "#${el.index} [${el.className}] ${el.label} ($flags)"
        }
    }

    fun setVirtualScreenEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            runCatching { virtualDisplay?.release() }
            runCatching { imageReader?.close() }
            virtualDisplay = null
            imageReader = null
            return false
        }
        if (virtualDisplay != null) return true
        val dm = app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val reader = ImageReader.newInstance(720, 1280, PixelFormat.RGBA_8888, 2)
        val vd = dm.createVirtualDisplay(
            "QuickCodeVirtualScreen",
            720,
            1280,
            320,
            reader.surface,
            0,
        )
        imageReader = reader
        virtualDisplay = vd
        return virtualDisplay != null
    }
}
