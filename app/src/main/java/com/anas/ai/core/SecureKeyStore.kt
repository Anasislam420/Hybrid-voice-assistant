package com.anas.ai.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.anas.ai.audio.MicNoiseGateLevel

enum class AppUiMode { CLASSIC, AVATAR }

/** Interface for key and model storage to enable testability and decoupling. */
interface KeyStoreProvider {
    val isSecureAvailable: Boolean
    var apiKey: String?
    var model: String
}

/** API Key Android Keystore-সমর্থিত EncryptedSharedPreferences-এ থাকে। প্লেইন টেক্সটে কখনো নয়। */
class SecureKeyStore(context: Context) : KeyStoreProvider {

    private val secure: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context, "anas_secure", masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (_: Throwable) {
        null
    }

    private val prefs: SharedPreferences = context.getSharedPreferences("anas_prefs", Context.MODE_PRIVATE)

    override val isSecureAvailable: Boolean get() = secure != null

    override var apiKey: String?
        get() = try {
            secure?.getString(KEY_API, null)?.takeIf { it.isNotBlank() }
                ?: prefs.getString(KEY_API_FALLBACK, null)?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            try { secure?.edit()?.remove(KEY_API)?.apply() } catch (_: Throwable) {}
            prefs.getString(KEY_API_FALLBACK, null)?.takeIf { it.isNotBlank() }
        }
        set(value) {
            val s = secure
            if (s != null) {
                try {
                    if (value.isNullOrBlank()) s.edit().remove(KEY_API).apply()
                    else s.edit().putString(KEY_API, value.trim()).apply()
                    prefs.edit().remove(KEY_API_FALLBACK).apply()
                } catch (_: Throwable) {
                    if (value.isNullOrBlank()) prefs.edit().remove(KEY_API_FALLBACK).apply()
                    else prefs.edit().putString(KEY_API_FALLBACK, value.trim()).apply()
                }
            } else {
                if (value.isNullOrBlank()) prefs.edit().remove(KEY_API_FALLBACK).apply()
                else prefs.edit().putString(KEY_API_FALLBACK, value.trim()).apply()
            }
        }

    override var model: String
        get() {
            val saved = prefs.getString(KEY_MODEL, DEFAULT_MODEL)?.trim().orEmpty()
            // ব্যবহারকারী নিজে কোনো মডেল সেভ করলে (যেমন 2.5, 3.1 বা 3.8) তা জোর করে পাল্টে দেওয়া হবে না।
            return saved.ifBlank { DEFAULT_MODEL }
        }
        set(value) {
            val cleaned = value.trim().removePrefix("models/").ifBlank { DEFAULT_MODEL }
            prefs.edit().putString(KEY_MODEL, cleaned).apply()
        }

    var girlfriendVoice: String
        get() = prefs.getString(KEY_GIRLFRIEND_VOICE, DEFAULT_GIRLFRIEND_VOICE)
            ?.trim()?.ifBlank { DEFAULT_GIRLFRIEND_VOICE } ?: DEFAULT_GIRLFRIEND_VOICE
        set(value) = prefs.edit()
            .putString(KEY_GIRLFRIEND_VOICE, value.trim().ifBlank { DEFAULT_GIRLFRIEND_VOICE })
            .apply()

    var personality: Personality
        get() {
            val saved = prefs.getString(KEY_PERSONALITY, null)
            return if (saved.isNullOrBlank()) Personality.GIRLFRIEND else Personality.fromKey(saved)
        }
        set(value) = prefs.edit().putString(KEY_PERSONALITY, value.key).apply()

    var rootEnabled: Boolean
        get() = prefs.getBoolean(KEY_ROOT, true)
        set(value) = prefs.edit().putBoolean(KEY_ROOT, value).apply()

    var autoApproveRoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ROOT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ROOT, value).apply()

    var uiMode: AppUiMode
        get() = try {
            val s = prefs.getString(KEY_UI_MODE, AppUiMode.CLASSIC.name)
            AppUiMode.valueOf(s ?: AppUiMode.CLASSIC.name)
        } catch (_: Throwable) {
            AppUiMode.CLASSIC
        }
        set(value) = prefs.edit().putString(KEY_UI_MODE, value.name).apply()

    // ---- Advanced Girlfriend Mode Settings ----
    var girlfriendProactiveEnabled: Boolean
        get() = prefs.getBoolean(KEY_GIRLFRIEND_PROACTIVE, false)
        set(v) = prefs.edit().putBoolean(KEY_GIRLFRIEND_PROACTIVE, v).apply()

    var girlfriendInitiativeLevel: String
        get() = prefs.getString(KEY_GIRLFRIEND_INITIATIVE, "MEDIUM") ?: "MEDIUM"
        set(v) = prefs.edit().putString(KEY_GIRLFRIEND_INITIATIVE, v).apply()

    var girlfriendMemoryEnabled: Boolean
        get() = prefs.getBoolean(KEY_GIRLFRIEND_MEMORY, true)
        set(v) = prefs.edit().putBoolean(KEY_GIRLFRIEND_MEMORY, v).apply()

    var girlfriendQuietTimeBehavior: String
        get() = prefs.getString(KEY_GIRLFRIEND_QUIET, "SILENT") ?: "SILENT"
        set(v) = prefs.edit().putString(KEY_GIRLFRIEND_QUIET, v).apply()

    // ---- Wake-Word Settings (default OFF) ----
    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, false)
        set(v) = prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, v).apply()

    var wakeWordThreshold: Float
        get() = prefs.getFloat(KEY_WAKE_WORD_THRESHOLD, 0.35f)
        set(v) = prefs.edit().putFloat(KEY_WAKE_WORD_THRESHOLD, v.coerceIn(0.1f, 0.95f)).apply()

    var wakeWordGateThreshold: Float
        get() = prefs.getFloat(KEY_WAKE_WORD_GATE_THRESHOLD, 0.0025f)
        set(v) = prefs.edit().putFloat(KEY_WAKE_WORD_GATE_THRESHOLD, v.coerceIn(0.0005f, 0.1f)).apply()

    // ---- মাইক নয়েজ ফিল্টার সেন্সিটিভিটি (ডিফল্ট LOW: নিরবচ্ছিন্ন ১৬ kHz লাইভ স্ট্রিমিং) ----
    var micNoiseGateLevel: MicNoiseGateLevel
        get() = MicNoiseGateLevel.fromKey(prefs.getString(KEY_MIC_NOISE_GATE_LEVEL, MicNoiseGateLevel.LOW.key))
        set(v) = prefs.edit().putString(KEY_MIC_NOISE_GATE_LEVEL, v.key).apply()

    // ---- রিয়েল-টাইম Google Search Grounding (Gemini Live) ----
    var enableGoogleSearchGrounding: Boolean
        get() = prefs.getBoolean(KEY_GOOGLE_SEARCH_GROUNDING, true)
        set(v) = prefs.edit().putBoolean(KEY_GOOGLE_SEARCH_GROUNDING, v).apply()

    // ---- হোম স্ক্রিন অর্ব স্টাইল (ফ্রেশ ইনস্টলে ডিফল্ট: ক্লিন নীল-বেগুনি ওয়েভ অর্ব / Lottie) ----
    var orbStyle: String
        get() = prefs.getString(KEY_ORB_STYLE, ORB_STYLE_LOTTIE) ?: ORB_STYLE_LOTTIE
        set(v) = prefs.edit().putString(KEY_ORB_STYLE, v).apply()

    companion object {
        const val ORB_STYLE_CHARACTER = "character"
        const val ORB_STYLE_EARTH = "earth"
        const val ORB_STYLE_LOTTIE = "lottie"

        private const val KEY_ORB_STYLE = "home_orb_style"
        private const val KEY_API = "gemini_api_key"
        private const val KEY_API_FALLBACK = "gemini_api_key_fb"
        private const val KEY_MODEL = "model"
        private const val KEY_PERSONALITY = "personality"
        private const val KEY_ROOT = "root_enabled"
        private const val KEY_AUTO_ROOT = "auto_approve_root"
        private const val KEY_UI_MODE = "ui_mode"
        private const val KEY_GIRLFRIEND_PROACTIVE = "girlfriend_proactive"
        private const val KEY_GIRLFRIEND_INITIATIVE = "girlfriend_initiative_level"
        private const val KEY_GIRLFRIEND_MEMORY = "girlfriend_memory_enabled"
        private const val KEY_GIRLFRIEND_QUIET = "girlfriend_quiet_behavior"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_WAKE_WORD_THRESHOLD = "wake_word_threshold"
        private const val KEY_WAKE_WORD_GATE_THRESHOLD = "wake_word_gate_threshold"
        private const val KEY_MIC_NOISE_GATE_LEVEL = "mic_noise_gate_level"
        private const val KEY_GOOGLE_SEARCH_GROUNDING = "enable_google_search_grounding"
        private const val KEY_GIRLFRIEND_VOICE = "girlfriend_voice_name"
        const val DEFAULT_GIRLFRIEND_VOICE = "Sulafat"
        val GIRLFRIEND_VOICE_OPTIONS = listOf(
            "Sulafat" to "উষ্ণ ও রোমান্টিক (Warm)",
            "Achernar" to "কোমল ও নরম (Soft)",
            "Despina" to "মসৃণ ও মিষ্টি (Smooth)",
            "Vindemiatrix" to "শান্ত ও স্নেহময়ী (Gentle)",
            "Callirrhoe" to "সহজ ও প্রাণবন্ত (Easy-going)",
            "Aoede" to "হালকা ও চটপটে (Breezy)"
        )

        /** সেটিংসে বদলানো যায়; ব্যবহারের আগে "যাচাই ও সংরক্ষণ" চালিয়ে তালিকায় আছে কি না দেখে নিন। */
        const val DEFAULT_MODEL = "gemini-3.1-flash-live-preview"
        private const val LEGACY_DEFAULT_MODEL = "gemini-2.5-flash-native-audio-preview-12-2025"

        /** UI বা লগে সম্পূর্ণ কী দেখানো হয় না। */
        fun mask(key: String?): String =
            if (key.isNullOrBlank()) "" else "••••••••" + key.takeLast(4)
    }
}
