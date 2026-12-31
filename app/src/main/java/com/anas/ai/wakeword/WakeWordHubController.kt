package com.anas.ai.wakeword

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log
import com.anas.ai.voice.audio.AudioFrame
import com.anas.ai.voice.audio.AudioRecorder
import kotlinx.coroutines.CoroutineScope

/**
 * SharedMicHub (AudioRecorder) + AdaptiveEnergyGate + WakeWordEngine সমন্বয়কারী।
 *
 * - AudioRecorder-এর ৪০ms চাঙ্ক সাইজ অপরিবর্তিত থাকে
 * - গেট বন্ধ থেকে খুললে (CLOSED -> OPEN) সাথে সাথে engine.reset() করে ~2s pre-roll ক্রমানুসারে দেয়
 * - ধাপ ২-এ ডিটেক্ট হলে শুধু Log + Beep (Gemini-তে কোনো ডেটা পাঠানো হয় না)
 */
class WakeWordHubController(
    private val recorder: AudioRecorder,
    private val engine: WakeWordEngine,
    val gate: AdaptiveEnergyGate = AdaptiveEnergyGate(),
    private val enableBeepOnDetect: Boolean = true,
) {
    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var bypassGate: Boolean = false

    @Volatile
    var detectionCount: Int = 0
        private set

    @Volatile
    var lastDetectionLatencyMs: Long = 0L
        private set

    @Volatile
    private var lastGateOpenedMs: Long = 0L

    @Volatile
    var lastRms: Float = 0f
        private set

    @Volatile
    var peakRms: Float = 0f
        private set

    @Volatile
    var lastScore: Float = 0f
        private set

    @Volatile
    var peakScore: Float = 0f
        private set

    @Volatile
    var gateOpen: Boolean = false
        private set

    fun resetStats() {
        detectionCount = 0
        peakRms = 0f
        peakScore = 0f
        lastDetectionLatencyMs = 0L
    }

    fun start(
        scope: CoroutineScope,
        audioSource: Int = android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        onTelemetry: ((rms: Float, gateOpen: Boolean, score: Float, detections: Int) -> Unit)? = null,
        onDetected: ((WakeWordDetection) -> Unit)? = null,
    ): Boolean {
        if (isRunning) return true
        gate.reset()
        engine.reset()

        engine.start(
            onDetected = { det ->
                detectionCount++
                lastDetectionLatencyMs = if (lastGateOpenedMs > 0L) (det.timestampMs - lastGateOpenedMs).coerceAtLeast(0L) else 0L
                Log.i(TAG, "Wake-word DETECTED: ${det.modelName} score=${det.score} latency=${lastDetectionLatencyMs}ms count=$detectionCount")
                if (enableBeepOnDetect) playDetectBeep()
                onDetected?.invoke(det)
                onTelemetry?.invoke(lastRms, gateOpen, lastScore, detectionCount)
            },
            onScore = { score ->
                lastScore = score
                if (score > peakScore) peakScore = score
                onTelemetry?.invoke(lastRms, gateOpen, score, detectionCount)
            }
        )

        recorder.setChunkListener { chunk, amp, _ ->
            if (chunk.isNotEmpty()) {
                val rawRms = AudioRecorder.rawRms(chunk)
                val frame = AudioFrame(
                    data = chunk,
                    visualLevel = amp,
                    rawRms = rawRms,
                    isAboveEnergyGate = rawRms >= AudioRecorder.ENERGY_GATE_RMS
                )
                handleAudioFrame(frame, SystemClock.elapsedRealtime())
                onTelemetry?.invoke(lastRms, gateOpen, lastScore, detectionCount)
            }
        }
        val ok = recorder.start(scope)
        if (!ok) {
            engine.stop()
            return false
        }
        isRunning = true
        return true
    }

    /**
     * টেস্টেবল হ্যান্ডলার: রিং বাফার থেকে ~2s pre-roll এবং ৪০ms চাঙ্ক ক্রমানুসারে ইঞ্জিনে পাঠায়।
     * (AudioRecorder.startHub আগেই frame.data রিং বাফারে লিখে তারপর onFrame কল করে,
     * তাই justOpened হলে readLastBytes(preRollBytes) দিয়েই কোনো ডুপ্লিকেট বা ফাঁক ছাড়া
     * বর্তমান চাঙ্কসহ ~2s প্রি-রোল পাওয়া যায়।)
     */
    internal fun handleAudioFrame(frame: AudioFrame, nowMs: Long) {
        lastRms = frame.rawRms
        if (frame.rawRms > peakRms) peakRms = frame.rawRms

        if (bypassGate) {
            gateOpen = true
            engine.processPcm16(frame.data, frame.data.size)
            return
        }

        val decision = gate.evaluate(frame.rawRms, nowMs)
        gateOpen = decision.isOpen

        if (decision.justOpened) {
            lastGateOpenedMs = nowMs
            engine.reset()
            val preRoll = recorder.ringBuffer.readLastBytes(gate.preRollBytes)
            if (preRoll.isNotEmpty()) {
                engine.processPcm16(preRoll, preRoll.size)
            }
        } else if (decision.isOpen) {
            engine.processPcm16(frame.data, frame.data.size)
        }
    }

    fun stop() {
        isRunning = false
        recorder.stop()
        engine.stop()
        gate.reset()
        gateOpen = false
    }

    private fun playDetectBeep() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "WakeWordHub"
    }
}
