package dev.quickcode.mobile.data.phone

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.quickcode.mobile.MainActivity
import dev.quickcode.mobile.R
import dev.quickcode.mobile.domain.PendingApprovalUi

/**
 * Posts high-priority Android Heads-Up Notifications (peek banner from top of screen)
 * for pending tool permissions / cascade approvals with Allow Once, Always Allow, and Deny actions.
 */
internal class QuickCodeApprovalNotifier(private val context: Context) {

    private val activeNotifIds = linkedMapOf<String, Int>()
    private var nextId = 4100

    fun syncPendingApprovals(approvals: List<PendingApprovalUi>) {
        val currentIds = approvals.map { it.id }.toSet()
        // Dismiss resolved approval notifications immediately
        val toRemove = activeNotifIds.keys.filter { it !in currentIds }
        val nm = NotificationManagerCompat.from(context)
        for (id in toRemove) {
            activeNotifIds.remove(id)?.let { nid -> nm.cancel(nid) }
        }
        if (approvals.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()
        for (item in approvals) {
            if (!activeNotifIds.containsKey(item.id)) {
                val nid = nextId++
                activeNotifIds[item.id] = nid
                postHeadsUp(nid, item, nm)
            }
        }
    }

    private fun postHeadsUp(nid: Int, item: PendingApprovalUi, nm: NotificationManagerCompat) {
        val openAppIntent = PendingIntent.getActivity(
            context,
            nid * 10 + 1,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val bodyText = buildString {
            append(item.reason)
            if (item.detail.isNotBlank()) {
                append("\n").append(item.detail.take(180))
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Permission: ${item.title}")
            .setContentText(item.reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openAppIntent)
            .addAction(
                0,
                "Allow Once",
                actionPendingIntent(nid * 10 + 2, nid, item, allow = true, scope = "once"),
            )
            .addAction(
                0,
                "Always Allow",
                actionPendingIntent(nid * 10 + 3, nid, item, allow = true, scope = "always"),
            )
            .addAction(
                0,
                "Deny",
                actionPendingIntent(nid * 10 + 4, nid, item, allow = false, scope = "once"),
            )

        runCatching { nm.notify(nid, builder.build()) }
    }

    private fun actionPendingIntent(
        reqCode: Int,
        notifId: Int,
        item: PendingApprovalUi,
        allow: Boolean,
        scope: String,
    ): PendingIntent {
        val intent = Intent(context, QuickCodeApprovalReceiver::class.java).apply {
            action = QuickCodeApprovalReceiver.ACTION_RESPOND
            putExtra(QuickCodeApprovalReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(QuickCodeApprovalReceiver.EXTRA_CASCADE_ID, item.cascadeId)
            putExtra(QuickCodeApprovalReceiver.EXTRA_TRAJECTORY_ID, item.trajectoryId)
            putExtra(QuickCodeApprovalReceiver.EXTRA_STEP_INDEX, item.stepIndex)
            putExtra(QuickCodeApprovalReceiver.EXTRA_KIND, item.kind)
            putExtra(QuickCodeApprovalReceiver.EXTRA_ALLOW, allow)
            putExtra(QuickCodeApprovalReceiver.EXTRA_SCOPE, scope)
            putExtra(QuickCodeApprovalReceiver.EXTRA_SUGGESTED_KEY, item.suggestedKey)
            putExtra(QuickCodeApprovalReceiver.EXTRA_LABEL, item.title)
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "QuickCode Tool Permissions",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Heads-up permission prompts with Allow Once, Always Allow, and Deny"
            enableVibration(true)
            setShowBadge(true)
        }
        nm.createNotificationChannel(ch)
    }

    companion object {
        const val CHANNEL_ID = "quickcode_approvals_v1"
    }
}
