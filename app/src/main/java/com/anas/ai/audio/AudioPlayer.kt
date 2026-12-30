package com.anas.ai.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.os.Build
import android.os.Process
import android.util.Log
import com.anas.ai.core.VoiceLatencyTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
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
    @Volatile private var girlfriendHumanizationEnabled = false
    /**
     * `gemini-3.1-flash-live-preview`-এর নেটিভ 24 kHz অডিও বিকৃতি ছাড়াই সরাসরি প্লে করার জন্য
     * ক্লায়েন্ট-সাইড আর্টিফিশিয়াল `PlaybackParams` (Pitch/Speed) বাইপাস রাখা হয়।
     */
    @Volatile var nativeAudioPassthrough: Boolean = true
    @Volatile private var targetSpeedRatio = 1.0f
    @Volatile private var targetPitchRatio = 1.0f
    private var queue = Channel<ByteArray>(Channel.UNLIMITED)
    private var job: Job? = null
    private val pendingBytes = AtomicLong(0)
    private val totalFramesWritten = AtomicLong(0)
    private val lock = Any()

    /** [preferred] দিলে (যেমন বিল্ট-ইন স্পিকার) আউটপুট জোর করে সেদিকে যায়, ইয়ারপিসে নয়। */
    fun start(scope: CoroutineScope, preferred: AudioDeviceInfo? = null) {
        synchronized(lock) {
            if (job?.isActive == true) return
            val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // লো-লেটেন্সি স্ট্রিমিং বাফার: ~40–60ms বাফারসহ সরাসরি প্লেব্যাক (২৪ kHz mono PCM16 = 48 bytes/ms)
            val lowLatencyBuf = if (minBuf > 0) max(minBuf, 1920) else RATE / 8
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
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        }
                    }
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
            totalFramesWritten.set(0)
            if (beruVoiceEffectEnabled) {
                applyBeruVoiceEffectsLocked(t)
            }
            if (girlfriendHumanizationEnabled) {
                applyGirlfriendProsodyLocked(t)
            }
            queue = Channel(Channel.UNLIMITED)
            val q = queue
            job = scope.launch(Dispatchers.IO) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                for (chunk in q) {
                    onRenderPcm24k?.invoke(chunk)
                    VoiceLatencyTracker.onAudioTrackFirstWriteStart()
                    var offset = 0
                    var lastWritten = 0
                    while (offset < chunk.size && isActive) {
                        val w = t.write(chunk, offset, chunk.size - offset)
                        if (w <= 0) break
                        offset += w
                        lastWritten = w
                        totalFramesWritten.addAndGet((w / 2).toLong())
                    }
                    val head = try { t.playbackHeadPosition } catch (_: Exception) { 0 }
                    VoiceLatencyTracker.onAudioTrackFirstWriteDone(offset.takeIf { it > 0 } ?: lastWritten, head)
                    if (head > 0 || (offset > 0 && t.playState == AudioTrack.PLAYSTATE_PLAYING)) {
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

    /** কিউয়ে থাকা চাঙ্ক + AudioTrack হার্ডওয়্যার বাফারে বাকি থাকা প্লেব্যাকের মোট সময় (মি.সে.)। */
    fun pendingMs(): Long {
        val queueMs = max(0L, pendingBytes.get()) / 48L
        val t = track ?: return queueMs
        val hwMs = try {
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val unplayedFrames = (totalFramesWritten.get() - head).coerceIn(0L, RATE.toLong() * 2L)
            (unplayedFrames * 1000L) / RATE
        } catch (_: Throwable) {
            0L
        }
        return queueMs + hwMs
    }

    /** কিউ ও AudioTrack হার্ডওয়্যার বাফারের সব অডিও শেষ শব্দ পর্যন্ত বাজা অবধি অপেক্ষা করে। */
    suspend fun awaitDrain(maxWaitMs: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (pendingMs() > 0L && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
    }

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
                    totalFramesWritten.set(it.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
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
            totalFramesWritten.set(0)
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

    /** গার্লফ্রেন্ড মোডে ডাইনামিক প্রোসোডি (Speed ও Pitch টিউনিং) চালু/বন্ধ করে। */
    fun setGirlfriendVoiceHumanization(enabled: Boolean) {
        synchronized(lock) {
            girlfriendHumanizationEnabled = enabled && !nativeAudioPassthrough
            if (!girlfriendHumanizationEnabled) {
                targetSpeedRatio = 1.0f
                targetPitchRatio = 1.0f
            }
            val t = track ?: return
            applyGirlfriendProsodyLocked(t)
        }
    }

    /** আবেগ ও সময় অনুযায়ী কথার গতি (-8%..+5%) ও কোমল পিচ সমন্বয় করে (nativeAudioPassthrough হলে বাইপাস)। */
    fun updateGirlfriendProsody(speedRatio: Float, pitchRatio: Float) {
        synchronized(lock) {
            if (nativeAudioPassthrough || !girlfriendHumanizationEnabled) return
            targetSpeedRatio = speedRatio.coerceIn(0.88f, 1.12f)
            targetPitchRatio = pitchRatio.coerceIn(0.92f, 1.08f)
            val t = track ?: return
            applyGirlfriendProsodyLocked(t)
        }
    }

    private fun applyGirlfriendProsodyLocked(t: AudioTrack) {
        if (nativeAudioPassthrough) return
        try {
            val speed = if (girlfriendHumanizationEnabled) targetSpeedRatio else 1.0f
            val pitch = if (girlfriendHumanizationEnabled) targetPitchRatio else 1.0f
            // স্ট্রিমিং লো-লেটেন্সি AudioTrack-এ ১.০x স্বাভাবিক স্পিডে অযথা PlaybackParams রিসেট করলে
            // Android AudioFlinger বাফার রিবিল্ড করে কথা কাটা কাটা বা আটকে যাওয়া তৈরি করে।
            if (abs(speed - 1.0f) <= 0.005f && abs(pitch - 1.0f) <= 0.005f) {
                return
            }
            val params = PlaybackParams()
                .setSpeed(speed)
                .setPitch(pitch)
            t.playbackParams = params
        } catch (err: Throwable) {
            Log.w(TAG, "PlaybackParams unavailable on device HAL: ${err.message}")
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
