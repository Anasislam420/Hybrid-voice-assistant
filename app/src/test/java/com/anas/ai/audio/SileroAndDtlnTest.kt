package com.anas.ai.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SileroAndDtlnTest {

    @Test
    fun dtlnFft512_roundTripsTimeSignalAccurately() {
        val original = FloatArray(DtlnAecRunner.BLOCK_LEN) { i ->
            0.6f * sin(2.0 * PI * 440.0 * i / 16_000.0).toFloat()
        }
        val re = original.copyOf()
        val im = FloatArray(DtlnAecRunner.BLOCK_LEN)

        DtlnAecRunner.fft512(re, im, inverse = false)
        DtlnAecRunner.fft512(re, im, inverse = true)

        var maxErr = 0f
        for (i in original.indices) {
            val err = abs(original[i] - re[i])
            if (err > maxErr) maxErr = err
        }
        assertTrue("FFT->IFFT max error too high: $maxErr", maxErr < 1e-4f)
    }

    @Test
    fun sileroVadRunner_withoutContext_isSafelyUnavailable() {
        val vad = SileroVadRunner(context = null)
        assertFalse(vad.isAvailable)
        assertEquals(-1f, vad.processPcm16(ByteArray(1280)))
    }

    @Test
    fun smartTurnDetector_fallsBackCleanlyWhenSileroUnavailable() {
        val detector = SmartTurnDetector(SileroVadRunner(context = null))
        val samples = FloatArray(640) { i -> 0.25f * sin(2.0 * PI * 260.0 * i / 16_000.0).toFloat() }
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = (samples[i] * 32767f).toInt().coerceIn(-32768, 32767)
            pcm[2 * i] = (s and 0xFF).toByte()
            pcm[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
        }
        val res = detector.processFrame(pcm, nowMs = 1_000L)
        assertTrue(res.isSpeech)
        detector.close()
    }
}
