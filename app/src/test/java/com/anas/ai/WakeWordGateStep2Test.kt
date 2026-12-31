package com.anas.ai

import com.anas.ai.voice.audio.AudioFrame
import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.wakeword.AdaptiveEnergyGate
import com.anas.ai.wakeword.OpenWakeWordEngine
import com.anas.ai.wakeword.WakeWordDetection
import com.anas.ai.wakeword.WakeWordEngine
import com.anas.ai.wakeword.WakeWordHubController
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WakeWordGateStep2Test {

    @Test fun adaptiveGateOpensOnSpeechAndHoldsForHangover() {
        val gate = AdaptiveEnergyGate(
            baseThresholdRms = 0.006f,
            adaptiveEnabled = true,
            hangoverMs = 1_000L,
            preRollBytes = 64_000
        )

        // Silence frames keep gate closed
        val d1 = gate.evaluate(0.001f, 100L)
        assertFalse(d1.isOpen)
        assertFalse(d1.justOpened)

        // Speech RMS opens gate
        val d2 = gate.evaluate(0.025f, 200L)
        assertTrue(d2.isOpen)
        assertTrue(d2.justOpened)

        // Drops below threshold: remains open during 1000ms hangover
        val d3 = gate.evaluate(0.001f, 800L)
        assertTrue(d3.isOpen)
        assertFalse(d3.justOpened)

        // After hangover (> 1200ms) -> closes
        val d4 = gate.evaluate(0.001f, 1_300L)
        assertFalse(d4.isOpen)
    }

    @Test fun gateOpenResetsEngineAndDeliversPreRollInExactOrder() {
        val recorder = AudioRecorder()
        val fakeEngine = RecordingWakeWordEngine()
        val gate = AdaptiveEnergyGate(baseThresholdRms = 0.010f, adaptiveEnabled = false, hangoverMs = 500L, preRollBytes = 2560)
        val hub = WakeWordHubController(recorder, fakeEngine, gate, enableBeepOnDetect = false)

        // Chunk 1 & 2: silence (1280 bytes each = 40ms)
        val chunk1 = ByteArray(1280) { 1 }
        val chunk2 = ByteArray(1280) { 2 }
        recorder.ringBuffer.write(chunk1)
        hub.handleAudioFrame(AudioFrame(chunk1, 0.01f, 0.002f, false), 100L)
        assertEquals(0, fakeEngine.resetCalls)
        assertEquals(0, fakeEngine.receivedStream.size())

        recorder.ringBuffer.write(chunk2)
        hub.handleAudioFrame(AudioFrame(chunk2, 0.01f, 0.002f, false), 140L)
        assertEquals(0, fakeEngine.resetCalls)
        assertEquals(0, fakeEngine.receivedStream.size())

        // Chunk 3: speech triggers gate open -> should reset once and deliver last 2560 bytes (chunk2 + chunk3) in order!
        val chunk3 = ByteArray(1280) { 3 }
        recorder.ringBuffer.write(chunk3)
        hub.handleAudioFrame(AudioFrame(chunk3, 0.2f, 0.030f, true), 180L)
        assertEquals(1, fakeEngine.resetCalls)
        assertArrayEquals(chunk2 + chunk3, fakeEngine.receivedStream.toByteArray())

        // Chunk 4: gate already open -> appends chunk4 with zero duplicates or gaps
        val chunk4 = ByteArray(1280) { 4 }
        recorder.ringBuffer.write(chunk4)
        hub.handleAudioFrame(AudioFrame(chunk4, 0.2f, 0.030f, true), 220L)
        assertEquals(1, fakeEngine.resetCalls)
        assertArrayEquals(chunk2 + chunk3 + chunk4, fakeEngine.receivedStream.toByteArray())
    }

    @Test fun poolCapacityExceedsTwoSecondPreRollBurst() {
        // 2s @ 16kHz / 1280 samples per frame = 25 frames
        assertTrue("POOL_CAPACITY (${OpenWakeWordEngine.POOL_CAPACITY}) must hold >= 25 pre-roll frames", OpenWakeWordEngine.POOL_CAPACITY >= 25)
    }

    @Test fun bypassGateStreamsDirectlyAndTracksPeakRms() {
        val recorder = AudioRecorder()
        val fakeEngine = RecordingWakeWordEngine()
        val gate = AdaptiveEnergyGate(baseThresholdRms = 0.50f, adaptiveEnabled = false) // high threshold
        val hub = WakeWordHubController(recorder, fakeEngine, gate, enableBeepOnDetect = false)
        hub.bypassGate = true

        val chunk = ByteArray(1280) { 7 }
        hub.handleAudioFrame(AudioFrame(chunk, 0.01f, 0.003f, false), 100L)
        assertTrue(hub.gateOpen)
        assertEquals(0.003f, hub.peakRms, 0.0001f)
        assertArrayEquals(chunk, fakeEngine.receivedStream.toByteArray())

        hub.resetStats()
        assertEquals(0f, hub.peakRms, 0.0001f)
        assertEquals(0, hub.detectionCount)
    }

    private class RecordingWakeWordEngine : WakeWordEngine {
        override val isReady: Boolean = true
        override val isRunning: Boolean = true
        var resetCalls = 0
        val receivedStream = ByteArrayOutputStream()

        override fun start(onDetected: (WakeWordDetection) -> Unit, onScore: ((Float) -> Unit)?) {}
        override fun processPcm16(pcm16Le: ByteArray, lengthBytes: Int) {
            receivedStream.write(pcm16Le, 0, lengthBytes)
        }
        override fun reset() {
            resetCalls++
            receivedStream.reset()
        }
        override fun stop() {}
        override fun close() {}
    }
}
