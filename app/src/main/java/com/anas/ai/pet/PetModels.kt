package com.anas.ai.pet

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ANAS AI হোলোগ্রাফিক পেটের অ্যানিমেশন স্টেটসমূহ।
 * প্রতিটি স্টেটের জন্য একই রোবোটিক ম্যাস্কট ডিজাইন বজায় রেখে আলাদা এক্সপ্রেশন ও মুভমেন্ট ব্যবহৃত হয়।
 */
enum class PetAnimState(val labelBn: String, val assetKey: String) {
    IDLE("বিশ্রামে", "pet_idle"),
    LISTENING("শুনছে", "pet_listening"),
    THINKING("ভাবছে", "pet_thinking"),
    SPEAKING("বলছে", "pet_speaking"),
    HAPPY("খুশি", "pet_happy"),
    FUNNY("দুষ্টু", "pet_funny"),
    SAD("মন খারাপ", "pet_sad"),
    ANGRY("রাগী", "pet_angry"),
    SLEEPY("ঘুমন্ত", "pet_sleepy"),
    DANCING("ড্যান্স", "pet_dancing")
}

/**
 * ইউজার কনফিগারযোগ্য মুড মোড (রেফারেন্স কার্ডের সাথে সামঞ্জস্যপূর্ণ)।
 */
enum class PetMoodMode(val key: String, val labelBn: String, val subtitleBn: String, val animState: PetAnimState) {
    AUTO("auto", "অটো মুড", "কথা ও অবস্থা অনুযায়ী", PetAnimState.IDLE),
    HAPPY("happy", "খুশি মোড", "হাসিখুশি ও আদুরে", PetAnimState.HAPPY),
    FUNNY("funny", "দুষ্টু মোড", "মজার ও পিক্সেল গ্লাস", PetAnimState.FUNNY),
    THINKING("thinking", "ভাবুক মোড", "চিন্তাশীল ও সিরিয়াস", PetAnimState.THINKING),
    SLEEPY("sleepy", "ঘুম মোড", "শান্ত ও তন্দ্রাচ্ছন্ন", PetAnimState.SLEEPY);

    companion object {
        fun fromKey(key: String?): PetMoodMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO
    }
}

enum class PetSize(val key: String, val dp: Int, val labelBn: String) {
    SMALL("small", 74, "ছোট"),
    MEDIUM("medium", 92, "মাঝারি"),
    LARGE("large", 112, "বড়");

    companion object {
        fun fromKey(key: String?): PetSize =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MEDIUM
    }
}

enum class PetPersonalityStyle(val key: String, val labelBn: String) {
    PLAYFUL("playful", "দুষ্টু ও প্রাণবন্ত"),
    CUTE("cute", "মিষ্টি ও আদুরে"),
    CALM("calm", "শান্ত ও স্মার্ট");

    companion object {
        fun fromKey(key: String?): PetPersonalityStyle =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: PLAYFUL
    }
}

data class PetSettings(
    val enabled: Boolean = true,
    val showWhenOffline: Boolean = false,
    val autoEdgeSnap: Boolean = true,
    val voiceSyncEnabled: Boolean = true,
    val contextMoodEnabled: Boolean = true,
    val showParticles: Boolean = true,
    val reducedMotion: Boolean = false,
    val petSize: PetSize = PetSize.MEDIUM,
    val moodMode: PetMoodMode = PetMoodMode.AUTO,
    val personalityStyle: PetPersonalityStyle = PetPersonalityStyle.PLAYFUL,
    val affectionScore: Int = 0,
    val savedX: Int = -1,
    val savedY: Int = -1,
    val isMinimized: Boolean = false
)

/**
 * পেটের সেটিংস, পজিশন ও অ্যাফেকশন স্কোর নিরাপদভাবে সংরক্ষণ করে।
 * বিদ্যমান SecureKeyStore বা ভয়েস সেটিংসে কোনো পরিবর্তন করে না।
 */
class PetPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<PetSettings> = _settings.asStateFlow()

    val current: PetSettings get() = _settings.value

    private fun load(): PetSettings = PetSettings(
        enabled = prefs.getBoolean(KEY_ENABLED, true),
        showWhenOffline = prefs.getBoolean(KEY_SHOW_OFFLINE, false),
        autoEdgeSnap = prefs.getBoolean(KEY_AUTO_EDGE_SNAP, true),
        voiceSyncEnabled = prefs.getBoolean(KEY_VOICE_SYNC, true),
        contextMoodEnabled = prefs.getBoolean(KEY_CONTEXT_MOOD, true),
        showParticles = prefs.getBoolean(KEY_SHOW_PARTICLES, true),
        reducedMotion = prefs.getBoolean(KEY_REDUCED_MOTION, false),
        petSize = PetSize.fromKey(prefs.getString(KEY_SIZE, PetSize.MEDIUM.key)),
        moodMode = PetMoodMode.fromKey(prefs.getString(KEY_MOOD_MODE, PetMoodMode.AUTO.key)),
        personalityStyle = PetPersonalityStyle.fromKey(prefs.getString(KEY_PERSONALITY, PetPersonalityStyle.PLAYFUL.key)),
        affectionScore = prefs.getInt(KEY_AFFECTION, 0).coerceAtLeast(0),
        savedX = prefs.getInt(KEY_POS_X, -1),
        savedY = prefs.getInt(KEY_POS_Y, -1),
        isMinimized = prefs.getBoolean(KEY_MINIMIZED, false)
    )

    fun update(transform: (PetSettings) -> PetSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putBoolean(KEY_ENABLED, next.enabled)
            .putBoolean(KEY_SHOW_OFFLINE, next.showWhenOffline)
            .putBoolean(KEY_AUTO_EDGE_SNAP, next.autoEdgeSnap)
            .putBoolean(KEY_VOICE_SYNC, next.voiceSyncEnabled)
            .putBoolean(KEY_CONTEXT_MOOD, next.contextMoodEnabled)
            .putBoolean(KEY_SHOW_PARTICLES, next.showParticles)
            .putBoolean(KEY_REDUCED_MOTION, next.reducedMotion)
            .putString(KEY_SIZE, next.petSize.key)
            .putString(KEY_MOOD_MODE, next.moodMode.key)
            .putString(KEY_PERSONALITY, next.personalityStyle.key)
            .putInt(KEY_AFFECTION, next.affectionScore)
            .putInt(KEY_POS_X, next.savedX)
            .putInt(KEY_POS_Y, next.savedY)
            .putBoolean(KEY_MINIMIZED, next.isMinimized)
            .apply()
    }

    fun resetPosition() {
        update { it.copy(savedX = -1, savedY = -1) }
    }

    fun addAffection(delta: Int = 1): Int {
        var result = 0
        update {
            result = (it.affectionScore + delta).coerceAtLeast(0)
            it.copy(affectionScore = result)
        }
        return result
    }

    companion object {
        private const val PREFS_NAME = "anas_pet_prefs"
        private const val KEY_ENABLED = "pet_enabled"
        private const val KEY_SHOW_OFFLINE = "pet_show_offline"
        private const val KEY_AUTO_EDGE_SNAP = "pet_auto_edge_snap"
        private const val KEY_VOICE_SYNC = "pet_voice_sync"
        private const val KEY_CONTEXT_MOOD = "pet_context_mood"
        private const val KEY_SHOW_PARTICLES = "pet_show_particles"
        private const val KEY_REDUCED_MOTION = "pet_reduced_motion"
        private const val KEY_SIZE = "pet_size"
        private const val KEY_MOOD_MODE = "pet_mood_mode"
        private const val KEY_PERSONALITY = "pet_personality"
        private const val KEY_AFFECTION = "pet_affection"
        private const val KEY_POS_X = "pet_pos_x"
        private const val KEY_POS_Y = "pet_pos_y"
        private const val KEY_MINIMIZED = "pet_minimized"

        @Volatile
        private var instance: PetPreferences? = null

        fun getInstance(context: Context): PetPreferences =
            instance ?: synchronized(this) {
                instance ?: PetPreferences(context.applicationContext).also { instance = it }
            }
    }
}
