package com.anas.ai.girlfriend

import android.content.Context
import android.content.SharedPreferences

/**
 * গার্লফ্রেন্ড মোডের প্রোঅ্যাক্টিভ কথোপকথন ও মেমরি সেটিংস।
 * ব্যবহারকারী-নিয়ন্ত্রণযোগ্য: সবকিছু ডিফল্টভাবে বন্ধ বা নরমাল রাখা হয়।
 */
data class GirlfriendPreferences(
    /** প্রোঅ্যাক্টিভ কথোপকথন চালু আছে কি না (ইন-অ্যাপ সেটিংস থেকে পরিবর্তনযোগ্য) */
    val proactiveConversationEnabled: Boolean = false,

    /** কথাবার্তা শুরু করার প্রেরণার মাত্রা: LOW = খুব কম, MEDIUM = মাঝারি, HIGH = বেশি */
    val initiativeLevel: InitiativeLevel = InitiativeLevel.MEDIUM,

    /** নীরব সীরার আচরণ: STAY_SILENT = সম্পূর্ণ নীরব, GENTLE_FOLLOWUP = হালকা ফলো-আপ */
    val quietTimeBehavior: QuietTimeBehavior = QuietTimeBehavior.STAY_SILENT,

    /** সর্বোচ্চ অযাচিত ফলো-আপের ফ্রিকোয়েন্সি (প্রতি ঘণ্টায়) */
    val maxUnsolicitedFollowUpPerHour: Int = 3,

    /** মেমরি ব্যবহার চালু আছে কি না */
    val memoryEnabled: Boolean = true,

    /** আবেগগত বুদ্ধিমত্তারης শ silêncioهربান (কম reactivity) */
    val emotionSensitivity: EmotionSensitivity = EmotionSensitivity.MEDIUM
) {
    /** গার্লফ্রেন্ড প্রোঅ্যাক্টিভ কথোপকথন সম্পূর্ণ বন্ধ কি না */
    fun isProactiveDisabled(): Boolean = !proactiveConversationEnabled || initiativeLevel == InitiativeLevel.LOW

    /** সর্বোচ্চ ফলো-আপ সীমা পৌঁছেছে কি না (অ regulate করতে বলা হবে) */
    fun canSendUnsolicited(now: Long, lastFollowUp: Long): Boolean {
        val hourMs = 60L * 60 * 1000
        return (now - lastFollowUp) >= (hourMs / maxUnsolicitedFollowUpPerHour.coerceAtLeast(1))
    }
}

enum class InitiativeLevel { LOW, MEDIUM, HIGH }

enum class QuietTimeBehavior { STAY_SILENT, GENTLE_FOLLOWUP }

enum class EmotionSensitivity { LOW, MEDIUM, HIGH }

/**
 * গার্লফ্রেন্ড প্রোঅ্যাক্টিভ সেটিংসের শেয়ার্ড প্রিফারেন্স বেসড ইমপ্লিমেন্টেশন।
 * context নাল হলে ইন-মেমোরি মোডে কাজ করে (টেস্টিং ও স্ট্যান্ডঅ্যালোন ব্যবহারের জন্য)।
 */
class GirlfriendPreferencesRepository(private val context: Context? = null) {
    private val prefs: SharedPreferences? =
        context?.getSharedPreferences("anas_girlfriend_prefs", Context.MODE_PRIVATE)

    private var memProactiveEnabled: Boolean = false
    private var memInitiativeLevel: InitiativeLevel = InitiativeLevel.MEDIUM
    private var memQuietTimeBehavior: QuietTimeBehavior = QuietTimeBehavior.STAY_SILENT
    private var memMaxFollowUp: Int = DEFAULT_MAX_FOLLOWUP
    private var memMemoryEnabled: Boolean = true
    private var memEmotionSensitivity: EmotionSensitivity = EmotionSensitivity.MEDIUM

    companion object {
        const val DEFAULT_INITIATIVE = "MEDIUM"
        const val DEFAULT_QUIET_BEHAVIOR = "STAY_SILENT"
        const val DEFAULT_MAX_FOLLOWUP = 3
    }

    var proactiveConversationEnabled: Boolean
        get() = prefs?.getBoolean("key_gf_proactive_enabled", false) ?: memProactiveEnabled
        set(v) {
            memProactiveEnabled = v
            prefs?.edit()?.putBoolean("key_gf_proactive_enabled", v)?.apply()
        }

    var initiativeLevel: InitiativeLevel
        get() {
            val name = prefs?.getString("key_gf_initiative_level", DEFAULT_INITIATIVE)
            return if (prefs != null) {
                try {
                    InitiativeLevel.valueOf(name ?: DEFAULT_INITIATIVE)
                } catch (_: Exception) {
                    InitiativeLevel.MEDIUM
                }
            } else {
                memInitiativeLevel
            }
        }
        set(v) {
            memInitiativeLevel = v
            prefs?.edit()?.putString("key_gf_initiative_level", v.name)?.apply()
        }

    var quietTimeBehavior: QuietTimeBehavior
        get() {
            val name = prefs?.getString("key_gf_quiet_behavior", DEFAULT_QUIET_BEHAVIOR)
            return if (prefs != null) {
                try {
                    QuietTimeBehavior.valueOf(name ?: DEFAULT_QUIET_BEHAVIOR)
                } catch (_: Exception) {
                    QuietTimeBehavior.STAY_SILENT
                }
            } else {
                memQuietTimeBehavior
            }
        }
        set(v) {
            memQuietTimeBehavior = v
            prefs?.edit()?.putString("key_gf_quiet_behavior", v.name)?.apply()
        }

    var maxUnsolicitedFollowUpPerHour: Int
        get() = prefs?.getInt("key_gf_max_followup_hour", DEFAULT_MAX_FOLLOWUP) ?: memMaxFollowUp
        set(v) {
            val clamped = v.coerceIn(1, 10)
            memMaxFollowUp = clamped
            prefs?.edit()?.putInt("key_gf_max_followup_hour", clamped)?.apply()
        }

    var memoryEnabled: Boolean
        get() = prefs?.getBoolean("key_gf_memory_enabled", true) ?: memMemoryEnabled
        set(v) {
            memMemoryEnabled = v
            prefs?.edit()?.putBoolean("key_gf_memory_enabled", v)?.apply()
        }

    var emotionSensitivity: EmotionSensitivity
        get() {
            val name = prefs?.getString("key_gf_emotion_sensitivity", "MEDIUM")
            return if (prefs != null) {
                try {
                    EmotionSensitivity.valueOf(name ?: "MEDIUM")
                } catch (_: Exception) {
                    EmotionSensitivity.MEDIUM
                }
            } else {
                memEmotionSensitivity
            }
        }
        set(v) {
            memEmotionSensitivity = v
            prefs?.edit()?.putString("key_gf_emotion_sensitivity", v.name)?.apply()
        }

    fun toDataClass(): GirlfriendPreferences =
        GirlfriendPreferences(
            proactiveConversationEnabled = proactiveConversationEnabled,
            initiativeLevel = initiativeLevel,
            quietTimeBehavior = quietTimeBehavior,
            maxUnsolicitedFollowUpPerHour = maxUnsolicitedFollowUpPerHour,
            memoryEnabled = memoryEnabled,
            emotionSensitivity = emotionSensitivity
        )

    fun fromDataClass(prefs: GirlfriendPreferences) {
        this.proactiveConversationEnabled = prefs.proactiveConversationEnabled
        this.initiativeLevel = prefs.initiativeLevel
        this.quietTimeBehavior = prefs.quietTimeBehavior
        this.maxUnsolicitedFollowUpPerHour = prefs.maxUnsolicitedFollowUpPerHour
        this.memoryEnabled = prefs.memoryEnabled
        this.emotionSensitivity = prefs.emotionSensitivity
    }
}