package com.anas.ai.access

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Firebase Analytics ও Crashlytics নিয়ন্ত্রক:
 * - শুধুমাত্র ইভেন্টের নাম ও ধরন (`chat_started`, `voice_session`, `automation_enabled`,
 *   `orb_style_changed`, `screen_view`) পাঠায়; কোনো কনটেন্ট বা ব্যক্তিগত তথ্য পাঠায় না।
 * - সেটিংসের "ব্যবহার পরিসংখ্যান শেয়ার" বন্ধ থাকলে Analytics ও Crashlytics উভয়ই বন্ধ থাকে।
 * - Crashlytics-এ শুধুমাত্র UID সেট করা হয়, আর কিছুই নয়।
 */
class AnalyticsTracker(
    context: Context,
    private val cache: AccessStateCache
) {
    private val appContext = context.applicationContext

    private val analytics: FirebaseAnalytics? by lazy {
        runCatching { FirebaseAnalytics.getInstance(appContext) }.getOrNull()
    }
    private val crashlytics: FirebaseCrashlytics? by lazy {
        runCatching { FirebaseCrashlytics.getInstance() }.getOrNull()
    }

    var isCollectionEnabled: Boolean
        get() = cache.analyticsOptIn
        private set(value) {
            cache.analyticsOptIn = value
        }

    fun applyPersistedSetting() {
        applySdkCollectionState(cache.analyticsOptIn)
    }

    fun setAnalyticsEnabled(enabled: Boolean) {
        isCollectionEnabled = enabled
        applySdkCollectionState(enabled)
    }

    private fun applySdkCollectionState(enabled: Boolean) {
        try {
            analytics?.setAnalyticsCollectionEnabled(enabled)
        } catch (t: Throwable) {
            Log.w(TAG, "Analytics toggle warning: ${t.message}")
        }
        try {
            crashlytics?.setCrashlyticsCollectionEnabled(enabled)
        } catch (t: Throwable) {
            Log.w(TAG, "Crashlytics toggle warning: ${t.message}")
        }
    }

    /** Crashlytics-এ ইউজারের UID ছাড়া কোনো ইমেইল/নাম/তথ্য সেট করা হয় না। */
    fun setUserUid(uid: String?) {
        try {
            crashlytics?.setUserId(uid.orEmpty())
        } catch (_: Throwable) {}
    }

    fun logScreenView(screenName: String) {
        if (!isCollectionEnabled) return
        logEvent("screen_view", mapOf("screen_type" to sanitizeType(screenName)))
    }

    fun logChatStarted(modeKey: String) {
        if (!isCollectionEnabled) return
        logEvent("chat_started", mapOf("mode_type" to sanitizeType(modeKey)))
    }

    fun logVoiceSession(actionType: String, modeKey: String) {
        if (!isCollectionEnabled) return
        logEvent(
            "voice_session",
            mapOf(
                "session_type" to sanitizeType(actionType),
                "mode_type" to sanitizeType(modeKey)
            )
        )
    }

    fun logAutomationEnabled(automationType: String) {
        if (!isCollectionEnabled) return
        logEvent("automation_enabled", mapOf("automation_type" to sanitizeType(automationType)))
    }

    fun logOrbStyleChanged(styleKey: String) {
        if (!isCollectionEnabled) return
        logEvent("orb_style_changed", mapOf("orb_style" to sanitizeType(styleKey)))
    }

    private fun logEvent(name: String, params: Map<String, String>) {
        if (!isCollectionEnabled) return
        try {
            val bundle = Bundle()
            for ((k, v) in params) {
                bundle.putString(k, v)
            }
            analytics?.logEvent(name, bundle)
        } catch (_: Throwable) {}
    }

    private fun sanitizeType(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9_]+"), "_").take(36).ifBlank { "unknown" }

    companion object {
        private const val TAG = "AnalyticsTracker"
    }
}
