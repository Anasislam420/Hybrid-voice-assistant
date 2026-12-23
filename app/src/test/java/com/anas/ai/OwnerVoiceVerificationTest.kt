package com.anas.ai

import com.anas.ai.voiceid.CohortScorer
import com.anas.ai.voiceid.OwnerVoiceSensitivity
import com.anas.ai.voiceid.OwnerVoiceStore
import com.anas.ai.voiceid.SpeakerModelRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class OwnerVoiceVerificationTest {

    @Ignore("owner_voice_model.tflite ও owner_cohort.bin সাময়িকভাবে APK থেকে বাদ দেওয়া হয়েছে")
    @Test
    fun bundledCohortAssetHasValidMayaCoh1HeaderAnd200x192Vectors() {
        val assetFile = listOf(
            File("src/main/assets/speaker/owner_cohort.bin"),
            File("app/src/main/assets/speaker/owner_cohort.bin")
        ).firstOrNull { it.exists() }
        assertNotNull("owner_cohort.bin must exist in assets/speaker/", assetFile)

        val scorer = CohortScorer.fromBytes(assetFile!!.readBytes())
        assertEquals(200, scorer.cohortCount)
        assertEquals(192, scorer.embeddingDim)
    }

    @Test
    fun syntheticCohortScorerAcceptsOwnerAndRejectsStrangerWithASNorm() {
        // 192-D: owner primarily along dim 0..3, cohorts distributed along dims 4..191
        val dim = CohortScorer.EXPECTED_DIM
        val owner = FloatArray(dim) { i -> if (i < 4) 1f else 0f }.let { CohortScorer.l2Normalize(it) }
        val ownerProbe = FloatArray(dim) { i ->
            when (i) {
                0, 1, 2 -> 0.9f
                3 -> 0.5f
                10 -> 0.1f
                else -> 0f
            }
        }.let { CohortScorer.l2Normalize(it) }

        val strangerProbe = FloatArray(dim) { i ->
            when (i) {
                0 -> 0.05f
                5, 6, 7 -> 0.8f
                else -> 0f
            }
        }.let { CohortScorer.l2Normalize(it) }

        val cohort = Array(120) { row ->
            val vec = FloatArray(dim) { col ->
                when (col) {
                    0 -> ((row % 5) - 2) * 0.03f
                    4 + (row % 180) -> 1f
                    4 + ((row + 37) % 180) -> 0.4f
                    else -> ((row + col) % 7 - 3) * 0.02f
                }
            }
            CohortScorer.l2Normalize(vec)
        }
        val scorer = CohortScorer(cohort)

        for (sens in OwnerVoiceSensitivity.entries) {
            val ownerRes = scorer.score(owner, ownerProbe, sens)
            assertTrue("Expected owner match under $sens (cos=${ownerRes.rawCosine}, as=${ownerRes.asNormScore})", ownerRes.isOwner)
            assertTrue(ownerRes.usedCohort)

            val strangerRes = scorer.score(owner, strangerProbe, sens)
            assertFalse("Expected stranger rejection under $sens (cos=${strangerRes.rawCosine}, as=${strangerRes.asNormScore})", strangerRes.isOwner)
            assertTrue(strangerRes.usedCohort)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun cohortScorerRejectsInvalidMagic() {
        val bb = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("BADMAGIC".toByteArray(Charsets.US_ASCII))
        bb.putInt(1)
        bb.putInt(192)
        CohortScorer.fromBytes(bb.array())
    }

    @Test
    fun averageAndNormalizeCombinesMultipleEnrollmentSamples() {
        val dim = 192
        val s1 = FloatArray(dim) { if (it == 0) 10f else if (it == 1) 2f else 0f }
        val s2 = FloatArray(dim) { if (it == 0) 5f else if (it == 1) -1f else 0f }
        val s3 = FloatArray(dim) { if (it == 0) 8f else if (it == 1) 1f else 0f }

        val merged = CohortScorer.averageAndNormalize(listOf(s1, s2, s3))
        assertNotNull(merged)
        assertEquals(dim, merged!!.size)

        var normSq = 0.0
        for (v in merged) normSq += v * v
        assertEquals(1.0, sqrt(normSq), 1e-4)
        assertTrue("Expected dominant component near dim 0", merged[0] > 0.95f)
        assertNull(CohortScorer.averageAndNormalize(emptyList()))
    }

    @Test
    fun pcm16ToModelFloatsHandlesExactShortAndLongInputs() {
        // Short 1.0s audio with leading/trailing silence and active middle tone
        val totalSamples = 16_000
        val shortPcm = ByteArray(totalSamples * 2)
        for (i in 4_000 until 12_000) {
            val sample = ((i % 40) * 500 - 10_000).coerceIn(-32768, 32767)
            shortPcm[i * 2] = (sample and 0xFF).toByte()
            shortPcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        val tiled = SpeakerModelRunner.pcm16ToModelFloats(shortPcm)
        assertEquals(SpeakerModelRunner.INPUT_SAMPLES, tiled.size)
        val nonZero = tiled.count { abs(it) > 0.01f }
        assertTrue("Tiled short audio should fill most of 47440 window, got nonZero=$nonZero", nonZero > 35_000)

        // Long 4.0s audio -> must take trailing 47,440 samples
        val longSamples = 64_000
        val longPcm = ByteArray(longSamples * 2)
        val tailStart = longSamples - SpeakerModelRunner.INPUT_SAMPLES
        for (i in tailStart until longSamples) {
            val sample = 16_384 // ~0.5f
            longPcm[i * 2] = (sample and 0xFF).toByte()
            longPcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        val trailing = SpeakerModelRunner.pcm16ToModelFloats(longPcm)
        assertEquals(SpeakerModelRunner.INPUT_SAMPLES, trailing.size)
        assertEquals(0.5f, trailing.first(), 1e-3f)
        assertEquals(0.5f, trailing.last(), 1e-3f)
    }

    @Test
    fun ownerVoiceStoreEncodeDecodeRoundTripsNormalizedVector() {
        val raw = FloatArray(192) { i -> (i + 1).toFloat() }
        val expected = CohortScorer.l2Normalize(raw)
        val encoded = OwnerVoiceStore.encodeFloatArray(expected)
        val decoded = OwnerVoiceStore.decodeFloatArray(encoded)
        assertNotNull(decoded)
        assertEquals(192, decoded!!.size)
        for (i in decoded.indices) {
            assertEquals(expected[i], decoded[i], 1e-5f)
        }
    }
}
