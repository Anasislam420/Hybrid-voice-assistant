package com.anas.ai.gaming.ludo

import kotlin.random.Random

/**
 * লুডোর সব বিরতি, কিউ ও টাইমআউট মান এক জায়গায় (রিয়েলিস্টিক গতি ও আড্ডা সিঙ্ক)।
 */
object LudoTimingConfig {
    // ১. AI-এর দানের স্বাভাবিক বিরতি (মিলিসেকেন্ড)
    const val AI_BEFORE_DICE_MIN_MS = 500L              // ০.৫ সেকেন্ড
    const val AI_BEFORE_DICE_MAX_MS = 1_000L            // ১.০ সেকেন্ড
    const val AI_AFTER_DICE_BEFORE_MOVE_MIN_MS = 1_000L // ১.০ সেকেন্ড
    const val AI_AFTER_DICE_BEFORE_MOVE_MAX_MS = 1_800L // ১.৮ সেকেন্ড
    const val AFTER_TOKEN_LAND_MS = 800L                // গুটি পৌঁছানোর পর ০.৮ সেকেন্ড
    const val AFTER_CAPTURE_BEFORE_REACT_MS = 1_500L    // গুটি কাটার পর ১.৫ সেকেন্ড

    // ২. দুই বক্তার মাঝে বিরতি (মিলিসেকেন্ড)
    const val BETWEEN_SPEAKERS_MIN_MS = 300L            // ০.৩ সেকেন্ড
    const val BETWEEN_SPEAKERS_MAX_MS = 600L            // ০.৬ সেকেন্ড

    // ৩. লাইভ অডিও ও সেশন সেফটি টাইমআউট (মিলিসেকেন্ড)
    const val CONNECT_TIMEOUT_MS = 12_000L
    const val FIRST_AUDIO_TIMEOUT_MS = 5_000L           // ৫ সেকেন্ডে অডিও না এলে খেলা এগোবে
    const val MAX_SPEECH_DURATION_MS = 15_000L          // অডিও চললেও সর্বোচ্চ ১৫ সেকেন্ড
    const val MAX_STALE_EVENT_AGE_MS = 14_000L          // পুরনো কিউ লাইন বাদ
    const val MAX_LINES_PER_EVENT = 3                   // এক ঘটনায় সর্বোচ্চ ২–৩টি ছোট লাইন

    // ৪. ওয়ান-শট মাইক সীমা
    const val MIC_SPEECH_START_RMS = 0.018f
    const val MIC_END_SILENCE_MS = 1_000L
    const val MIC_NO_SPEECH_TIMEOUT_MS = 5_000L
    const val MIC_MAX_DURATION_MS = 15_000L

    fun randomAiBeforeDiceMs(rng: Random = Random.Default): Long =
        rng.nextLong(AI_BEFORE_DICE_MIN_MS, AI_BEFORE_DICE_MAX_MS + 1L)

    fun randomAiBeforeMoveMs(rng: Random = Random.Default): Long =
        rng.nextLong(AI_AFTER_DICE_BEFORE_MOVE_MIN_MS, AI_AFTER_DICE_BEFORE_MOVE_MAX_MS + 1L)

    fun randomBetweenSpeakersMs(rng: Random = Random.Default): Long =
        rng.nextLong(BETWEEN_SPEAKERS_MIN_MS, BETWEEN_SPEAKERS_MAX_MS + 1L)
}
