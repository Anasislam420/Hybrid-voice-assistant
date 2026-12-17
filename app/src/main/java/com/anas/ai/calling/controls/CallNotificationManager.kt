package com.anas.ai.calling.controls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.anas.ai.R
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.permission.PendingApprovalRequest
import com.anas.ai.ui.CallingAgentSettingsActivity

class CallNotificationManager(private val context: Context) {

    private val nm: NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        val manager = nm ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALL_AGENT,
                "ANAS AI Calling Agent",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active AI Calling Agent status and emergency Stop control"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALL_APPROVAL,
                "Caller Permission Requests",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Owner approval prompts for unknown callers"
            }
        )
    }

    fun buildActiveNotification(app: SupportedCallingApp?, state: CallState): Notification {
        val openIntent = PendingIntent.getActivity(
            context, 100,
            Intent(context, CallingAgentSettingsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            context, 101,
            Intent(context, CallingAgentService::class.java).setAction(CallingAgentService.ACTION_STOP_AI),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val appName = app?.displayName ?: "Call Monitor"
        val statusText = when (state) {
            CallState.LISTENING -> "Listening"
            CallState.DISCLOSING_IDENTITY -> "Disclosing AI Identity"
            CallState.WAITING_FOR_REMOTE_CONSENT -> "Waiting for Remote Consent"
            CallState.AI_THINKING -> "Thinking"
            CallState.AI_SPEAKING -> "Speaking"
            CallState.PREPARING_AUDIO_ENGINE -> "Preparing Audio Engine"
            else -> state.name
        }
        return NotificationCompat.Builder(context, CHANNEL_CALL_AGENT)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle("ANAS AI — Calling Agent Active")
            .setContentText("Application: $appName • Status: $statusText")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, "STOP AI", stopIntent)
            .build()
    }

    fun updateActiveNotification(app: SupportedCallingApp?, state: CallState) {
        try {
            nm?.notify(NOTIF_ID_ACTIVE, buildActiveNotification(app, state))
        } catch (_: Throwable) {}
    }

    fun showUnknownContactApprovalNotification(req: PendingApprovalRequest) {
        val approveAlways = PendingIntent.getService(
            context, 201,
            Intent(context, CallingAgentService::class.java).setAction(CallingAgentService.ACTION_APPROVE_ALWAYS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val approveOnce = PendingIntent.getService(
            context, 202,
            Intent(context, CallingAgentService::class.java).setAction(CallingAgentService.ACTION_APPROVE_ONCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val blockIntent = PendingIntent.getService(
            context, 203,
            Intent(context, CallingAgentService::class.java).setAction(CallingAgentService.ACTION_BLOCK_CONTACT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val n = NotificationCompat.Builder(context, CHANNEL_CALL_APPROVAL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle("অজানা কলার অনুমোদন (${req.app.displayName})")
            .setContentText("${req.displayName}-এর সাথে ANAS AI কথা বলবে কি?")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(0, "সবসময়", approveAlways)
            .addAction(0, "শুধু এই কল", approveOnce)
            .addAction(0, "ব্লক", blockIntent)
            .build()

        try {
            nm?.notify(NOTIF_ID_APPROVAL, n)
        } catch (_: Throwable) {}
    }

    fun cancelApprovalNotification() {
        try {
            nm?.cancel(NOTIF_ID_APPROVAL)
        } catch (_: Throwable) {}
    }

    fun notifyOwnerHandoff(message: String) {
        val openIntent = PendingIntent.getActivity(
            context, 102,
            Intent(context, CallingAgentSettingsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL_CALL_APPROVAL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle("ANAS AI — কল হ্যান্ডঅফ")
            .setContentText(message)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        try {
            nm?.notify(NOTIF_ID_HANDOFF, n)
        } catch (_: Throwable) {}
    }

    companion object {
        const val CHANNEL_CALL_AGENT = "anas_calling_agent"
        const val CHANNEL_CALL_APPROVAL = "anas_calling_approval"
        const val NOTIF_ID_ACTIVE = 3042
        const val NOTIF_ID_APPROVAL = 3043
        const val NOTIF_ID_HANDOFF = 3044
    }
}
