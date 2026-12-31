package com.anas.ai.voice.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

/**
 * JARVIS-Part-7 (`JarvisSoundEffects.kt`) থেকে মাইগ্রেট করা প্রসিডুরাল লো-লেটেন্সি চাইম জেনারেটর।
 * (44.1 kHz, MODE_STATIC, কোনো এক্সটার্নাল অডিও অ্যাসেট লাগে না; সিঙ্গেল-থ্রেড এক্সিকিউটর পুনঃব্যবহার করা হয়।)
 */
object JarvisSoundEffects {
    private const val TAG = "JarvisSoundEffects"
    private const val SAMPLE_RATE = 44100

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AnasEarconPlayer").apply { isDaemon = true }
    }

    private val wakeSoundPcm: ByteArray by lazy { generateWakeSound() }
    private val standbySoundPcm: ByteArray by lazy { generateStandbySound() }

    fun playWakeSound() = playPcm(wakeSoundPcm)
    fun playStandbySound() = playPcm(standbySoundPcm)

    private fun playPcm(pcmData: ByteArray) {
        executor.execute {
            try {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()

                val track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcmData.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcmData, 0, pcmData.size)
                track.play()

                val durationMs = (pcmData.size / 2 * 1000L) / SAMPLE_RATE
                Thread.sleep(durationMs + 60)
                runCatching {
                    track.stop()
                    track.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error playing sound effect: ${e.message}")
            }
        }
    }

    private fun generateWakeSound(): ByteArray {
        val totalDurationMs = 270
        val totalSamples = (SAMPLE_RATE * totalDurationMs) / 1000
        val buffer = ByteArray(totalSamples * 2)
        val note1Samples = (SAMPLE_RATE * 90) / 1000
        val silenceSamples = (SAMPLE_RATE * 20) / 1000
        val note2Start = note1Samples + silenceSamples
        var idx = 0
        for (i in 0 until totalSamples) {
            val sampleVal: Short = when {
                i < note1Samples -> {
                    val t = i.toDouble() / SAMPLE_RATE
                    val attack = (i.toDouble() / ((SAMPLE_RATE * 8) / 1000)).coerceAtMost(1.0)
                    val decay = ((note1Samples - i).toDouble() / ((SAMPLE_RATE * 30) / 1000)).coerceIn(0.0, 1.0)
                    val wave = sin(2 * PI * 587.33 * t) + 0.3 * sin(2 * PI * 1174.66 * t)
                    (wave * attack * decay * 22000.0).toInt().coerceIn(-32767, 32767).toShort()
                }
                i < note2Start -> 0.toShort()
                else -> {
                    val s = i - note2Start
                    val total = totalSamples - note2Start
                    val t = s.toDouble() / SAMPLE_RATE
                    val attack = (s.toDouble() / ((SAMPLE_RATE * 6) / 1000)).coerceAtMost(1.0)
                    val decay = ((total - s).toDouble() / (total * 0.75)).coerceIn(0.0, 1.0)
                    val wave = sin(2 * PI * 880.0 * t) + 0.35 * sin(2 * PI * 1760.0 * t) + 0.15 * sin(2 * PI * 2640.0 * t)
                    (wave * attack * decay * decay * 25000.0).toInt().coerceIn(-32767, 32767).toShort()
                }
            }
            buffer[idx++] = (sampleVal.toInt() and 0xFF).toByte()
            buffer[idx++] = ((sampleVal.toInt() shr 8) and 0xFF).toByte()
        }
        return buffer
    }

    private fun generateStandbySound(): ByteArray {
        val totalDurationMs = 250
        val totalSamples = (SAMPLE_RATE * totalDurationMs) / 1000
        val buffer = ByteArray(totalSamples * 2)
        val note1Samples = (SAMPLE_RATE * 80) / 1000
        val silenceSamples = (SAMPLE_RATE * 20) / 1000
        val note2Start = note1Samples + silenceSamples
        var idx = 0
        for (i in 0 until totalSamples) {
            val sampleVal: Short = when {
                i < note1Samples -> {
                    val t = i.toDouble() / SAMPLE_RATE
                    val attack = (i.toDouble() / ((SAMPLE_RATE * 6) / 1000)).coerceAtMost(1.0)
                    val decay = ((note1Samples - i).toDouble() / ((SAMPLE_RATE * 35) / 1000)).coerceIn(0.0, 1.0)
                    val wave = sin(2 * PI * 880.0 * t) + 0.25 * sin(2 * PI * 1760.0 * t)
                    (wave * attack * decay * 20000.0).toInt().coerceIn(-32767, 32767).toShort()
                }
                i < note2Start -> 0.toShort()
                else -> {
                    val s = i - note2Start
                    val total = totalSamples - note2Start
                    val t = s.toDouble() / SAMPLE_RATE
                    val attack = (s.toDouble() / ((SAMPLE_RATE * 6) / 1000)).coerceAtMost(1.0)
                    val decay = ((total - s).toDouble() / (total * 0.7)).coerceIn(0.0, 1.0)
                    val wave = sin(2 * PI * 587.33 * t) + 0.2 * sin(2 * PI * 1174.66 * t)
                    (wave * attack * decay * decay * 21000.0).toInt().coerceIn(-32767, 32767).toShort()
                }
            }
            buffer[idx++] = (sampleVal.toInt() and 0xFF).toByte()
            buffer[idx++] = ((sampleVal.toInt() shr 8) and 0xFF).toByte()
        }
        return buffer
    }
}
