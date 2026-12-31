package com.anas.ai.voice.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.anas.ai.audio.CircularAudioRingBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JARVIS-Part-7 (`AudioRecorder.kt`) থেকে মাইগ্রেট করা অথরিটেটিভ লো-লেটেন্সি মাইক ক্যাপচার ইঞ্জিন।
 *
 * স্পেসিফিকেশন (মূল সোর্স থেকে যাচাইকৃত):
 * - Source: `VOICE_COMMUNICATION`
 * - Sample Rate: `16000 Hz`, Mono, 16-bit PCM
 * - Chunk Size: `20 ms / 640 bytes`
 * - Hardware FX: `AcousticEchoCanceler`, `NoiseSuppressor`, `AutomaticGainControl`
 *
 * ফিক্স করা সোর্স বাগসমূহ:
 * 1. Auto-recovery-এর পরে AEC/NS/AGC পুনরায় নতুন `audioSessionId`-তে যুক্ত করা হয়।
 * 2. এনরোলমেন্ট চলাকালীন ডুপ্লিকেট `AudioRecord` রোধে `acquireEnrollmentLock()` / `releaseEnrollmentLock()`।
 */
class AudioRecorder(
    private val onAudioChunk: (chunk: ByteArray, amplitude: Float, frequencyData: AudioFrequencyData) -> Unit = { _, _, _ -> }
) {
    companion object {
        private const val TAG = "AudioRecorder"
        const val SAMPLE_RATE = 16000
        const val RATE = SAMPLE_RATE
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Ultra-low latency 20ms chunk: 16000 samples/sec * 0.02s * 2 bytes/sample = 640 bytes
        const val CHUNK_SIZE_BYTES = 640
        const val MIN_BUFFER_BYTES = CHUNK_SIZE_BYTES
        const val ENERGY_GATE_RMS = 0.02f

        /** একক AudioRecord মালিকানা নিশ্চিত করতে এনরোলমেন্ট লক। */
        private val enrollmentActive = AtomicBoolean(false)

        fun isEnrollmentActive(): Boolean = enrollmentActive.get()

        fun acquireEnrollmentLock(): Boolean = enrollmentActive.compareAndSet(false, true)

        fun releaseEnrollmentLock() {
            enrollmentActive.set(false)
        }

        fun rawRms(bytes: ByteArray, length: Int = bytes.size): Float =
            AudioUtils.calculateRawRms(bytes, length)
    }

    /** ওয়েক-ওয়ার্ড প্রি-রোল ও স্পিকার ভেরিফিকেশনের জন্য হালকা রিং বাফার (ক্যাপচার লুপ ব্লক করে না)। */
    val ringBuffer = CircularAudioRingBuffer()

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var recordingJob: Job? = null
    private val isRecording = AtomicBoolean(false)
    val isMuted = AtomicBoolean(false)

    @Volatile
    var activeAudioSessionId: Int = -1
        private set

    @Volatile
    private var dynamicListener: ((ByteArray, Float, AudioFrequencyData) -> Unit)? = null

    fun setChunkListener(listener: ((ByteArray, Float, AudioFrequencyData) -> Unit)?) {
        dynamicListener = listener
    }

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (isRecording.get()) return true
        if (enrollmentActive.get()) {
            Log.w(TAG, "Cannot start AudioRecorder while owner voice enrollment holds the mic")
            return false
        }

        val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBufferSize == AudioRecord.ERROR || minBufferSize == AudioRecord.ERROR_BAD_VALUE) {
            Log.e(TAG, "Unable to get valid min buffer size")
            return false
        }

        val bufferSize = maxOf(minBufferSize * 4, 32000)

        return try {
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord initialization failed")
                record.release()
                return false
            }

            attachAudioEffects(record.audioSessionId)
            record.startRecording()
            audioRecord = record
            activeAudioSessionId = record.audioSessionId
            isRecording.set(true)

            recordingJob = scope.launch(Dispatchers.IO) {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (_: Exception) {}
                val buffer = ByteArray(CHUNK_SIZE_BYTES)
                var currentRecord: AudioRecord? = record
                while (isActive && isRecording.get()) {
                    var consecutiveErrors = 0
                    while (isActive && isRecording.get() && currentRecord != null) {
                        if (enrollmentActive.get()) {
                            delay(80)
                            continue
                        }
                        try {
                            val readBytes = currentRecord.read(buffer, 0, buffer.size)
                            if (readBytes > 0) {
                                consecutiveErrors = 0
                                val chunkCopy = buffer.copyOf(readBytes)
                                ringBuffer.write(chunkCopy)
                                val freq = AudioUtils.analyzeFrequency(chunkCopy, readBytes, SAMPLE_RATE)
                                val targetListener = dynamicListener ?: onAudioChunk
                                if (!isMuted.get()) {
                                    targetListener(chunkCopy, freq.amplitude, freq)
                                } else {
                                    targetListener(ByteArray(0), 0f, AudioFrequencyData())
                                }
                            } else if (readBytes < 0) {
                                consecutiveErrors++
                                Log.w(TAG, "AudioRecord read error code: $readBytes (error count: $consecutiveErrors)")
                                delay(40)
                                if (consecutiveErrors > 10 && isRecording.get()) {
                                    Log.e(TAG, "Consecutive AudioRecord read errors exceeded limit. Attempting auto-recovery...")
                                    break
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Exception during AudioRecord read loop: ${e.message}", e)
                            delay(50)
                        }
                    }

                    // Auto-recovery with hardware FX re-attachment (fixes bug #3!)
                    if (isActive && isRecording.get()) {
                        delay(400)
                        releaseAudioEffects()
                        try {
                            currentRecord?.release()
                        } catch (_: Exception) {}
                        activeAudioSessionId = -1
                        if (enrollmentActive.get()) {
                            delay(500)
                            continue
                        }
                        try {
                            val newRecord = AudioRecord(
                                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                                SAMPLE_RATE,
                                CHANNEL_CONFIG,
                                AUDIO_FORMAT,
                                bufferSize
                            )
                            if (newRecord.state == AudioRecord.STATE_INITIALIZED) {
                                attachAudioEffects(newRecord.audioSessionId)
                                newRecord.startRecording()
                                currentRecord = newRecord
                                audioRecord = newRecord
                                activeAudioSessionId = newRecord.audioSessionId
                                Log.i(TAG, "AudioRecord successfully auto-recovered with AEC/NS/AGC reattached!")
                            } else {
                                newRecord.release()
                                delay(1000)
                            }
                        } catch (reInitEx: Exception) {
                            Log.e(TAG, "AudioRecord auto-recovery failed: ${reInitEx.message}")
                            delay(1000)
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error starting AudioRecord: ${e.message}", e)
            releaseAudioEffects()
            false
        }
    }

    private fun attachAudioEffects(sessionId: Int) {
        releaseAudioEffects()
        if (AcousticEchoCanceler.isAvailable()) {
            try {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                Log.i(TAG, "Hardware AcousticEchoCanceler enabled on session $sessionId")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enable AcousticEchoCanceler: ${e.message}")
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            try {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                Log.i(TAG, "Hardware NoiseSuppressor enabled on session $sessionId")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enable NoiseSuppressor: ${e.message}")
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            try {
                automaticGainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                Log.i(TAG, "Hardware AutomaticGainControl enabled on session $sessionId")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enable AutomaticGainControl: ${e.message}")
            }
        }
    }

    private fun releaseAudioEffects() {
        try {
            echoCanceler?.release()
            noiseSuppressor?.release()
            automaticGainControl?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing audio effects: ${e.message}")
        } finally {
            echoCanceler = null
            noiseSuppressor = null
            automaticGainControl = null
        }
    }

    fun stop() {
        isRecording.set(false)
        recordingJob?.cancel()
        recordingJob = null
        activeAudioSessionId = -1
        releaseAudioEffects()
        try {
            audioRecord?.let {
                if (it.state == AudioRecord.STATE_INITIALIZED) {
                    it.stop()
                }
                it.release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping AudioRecord: ${e.message}")
        } finally {
            audioRecord = null
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted.set(muted)
    }

    fun isRunning(): Boolean = isRecording.get()
}
