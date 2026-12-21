package com.anas.ai

import com.anas.ai.audio.DualEchoCanceller
import com.anas.ai.audio.SmartTurnDetector
import com.anas.ai.wakeword.WakeWordSessionState
import com.anas.ai.wakeword.ZeroDropHandoffManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LowLatencyVoicePipelineTest {

    private fun synthPcm16(sampleRate: Int, durationMs: Int, amplitude: Float, freqHz: Double = 220.0): ByteArray {
        val count = sampleRate * durationMs / 1000
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            // Mix fundamental + 2nd harmonic so waveform resembles voiced speech ZCR
            val v = (0.7 * sin(2.0 * PI * freqHz * i / sampleRate) +
                0.3 * sin(2.0 * PI * freqHz * 2.1 * i / sampleRate)) * amplitude
            val s = (v.coerceIn(-1.0, 1.0) * 32767.0).toInt().coerceIn(-32768, 32767)
            out[2 * i] = (s and 0xFF).toByte()
            out[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun smartTurnDetectorTriggersFastTurnEndAfterCompleteUtterance() {
        val detector = SmartTurnDetector()
        val noiseFrame = synthPcm16(16_000, 40, amplitude = 0.004f, freqHz = 60.0)
        var t = 1000L
        repeat(5) {
            val vad = detector.processFrame(noiseFrame, t)
            assertFalse("Low ambient hum should not trigger speech", vad.isSpeech)
            t += 40L
        }

        // Complete ~480ms utterance (12 frames) with soft tail on last 2 frames
        val speechFrame = synthPcm16(16_000, 40, amplitude = 0.22f, freqHz = 185.0)
        val tailFrame = synthPcm16(16_000, 40, amplitude = 0.07f, freqHz = 165.0)
        repeat(10) {
            val vad = detector.processFrame(speechFrame, t)
            assertTrue("Voiced frame should trigger VAD", vad.isSpeech)
            t += 40L
        }
        repeat(2) {
            detector.processFrame(tailFrame, t)
            t += 40L
        }

        // At 200ms silence -> not yet ended
        val early = detector.evaluateTurnEnd(t + 160L)
        assertFalse(early.shouldTriggerThink)

        // At 280ms silence -> fast end-of-turn fires (< half of old 650ms delay)
        val done = detector.evaluateTurnEnd(t + 280L)
        assertTrue("Expected fast turn detection near 280ms", done.shouldTriggerThink)
        assertEquals(SmartTurnDetector.FAST_TURN_SILENCE_MS, done.appliedThresholdMs)

        // Should not re-trigger repeatedly for the same turn
        assertFalse(detector.evaluateTurnEnd(t + 360L).shouldTriggerThink)
    }

    @Test
    fun smartTurnDetectorHoldsBriefHesitationBeforeEndingTurn() {
        val detector = SmartTurnDetector()
        val speech = synthPcm16(16_000, 40, amplitude = 0.25f, freqHz = 210.0)
        var t = 2000L
        // Very short 120ms burst (3 frames -> utteranceMs = 80ms < SHORT_COMPLETE_MS)
        repeat(3) {
            detector.processFrame(speech, t)
            t += 40L
        }
        val lastVoice = t - 40L

        assertFalse("Short pause at 280ms should hold for continuation", detector.evaluateTurnEnd(lastVoice + 280L).shouldTriggerThink)
        val afterHold = detector.evaluateTurnEnd(lastVoice + SmartTurnDetector.HESITATION_TURN_SILENCE_MS)
        assertTrue(afterHold.shouldTriggerThink)
        assertEquals(SmartTurnDetector.HESITATION_TURN_SILENCE_MS, afterHold.appliedThresholdMs)
    }

    @Test
    fun dualEchoCancellerAttenuatesEchoAndDetectsNearEndDoubleTalk() {
        val aec = DualEchoCanceller()
        // Feed 320ms of 24kHz TTS playback
        val tts24k = synthPcm16(24_000, 320, amplitude = 0.35f, freqHz = 260.0)
        var now = 5000L
        aec.onPlaybackChunk24k(tts24k, now)

        // Simulate pure speaker echo picked up by mic (scaled 0.45 of ref, zero near-end speech)
        val echo16k = synthPcm16(16_000, 40, amplitude = 0.14f, freqHz = 260.0)
        var lastEchoRes = aec.processMicFrame(echo16k, now + 20L, isSpeakerOutputActive = true, headsetConnected = false)
        repeat(5) { idx ->
            lastEchoRes = aec.processMicFrame(echo16k, now + 40L * (idx + 1), isSpeakerOutputActive = true, headsetConnected = false)
        }
        assertFalse("Pure speaker echo should not trigger double-talk barge-in", lastEchoRes.isNearEndDoubleTalk)
        assertTrue("Software AEC should reduce echo RMS (${lastEchoRes.cleanRms} < ${lastEchoRes.rawRms})", lastEchoRes.cleanRms < lastEchoRes.rawRms)

        // Simulate near-end human barge-in over the speaker playback (strong uncorrelated speech)
        val loudNearSpeech = synthPcm16(16_000, 40, amplitude = 0.72f, freqHz = 340.0)
        val bargeRes = aec.processMicFrame(loudNearSpeech, now + 260L, isSpeakerOutputActive = true, headsetConnected = false)
        assertTrue("Strong near-end voice should trigger Double-Talk barge-in", bargeRes.isNearEndDoubleTalk)
    }

    @Test
    fun zeroDropHandoffManualConnectingPreservesPreRollOrder() {
        val mgr = ZeroDropHandoffManager(maxBufferedBytes = 32_000, chunkSizeBytes = 1280)
        val pre = ByteArray(2560) { 1 }
        val liveChunk = ByteArray(1280) { 2 }

        assertTrue(mgr.startManualConnecting(pre))
        assertEquals(WakeWordSessionState.CONNECTING, mgr.state)
        assertFalse(mgr.onAudioChunk(liveChunk) { })

        val sent = mutableListOf<Byte>()
        val flushed = mgr.onSetupComplete { chunk -> chunk.forEach { sent.add(it) } }
        assertEquals(3, flushed)
        assertEquals(3840, sent.size)
        assertEquals(1.toByte(), sent.first())
        assertEquals(2.toByte(), sent.last())
        assertEquals(WakeWordSessionState.SESSION, mgr.state)
    }
}
