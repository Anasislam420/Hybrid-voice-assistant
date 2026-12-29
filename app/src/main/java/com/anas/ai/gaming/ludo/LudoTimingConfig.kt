package com.anas.ai.gaming.ludo

import kotlin.random.Random

/**
 * লুডোর সব বিরতি, কিউ ও টাইমআউট মান এক জায়গায়।
 *
 * নতুন নিয়ম:
 * - AI-এর দানে কথা বা সেশনের কারণে সর্বোচ্চ ৩ সেকেন্ড অপেক্ষা (`AI_MAX_VOICE_WAIT_MS`)।
 * - ৩ সেকেন্ডের টাইমার সম্পূর্ণ স্বাধীন; সময় পেরোলেও চলতি কথা কাটবে না, খেলা এগিয়ে যাবে।
 * - মানুষ খেলোয়াড় কখনো কথার জন্য আটকাবে না (শুধু গুটি/ছক্কার অ্যানিমেশনটুকু ছাড়া)।
 */
object LudoTimingConfig {
    // ১. AI-এর দানের স্বাভাবিক বিরতি (সবই ৩ সেকেন্ডের সীমার ভেতরে)
    const val AI_BEFORE_DICE_MIN_MS = 500L              // ০.৫ সেকেন্ড
    const val AI_BEFORE_DICE_MAX_MS = 1_000L            // ১.০ সেকেন্ড
    const val AI_AFTER_DICE_BEFORE_MOVE_MIN_MS = 1_000L // ১.০ সেকেন্ড
    const val AI_AFTER_DICE_BEFORE_MOVE_MAX_MS = 1_800L // ১.৮ সেকেন্ড
    const val AFTER_TOKEN_LAND_MS = 550L
    const val AFTER_CAPTURE_BEFORE_REACT_MS = 900L

    // ২. স্বাধীন AI টার্ন ওয়েট লিমিট (কথা বা সেশনের কারণে কখনো এর বেশি আটকাবে না)
    const val AI_MAX_VOICE_WAIT_MS = 3_000L             // সর্বোচ্চ ৩ সেকেন্ড

    // ৩. দুই বক্তার মাঝে বিরতি (মিলিসেকেন্ড)
    const val BETWEEN_SPEAKERS_MIN_MS = 300L            // ০.৩ সেকেন্ড
    const val BETWEEN_SPEAKERS_MAX_MS = 600L            // ০.৬ সেকেন্ড

    // ৪. ভয়েস ওয়ার্কার অভ্যন্তরীণ লিক-গার্ড (গেম টার্নকে ব্লক করে না!)
    const val CONNECT_TIMEOUT_MS = 10_000L
    const val WORKER_FIRST_AUDIO_GUARD_MS = 8_000L
    const val WORKER_TURN_GUARD_MS = 22_000L
    const val MAX_STALE_EVENT_AGE_MS = 12_000L
    const val MAX_LINES_PER_EVENT = 3

    // ৫. ওয়ান-শট মাইক সীমা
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
