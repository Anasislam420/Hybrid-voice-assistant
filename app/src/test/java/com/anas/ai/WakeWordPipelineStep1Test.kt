package com.anas.ai

import com.anas.ai.wakeword.OpenWakeWordFeaturePipeline
import com.anas.ai.wakeword.WakeWordConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordPipelineStep1Test {

    @Test fun melContextPrependsLast480SamplesAcrossFrames() {
        val pipeline = OpenWakeWordFeaturePipeline(WakeWordConfig())
        val frame1 = FloatArray(1280) { it.toFloat() }
        pipeline.prepareMelInput(frame1)

        val fb1 = pipeline.melInputByteBuffer.asFloatBuffer()
        // First 480 samples are 0f context, followed by 0..1279
        assertEquals(0f, fb1.get(0), 0.001f)
        assertEquals(0f, fb1.get(479), 0.001f)
        assertEquals(0f, fb1.get(480), 0.001f)
        assertEquals(1279f, fb1.get(1759), 0.001f)

        // Second frame should have frame1[800..1279] in [0..479]
        val frame2 = FloatArray(1280) { 5000f + it }
        pipeline.prepareMelInput(frame2)
        val fb2 = pipeline.melInputByteBuffer.asFloatBuffer()
        assertEquals(800f, fb2.get(0), 0.001f)
        assertEquals(1279f, fb2.get(479), 0.001f)
        assertEquals(5000f, fb2.get(480), 0.001f)
    }

    @Test fun melScalingMatchesOfficialOpenWakeWordTransform() {
        val pipeline = OpenWakeWordFeaturePipeline(WakeWordConfig())
        // Set melScratch[0][0][0][0] = 20f -> 20/10 + 2 = 4.0f
        pipeline.melScratch[0][0][0][0] = 20.0f
        pipeline.melScratch[0][0][7][31] = -10.0f // -10/10 + 2 = 1.0f

        pipeline.updateMelWindowAndPrepareEmbeddingInput()

        // New 8 frames sit at rows 68..75 of the 76x32 melWindow
        assertEquals(4.0f, pipeline.melWindow[68][0], 0.0001f)
        assertEquals(1.0f, pipeline.melWindow[75][31], 0.0001f)
        // Earlier rows remain 1.0f
        assertEquals(1.0f, pipeline.melWindow[0][0], 0.0001f)
    }

    @Test fun warmupPatienceAndCooldownWorkCorrectly() {
        val cfg = WakeWordConfig(
            modelName = "hey_anas",
            threshold = 0.6f,
            consecutiveFrames = 2,
            cooldownMs = 1_000L,
            warmupFrames = 5
        )
        val pipeline = OpenWakeWordFeaturePipeline(cfg)

        // First 5 warmup frames must never trigger even with score 0.99f
        for (i in 1..5) {
            assertNull(pipeline.evaluateScore(0.99f, i * 80L))
        }

        // Single hit after warmup (patience=2) -> not yet
        assertNull(pipeline.evaluateScore(0.8f, 1_000L))
        // Second consecutive hit -> triggers!
        val det = pipeline.evaluateScore(0.85f, 1_080L)
        assertNotNull(det)
        assertEquals("hey_anas", det?.modelName)
        assertEquals(0.85f, det?.score ?: 0f, 0.001f)

        // During cooldown (within 1000ms of 1080ms) -> suppressed even with 2 hits
        assertNull(pipeline.evaluateScore(0.9f, 1_500L))
        assertNull(pipeline.evaluateScore(0.9f, 1_600L))

        // After cooldown (>= 2080ms) -> 2 hits trigger again
        assertNull(pipeline.evaluateScore(0.9f, 2_100L))
        assertNotNull(pipeline.evaluateScore(0.9f, 2_180L))
    }

    @Test fun testModelResourceIsPresentForParityTesting() {
        val stream = javaClass.classLoader?.getResourceAsStream("wakeword/hey_jarvis_v0.1.tflite")
        assertNotNull("hey_jarvis_v0.1.tflite should exist in test resources", stream)
        assertTrue((stream?.readBytes()?.size ?: 0) > 100_000)
    }
}
