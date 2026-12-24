package com.anas.ai

import com.anas.ai.audio.AdaptiveMicNoiseGate
import com.anas.ai.audio.MicNoiseGateLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveMicNoiseGateTest {

    @Test
    fun distantVoiceAndQuietFanStayRejectedWhileCloseVoiceOpensGate() {
        val gate = AdaptiveMicNoiseGate(level = MicNoiseGateLevel.MEDIUM, hangoverMs = 500L)
        gate.onReadyForSpeech()

        // শান্ত অবস্থায় হালকা ফ্যানের নয়েজ (~1.8 dB) দিয়ে ambientNoiseFloor গড়ে ওঠা
        repeat(10) { i ->
            val d = gate.onRmsChanged(1.8f, nowMs = 100L + i * 40L)
            assertFalse("Fan noise must not open gate", d.gateOpen)
        }

        // দূরের মানুষের কথা (4.4 dB < 5.5 dB static threshold) -> বাদ পড়বে
        val distant = gate.onRmsChanged(4.4f, nowMs = 600L)
        assertFalse(distant.gateOpen)
        assertFalse(gate.shouldAcceptUtterance("distant"))

        // কাছ থেকে স্পষ্ট কণ্ঠ (6.8 dB >= effective threshold) -> গেট খুলবে ও গৃহীত হবে
        gate.onBeginningOfSpeech()
        val close = gate.onRmsChanged(6.8f, nowMs = 700L)
        assertTrue(close.gateOpen)
        assertTrue(close.justOpened)
        assertTrue(gate.shouldAcceptUtterance("close"))
    }

    @Test
    fun adaptiveNoiseFloorRaisesThresholdDuringLoudAmbientEnvironment() {
        val gate = AdaptiveMicNoiseGate(level = MicNoiseGateLevel.MEDIUM)
        gate.onReadyForSpeech()

        // তুলনামূলক উচ্চ ব্যাকগ্রাউন্ড নয়েজ (4.0 dB) EMA-তে উঠলে
        // effectiveThreshold = max(5.5, floor + 2.8) > 5.5 হবে
        repeat(60) { i ->
            gate.onRmsChanged(4.0f, nowMs = i * 40L)
        }
        val effective = gate.currentEffectiveThresholdDb()
        assertTrue("Expected dynamic threshold > 5.5dB, got $effective", effective > 5.8f)

        // 5.6 dB সাধারণ স্ট্যাটিক সীমার উপরে হলেও উচ্চ অ্যাম্বিয়েন্ট নয়েজের কারণে বাদ পড়বে
        val borderline = gate.onRmsChanged(5.6f, nowMs = 3_000L)
        assertFalse(borderline.gateOpen)
        assertFalse(gate.shouldAcceptUtterance("loud_env_distant"))

        // 7.5 dB কাছের স্পষ্ট কথা গৃহীত হবে
        val closeClear = gate.onRmsChanged(7.5f, nowMs = 3_100L)
        assertTrue(closeClear.gateOpen)
        assertTrue(gate.shouldAcceptUtterance("loud_env_close"))
    }

    @Test
    fun pcmRmsConversionAndLevelPresetsBehaveAsExpected() {
        assertEquals(MicNoiseGateLevel.MEDIUM, MicNoiseGateLevel.fromKey(null))
        assertEquals(MicNoiseGateLevel.LOW, MicNoiseGateLevel.fromKey("low"))
        assertEquals(MicNoiseGateLevel.HIGH, MicNoiseGateLevel.fromKey("HIGH"))

        val silenceDb = AdaptiveMicNoiseGate.rmsToSpeechDb(0.002f)
        val distantDb = AdaptiveMicNoiseGate.rmsToSpeechDb(0.020f)
        val closeDb = AdaptiveMicNoiseGate.rmsToSpeechDb(0.080f)
        assertTrue(silenceDb < distantDb)
        assertTrue(distantDb < 5.5f)
        assertTrue(closeDb >= 5.5f)
        // LOW নয়েজ গেট লেভেল স্বাভাবিক কণ্ঠের জন্য কম রাখা হয়েছে
        assertTrue(MicNoiseGateLevel.LOW.staticThresholdDb <= 2.0f)
    }
}
