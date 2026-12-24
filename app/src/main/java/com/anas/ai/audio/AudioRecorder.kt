package com.anas.ai.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Shared Mic Hub থেকে নির্গত প্রতিটি অডিও ফ্রেমের মেটাডাটা। */
data class AudioFrame(
    val data: ByteArray,
    val visualLevel: Float,
    val rawRms: Float,
    val isAboveEnergyGate: Boolean,
)

/**
 * Shared Mic Hub:
 * মাইক্রোফোন → 16 kHz, mono, PCM 16-bit (VOICE_COMMUNICATION) + AEC/NS/AGC +
 * ৪ সেকেন্ডের Circular Ring Buffer + RMS >= 0.02f এনার্জি গেট + Dead Mic (৫ মিনিট) ডিটেকশন।
 */
class AudioRecorder {
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var job: Job? = null

    val ringBuffer = CircularAudioRingBuffer()

    @Volatile
    private var deadMicNotified = false

    @Volatile
    private var lastNonZeroRmsMs = 0L

    val activeAudioSessionId: Int
        get() = try { record?.audioSessionId ?: -1 } catch (_: Throwable) { -1 }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onChunk: (ByteArray, Float) -> Unit
    ): Boolean = startHub(scope, onDeadMic = {}) { frame ->
        onChunk(frame.data, frame.visualLevel)
    }

    @SuppressLint("MissingPermission")
    fun startHub(
        scope: CoroutineScope,
        audioSource: Int = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        onDeadMic: () -> Unit = {},
        onFrame: (AudioFrame) -> Unit
    ): Boolean {
        if (job?.isActive == true) return true
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val chunkBytes = RATE / 1000 * 40 * 2 // ৪০ মি.সে. (1280 bytes)
        val bufferSize = max(minBuf, MIN_BUFFER_BYTES)
        val rec = try {
            AudioRecord(
                audioSource,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true } }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching { NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true } }.getOrNull()
        }
        if (AutomaticGainControl.isAvailable()) {
            agc = runCatching { AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = true } }.getOrNull()
        }

        ringBuffer.clear()
        deadMicNotified = false
        lastNonZeroRmsMs = SystemClock.elapsedRealtime()
        var consecutiveZeroFrames = 0

        record = rec
        rec.startRecording()
        val tRecordStart = SystemClock.elapsedRealtime()
        Log.i(
            "AudioRecorder",
            "[SharedMicHub] Started at $tRecordStart ms | RATE=$RATE | buf=$bufferSize | aec=${aec?.enabled} ns=${ns?.enabled} agc=${agc?.enabled}"
        )

        job = scope.launch(Dispatchers.IO) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            val buf = ByteArray(chunkBytes)
            var firstChunkRead = false
            while (isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    val now = SystemClock.elapsedRealtime()
                    if (!firstChunkRead) {
                        firstChunkRead = true
                        Log.i("AudioRecorder", "[SharedMicHub] First chunk read at $now ms (startupDelay=${now - tRecordStart}ms)")
                    }
                    val data = buf.copyOf(n)
                    ringBuffer.write(data)

                    val rms = rawRms(data)
                    val visual = min(1f, rms * 5.0f)
                    val aboveGate = rms >= ENERGY_GATE_RMS

                    if (rms > 0.0f) {
                        lastNonZeroRmsMs = now
                        consecutiveZeroFrames = 0
                        deadMicNotified = false
                    } else {
                        consecutiveZeroFrames++
                        if (!deadMicNotified && (consecutiveZeroFrames >= DEAD_MIC_ZERO_FRAMES_40MS || now - lastNonZeroRmsMs >= DEAD_MIC_SILENCE_MS)) {
                            deadMicNotified = true
                            Log.w("AudioRecorder", "[SharedMicHub] Dead mic detected: 0.0f RMS frames=$consecutiveZeroFrames (${DEAD_MIC_SILENCE_MS / 1000}s)")
                            onDeadMic()
                        }
                    }

                    onFrame(
                        AudioFrame(
                            data = data,
                            visualLevel = visual,
                            rawRms = rms,
                            isAboveEnergyGate = aboveGate
                        )
                    )
                } else if (n < 0) {
                    break
                }
            }
        }
        return true
    }

    fun stop() {
        Log.i("AudioRecorder", "[SharedMicHub] Stopped at ${SystemClock.elapsedRealtime()} ms")
        job?.cancel()
        job = null
        record?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        record = null
        runCatching { aec?.enabled = false }
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.enabled = false }
        runCatching { ns?.release() }
        ns = null
        runCatching { agc?.enabled = false }
        runCatching { agc?.release() }
        agc = null
        ringBuffer.clear()
    }

    companion object {
        const val RATE = 16_000
        const val MIN_BUFFER_BYTES = 12_800
        const val ENERGY_GATE_RMS = 0.02f
        const val DEAD_MIC_SILENCE_MS = 5 * 60 * 1000L // 5 minutes
        const val DEAD_MIC_ZERO_FRAMES_40MS = 7_500 // 7,500 x 40ms (= 3,750 x 80ms) = 5 minutes

        /** 0..1 কাঁচা RMS মান (energy gate ও dead-mic ডিটেকশনের জন্য)। */
        fun rawRms(pcm: ByteArray): Float {
            val samples = pcm.size / 2
            if (samples == 0) return 0f
            var sum = 0.0
            for (i in 0 until samples) {
                val v = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toInt()
                sum += v.toDouble() * v
            }
            return (sqrt(sum / samples) / 32768.0).toFloat()
        }

        /** 0..1 স্তর (Orb-এর জন্য)। */
        fun level(pcm: ByteArray): Float = min(1f, rawRms(pcm) * 5.0f)
    }
}
