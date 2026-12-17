package com.anas.ai.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.anas.ai.proactive.ProactiveAssistantManager
import com.anas.ai.ui.MainActivity

/**
 * Android সিস্টেম ডিজিটাল অ্যাসিস্ট্যান্ট (Default Assistant App) সার্ভিস।
 * সিস্টেম থেকে লং-প্রেস পাওয়ার/হোম বা অ্যাসিস্ট জেসচার দিলে ANAS AI চালু করে।
 */
class AnasVoiceInteractionService : VoiceInteractionService()

class AnasVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        AnasVoiceInteractionSession(this)
}

class AnasVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val launch = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            putExtra(ProactiveAssistantManager.EXTRA_START_VOICE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            startAssistantActivity(launch)
        } catch (_: Throwable) {
            context.startActivity(launch)
        }
        hide()
    }
}
