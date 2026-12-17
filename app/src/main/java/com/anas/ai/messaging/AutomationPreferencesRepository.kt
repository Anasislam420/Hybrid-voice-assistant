package com.anas.ai.messaging

import android.content.Context
import android.content.SharedPreferences

interface AutomationPreferencesProvider {
    var isAutomationEnabled: Boolean
    var automationMode: AutomationMode
    var delayedIntroEnabled: Boolean
    var delayedIntroSeconds: Int
    var introductoryMessage: String
    var whatsappEnabled: Boolean
    var messengerEnabled: Boolean
    var facebookEnabled: Boolean
    var gmailEnabled: Boolean
    var cooldownMinutes: Int
    var sessionPeriodHours: Int
    var aiReplySuggestionsEnabled: Boolean
    var a11yFallbackEnabled: Boolean
    var rootFallbackEnabled: Boolean
    var continuousMultiLayerDetectionEnabled: Boolean
        get() = false
        set(_) {}
    fun isAppEnabled(packageName: String): Boolean
}

class AutomationPreferencesRepository(context: Context) : AutomationPreferencesProvider {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("anas_automation_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_INTRO_MESSAGE =
            "আসসালামু আলাইকুম! আমি ANAS-এর AI অ্যাসিস্ট্যান্ট। তিনি এই মুহূর্তে একটু ব্যস্ত আছেন। আপনি চাইলে আমাকে আপনার কথা জানাতে পারেন। আমি আপনার বার্তাটি তাঁর কাছে পৌঁছে দেব এবং তাঁকে বিষয়টি সংক্ষেপে জানিয়ে দেব।"
        const val DEFAULT_DELAY_SECONDS = 120 // 2 minutes (120 seconds)
        const val DEFAULT_COOLDOWN_MINUTES = 15
        const val DEFAULT_SESSION_HOURS = 4
    }

    override var isAutomationEnabled: Boolean
        get() = prefs.getBoolean("key_auto_enabled", false)
        set(value) = prefs.edit().putBoolean("key_auto_enabled", value).apply()

    override var automationMode: AutomationMode
        get() {
            val name = prefs.getString("key_auto_mode", AutomationMode.SUGGESTION_ONLY.name)
            return try {
                AutomationMode.valueOf(name ?: AutomationMode.SUGGESTION_ONLY.name)
            } catch (e: Exception) {
                AutomationMode.SUGGESTION_ONLY
            }
        }
        set(value) = prefs.edit().putString("key_auto_mode", value.name).apply()

    override var delayedIntroEnabled: Boolean
        get() = prefs.getBoolean("key_delayed_intro_enabled", true)
        set(value) = prefs.edit().putBoolean("key_delayed_intro_enabled", value).apply()

    override var delayedIntroSeconds: Int
        get() = prefs.getInt("key_delayed_intro_seconds", DEFAULT_DELAY_SECONDS)
        set(value) = prefs.edit().putInt("key_delayed_intro_seconds", value.coerceAtLeast(10)).apply()

    override var introductoryMessage: String
        get() = prefs.getString("key_intro_message", DEFAULT_INTRO_MESSAGE) ?: DEFAULT_INTRO_MESSAGE
        set(value) = prefs.edit().putString("key_intro_message", value.trim().ifEmpty { DEFAULT_INTRO_MESSAGE }).apply()

    override var whatsappEnabled: Boolean
        get() = prefs.getBoolean("key_app_whatsapp", true)
        set(value) = prefs.edit().putBoolean("key_app_whatsapp", value).apply()

    override var messengerEnabled: Boolean
        get() = prefs.getBoolean("key_app_messenger", true)
        set(value) = prefs.edit().putBoolean("key_app_messenger", value).apply()

    override var facebookEnabled: Boolean
        get() = prefs.getBoolean("key_app_facebook", true)
        set(value) = prefs.edit().putBoolean("key_app_facebook", value).apply()

    override var gmailEnabled: Boolean
        get() = prefs.getBoolean("key_app_gmail", true)
        set(value) = prefs.edit().putBoolean("key_app_gmail", value).apply()

    override var cooldownMinutes: Int
        get() = prefs.getInt("key_cooldown_minutes", DEFAULT_COOLDOWN_MINUTES)
        set(value) = prefs.edit().putInt("key_cooldown_minutes", value.coerceAtLeast(1)).apply()

    override var sessionPeriodHours: Int
        get() = prefs.getInt("key_session_hours", DEFAULT_SESSION_HOURS)
        set(value) = prefs.edit().putInt("key_session_hours", value.coerceAtLeast(1)).apply()

    override var aiReplySuggestionsEnabled: Boolean
        get() = prefs.getBoolean("key_ai_reply_suggestions", true)
        set(value) = prefs.edit().putBoolean("key_ai_reply_suggestions", value).apply()

    override var a11yFallbackEnabled: Boolean
        get() = prefs.getBoolean("key_a11y_fallback", false)
        set(value) = prefs.edit().putBoolean("key_a11y_fallback", value).apply()

    override var rootFallbackEnabled: Boolean
        get() = prefs.getBoolean("key_root_fallback", true)
        set(value) = prefs.edit().putBoolean("key_root_fallback", value).apply()

    override var continuousMultiLayerDetectionEnabled: Boolean
        get() = prefs.getBoolean("key_continuous_multilayer_detection", false)
        set(value) = prefs.edit().putBoolean("key_continuous_multilayer_detection", value).apply()

    override fun isAppEnabled(packageName: String): Boolean {
        return when (packageName) {
            "com.whatsapp", "com.whatsapp.w4b" -> whatsappEnabled
            "com.facebook.orca" -> messengerEnabled
            "com.facebook.katana", "com.facebook.lite" -> facebookEnabled
            "com.google.android.gm" -> gmailEnabled
            else -> false
        }
    }
}
