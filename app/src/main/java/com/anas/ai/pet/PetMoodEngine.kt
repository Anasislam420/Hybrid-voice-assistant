package com.anas.ai.pet

import com.anas.ai.core.AssistantState
import com.anas.ai.girlfriend.EmotionDetector
import java.text.Normalizer
import java.util.Calendar
import java.util.concurrent.ThreadLocalRandom

/**
 * কনটেক্সট-অ্যাওয়্যার ও ভয়েস-সিঙ্কড পেট মুড ইঞ্জিন।
 * গুরুত্বপূর্ণ অ্যাসিস্ট্যান্ট অপারেশন (শোনা, ভাবা, বলা, কনফার্মেশন) চলাকালীন কখনোই এলোমেলো আবেগ চাপিয়ে দেয় না।
 */
object PetMoodEngine {

    private val SLEEP_KEYWORDS = listOf(
        "শুভ রাত্রি", "গুড নাইট", "ঘুমাবো", "ঘুমাই", "ঘুম পাচ্ছে", "ঘুম", "good night", "goodnight", "sleepy", "sleep"
    )
    private val JOKE_KEYWORDS = listOf(
        "জোক", "কৌতুক", "মজা", "হাসাও", "হাসির", "ধাঁধা", "দুষ্টু", "joke", "funny", "riddle", "laugh", "meme"
    )
    private val COMPLEX_KEYWORDS = listOf(
        "কেন", "কীভাবে", "কিভাবে", "ব্যাখ্যা", "কোড", "প্রোগ্রাম", "সমাধান", "হিসাব", "পার্থক্য",
        "explain", "how", "why", "solve", "code", "algorithm", "debug", "calculate"
    )
    private val HAPPY_KEYWORDS = listOf(
        "ধন্যবাদ", "শাবাশ", "দারুণ", "চমৎকার", "ভালো", "খুশি", "ভালোবাসি", "হ্যালো", "হাই",
        "thanks", "thank you", "awesome", "great", "good", "happy", "love", "hello", "hi", "cute"
    )
    private val SAD_KEYWORDS = listOf(
        "মন খারাপ", "দুঃখ", "কষ্ট", "একা", "খারাপ লাগছে", "কান্না", "sad", "hurt", "lonely", "upset"
    )
    private val ANGRY_KEYWORDS = listOf(
        "রাগ", "বিরক্ত", "ঝগড়া", "বাজে", "angry", "mad", "annoyed", "frustrated"
    )

    private val PLAYFUL_GREETINGS = listOf(
        "হ্যালো! আমি তোমার ANAS AI পেট! ✨",
        "কী করছো? আমার সঙ্গে একটু কথা বলবে?",
        "আজ তোমার মন কেমন? 😊",
        "চলো একটু মজা করি!",
        "আমি কিন্তু তোমার সঙ্গেই আছি! 💙"
    )

    private val CUTE_GREETINGS = listOf(
        "তুমি আসায় আমার খুব ভালো লাগছে! 💖",
        "আমি এখানেই আছি, আমাকে ডাকলে সাথে সাথে শুনব!",
        "একটু আদর করবে না? আমি খুশি হব! 🥰",
        "আজকের দিনটা তোমার দারুণ কাটুক!"
    )

    private val CALM_GREETINGS = listOf(
        "হ্যালো, আমি প্রস্তুত আছি। কীভাবে সাহায্য করতে পারি?",
        "সব সিস্টেম সচল। কিছু জিজ্ঞেস করতে চাও?",
        "মন শান্ত রাখো, আমি তোমার পাশে আছি।",
        "চলো আজকের কাজগুলো সহজ করে ফেলি।"
    )

    private val AFFECTION_REACTIONS = listOf(
        "হিহি! আমার তো দারুণ লাগলো! 💖",
        "ইয়ে! আমি সবচেয়ে খুশি পেট এখন! ✨",
        "আরেহ, এত আদর করলে আমি গলে যাবো তো!",
        "তোমাকেও অনেক ভালোবাসা! আমি সবসময় তোমার পাশে আছি! 🥰",
        "ডবল চার্জ হয়ে গেলাম! আনন্দে ভাসছি!"
    )

    private val DANCE_REACTIONS = listOf(
        "ইয়েস! চলো একসাথে নাচি! 🎵",
        "বিট ছাড়ো! আজ শুধু ড্যান্স হবে! ✨",
        "হাত তোলো, মুড অন! লেটস ড্যান্স! 💃"
    )

    private val DOUBLE_TAP_REACTIONS = listOf(
        "কি ব্যাপার! দুবার ট্যাপ করলে? চলো খেলি! 😄" to PetAnimState.FUNNY,
        "ওয়াও! হাই-ফাইভ! ✨" to PetAnimState.HAPPY,
        "ড্যান্স টাইম শুরু! 🎵" to PetAnimState.DANCING
    )

    /**
     * বর্তমান ভয়েস স্টেট, ইউজার মুড মোড, অস্থায়ী রিঅ্যাকশন ও সর্বশেষ ইউজার টেক্সট থেকে
     * পেটের নির্ভুল অ্যানিমেশন স্টেট নির্ণয় করে।
     */
    fun resolveAnimState(
        assistantState: AssistantState,
        settings: PetSettings,
        temporaryReaction: PetAnimState?,
        lastUserText: String?,
        isIdleTimedOut: Boolean,
        hasConfirmationActive: Boolean
    ): PetAnimState {
        // গুরুত্বপূর্ণ অপারেশন বা কনফার্মেশনের সময় এলোমেলো মুড কখনো দেখানো হয় না
        if (hasConfirmationActive) {
            return PetAnimState.THINKING
        }

        if (settings.voiceSyncEnabled) {
            when (assistantState) {
                AssistantState.LISTENING -> return PetAnimState.LISTENING
                AssistantState.CONNECTING -> return PetAnimState.THINKING
                AssistantState.THINKING -> return PetAnimState.THINKING
                AssistantState.SPEAKING -> return PetAnimState.SPEAKING
                AssistantState.OFFLINE -> Unit
            }
        }

        if (temporaryReaction != null) {
            return temporaryReaction
        }

        if (settings.moodMode != PetMoodMode.AUTO) {
            return settings.moodMode.animState
        }

        if (isIdleTimedOut) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return if (hour >= 23 || hour < 5) PetAnimState.SLEEPY else PetAnimState.IDLE
        }

        if (settings.contextMoodEnabled && !lastUserText.isNullOrBlank()) {
            val detected = detectContextMood(lastUserText)
            if (detected != null) return detected
        }

        return PetAnimState.IDLE
    }

    /**
     * কথোপকথনের প্রসঙ্গ দেখে স্বাভাবিক মুড শনাক্ত করে (কোনো র্যান্ডম মুড নয়)।
     */
    fun detectContextMood(text: String): PetAnimState? {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
            .lowercase()
            .trim()
        if (norm.isEmpty()) return null

        return when {
            SLEEP_KEYWORDS.any { norm.contains(it) } -> PetAnimState.SLEEPY
            JOKE_KEYWORDS.any { norm.contains(it) } -> PetAnimState.FUNNY
            COMPLEX_KEYWORDS.any { norm.contains(it) } || norm.length >= 65 && norm.contains("?") -> PetAnimState.THINKING
            HAPPY_KEYWORDS.any { norm.contains(it) } -> PetAnimState.HAPPY
            SAD_KEYWORDS.any { norm.contains(it) } -> PetAnimState.SAD
            ANGRY_KEYWORDS.any { norm.contains(it) } -> PetAnimState.ANGRY
            else -> when (EmotionDetector.detect(text)) {
                EmotionDetector.DetectedEmotion.HAPPY,
                EmotionDetector.DetectedEmotion.EXCITED -> PetAnimState.HAPPY
                EmotionDetector.DetectedEmotion.SAD,
                EmotionDetector.DetectedEmotion.ANXIOUS -> PetAnimState.SAD
                EmotionDetector.DetectedEmotion.ANGRY,
                EmotionDetector.DetectedEmotion.FRUSTRATED -> PetAnimState.ANGRY
                EmotionDetector.DetectedEmotion.NEUTRAL -> null
            }
        }
    }

    fun pickGreeting(style: PetPersonalityStyle): String {
        val pool = when (style) {
            PetPersonalityStyle.PLAYFUL -> PLAYFUL_GREETINGS
            PetPersonalityStyle.CUTE -> CUTE_GREETINGS
            PetPersonalityStyle.CALM -> CALM_GREETINGS
        }
        return pool[ThreadLocalRandom.current().nextInt(pool.size)]
    }

    fun pickAffectionReaction(affectionScore: Int): String {
        val base = AFFECTION_REACTIONS[ThreadLocalRandom.current().nextInt(AFFECTION_REACTIONS.size)]
        return if (affectionScore > 0 && affectionScore % 5 == 0) {
            "$base (মোট ভালোবাসা: $affectionScore 💖)"
        } else {
            base
        }
    }

    fun pickDanceReaction(): String =
        DANCE_REACTIONS[ThreadLocalRandom.current().nextInt(DANCE_REACTIONS.size)]

    fun pickDoubleTapReaction(): Pair<String, PetAnimState> =
        DOUBLE_TAP_REACTIONS[ThreadLocalRandom.current().nextInt(DOUBLE_TAP_REACTIONS.size)]
}
