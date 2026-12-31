package dev.quickcode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

internal data class InstalledAppEntry(
    val packageName: String,
    val label: String,
)

/**
 * Layer 1 Phone Automation (Zero-Screenshot Internal Android APIs):
 * Direct PackageManager enumeration, 0 ms Intent launch, Settings deep links,
 * and live hardware telemetry (battery, network, display metrics).
 */
internal class InternalPhoneEngine(context: Context) {
    private val appContext = context.applicationContext
    private val pm = appContext.packageManager

    fun listLaunchableApps(): List<InstalledAppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm).toString().ifBlank { pkg }
                InstalledAppEntry(packageName = pkg, label = label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun openApp(queryOrPkg: String): Result<InstalledAppEntry> {
        val clean = queryOrPkg.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("App query cannot be empty"))

        val apps = listLaunchableApps()
        val match = apps.firstOrNull { it.packageName.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull {
                it.label.contains(clean, ignoreCase = true) || it.packageName.contains(clean, ignoreCase = true)
            }
            ?: return Result.failure(IllegalStateException("No installed launcher app matched \"$clean\""))

        val launch = pm.getLaunchIntentForPackage(match.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return Result.failure(IllegalStateException("No launchable Intent for ${match.packageName}"))

        appContext.startActivity(launch)
        return Result.success(match)
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    fun openAppInfoSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", appContext.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    fun telemetryJson(): JSONObject {
        val bm = appContext.getSystemService(BatteryManager::class.java)
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val dm = appContext.resources.displayMetrics
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val transport = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        return JSONObject()
            .put("battery_pct", bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1)
            .put("charging", bm?.isCharging ?: false)
            .put("network", transport)
            .put("width_px", dm.widthPixels)
            .put("height_px", dm.heightPixels)
            .put("density_dpi", dm.densityDpi)
            .put("installed_apps_count", listLaunchableApps().size)
    }

    fun listAppsJson(limit: Int = 50): JSONArray {
        val arr = JSONArray()
        listLaunchableApps().take(limit).forEach { app ->
            arr.put(JSONObject().put("label", app.label).put("package", app.packageName))
        }
        return arr
    }
}
