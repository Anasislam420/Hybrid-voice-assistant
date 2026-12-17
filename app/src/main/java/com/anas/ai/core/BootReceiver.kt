package com.anas.ai.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * ডিভাইস বুট (BOOT_COMPLETED) বা অ্যাপ আপডেটের (MY_PACKAGE_REPLACED) পর
 * Android 14+ সীমাবদ্ধতা মেনে সরাসরি microphone FGS চালু না করে
 * ব্যবহারকারীকে ট্যাপ করার নোটিফিকেশন দেখায়।
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        Log.i("BootReceiver", "Received $action; posting tappable ready notification")
        VoiceService.notifyBootReady(context)
    }
}
