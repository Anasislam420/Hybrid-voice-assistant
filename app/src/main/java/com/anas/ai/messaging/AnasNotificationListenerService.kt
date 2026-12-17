package com.anas.ai.messaging

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.anas.ai.AnasApp

class AnasNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "AnasNotifListener"
        @Volatile
        var isConnected: Boolean = false
            private set
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        Log.i(TAG, "Notification listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        Log.i(TAG, "Notification listener disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        try {
            val app = application as? AnasApp ?: return
            app.messagingManager?.onNotificationPosted(sbn)
            app.callingAgentManager?.onNotificationPosted(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "Error handling notification in listener", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        try {
            val app = application as? AnasApp ?: return
            app.messagingManager?.onNotificationRemoved(sbn)
            app.callingAgentManager?.onNotificationRemoved(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "Error handling notification removal in listener", e)
        }
    }
}
