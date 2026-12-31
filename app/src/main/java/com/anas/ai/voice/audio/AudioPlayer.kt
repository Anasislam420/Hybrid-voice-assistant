package com.anas.ai.voice.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.os.Process
import android.util.Log
import com.anas.ai.core.VoiceLatencyTracker
import kotlinx.coroutines.delay
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * JARVIS-Part-7 (`AudioPlayer.kt`) থেকে মাইগ্রেট করা অথরিটেটিভ 24 kHz স্ট্রিমিং প্লেয়ার।
 *
 * স্পেসিফিকেশন (মূল সোর্স থেকে যাচাইকৃত):
 * - Sample Rate: `24000 Hz`, Mono, 16-bit PCM
 * - Transfer Mode: `AudioTrack.MODE_STREAM`, `USAGE_MEDIA`, `CONTENT_TYPE_SPEECH`
 * - Hardware Buffer: `max(minBufferSize * 8, 96000)` (2 সেকেন্ড নেটওয়ার্ক-জিটার হেডরুম)
 * - Standard performance mode (MediaTek/Qualcomm FastMixer underrun loop রোধে)
 *
 * ফিক্স করা সোর্স বাগ #5:
 * - `write()` চলাকালীন **`trackLock` ধরে রাখা হয় না**! ফলে `flush()`/`interrupt()` বা `release()`
 *   কখনোই ব্লকড `AudioTrack.write()`-এর কারণে আটকে থাকে না।
 */
class AudioPlayer(
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit = {},
    private val onPlaybackAmplitude: (amplitude: Float) -> Unit = {}
) {
    companion object {
        private const val TAG = "AudioPlayer"
        const val SAMPLE_RATE = 24000
        const val RATE = SAMPLE_RATE
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val BUFFER_HEADROOM_BYTES = 96000 // 2 full seconds @ 24kHz mono PCM16
        private const val BERU_BASS_STRENGTH: Short = 220
        private const val BERU_REVERB_SEND_LEVEL = 0.28f
    }

    private val trackRef = AtomicReference<AudioTrack?>(null)
    private val lifecycleLock = Any()
    private val audioQueue = LinkedBlockingQueue<ByteArray>()
    private val isRunning = AtomicBoolean(false)
    private val isPlayingState = AtomicBoolean(false)
    private val isTurnComplete = AtomicBoolean(false)
    private val flushGeneration = AtomicLong(0L)
    private val pendingBytes = AtomicLong(0L)
    private val totalFramesWritten = AtomicLong(0L)

    @Volatile private var preferredDevice: AudioDeviceInfo? = null
    @Volatile private var beruVoiceEffectEnabled = false
    private var bassBoost: BassBoost? = null
    private var presetReverb: PresetReverb? = null
    private var playbackThread: Thread? = null

    init {
        initAudioTrack()
    }

    private fun initAudioTrack(): AudioTrack? {
        return synchronized(lifecycleLock) {
            try {
                val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
                val bufferSize = maxOf(minBufferSize * 8, BUFFER_HEADROOM_BYTES)

                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_CONFIG)
                    .setEncoding(AUDIO_FORMAT)
                    .build()

                val track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                preferredDevice?.let { runCatching { track.setPreferredDevice(it) } }
                if (beruVoiceEffectEnabled) {
                    applyBeruVoiceEffectsLocked(track)
                }
                trackRef.set(track)
                totalFramesWritten.set(0L)
                track
            } catch (e: Throwable) {
                Log.e(TAG, "Error creating AudioTrack: ${e.message}", e)
                null
            }
        }
    }

    fun setPreferredDevice(device: AudioDeviceInfo?) {
        preferredDevice = device
        trackRef.get()?.let { t -> runCatching { t.setPreferredDevice(device) } }
    }

    fun notifyTurnComplete() {
        isTurnComplete.set(true)
    }

    fun start(preferred: AudioDeviceInfo? = null) {
        if (preferred != null) {
            preferredDevice = preferred
        }
        if (isRunning.getAndSet(true)) return

        playbackThread = Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: Exception) {}
            var silenceCounter = 0
            while (isRunning.get()) {
                try {
                    if (!isPlayingState.get()) {
                        val firstChunk = audioQueue.poll(30, TimeUnit.MILLISECONDS)
                        if (firstChunk != null && firstChunk.isNotEmpty()) {
                            pendingBytes.addAndGet(-firstChunk.size.toLong())
                            isTurnComplete.set(false)
                            isPlayingState.set(true)
                            silenceCounter = 0
                            onPlaybackStateChanged(true)

                            ensurePlaying()
                            writeToTrackUnlocked(firstChunk)
                            onPlaybackAmplitude(AudioUtils.calculateRmsNormalized(firstChunk, firstChunk.size))
                        }
                        continue
                    }

                    val chunk = audioQueue.poll(20, TimeUnit.MILLISECONDS)
                    if (chunk != null && chunk.isNotEmpty()) {
                        pendingBytes.addAndGet(-chunk.size.toLong())
                        silenceCounter = 0
                        onPlaybackAmplitude(AudioUtils.calculateRmsNormalized(chunk, chunk.size))
                        writeToTrackUnlocked(chunk)
                    } else {
                        silenceCounter++
                        val shouldFinish = (isTurnComplete.get() && silenceCounter >= 8) || (silenceCounter >= 40)
                        if (shouldFinish && isPlayingState.get()) {
                            isPlayingState.set(false)
                            onPlaybackStateChanged(false)
                            onPlaybackAmplitude(0f)
                        }
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.e(TAG, "Error in playback worker: ${e.message}")
                }
            }
        }, "AnasVoiceAudioPlayer").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun ensurePlaying() {
        val track = trackRef.get() ?: initAudioTrack() ?: return
        synchronized(lifecycleLock) {
            if (track === trackRef.get() && track.state == AudioTrack.STATE_INITIALIZED && track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                try {
                    track.play()
                } catch (e: Exception) {
                    Log.e(TAG, "Error calling play(): ${e.message}")
                }
            }
        }
    }

    fun enqueueAudio(pcmData: ByteArray) {
        if (pcmData.size >= 16) {
            val validLen = pcmData.size and 1.inv()
            val aligned = if (validLen == pcmData.size) pcmData else pcmData.copyOf(validLen)
            pendingBytes.addAndGet(aligned.size.toLong())
            audioQueue.offer(aligned)
        }
    }

    /** ANAS AI অ্যাডাপ্টার অ্যালিয়াস। */
    fun enqueue(pcmData: ByteArray) = enqueueAudio(pcmData)

    /** কিউ + হার্ডওয়্যার বাফারে বাকি প্লেব্যাক সময় (মি.সে.)। */
    fun pendingMs(): Long {
        val queueMs = maxOf(0L, pendingBytes.get()) / 48L
        val t = trackRef.get() ?: return queueMs
        val hwMs = try {
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val unplayed = (totalFramesWritten.get() - head).coerceIn(0L, SAMPLE_RATE.toLong() * 2L)
            (unplayed * 1000L) / SAMPLE_RATE
        } catch (_: Throwable) {
            0L
        }
        return queueMs + hwMs
    }

    /** সব অডিও শেষ শব্দ পর্যন্ত বাজা অবধি অপেক্ষা করে। */
    suspend fun awaitDrain(maxWaitMs: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (pendingMs() > 0L && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
    }

    /**
     * তাৎক্ষণিক ইন্টারাপ্ট/ফ্লাশ — `write()` চলাকালীনও লক ছাড়াই নিরাপদে থামাতে পারে (বাগ #5 ফিক্স)।
     */
    fun flush() {
        flushGeneration.incrementAndGet()
        audioQueue.clear()
        pendingBytes.set(0L)
        isTurnComplete.set(true)
        val t = trackRef.get()
        if (t != null) {
            try {
                if (t.state == AudioTrack.STATE_INITIALIZED) {
                    try { t.pause() } catch (_: Exception) {}
                    try { t.flush() } catch (_: Exception) {}
                    try { t.stop() } catch (_: Exception) {}
                    totalFramesWritten.set(t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error flushing AudioTrack: ${e.message}")
            }
        }
        if (isPlayingState.getAndSet(false)) {
            onPlaybackStateChanged(false)
            onPlaybackAmplitude(0f)
        }
    }

    fun isPlaying(): Boolean = isPlayingState.get() || !audioQueue.isEmpty()

    fun stop() = flush()

    fun release() {
        flushGeneration.incrementAndGet()
        isRunning.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        audioQueue.clear()
        pendingBytes.set(0L)

        synchronized(lifecycleLock) {
            val old = trackRef.getAndSet(null)
            releaseAudioEffectsLocked(old)
            try {
                old?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.stop()
                    }
                    it.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing AudioTrack: ${e.message}")
            }
            totalFramesWritten.set(0L)
        }
    }

    /**
     * `lifecycleLock` না ধরেই ব্লকিং `AudioTrack.write()` চালায় যাতে `flush()`/`release()` কখনোই ডেডলক না হয়!
     */
    private fun writeToTrackUnlocked(chunk: ByteArray) {
        val genBefore = flushGeneration.get()
        var track = trackRef.get()
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            track = initAudioTrack() ?: return
        }
        if (track.state == AudioTrack.STATE_INITIALIZED && track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            try { track.play() } catch (_: Exception) {}
        }

        VoiceLatencyTracker.onAudioTrackFirstWriteStart()
        val written = try {
            track.write(chunk, 0, chunk.size)
        } catch (e: Throwable) {
            Log.w(TAG, "AudioTrack write exception: ${e.message}")
            -1
        }
        if (written > 0) {
            totalFramesWritten.addAndGet((written / 2).toLong())
            val head = try { track.playbackHeadPosition } catch (_: Exception) { 0 }
            VoiceLatencyTracker.onAudioTrackFirstWriteDone(written, head)
            if (head > 0 || track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                VoiceLatencyTracker.onPlaybackObserved(head)
            }
            return
        }

        // ফ্লাশ/রিলিজের কারণে বাতিল হলে পুনরায় চালু করার দরকার নেই
        if (genBefore != flushGeneration.get() || !isRunning.get()) return

        Log.w(TAG, "AudioTrack write failed ($written). Reinitializing AudioTrack...")
        synchronized(lifecycleLock) {
            val current = trackRef.get()
            if (current === track) {
                releaseAudioEffectsLocked(current)
                try { current.release() } catch (_: Exception) {}
                trackRef.set(null)
            }
        }
        val reloaded = initAudioTrack() ?: return
        if (genBefore != flushGeneration.get() || !isRunning.get()) return
        try {
            if (reloaded.state == AudioTrack.STATE_INITIALIZED) {
                reloaded.play()
                val rw = reloaded.write(chunk, 0, chunk.size)
                if (rw > 0) totalFramesWritten.addAndGet((rw / 2).toLong())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error playing recreated track: ${e.message}")
        }
    }

    /** ANAS AI বিরু মোডের ঐচ্ছিক গভীর বেস ও রিভার্ব ইফেক্ট (অন্য সব মোডে বন্ধ)। */
    fun setBeruVoiceEffectEnabled(enabled: Boolean) {
        synchronized(lifecycleLock) {
            beruVoiceEffectEnabled = enabled
            val t = trackRef.get() ?: return
            if (enabled) applyBeruVoiceEffectsLocked(t) else releaseAudioEffectsLocked(t)
        }
    }

    private fun applyBeruVoiceEffectsLocked(t: AudioTrack) {
        val sessionId = try { t.audioSessionId } catch (_: Throwable) { return }
        if (sessionId <= 0) return
        if (bassBoost == null) {
            runCatching {
                bassBoost = BassBoost(0, sessionId).apply {
                    setStrength(BERU_BASS_STRENGTH)
                    enabled = true
                }
            }
        }
        if (presetReverb == null) {
            runCatching {
                presetReverb = PresetReverb(0, sessionId).apply {
                    preset = PresetReverb.PRESET_MEDIUMROOM
                    enabled = true
                }.also { rev ->
                    t.attachAuxEffect(rev.id)
                    t.setAuxEffectSendLevel(BERU_REVERB_SEND_LEVEL)
                }
            }
        }
    }

    private fun releaseAudioEffectsLocked(t: AudioTrack?) {
        runCatching { t?.setAuxEffectSendLevel(0f) }
        runCatching { bassBoost?.enabled = false; bassBoost?.release() }
        bassBoost = null
        runCatching { presetReverb?.enabled = false; presetReverb?.release() }
        presetReverb = null
    }
}
