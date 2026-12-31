package com.anas.ai

import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.audio.CircularAudioRingBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPipelinePhase1Test {

    @Test fun ringBufferDefaultCapacityIsFourSeconds16kPcm16() {
        assertEquals(128_000, CircularAudioRingBuffer.DEFAULT_4S_CAPACITY_BYTES)
    }

    @Test fun ringBufferWrapsAroundCorrectly() {
        val ring = CircularAudioRingBuffer(capacityBytes = 6)
        ring.write(byteArrayOf(1, 2, 3, 4))
        assertEquals(4, ring.size())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), ring.readAll())

        // Write 4 more bytes -> total 8 written into capacity 6 -> keeps last 6: [3, 4, 5, 6, 7, 8]
        ring.write(byteArrayOf(5, 6, 7, 8))
        assertEquals(6, ring.size())
        assertArrayEquals(byteArrayOf(3, 4, 5, 6, 7, 8), ring.readAll())
        assertArrayEquals(byteArrayOf(7, 8), ring.readLastBytes(2))

        ring.clear()
        assertEquals(0, ring.size())
    }

    @Test fun rawRmsAndEnergyGateBehavior() {
        val silence = ByteArray(1280) // all zeros
        assertEquals(0.0f, AudioRecorder.rawRms(silence), 0.0001f)
        assertFalse(AudioRecorder.rawRms(silence) >= AudioRecorder.ENERGY_GATE_RMS)

        // Create a 16-bit PCM signal with amplitude ~1000 (~0.0305 normalized RMS >= 0.02f)
        val loud = ByteArray(1280)
        for (i in 0 until 640) {
            val sample = if (i % 2 == 0) 1000 else -1000
            loud[2 * i] = (sample and 0xFF).toByte()
            loud[2 * i + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        val rms = AudioRecorder.rawRms(loud)
        assertTrue("Expected RMS >= 0.02f, got $rms", rms >= AudioRecorder.ENERGY_GATE_RMS)
    }
}
