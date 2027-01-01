package dev.quickcode.mobile.data.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import dev.quickcode.mobile.QuickCodeApp
import dev.quickcode.mobile.domain.QuickCodeIntent

/**
 * Handles Allow Once, Always Allow, and Deny taps directly from Heads-Up Notifications.
 */
class QuickCodeApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RESPOND) return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        if (notifId >= 0) {
            NotificationManagerCompat.from(context).cancel(notifId)
        }
        val cascadeId = intent.getStringExtra(EXTRA_CASCADE_ID).orEmpty()
        val trajectoryId = intent.getStringExtra(EXTRA_TRAJECTORY_ID).orEmpty()
        val stepIndex = intent.getIntExtra(EXTRA_STEP_INDEX, -1)
        val kind = intent.getStringExtra(EXTRA_KIND).orEmpty()
        val allow = intent.getBooleanExtra(EXTRA_ALLOW, false)
        val scope = intent.getStringExtra(EXTRA_SCOPE) ?: "once"
        val suggestedKey = intent.getStringExtra(EXTRA_SUGGESTED_KEY).orEmpty()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        if (cascadeId.isBlank() || stepIndex < 0) return

        val app = context.applicationContext as? QuickCodeApp ?: return
        app.gateway.dispatch(
            QuickCodeIntent.RespondAgyApproval(
                cascadeId = cascadeId,
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                kind = kind,
                allow = allow,
                scope = scope,
                suggestedKey = suggestedKey,
                label = label,
            ),
        )
    }

    companion object {
        const val ACTION_RESPOND = "dev.quickcode.mobile.action.RESPOND_APPROVAL"
        const val EXTRA_NOTIF_ID = "notif_id"
        const val EXTRA_CASCADE_ID = "cascade_id"
        const val EXTRA_TRAJECTORY_ID = "trajectory_id"
        const val EXTRA_STEP_INDEX = "step_index"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ALLOW = "allow"
        const val EXTRA_SCOPE = "scope"
        const val EXTRA_SUGGESTED_KEY = "suggested_key"
        const val EXTRA_LABEL = "label"
    }
}
