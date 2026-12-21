package com.anas.ai.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.util.Log
import com.anas.ai.core.VoiceLatencyTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/** Gemini Live আউটপুট: 24 kHz, mono, PCM 16-bit। লো-লেটেন্সি স্ট্রিমিং ও তাৎক্ষণিক flush() সাপোর্টসহ। */
class AudioPlayer(
    private val onLevel: (Float) -> Unit,
    private val onRenderPcm24k: ((ByteArray) -> Unit)? = null
) {
    private var track: AudioTrack? = null
    private var bassBoost: BassBoost? = null
    private var presetReverb: PresetReverb? = null
    @Volatile private var beruVoiceEffectEnabled = false
    private var queue = Channel<ByteArray>(Channel.UNLIMITED)
    private var job: Job? = null
    private val pendingBytes = AtomicLong(0)
    private val lock = Any()

    /** [preferred] দিলে (যেমন বিল্ট-ইন স্পিকার) আউটপুট জোর করে সেদিকে যায়, ইয়ারপিসে নয়। */
    fun start(scope: CoroutineScope, preferred: AudioDeviceInfo? = null) {
        synchronized(lock) {
            if (job?.isActive == true) return
            val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // লো-লেটেন্সি স্ট্রিমিং বাফার: প্রথম চাঙ্ক আসা মাত্রই ~40–60ms বাফারসহ সরাসরি প্লেব্যাক
            val lowLatencyBuf = if (minBuf > 0) max(minBuf, 2048) else RATE / 8
            val t = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    .setBufferSizeInBytes(lowLatencyBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (_: Throwable) {
                // Safe fallback to legacy buffer size if device HAL rejects low-latency buffer
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    .setBufferSizeInBytes(max(minBuf, RATE))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }
            t.setVolume(1.0f)
            preferred?.let { t.setPreferredDevice(it) }
            t.play()
            track = t
            if (beruVoiceEffectEnabled) {
                applyBeruVoiceEffectsLocked(t)
            }
            queue = Channel(Channel.UNLIMITED)
            val q = queue
            job = scope.launch(Dispatchers.IO) {
                for (chunk in q) {
                    onRenderPcm24k?.invoke(chunk)
                    VoiceLatencyTracker.onAudioTrackFirstWriteStart()
                    val written = t.write(chunk, 0, chunk.size)
                    val head = try { t.playbackHeadPosition } catch (_: Exception) { 0 }
                    VoiceLatencyTracker.onAudioTrackFirstWriteDone(written, head)
                    if (head > 0) {
                        VoiceLatencyTracker.onPlaybackObserved(head)
                    }
                    onLevel(AudioRecorder.level(chunk))
                    pendingBytes.addAndGet(-chunk.size.toLong())
                }
            }
        }
    }

    fun enqueue(pcm: ByteArray) {
        pendingBytes.addAndGet(pcm.size.toLong())
        queue.trySend(pcm)
    }

    /** কিউয়ে বাকি অডিওর আনুমানিক সময় (মি.সে.)। 24000 Hz × 2 বাইট = 48 বাইট/মি.সে.। */
    fun pendingMs(): Long = max(0, pendingBytes.get()) / 48

    /** চলমান ও অপেক্ষমাণ সব অডিও বাতিল। */
    fun flush() {
        synchronized(lock) {
            while (queue.tryReceive().isSuccess) { /* drain */ }
            pendingBytes.set(0)
            track?.let {
                try {
                    it.pause()
                    it.flush()
                    it.play()
                } catch (_: Exception) {}
            }
        }
        onLevel(0f)
    }

    fun stop() {
        synchronized(lock) {
            job?.cancel(); job = null
            queue.close()
            releaseAudioEffectsLocked(track)
            track?.let {
                try { it.stop() } catch (_: Exception) {}
                it.release()
            }
            track = null
            pendingBytes.set(0)
        }
    }

    /** বিরু মোডে গভীর বেস ও হালকা ছায়া-রিভার্ব (AudioEffect) চালু বা অন্য মোডে রিলিজ করে। */
    fun setBeruVoiceEffectEnabled(enabled: Boolean) {
        synchronized(lock) {
            beruVoiceEffectEnabled = enabled
            val t = track ?: return
            if (enabled) {
                applyBeruVoiceEffectsLocked(t)
            } else {
                releaseAudioEffectsLocked(t)
            }
        }
    }

    private fun applyBeruVoiceEffectsLocked(t: AudioTrack) {
        val sessionId = try { t.audioSessionId } catch (_: Throwable) { return }
        if (sessionId <= 0) return

        if (bassBoost == null) {
            try {
                bassBoost = BassBoost(0, sessionId).apply {
                    if (strengthSupported) {
                        setStrength(BERU_BASS_STRENGTH)
                    }
                    enabled = true
                }
            } catch (err: Throwable) {
                Log.w(TAG, "BassBoost unavailable for Beru: ${err.message}")
                bassBoost = null
            }
        }

        if (presetReverb == null) {
            try {
                val reverb = PresetReverb(0, sessionId).apply {
                    preset = PresetReverb.PRESET_SMALLROOM
                    enabled = true
                }
                t.attachAuxEffect(reverb.id)
                t.setAuxEffectSendLevel(BERU_REVERB_SEND_LEVEL)
                presetReverb = reverb
            } catch (err: Throwable) {
                Log.w(TAG, "PresetReverb unavailable for Beru: ${err.message}")
                presetReverb = null
            }
        }
    }

    private fun releaseAudioEffectsLocked(t: AudioTrack? = track) {
        try {
            t?.setAuxEffectSendLevel(0f)
        } catch (_: Throwable) {}
        try {
            bassBoost?.enabled = false
            bassBoost?.release()
        } catch (_: Throwable) {}
        bassBoost = null
        try {
            presetReverb?.enabled = false
            presetReverb?.release()
        } catch (_: Throwable) {}
        presetReverb = null
    }

    companion object {
        const val RATE = 24_000
        private const val TAG = "AudioPlayer"
        private const val BERU_BASS_STRENGTH: Short = 220
        private const val BERU_REVERB_SEND_LEVEL = 0.28f
    }
}
