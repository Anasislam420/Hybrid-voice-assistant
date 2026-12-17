package com.anas.ai

import com.anas.ai.wakeword.AdaptiveEnergyGate
import com.anas.ai.wakeword.WakeWordConfig
import com.anas.ai.wakeword.WakeWordModelResolver
import com.anas.ai.wakeword.WakeWordSessionState
import com.anas.ai.wakeword.ZeroDropHandoffManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordBackgroundStep4Test {

    @Test fun tfliteMagicHeaderValidationWorks() {
        val valid = ByteArray(2048).apply {
            this[4] = 'T'.code.toByte()
            this[5] = 'F'.code.toByte()
            this[6] = 'L'.code.toByte()
            this[7] = '3'.code.toByte()
        }
        assertTrue(WakeWordModelResolver.isValidTfliteBytes(valid))

        val invalidSmall = valid.copyOf(100)
        assertFalse(WakeWordModelResolver.isValidTfliteBytes(invalidSmall))

        val invalidHeader = ByteArray(2048)
        assertFalse(WakeWordModelResolver.isValidTfliteBytes(invalidHeader))
    }

    @Test fun farFieldDefaultsAreConfigured() {
        val cfg = WakeWordConfig()
        assertEquals(0.35f, cfg.threshold, 0.001f)
        assertEquals(1, cfg.consecutiveFrames)

        val gate = AdaptiveEnergyGate()
        assertEquals(0.0025f, gate.baseThresholdRms, 0.0001f)
        assertEquals(1_800L, gate.hangoverMs)
    }

    @Test fun callPauseAndResumeReturnsToListening() {
        val handoff = ZeroDropHandoffManager()
        handoff.startListening()
        assertEquals(WakeWordSessionState.LISTENING, handoff.state)

        // Simulate session ended cleanly back to LISTENING after call release
        handoff.onSessionEnded(resumeListening = true)
        assertEquals(WakeWordSessionState.LISTENING, handoff.state)
    }
}
