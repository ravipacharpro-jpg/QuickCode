package dev.quickcode.mobile.data.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.quickcode.mobile.MainActivity

/**
 * Keeps PRoot agentd, Chrome OAuth hand-over, CLI installs, and Gemini Live Voice alive
 * while QuickCode goes briefly to background (preventing aggressive OEM process freezing).
 */
internal class QuickCodeSessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val statusText = intent?.getStringExtra(EXTRA_STATUS)?.ifBlank { null }
            ?: "Runtime & MCP session active"
        val wantsMic = intent?.getBooleanExtra(EXTRA_MIC, false) == true
        ensureChannel()
        val notification = buildNotification(statusText)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = if (wantsMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else 0
                if (type != 0) startForeground(NOTIF_ID, notification, type) else startForeground(NOTIF_ID, notification)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }.onFailure {
            runCatching { startForeground(NOTIF_ID, notification) }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "QuickCode Live Sessions",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Keeps agentd, OAuth hand-over, installs, and live voice active"
                    setShowBadge(false)
                },
            )
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("QuickCode")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "quickcode_session"
        private const val NOTIF_ID = 4101
        private const val EXTRA_STATUS = "status"
        private const val EXTRA_MIC = "mic"

        fun sync(context: Context, active: Boolean, wantsMic: Boolean = false, status: String = "") {
            val intent = Intent(context, QuickCodeSessionService::class.java)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_MIC, wantsMic)
            if (active) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                }
            } else {
                runCatching { context.stopService(intent) }
            }
        }
    }
}
