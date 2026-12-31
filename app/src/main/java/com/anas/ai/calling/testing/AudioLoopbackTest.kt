package com.anas.ai.calling.testing

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.calling.audio.CallAudioRecorder
import com.anas.ai.calling.audio.CallAudioRouter
import com.anas.ai.calling.audio.VoiceActivityDetector
import com.anas.ai.calling.core.CallingConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin

data class AudioTestResult(
    val passed: Boolean,
    val peakLevel: Float,
    val sampleRateHz: Int = AudioRecorder.RATE,
    val channelConfig: String = "MONO PCM_16BIT",
    val bufferHealth: String = "Unknown",
    val aecStatus: String,
    val routeDescription: String = "Unknown",
    val signalDetectedInLoopback: Boolean = false,
    val detail: String
)

/**
 * Verifies LOCAL microphone capture, LOCAL speaker output (with Stop support),
 * and experimental LOCAL acoustic loopback on device.
 * Never confuses local loopback with successful third-party call audio transmission.
 */
class AudioLoopbackTest(
    private val context: Context,
    private val config: CallingConfiguration,
    private val recorder: CallAudioRecorder,
    private val router: CallAudioRouter
) {
    @Volatile
    private var activeTestTrack: AudioTrack? = null

    @Volatile
    private var playbackActive = false

    fun isPlaybackActive(): Boolean = playbackActive

    fun stopPlayback() {
        playbackActive = false
        activeTestTrack?.let { t ->
            try { t.stop() } catch (_: Throwable) {}
            try { t.release() } catch (_: Throwable) {}
        }
        activeTestTrack = null
        router.releaseRoute()
    }

    suspend fun runMicCaptureTest(
        scope: CoroutineScope,
        onLiveLevel: (Float) -> Unit = {}
    ): AudioTestResult = withContext(Dispatchers.IO) {
        if (!recorder.hasMicPermission()) {
            config.audioInputTestPassed = false
            return@withContext AudioTestResult(
                passed = false,
                peakLevel = 0f,
                bufferHealth = "Permission Missing",
                aecStatus = "Unknown",
                detail = "RECORD_AUDIO permission required (Local Microphone Test)"
            )
        }

        var maxLevel = 0f
        val chunks = AtomicInteger(0)
        var errMsg: String? = null

        val started = recorder.start(
            scope = scope,
            onChunk = { pcm ->
                chunks.incrementAndGet()
                val lvl = VoiceActivityDetector.computeNormalizedRms(pcm)
                if (lvl > maxLevel) maxLevel = lvl
                onLiveLevel(lvl)
            },
            onError = { errMsg = it }
        )

        if (!started) {
            config.audioInputTestPassed = false
            return@withContext AudioTestResult(
                passed = false,
                peakLevel = 0f,
                bufferHealth = "Init Failed",
                aecStatus = "Failed",
                detail = errMsg ?: "AudioRecord init failed"
            )
        }

        delay(1000)
        val health = recorder.lastHealth
        recorder.stop()
        onLiveLevel(0f)

        val aecStr = when {
            health.aecEnabled -> "Hardware AEC Active"
            health.aecAvailable -> "AEC Available (Disabled)"
            else -> "Hardware AEC Unsupported"
        }
        config.lastEchoCancellationStatus = aecStr

        val ok = errMsg == null && chunks.get() > 0 && health.initialized
        val bufHealth = if (ok) "Healthy (${chunks.get()} chunks / 40ms)" else (errMsg ?: "Buffer Starved (0 chunks)")
        config.audioInputTestPassed = ok

        AudioTestResult(
            passed = ok,
            peakLevel = maxLevel,
            sampleRateHz = AudioRecorder.RATE,
            channelConfig = "MONO PCM_16BIT",
            bufferHealth = bufHealth,
            aecStatus = aecStr,
            detail = if (ok) "Local Mic Test PASSED (${chunks.get()} chunks via ${health.audioSourceUsed})" else (errMsg ?: "No audio frames captured")
        )
    }

    suspend fun runSpeakerOutputTest(): AudioTestResult = withContext(Dispatchers.IO) {
        stopPlayback()
        val route = router.prepareSpeakerRoute {}
        val rate = 24_000
        val samples = rate // 1000ms 440Hz tone
        val pcm = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = (sin(2.0 * PI * 440.0 * i / rate) * 9000).toInt().toShort()
            pcm[2 * i] = (v.toInt() and 0xFF).toByte()
            pcm[2 * i + 1] = ((v.toInt() shr 8) and 0xFF).toByte()
        }

        val ok = try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            route.preferredSpeakerDevice?.let { if (!route.headsetConnected) track.setPreferredDevice(it) }
            activeTestTrack = track
            playbackActive = true
            track.write(pcm, 0, pcm.size)
            track.play()
            var elapsed = 0
            while (playbackActive && elapsed < 1050) {
                delay(50)
                elapsed += 50
            }
            stopPlayback()
            true
        } catch (t: Throwable) {
            stopPlayback()
            false
        }

        config.audioOutputTestPassed = ok
        AudioTestResult(
            passed = ok,
            peakLevel = if (ok) 0.5f else 0f,
            sampleRateHz = rate,
            channelConfig = "MONO PCM_16BIT",
            bufferHealth = if (ok) "Playback Completed" else "AudioTrack Failed",
            aecStatus = config.lastEchoCancellationStatus,
            routeDescription = route.activeRouteDescription,
            detail = if (ok) "Speaker Output PASSED via ${route.activeRouteDescription}" else "AudioTrack output failed"
        )
    }

    /**
     * Experimental Category E Local Acoustic Loopback Test:
     * Plays an 880Hz tone on the speaker while simultaneously recording on the microphone,
     * checking whether the microphone captures an acoustic rise during playback.
     */
    suspend fun runExperimentalAcousticLoopback(
        scope: CoroutineScope,
        onLiveLevel: (Float) -> Unit = {}
    ): AudioTestResult = withContext(Dispatchers.IO) {
        if (!recorder.hasMicPermission()) {
            config.fullDuplexTestPassed = false
            return@withContext AudioTestResult(
                passed = false, peakLevel = 0f, aecStatus = "Unknown",
                detail = "RECORD_AUDIO permission required"
            )
        }

        val route = router.prepareSpeakerRoute {}
        var baselinePeak = 0f
        var tonePeak = 0f
        var inToneWindow = false
        val chunks = AtomicInteger(0)
        var errMsg: String? = null

        val started = recorder.start(
            scope = scope,
            onChunk = { pcm ->
                chunks.incrementAndGet()
                val lvl = VoiceActivityDetector.computeNormalizedRms(pcm)
                onLiveLevel(lvl)
                if (inToneWindow) {
                    if (lvl > tonePeak) tonePeak = lvl
                } else {
                    if (lvl > baselinePeak) baselinePeak = lvl
                }
            },
            onError = { errMsg = it }
        )

        if (!started) {
            router.releaseRoute()
            config.fullDuplexTestPassed = false
            return@withContext AudioTestResult(
                passed = false, peakLevel = 0f, aecStatus = "Failed",
                detail = errMsg ?: "Microphone failed to start"
            )
        }

        // Measure 350ms baseline ambient noise
        delay(350)
        inToneWindow = true

        // Play 700ms 880Hz test tone via speaker
        val outRes = runSpeakerOutputTest()
        inToneWindow = false
        val health = recorder.lastHealth
        recorder.stop()
        onLiveLevel(0f)

        val signalDetected = tonePeak > 0.03f && (tonePeak > baselinePeak * 1.15f || tonePeak > 0.08f)
        val passed = errMsg == null && chunks.get() > 0 && outRes.passed && signalDetected
        config.fullDuplexTestPassed = passed
        config.audioInputTestPassed = errMsg == null && chunks.get() > 0
        config.audioOutputTestPassed = outRes.passed

        val aecStr = if (health.aecEnabled) "Hardware AEC Active" else "Hardware AEC Unsupported/Inactive"
        config.lastEchoCancellationStatus = aecStr

        AudioTestResult(
            passed = passed,
            peakLevel = tonePeak,
            sampleRateHz = AudioRecorder.RATE,
            channelConfig = "MONO PCM_16BIT",
            bufferHealth = "Chunks=${chunks.get()}, Baseline=${"%.3f".format(baselinePeak)}, TonePeak=${"%.3f".format(tonePeak)}",
            aecStatus = aecStr,
            routeDescription = route.activeRouteDescription,
            signalDetectedInLoopback = signalDetected,
            detail = "Local Loopback Only (NOT third-party call verification): SignalDetected=$signalDetected | Peak=${"%.3f".format(tonePeak)} | $aecStr"
        )
    }
}
