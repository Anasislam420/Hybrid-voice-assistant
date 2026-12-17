package com.anas.ai.core

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * ডিভাইস বুট হওয়ার পর (BOOT_COMPLETED) অথবা অ্যাপ আপডেটের পর (MY_PACKAGE_REPLACED)
 * পারসিস্টেন্ট VoiceService পুনরায় চালু করার রিসিভার।
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            Log.w("BootReceiver", "RECORD_AUDIO not granted; skipping VoiceService auto-start")
            return
        }
        try {
            VoiceService.start(context)
            Log.i("BootReceiver", "VoiceService started on $action")
        } catch (t: Throwable) {
            // Android 14+ background FGS restriction fallback: notify user to tap & arm mic
            Log.w("BootReceiver", "Could not start FGS directly on $action: ${t.message}")
            VoiceService.notifyDeadMic(context)
        }
    }
}
