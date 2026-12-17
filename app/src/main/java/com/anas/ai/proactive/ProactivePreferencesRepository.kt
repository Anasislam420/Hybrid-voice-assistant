package com.anas.ai.proactive

import android.content.Context
import android.content.SharedPreferences

interface ProactivePreferencesProvider {
    var isEnabled: Boolean
    var isPaused: Boolean
    var dailyLimit: Int
    var cooldownMinutes: Int
    var quietHoursStartHour: Int
    var quietHoursEndHour: Int
    var facebookBreakThresholdMinutes: Int
    var deliveryMode: ProactiveDeliveryMode
    var allowAppUsageMonitoring: Boolean
    var allowChatHistoryFollowUp: Boolean
    var allowComicEntertainment: Boolean
    var allowGirlfriendConversation: Boolean
    var lastInteractionTimestamp: Long
    var interactionsTodayCount: Int
    var lastInteractionDate: String
    var lastTriggerReason: String
    fun resetDailyIfNeeded(today: String)
    fun recordInteraction(today: String, reason: String)
    fun clearHistory()
}

class ProactivePreferencesRepository(context: Context) : ProactivePreferencesProvider {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("anas_proactive_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_DAILY_LIMIT = 3
        const val DEFAULT_COOLDOWN_MINUTES = 120
        const val DEFAULT_QUIET_START = 22 // 10 PM
        const val DEFAULT_QUIET_END = 7   // 7 AM
        const val DEFAULT_FB_THRESHOLD = 30 // 30 minutes
    }

    override var isEnabled: Boolean
        get() = prefs.getBoolean("key_proactive_enabled", false)
        set(v) = prefs.edit().putBoolean("key_proactive_enabled", v).apply()

    override var isPaused: Boolean
        get() = prefs.getBoolean("key_proactive_paused", false)
        set(v) = prefs.edit().putBoolean("key_proactive_paused", v).apply()

    override var dailyLimit: Int
        get() = prefs.getInt("key_daily_limit", DEFAULT_DAILY_LIMIT)
        set(v) = prefs.edit().putInt("key_daily_limit", v.coerceIn(1, 10)).apply()

    override var cooldownMinutes: Int
        get() = prefs.getInt("key_cooldown_min", DEFAULT_COOLDOWN_MINUTES)
        set(v) = prefs.edit().putInt("key_cooldown_min", v.coerceAtLeast(15)).apply()

    override var quietHoursStartHour: Int
        get() = prefs.getInt("key_quiet_start", DEFAULT_QUIET_START)
        set(v) = prefs.edit().putInt("key_quiet_start", v.coerceIn(0, 23)).apply()

    override var quietHoursEndHour: Int
        get() = prefs.getInt("key_quiet_end", DEFAULT_QUIET_END)
        set(v) = prefs.edit().putInt("key_quiet_end", v.coerceIn(0, 23)).apply()

    override var facebookBreakThresholdMinutes: Int
        get() = prefs.getInt("key_fb_threshold", DEFAULT_FB_THRESHOLD)
        set(v) = prefs.edit().putInt("key_fb_threshold", v.coerceAtLeast(5)).apply()

    override var deliveryMode: ProactiveDeliveryMode
        get() {
            val name = prefs.getString("key_delivery_mode", ProactiveDeliveryMode.NOTIFICATION_ONLY.name)
            return try {
                ProactiveDeliveryMode.valueOf(name ?: ProactiveDeliveryMode.NOTIFICATION_ONLY.name)
            } catch (e: Exception) {
                ProactiveDeliveryMode.NOTIFICATION_ONLY
            }
        }
        set(v) = prefs.edit().putString("key_delivery_mode", v.name).apply()

    override var allowAppUsageMonitoring: Boolean
        get() = prefs.getBoolean("key_app_monitoring", true)
        set(v) = prefs.edit().putBoolean("key_app_monitoring", v).apply()

    override var allowChatHistoryFollowUp: Boolean
        get() = prefs.getBoolean("key_history_followup", true)
        set(v) = prefs.edit().putBoolean("key_history_followup", v).apply()

    override var allowComicEntertainment: Boolean
        get() = prefs.getBoolean("key_comic_entertainment", true)
        set(v) = prefs.edit().putBoolean("key_comic_entertainment", v).apply()

    override var allowGirlfriendConversation: Boolean
        get() = prefs.getBoolean("key_girlfriend_conversation", false)
        set(v) = prefs.edit().putBoolean("key_girlfriend_conversation", v).apply()

    override var lastInteractionTimestamp: Long
        get() = prefs.getLong("key_last_interaction_time", 0L)
        set(v) = prefs.edit().putLong("key_last_interaction_time", v).apply()

    override var interactionsTodayCount: Int
        get() = prefs.getInt("key_interactions_today", 0)
        set(v) = prefs.edit().putInt("key_interactions_today", v).apply()

    override var lastInteractionDate: String
        get() = prefs.getString("key_last_interaction_date", "") ?: ""
        set(v) = prefs.edit().putString("key_last_interaction_date", v).apply()

    override var lastTriggerReason: String
        get() = prefs.getString("key_last_trigger_reason", "") ?: ""
        set(v) = prefs.edit().putString("key_last_trigger_reason", v).apply()

    override fun resetDailyIfNeeded(today: String) {
        if (lastInteractionDate != today) {
            lastInteractionDate = today
            interactionsTodayCount = 0
        }
    }

    override fun recordInteraction(today: String, reason: String) {
        resetDailyIfNeeded(today)
        interactionsTodayCount++
        lastInteractionTimestamp = System.currentTimeMillis()
        lastTriggerReason = reason
    }

    override fun clearHistory() {
        prefs.edit()
            .putLong("key_last_interaction_time", 0L)
            .putInt("key_interactions_today", 0)
            .putString("key_last_trigger_reason", "")
            .apply()
    }
}
