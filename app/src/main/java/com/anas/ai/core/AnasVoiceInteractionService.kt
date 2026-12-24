package com.anas.ai.core

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.util.Log
import com.anas.ai.AnasApp
import com.anas.ai.proactive.ProactiveAssistantManager
import com.anas.ai.ui.MainActivity

/**
 * Android সিস্টেম ডিজিটাল অ্যাসিস্ট্যান্ট (Default Assistant App) সার্ভিস।
 * সিস্টেম থেকে লং-প্রেস পাওয়ার/হোম বা অ্যাসিস্ট জেসচার দিলে ANAS AI চালু করে।
 */
class AnasVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        Log.i("AnasVoiceInteraction", "System VoiceInteractionService ready (ANAS AI active default assistant)")
        runCatching {
            val engine = (application as? AnasApp)?.engine ?: return@runCatching
            val wakeEnabled = engine.store.wakeWordEnabled
            val needsRearm = VoiceService.isDeafStandby ||
                engine.isMicMuted.value ||
                (wakeEnabled && engine.wakeWordState.value != com.anas.ai.wakeword.WakeWordSessionState.LISTENING)
            if (needsRearm) {
                Log.i("AnasVoiceInteraction", "Auto-rearming mic from deafStandby/inactive state")
                val rearm = Intent(this, VoiceService::class.java).apply {
                    action = VoiceService.ACTION_REARM_MIC
                }
                androidx.core.content.ContextCompat.startForegroundService(this, rearm)
                if (wakeEnabled) {
                    engine.enableWakeWordListening(persist = false)
                }
            }
        }
    }
}

class AnasVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        AnasVoiceInteractionSession(this)
}

class AnasVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val km = context.getSystemService(KeyguardManager::class.java)
        val isLocked = km?.isKeyguardLocked == true
        val targetClass = if (isLocked) WakeRearmActivity::class.java else MainActivity::class.java
        val launch = Intent(context, targetClass).apply {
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
