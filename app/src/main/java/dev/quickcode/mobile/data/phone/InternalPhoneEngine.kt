package dev.quickcode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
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

        val lower = clean.lowercase()
        val aliases = when {
            lower in setOf("gallery", "photos", "album") -> listOf("photos", "gallery", "album")
            lower in setOf("browser", "internet", "web") -> listOf("chrome", "browser", "brave", "firefox", "opera", "edge")
            lower in setOf("store", "play store", "playstore") -> listOf("play store", "vending")
            lower in setOf("files", "file manager", "my files") -> listOf("files", "file manager", "my files")
            lower in setOf("phone", "dialer", "call") -> listOf("phone", "dialer", "contacts")
            lower in setOf("sms", "messages", "message") -> listOf("messages", "messaging", "sms")
            else -> listOf(clean)
        }

        val apps = listLaunchableApps()
        val match = apps.firstOrNull { it.packageName.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: aliases.firstNotNullOfOrNull { q ->
                apps.firstOrNull { it.label.equals(q, ignoreCase = true) }
                    ?: apps.firstOrNull { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
            }
            ?: return Result.failure(IllegalStateException("No installed launcher app matched \"$clean\""))

        val launch = pm.getLaunchIntentForPackage(match.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return Result.failure(IllegalStateException("No launchable Intent for ${match.packageName}"))

        return runCatching {
            appContext.startActivity(launch)
            match
        }
    }

    fun openUrl(rawUrl: String): Result<String> {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("URL cannot be empty"))
        val normalized = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) clean else "https://$clean"
        return runCatching {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            normalized
        }
    }

    fun webSearch(query: String): Result<String> {
        val clean = query.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Search query cannot be empty"))
        val url = "https://www.google.com/search?q=${Uri.encode(clean)}"
        return runCatching {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            clean
        }
    }

    fun dialNumber(number: String): Result<String> {
        val clean = number.trim().replace(Regex("[^0-9+*#-]"), "")
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Phone number required"))
        return runCatching {
            appContext.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            clean
        }
    }

    fun openSettingsSection(section: String): Result<String> {
        val action = when (section.trim().lowercase()) {
            "wifi", "wi-fi", "internet" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume", "audio" -> Settings.ACTION_SOUND_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "battery", "power" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "developer", "adb", "wireless" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return runCatching {
            appContext.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            section.ifBlank { "settings" }
        }
    }

    fun openAccessibilitySettings(): Result<Unit> = runCatching {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    fun openAppInfoSettings(): Result<Unit> = runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", appContext.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    fun openWirelessDebugging(): Result<Unit> = runCatching {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(devIntent) }.onFailure {
            appContext.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun isShizukuInstalled(): Boolean = runCatching {
        pm.getPackageInfo(SHIZUKU_PKG, PackageManager.PackageInfoFlags.of(0))
        true
    }.getOrElse {
        @Suppress("DEPRECATION")
        runCatching { pm.getPackageInfo(SHIZUKU_PKG, 0); true }.getOrDefault(false)
    }

    /**
     * Checks Shizuku user service provider safely without requiring a compile-time aidl/maven dependency.
     */
    fun isShizukuRunning(): Boolean {
        if (!isShizukuInstalled()) return false
        return runCatching {
            val uri = Uri.parse("content://$SHIZUKU_PKG.shizuku")
            val bundle = appContext.contentResolver.call(uri, "getBinder", null, null)
            val binder = bundle?.getBinder("binder")
            binder != null && binder.isBinderAlive
        }.getOrDefault(false)
    }

    fun openShizukuApp(): Result<Unit> = runCatching {
        val launch = pm.getLaunchIntentForPackage(SHIZUKU_PKG)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launch != null) {
            appContext.startActivity(launch)
        } else {
            val play = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(play)
        }
    }

    private companion object {
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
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
