package com.anas.ai.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class VadFrameResult(
    val isSpeech: Boolean,
    val rms: Float,
    val zeroCrossingRate: Float,
    val noiseFloorRms: Float,
    val speechConfidence: Float
)

data class SmartTurnDecision(
    val shouldTriggerThink: Boolean,
    val silenceDurationMs: Long,
    val appliedThresholdMs: Long,
    val utteranceDurationMs: Long
)

/**
 * অন-ডিভাইস স্মার্ট VAD ও End-of-Turn ডিটেক্টর (খরচ < 0.05ms / 40ms ফ্রেম)।
 * - অ্যাডাপ্টিভ নয়েজ ফ্লোর + Zero-Crossing Rate (ZCR) দিয়ে পরিবেশের ফ্যান/শোরগোল থেকে আসল কণ্ঠ আলাদা করে।
 * - কথার দৈর্ঘ্য ও শেষের এনার্জি পতনের ভিত্তিতে ২৬০–৪৮০ms-এর মধ্যে স্মার্টভাবে টার্ন শেষ শনাক্ত করে
 *   (পুরনো স্থির ৬৫০ms টাইমারের তুলনায় ~২০০–৩৯০ms দ্রুত রেসপন্স দেয়)।
 */
class SmartTurnDetector(
    private val sileroVad: SileroVadRunner? = null
) {

    private val lock = Any()

    @Volatile
    var noiseFloorRms: Float = INITIAL_NOISE_FLOOR
        private set

    private var speechStartMs: Long = 0L
    private var lastVoiceMs: Long = 0L
    private var lastSpeechRms: Float = 0f
    private var peakSpeechRms: Float = 0f
    private var activeVoiceFrames: Int = 0
    private var consecutiveVoiceFrames: Int = 0
    private var turnTriggeredForCurrentSpeech: Boolean = false

    fun reset() {
        synchronized(lock) {
            speechStartMs = 0L
            lastVoiceMs = 0L
            lastSpeechRms = 0f
            peakSpeechRms = 0f
            activeVoiceFrames = 0
            consecutiveVoiceFrames = 0
            turnTriggeredForCurrentSpeech = false
            sileroVad?.resetState()
        }
    }

    fun close() {
        sileroVad?.close()
    }

    fun onNewTurnListening() {
        reset()
    }

    fun processFrame(pcm16k: ByteArray, nowMs: Long): VadFrameResult {
        val sampleCount = pcm16k.size / 2
        if (sampleCount < 2) {
            return VadFrameResult(false, 0f, 0f, noiseFloorRms, 0f)
        }

        // ৪০ms চাঙ্ককে দুটি ২০ms সাব-ফ্রেমে ভাগ করে RMS ও Zero-Crossing Rate বের করা
        val half = sampleCount / 2
        var sumSq1 = 0.0
        var sumSq2 = 0.0
        var zc = 0
        var prevSign = 0

        for (i in 0 until sampleCount) {
            val lo = pcm16k[2 * i].toInt() and 0xFF
            val hi = pcm16k[2 * i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            if (i < half) {
                sumSq1 += norm * norm
            } else {
                sumSq2 += norm * norm
            }
            val sign = when {
                sample > 64 -> 1
                sample < -64 -> -1
                else -> 0
            }
            if (sign != 0) {
                if (prevSign != 0 && sign != prevSign) zc++
                prevSign = sign
            }
        }

        val rms1 = sqrt(sumSq1 / max(1, half)).toFloat()
        val rms2 = sqrt(sumSq2 / max(1, sampleCount - half)).toFloat()
        val rms = max(rms1, rms2)
        val avgRms = 0.5f * (rms1 + rms2)
        val zcr = zc.toFloat() / sampleCount.toFloat()

        val sileroProb = if (sileroVad?.isAvailable == true) sileroVad.processPcm16(pcm16k) else -1f

        synchronized(lock) {
            val dynamicGate = max(MIN_VOICE_RMS, noiseFloorRms * SNR_MULTIPLIER)
            val voiceLikeZcr = zcr in MIN_VOICE_ZCR..MAX_VOICE_ZCR
            val strongSignal = rms >= dynamicGate * 1.45f
            val isSpeech = if (sileroProb >= 0f) {
                (sileroProb >= SILERO_SPEECH_THRESHOLD && rms >= max(MIN_SILERO_FLOOR_RMS, noiseFloorRms * 1.45f)) ||
                    (sileroProb >= SILERO_HIGH_CONFIDENCE && rms >= MIN_SILERO_FLOOR_RMS)
            } else {
                (rms >= dynamicGate && (voiceLikeZcr || strongSignal)) || avgRms >= HIGH_CONFIDENCE_RMS
            }

            if (isSpeech) {
                consecutiveVoiceFrames++
                activeVoiceFrames++
                if (speechStartMs == 0L) {
                    speechStartMs = nowMs
                }
                lastVoiceMs = nowMs
                lastSpeechRms = avgRms
                peakSpeechRms = max(peakSpeechRms, rms)
                turnTriggeredForCurrentSpeech = false
            } else {
                consecutiveVoiceFrames = 0
                // নীরব ফ্রেমে ধীরে ধীরে পরিবেশের নয়েজ ফ্লোর আপডেট করা
                val alpha = if (avgRms < noiseFloorRms) 0.14f else 0.04f
                noiseFloorRms = ((1f - alpha) * noiseFloorRms + alpha * avgRms)
                    .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
            }

            val confidence = if (sileroProb >= 0f) {
                sileroProb.coerceIn(0f, 1f)
            } else {
                ((rms / max(dynamicGate, 1e-4f)) * if (voiceLikeZcr) 0.65f else 0.45f)
                    .coerceIn(0f, 1f)
            }
            return VadFrameResult(
                isSpeech = isSpeech,
                rms = rms,
                zeroCrossingRate = zcr,
                noiseFloorRms = noiseFloorRms,
                speechConfidence = confidence
            )
        }
    }

    /**
     * কথা শেষ হয়েছে কি না তা স্মার্টভাবে যাচাই করে:
     * - পূর্ণাঙ্গ স্বাভাবিক বাক্য (>= 320ms এবং শেষাংশে স্বর নেমে গেছে): ~280ms সাইলেন্সেই টার্ন শেষ।
     * - খুব ছোট শব্দ বা হঠাৎ মাঝপথে থামা: ~460ms পর্যন্ত অপেক্ষা করে যাতে স্বাভাবিক পজ কেটে না যায়।
     */
    fun evaluateTurnEnd(nowMs: Long): SmartTurnDecision {
        synchronized(lock) {
            if (speechStartMs == 0L || lastVoiceMs == 0L || turnTriggeredForCurrentSpeech || activeVoiceFrames < 2) {
                return SmartTurnDecision(false, 0L, HESITATION_TURN_SILENCE_MS, 0L)
            }
            val silenceMs = (nowMs - lastVoiceMs).coerceAtLeast(0L)
            val utteranceMs = (lastVoiceMs - speechStartMs).coerceAtLeast(0L)

            val softEnding = peakSpeechRms > 0f && lastSpeechRms < peakSpeechRms * 0.72f
            val thresholdMs = when {
                utteranceMs >= COMPLETE_UTTERANCE_MS && (softEnding || activeVoiceFrames >= 10) -> FAST_TURN_SILENCE_MS
                utteranceMs >= SHORT_COMPLETE_MS && softEnding -> BALANCED_TURN_SILENCE_MS
                else -> HESITATION_TURN_SILENCE_MS
            }

            val triggered = silenceMs >= thresholdMs
            if (triggered) {
                turnTriggeredForCurrentSpeech = true
            }
            return SmartTurnDecision(
                shouldTriggerThink = triggered,
                silenceDurationMs = silenceMs,
                appliedThresholdMs = thresholdMs,
                utteranceDurationMs = utteranceMs
            )
        }
    }

    companion object {
        private const val INITIAL_NOISE_FLOOR = 0.006f
        private const val MIN_NOISE_FLOOR = 0.0025f
        private const val MAX_NOISE_FLOOR = 0.032f
        private const val MIN_VOICE_RMS = 0.016f
        private const val HIGH_CONFIDENCE_RMS = 0.055f
        private const val SNR_MULTIPLIER = 2.35f
        private const val MIN_VOICE_ZCR = 0.012f
        private const val MAX_VOICE_ZCR = 0.48f
        const val SILERO_SPEECH_THRESHOLD = 0.45f
        private const val SILERO_HIGH_CONFIDENCE = 0.72f
        private const val MIN_SILERO_FLOOR_RMS = 0.008f

        const val FAST_TURN_SILENCE_MS = 280L
        const val BALANCED_TURN_SILENCE_MS = 360L
        const val HESITATION_TURN_SILENCE_MS = 480L
        private const val COMPLETE_UTTERANCE_MS = 360L
        private const val SHORT_COMPLETE_MS = 200L
    }
}
