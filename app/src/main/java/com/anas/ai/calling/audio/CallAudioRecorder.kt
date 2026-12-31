package com.anas.ai.calling.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import com.anas.ai.voice.audio.AudioRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max

data class AudioCaptureHealth(
    val initialized: Boolean,
    val aecAvailable: Boolean,
    val aecEnabled: Boolean,
    val nsAvailable: Boolean,
    val audioSourceUsed: String,
    val errorNote: String? = null
)

/**
 * Captures 16 kHz mono PCM16 audio via standard Android AudioRecord APIs
 * with bounded buffers, AEC/NS support, and clean lifecycle teardown.
 */
class CallAudioRecorder(private val context: Context) {

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var captureJob: Job? = null

    @Volatile
    var lastHealth: AudioCaptureHealth = AudioCaptureHealth(
        initialized = false,
        aecAvailable = AcousticEchoCanceler.isAvailable(),
        aecEnabled = false,
        nsAvailable = NoiseSuppressor.isAvailable(),
        audioSourceUsed = "NONE"
    )
        private set

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (captureJob?.isActive == true) return true
        if (!hasMicPermission()) {
            val msg = "RECORD_AUDIO permission missing"
            lastHealth = lastHealth.copy(initialized = false, errorNote = msg)
            onError(msg)
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(
            AudioRecorder.RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            val msg = "AudioRecord.getMinBufferSize failed ($minBuf)"
            lastHealth = lastHealth.copy(initialized = false, errorNote = msg)
            onError(msg)
            return false
        }

        val chunkBytes = (AudioRecorder.RATE / 1000) * 40 * 2 // 40ms @ 16kHz PCM16 = 1280 bytes
        val bufferSize = max(minBuf, chunkBytes * 4)

        var sourceName = "VOICE_COMMUNICATION"
        var rec = createRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, bufferSize)
        if (rec == null) {
            sourceName = "MIC"
            rec = createRecord(MediaRecorder.AudioSource.MIC, bufferSize)
        }

        if (rec == null) {
            val msg = "Failed to initialize AudioRecord on both VOICE_COMMUNICATION and MIC"
            lastHealth = lastHealth.copy(initialized = false, audioSourceUsed = "NONE", errorNote = msg)
            onError(msg)
            return false
        }

        val aecAvail = AcousticEchoCanceler.isAvailable()
        var aecOn = false
        if (aecAvail) {
            aec = try {
                AcousticEchoCanceler.create(rec.audioSessionId)?.also {
                    it.enabled = true
                    aecOn = it.enabled
                }
            } catch (_: Throwable) { null }
        }

        val nsAvail = NoiseSuppressor.isAvailable()
        if (nsAvail) {
            ns = try {
                NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true }
            } catch (_: Throwable) { null }
        }

        record = rec
        lastHealth = AudioCaptureHealth(
            initialized = true,
            aecAvailable = aecAvail,
            aecEnabled = aecOn,
            nsAvailable = nsAvail,
            audioSourceUsed = sourceName
        )

        try {
            rec.startRecording()
        } catch (t: Throwable) {
            stop()
            val msg = "startRecording failed: ${t.message}"
            lastHealth = lastHealth.copy(initialized = false, errorNote = msg)
            onError(msg)
            return false
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(chunkBytes)
            while (isActive) {
                val read = try {
                    rec.read(buf, 0, buf.size)
                } catch (t: Throwable) {
                    Log.w(TAG, "AudioRecord read exception", t)
                    -1
                }
                if (read > 0) {
                    onChunk(buf.copyOf(read))
                } else if (read < 0) {
                    onError("AudioRecord read error code: $read")
                    break
                }
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createRecord(source: Int, bufferSize: Int): AudioRecord? {
        return try {
            val rec = AudioRecord(
                source,
                AudioRecorder.RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec
            } else {
                rec.release()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        record?.let {
            try { it.stop() } catch (_: Throwable) {}
            try { it.release() } catch (_: Throwable) {}
        }
        record = null
        try { aec?.release() } catch (_: Throwable) {}
        aec = null
        try { ns?.release() } catch (_: Throwable) {}
        ns = null
    }

    companion object {
        private const val TAG = "CallAudioRecorder"
    }
}
