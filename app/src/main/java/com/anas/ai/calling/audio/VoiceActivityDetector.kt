package com.anas.ai.calling.audio

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lightweight Voice Activity Detector for 16 kHz PCM16 mono frames.
 */
class VoiceActivityDetector(
    private val speechThreshold: Float = 0.06f,
    private val hangoverMs: Long = 650L
) {
    @Volatile
    private var lastSpeechTimestampMs: Long = 0L

    @Volatile
    private var speaking: Boolean = false

    fun analyze(pcm16: ByteArray, nowMs: Long = System.currentTimeMillis()): VadResult {
        val level = computeNormalizedRms(pcm16)
        if (level >= speechThreshold) {
            lastSpeechTimestampMs = nowMs
            speaking = true
            return VadResult(isSpeech = true, level = level, silenceDurationMs = 0L)
        }
        val silenceMs = if (lastSpeechTimestampMs > 0L) (nowMs - lastSpeechTimestampMs).coerceAtLeast(0L) else Long.MAX_VALUE
        if (silenceMs > hangoverMs) {
            speaking = false
        }
        return VadResult(isSpeech = speaking, level = level, silenceDurationMs = silenceMs)
    }

    fun reset() {
        lastSpeechTimestampMs = 0L
        speaking = false
    }

    companion object {
        fun computeNormalizedRms(pcm: ByteArray): Float {
            val samples = pcm.size / 2
            if (samples == 0) return 0f
            var sum = 0.0
            for (i in 0 until samples) {
                val sample = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toInt()
                sum += sample.toDouble() * sample
            }
            val rms = sqrt(sum / samples) / 32768.0
            return min(1f, (rms * 5.0).toFloat())
        }
    }
}

data class VadResult(
    val isSpeech: Boolean,
    val level: Float,
    val silenceDurationMs: Long
)
