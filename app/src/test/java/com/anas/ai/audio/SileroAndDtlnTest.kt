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

    @Test
    fun dtlnResolveModelMapping_distinguishes512SignalFromLstmStateWithoutCollision() {
        val m1 = DtlnAecRunner.resolveModelMapping(
            inputs = listOf(
                DtlnAecRunner.TensorSpec(0, "serving_default_input_3:0", intArrayOf(1, 1, 257), 257),
                DtlnAecRunner.TensorSpec(1, "serving_default_input_5:0", intArrayOf(1, 2, 128, 2), 512),
                DtlnAecRunner.TensorSpec(2, "serving_default_input_4:0", intArrayOf(1, 1, 257), 257)
            ),
            outputs = listOf(
                DtlnAecRunner.TensorSpec(0, "StatefulPartitionedCall:0", intArrayOf(1, 1, 257), 257),
                DtlnAecRunner.TensorSpec(1, "StatefulPartitionedCall:1", intArrayOf(1, 2, 128, 2), 512)
            ),
            signalWidth = DtlnAecRunner.FFT_BINS,
            micNameHint = "input_3",
            lpbNameHint = "input_4"
        )
        assertEquals(0, m1.micInIdx)
        assertEquals(2, m1.lpbInIdx)
        assertEquals(1, m1.stateInIdx)
        assertEquals(0, m1.signalOutIdx)
        assertEquals(1, m1.stateOutIdx)

        // Stage 2: তিনটা ইনপুট এবং দুটো আউটপুট সবারই numElements == 512
        val m2 = DtlnAecRunner.resolveModelMapping(
            inputs = listOf(
                DtlnAecRunner.TensorSpec(0, "serving_default_input_7:0", intArrayOf(1, 1, 512), 512),
                DtlnAecRunner.TensorSpec(1, "serving_default_input_6:0", intArrayOf(1, 1, 512), 512),
                DtlnAecRunner.TensorSpec(2, "serving_default_input_8:0", intArrayOf(1, 2, 128, 2), 512)
            ),
            outputs = listOf(
                DtlnAecRunner.TensorSpec(0, "StatefulPartitionedCall:1", intArrayOf(1, 2, 128, 2), 512),
                DtlnAecRunner.TensorSpec(1, "StatefulPartitionedCall:0", intArrayOf(1, 1, 512), 512)
            ),
            signalWidth = DtlnAecRunner.BLOCK_LEN,
            micNameHint = "input_6",
            lpbNameHint = "input_7"
        )
        assertEquals(1, m2.micInIdx)
        assertEquals(0, m2.lpbInIdx)
        assertEquals(2, m2.stateInIdx)
        assertEquals(3, setOf(m2.micInIdx, m2.lpbInIdx, m2.stateInIdx).size)
        assertEquals(1, m2.signalOutIdx)
        assertEquals(0, m2.stateOutIdx)
    }
}
