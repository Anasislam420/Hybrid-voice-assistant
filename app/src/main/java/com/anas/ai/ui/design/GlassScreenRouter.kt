package com.anas.ai.ui.design

import android.app.Activity
import android.content.Intent
import com.anas.ai.ui.CallingAgentSettingsActivity
import com.anas.ai.ui.MainActivity
import com.anas.ai.ui.SettingsActivity
import com.anas.ai.ui.SettingsDetailActivity

/**
 * সব স্ক্রিনের নেভিগেশন ও বটম-ন্যাভ রাউটিং।
 */
object GlassScreenRouter {

    fun handleBottomTab(from: Activity, tabIndex: Int) {
        when (tabIndex) {
            0 -> if (from !is MainActivity) {
                val i = Intent(from, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                GlassNavHelper.openScreen(from, i)
            }
            1 -> if (from !is VisionActivity) {
                GlassNavHelper.openScreen(from, Intent(from, VisionActivity::class.java))
            }
            2 -> if (from !is MemoryActivity) {
                GlassNavHelper.openScreen(from, Intent(from, MemoryActivity::class.java))
            }
            3 -> if (from !is ChatActivity) {
                GlassNavHelper.openScreen(from, Intent(from, ChatActivity::class.java))
            }
        }
    }

    fun openAvatar(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, AvatarActivity::class.java))

    fun openApps(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, AppsActivity::class.java))

    fun openRoutines(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, RoutinesActivity::class.java))

    fun openProfile(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, ProfileActivity::class.java))

    fun openSettings(from: Activity, sectionKey: String? = null) {
        val intent = if (sectionKey.isNullOrBlank()) {
            Intent(from, SettingsActivity::class.java)
        } else {
            Intent(from, SettingsDetailActivity::class.java).putExtra(SettingsDetailActivity.EXTRA_SECTION, sectionKey)
        }
        GlassNavHelper.openScreen(from, intent)
    }

    fun openCallingAgent(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, CallingAgentSettingsActivity::class.java))

    fun openGamingZone(from: Activity) =
        GlassNavHelper.openScreen(from, Intent(from, com.anas.ai.gaming.ludo.GamingZoneActivity::class.java))

    fun openCreativeStudio(from: Activity, initialPrompt: String? = null) {
        val intent = Intent(from, com.anas.ai.creative.ui.CreativeStudioActivity::class.java).apply {
            if (!initialPrompt.isNullOrBlank()) {
                putExtra(com.anas.ai.creative.ui.CreativeStudioActivity.EXTRA_INITIAL_PROMPT, initialPrompt)
            }
        }
        GlassNavHelper.openScreen(from, intent)
    }
}
