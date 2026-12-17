package com.anas.ai.calling.controls

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.permission.ApprovalDecision

/**
 * Lifecycle-aware foreground service (microphone type) for the AI Calling Agent.
 * Only active during an authorized call session; never runs an invisible permanent recorder.
 */
class CallingAgentService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? AnasApp
        val controller = app?.callingAgentManager?.modeController
        val notifMgr = app?.callingAgentManager?.notificationManager ?: CallNotificationManager(this)

        when (intent?.action) {
            ACTION_STOP_AI -> {
                controller?.stopAgent(StopTriggerSource.NOTIFICATION_ACTION)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_APPROVE_ALWAYS -> {
                controller?.submitOwnerApproval(ApprovalDecision.APPROVE_PERMANENTLY)
                return START_NOT_STICKY
            }
            ACTION_APPROVE_ONCE -> {
                controller?.submitOwnerApproval(ApprovalDecision.APPROVE_THIS_CALL_ONLY)
                return START_NOT_STICKY
            }
            ACTION_BLOCK_CONTACT -> {
                controller?.submitOwnerApproval(ApprovalDecision.BLOCK)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val currentApp = controller?.session?.value?.app
        val currentState = controller?.state?.value ?: CallState.PREPARING_AUDIO_ENGINE
        val notification = notifMgr.buildActiveNotification(currentApp, currentState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                CallNotificationManager.NOTIF_ID_ACTIVE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(CallNotificationManager.NOTIF_ID_ACTIVE, notification)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? AnasApp
        app?.callingAgentManager?.modeController?.stopAgent(StopTriggerSource.SERVICE_DESTROYED)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val app = application as? AnasApp
        val ctrl = app?.callingAgentManager?.modeController
        if (ctrl != null && ctrl.state.value != CallState.IDLE) {
            ctrl.stopAgent(StopTriggerSource.SERVICE_DESTROYED)
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.anas.ai.calling.START"
        const val ACTION_STOP_AI = "com.anas.ai.calling.STOP_AI"
        const val ACTION_APPROVE_ALWAYS = "com.anas.ai.calling.APPROVE_ALWAYS"
        const val ACTION_APPROVE_ONCE = "com.anas.ai.calling.APPROVE_ONCE"
        const val ACTION_BLOCK_CONTACT = "com.anas.ai.calling.BLOCK_CONTACT"

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, CallingAgentService::class.java).setAction(ACTION_START)
                )
            } catch (_: Throwable) {}
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, CallingAgentService::class.java))
            } catch (_: Throwable) {}
        }
    }
}
