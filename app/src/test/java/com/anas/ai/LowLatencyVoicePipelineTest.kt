package com.anas.ai

import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.wakeword.WakeWordSessionState
import com.anas.ai.wakeword.ZeroDropHandoffManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowLatencyVoicePipelineTest {

    @Test
    fun newAudioRecorderUsesLowLatency20msChunks() {
        assertEquals(16_000, AudioRecorder.SAMPLE_RATE)
        assertEquals(640, AudioRecorder.CHUNK_SIZE_BYTES)
    }

    @Test
    fun zeroDropHandoffManualConnectingPreservesPreRollOrder() {
        val mgr = ZeroDropHandoffManager(maxBufferedBytes = 32_000, chunkSizeBytes = 640)
        val pre = ByteArray(1280) { 1 }
        val liveChunk = ByteArray(640) { 2 }

        assertTrue(mgr.startManualConnecting(pre))
        assertEquals(WakeWordSessionState.CONNECTING, mgr.state)
        assertFalse(mgr.onAudioChunk(liveChunk) { })

        val sent = mutableListOf<Byte>()
        val flushed = mgr.onSetupComplete { chunk -> chunk.forEach { sent.add(it) } }
        assertEquals(3, flushed)
        assertEquals(1920, sent.size)
        assertEquals(1.toByte(), sent.first())
        assertEquals(2.toByte(), sent.last())
        assertEquals(WakeWordSessionState.SESSION, mgr.state)
    }
}
