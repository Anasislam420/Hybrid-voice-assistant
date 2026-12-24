package com.anas.ai.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp

/**
 * ডিভাইস বুট (`BOOT_COMPLETED`, `QUICKBOOT_POWERON`) বা অ্যাপ আপডেটের (`MY_PACKAGE_REPLACED`) পর
 * স্ট্যান্ডবাই/ওয়েক-ওয়ার্ড চালু থাকলে `ACTION_BOOT_STANDBY` দিয়ে `VoiceService` শুরু করে।
 * Android 14+-এ সিস্টেম সরাসরি FGS ব্লক করলে নিরাপদে ট্যাপযোগ্য নোটিফিকেশনে ফলব্যাক করে।
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != ACTION_QUICKBOOT_POWERON &&
            action != ACTION_HTC_QUICKBOOT_POWERON &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val app = context.applicationContext as? AnasApp
        val wakeEnabled = runCatching {
            app?.engine?.store?.wakeWordEnabled ?: SecureKeyStore(context).wakeWordEnabled
        }.getOrDefault(false)

        if (!wakeEnabled) {
            Log.d(TAG, "Received $action, wake-word standby disabled; skipping auto-start")
            return
        }

        Log.i(TAG, "Received $action; starting VoiceService with ACTION_BOOT_STANDBY")
        try {
            val svcIntent = Intent(context, VoiceService::class.java).apply {
                this.action = VoiceService.ACTION_BOOT_STANDBY
            }
            ContextCompat.startForegroundService(context, svcIntent)
        } catch (t: Throwable) {
            Log.w(TAG, "Background FGS start blocked on $action, showing tappable notification: ${t.message}")
            VoiceService.notifyBootReady(context)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
