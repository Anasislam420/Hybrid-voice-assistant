package com.anas.ai

import com.anas.ai.wakeword.WakeWordSessionState
import com.anas.ai.wakeword.ZeroDropHandoffManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ZeroDropHandoffStep3Test {

    @Test fun fullStateMachineTransitionsAndZeroNetworkBeforeWake() {
        val states = mutableListOf<WakeWordSessionState>()
        val mgr = ZeroDropHandoffManager(onStateChanged = { states.add(it) })
        val sent = ByteArrayOutputStream()

        assertEquals(WakeWordSessionState.OFF, mgr.state)
        assertFalse(mgr.onAudioChunk(ByteArray(1280) { 1 }) { sent.write(it) })
        assertEquals(0, sent.size())

        // OFF -> LISTENING
        assertTrue(mgr.startListening())
        assertEquals(WakeWordSessionState.LISTENING, mgr.state)
        assertFalse(mgr.onAudioChunk(ByteArray(1280) { 2 }) { sent.write(it) })
        assertEquals(0, sent.size()) // No audio leaves device before wake word

        // LISTENING -> DETECTED -> CONNECTING
        val preRoll = ByteArray(2560) { if (it < 1280) 10 else 11 }
        assertTrue(mgr.onWakeWordDetected(preRoll))
        assertEquals(WakeWordSessionState.CONNECTING, mgr.state)
        assertEquals(2560, mgr.bufferedByteCount())
        assertEquals(0, sent.size()) // Still buffered until setupComplete

        // Buffered during CONNECTING ("আলো জ্বালাও" spoken right after "Hey Anas")
        val cmdChunk1 = ByteArray(1280) { 12 }
        val cmdChunk2 = ByteArray(1280) { 13 }
        assertFalse(mgr.onAudioChunk(cmdChunk1) { sent.write(it) })
        assertFalse(mgr.onAudioChunk(cmdChunk2) { sent.write(it) })
        assertEquals(5120, mgr.bufferedByteCount())
        assertEquals(0, sent.size())

        // CONNECTING -> SESSION on setupComplete: flushes all in exact chronological order
        val flushed = mgr.onSetupComplete { sent.write(it) }
        assertEquals(4, flushed)
        assertEquals(WakeWordSessionState.SESSION, mgr.state)
        assertEquals(0, mgr.bufferedByteCount())

        // Subsequent live audio streams directly
        val liveChunk = ByteArray(1280) { 14 }
        assertTrue(mgr.onAudioChunk(liveChunk) { sent.write(it) })

        val expected = preRoll + cmdChunk1 + cmdChunk2 + liveChunk
        assertArrayEquals(expected, sent.toByteArray())

        // SESSION -> LISTENING (no drop back to OFF when wake-word enabled)
        mgr.onSessionEnded(resumeListening = true)
        assertEquals(WakeWordSessionState.LISTENING, mgr.state)

        // LISTENING -> OFF
        mgr.stopAll()
        assertEquals(WakeWordSessionState.OFF, mgr.state)

        assertEquals(
            listOf(
                WakeWordSessionState.LISTENING,
                WakeWordSessionState.DETECTED,
                WakeWordSessionState.CONNECTING,
                WakeWordSessionState.SESSION,
                WakeWordSessionState.LISTENING,
                WakeWordSessionState.OFF
            ),
            states
        )
    }

    @Test fun bufferOverflowDropsOldestChunksAndCapsMemory() {
        val mgr = ZeroDropHandoffManager(maxBufferedBytes = 2560, chunkSizeBytes = 1280)
        mgr.startListening()
        mgr.onWakeWordDetected(ByteArray(1280) { 1 }) // [1]

        val sent = ByteArrayOutputStream()
        mgr.onAudioChunk(ByteArray(1280) { 2 }) { sent.write(it) } // [1, 2]
        mgr.onAudioChunk(ByteArray(1280) { 3 }) { sent.write(it) } // drops [1] -> [2, 3]
        mgr.onAudioChunk(ByteArray(1280) { 4 }) { sent.write(it) } // drops [2] -> [3, 4]

        assertEquals(2, mgr.overflowDroppedChunks)
        assertEquals(2560, mgr.bufferedByteCount())

        mgr.onSetupComplete { sent.write(it) }
        assertArrayEquals(ByteArray(1280) { 3 } + ByteArray(1280) { 4 }, sent.toByteArray())
    }

    @Test fun connectionFailureClearsBufferAndReturnsToListening() {
        val mgr = ZeroDropHandoffManager()
        mgr.startListening()
        mgr.onWakeWordDetected(ByteArray(2560) { 5 })
        assertEquals(2560, mgr.bufferedByteCount())

        mgr.onConnectionFailedOrTimeout("timeout", resumeListening = true)
        assertEquals(WakeWordSessionState.LISTENING, mgr.state)
        assertEquals(0, mgr.bufferedByteCount())
        assertEquals("timeout", mgr.lastError)
    }
}
