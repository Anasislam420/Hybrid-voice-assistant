package com.anas.ai.voiceid

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

enum class OwnerVoiceSensitivity(
    val key: String,
    val labelBn: String,
    val minRawCosine: Float,
    val minAsNormScore: Float
) {
    RELAXED("relaxed", "হালকা (দূর থেকে/শোরগোলে সহজ)", 0.34f, 2.2f),
    BALANCED("balanced", "মাঝারি / প্রস্তাবিত (সুষম সুরক্ষা)", 0.42f, 3.0f),
    STRICT("strict", "কঠোর (আশেপাশের কণ্ঠ কঠোরভাবে বাদ)", 0.50f, 3.8f);

    companion object {
        fun fromKey(key: String?): OwnerVoiceSensitivity =
            entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

data class SpeakerMatchScore(
    val rawCosine: Float,
    val asNormScore: Float,
    val isOwner: Boolean,
    val usedCohort: Boolean
)

/**
 * `owner_cohort.bin` (ম্যাজিক `MAYACOH1`, 200 x 192 L2-normalized float32) লোডার এবং
 * Cosine Similarity + Adaptive S-Norm (AS-Norm) স্কোরার।
 */
class CohortScorer(private val cohortVectors: Array<FloatArray>) {

    val cohortCount: Int get() = cohortVectors.size
    val embeddingDim: Int get() = cohortVectors.firstOrNull()?.size ?: EXPECTED_DIM

    fun score(
        ownerEmbedding: FloatArray,
        probeEmbedding: FloatArray,
        sensitivity: OwnerVoiceSensitivity = OwnerVoiceSensitivity.BALANCED
    ): SpeakerMatchScore {
        val ownerNorm = l2Normalize(ownerEmbedding)
        val probeNorm = l2Normalize(probeEmbedding)
        val raw = dot(ownerNorm, probeNorm)

        if (cohortVectors.isEmpty() || ownerNorm.size != embeddingDim || probeNorm.size != embeddingDim) {
            return SpeakerMatchScore(
                rawCosine = raw,
                asNormScore = raw * 10f,
                isOwner = raw >= sensitivity.minRawCosine,
                usedCohort = false
            )
        }

        val (meanOwner, stdOwner) = adaptiveStats(ownerNorm)
        val (meanProbe, stdProbe) = adaptiveStats(probeNorm)
        val zOwner = (raw - meanOwner) / max(stdOwner, MIN_STD)
        val zProbe = (raw - meanProbe) / max(stdProbe, MIN_STD)
        val asNorm = 0.5f * (zOwner + zProbe)

        val matched = raw >= sensitivity.minRawCosine && asNorm >= sensitivity.minAsNormScore
        return SpeakerMatchScore(
            rawCosine = raw,
            asNormScore = asNorm,
            isOwner = matched,
            usedCohort = true
        )
    }

    private fun adaptiveStats(target: FloatArray): Pair<Float, Float> {
        val sims = FloatArray(cohortVectors.size)
        for (i in cohortVectors.indices) {
            sims[i] = dot(target, cohortVectors[i])
        }
        sims.sortDescending()
        val k = minOf(ADAPTIVE_TOP_K, sims.size)
        var sum = 0.0
        for (i in 0 until k) sum += sims[i]
        val mean = (sum / k).toFloat()
        var sq = 0.0
        for (i in 0 until k) {
            val d = sims[i] - mean
            sq += d * d
        }
        val std = sqrt((sq / k).coerceAtLeast(1e-8)).toFloat()
        return mean to std
    }

    companion object {
        private const val MAGIC = "MAYACOH1"
        const val EXPECTED_DIM = 192
        private const val ADAPTIVE_TOP_K = 100
        private const val MIN_STD = 1e-4f

        fun empty(): CohortScorer = CohortScorer(emptyArray())

        fun fromStream(input: InputStream): CohortScorer =
            fromBytes(input.readBytes())

        fun fromBytes(bytes: ByteArray): CohortScorer {
            require(bytes.size >= 16) { "Cohort file too small: ${bytes.size}" }
            val magic = String(bytes, 0, 8, Charsets.US_ASCII)
            require(magic == MAGIC) { "Invalid cohort magic: $magic" }

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(8)
            val count = bb.int
            val dim = bb.int
            require(count > 0 && dim == EXPECTED_DIM) { "Unexpected cohort shape: $count x $dim" }
            val expectedBytes = 16 + count * dim * 4
            require(bytes.size >= expectedBytes) {
                "Truncated cohort file: expected $expectedBytes, got ${bytes.size}"
            }

            val vectors = Array(count) {
                val row = FloatArray(dim)
                for (j in 0 until dim) {
                    row[j] = bb.float
                }
                l2NormalizeInPlace(row)
                row
            }
            return CohortScorer(vectors)
        }

        fun l2Normalize(vec: FloatArray): FloatArray {
            val copy = vec.copyOf()
            l2NormalizeInPlace(copy)
            return copy
        }

        fun l2NormalizeInPlace(vec: FloatArray) {
            var sumSq = 0.0
            for (v in vec) sumSq += v * v
            val norm = sqrt(sumSq)
            if (norm > 1e-12) {
                val inv = (1.0 / norm).toFloat()
                for (i in vec.indices) vec[i] *= inv
            }
        }

        fun averageAndNormalize(embeddings: List<FloatArray>): FloatArray? {
            if (embeddings.isEmpty()) return null
            val dim = embeddings.first().size
            if (dim == 0) return null
            val acc = FloatArray(dim)
            var count = 0
            for (emb in embeddings) {
                if (emb.size != dim) continue
                val norm = l2Normalize(emb)
                for (i in 0 until dim) acc[i] += norm[i]
                count++
            }
            if (count == 0) return null
            for (i in 0 until dim) acc[i] /= count.toFloat()
            l2NormalizeInPlace(acc)
            return acc
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            val n = minOf(a.size, b.size)
            var sum = 0f
            for (i in 0 until n) sum += a[i] * b[i]
            return sum
        }
    }
}
