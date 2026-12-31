package com.anas.ai.voice.speech

import android.util.Log
import com.anas.ai.voice.models.GeminiConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Recognizer
import kotlin.math.sqrt

data class VoiceMatchResult(
    val isMatch: Boolean,
    val distance: Float,
    val similarityPercent: Int,
    val threshold: Float,
    val hasExtractedVector: Boolean = true
)

/** বাহ্যিক `AppPreferences`-এর বদলে ANAS AI-এর জন্য হালকা প্রোফাইল অ্যাডাপ্টার ইন্টারফেস। */
interface OwnerVoiceProfileSource {
    val isOwnerVoiceEnabled: Boolean
    val ownerVoiceThreshold: Float
    fun hasOwnerVoiceProfile(): Boolean
    fun getOwnerVoiceProfile(): FloatArray?
    fun getOwnerVoiceSamples(): List<FloatArray>
}

/**
 * JARVIS-Part-7 (`OwnerVoiceManager.kt`) থেকে মাইগ্রেট করা স্পিকার ভেরিফিকেশন ইঞ্জিন।
 *
 * ফিক্স করা সোর্স বাগসমূহ:
 * - বাগ #1: `verifySpeakerAudioAsync()` `Dispatchers.Default`-এ চলে এবং সর্বোচ্চ ~3 সেকেন্ড
 *   (`MAX_VERIFY_PCM_BYTES = 96_000`) অডিও ব্যবহার করে — কখনো `AudioRecorder` IO থ্রেড ব্লক করে না।
 * - বাগ #4: একীভূত লিজ ডিউরেশন `GeminiConstants.OWNER_VOICE_LEASE_MS = 120_000L` (আগের 30s বনাম 120s অমিল ঠিক করা হয়েছে)।
 */
object OwnerVoiceManager {
    private const val TAG = "OwnerVoiceManager"

    const val DEFAULT_THRESHOLD = 0.70f
    const val STRICT_THRESHOLD = 0.62f
    const val RELAXED_THRESHOLD = 0.78f
    const val MAX_VERIFY_PCM_BYTES = 96_000 // ~3s @ 16kHz mono PCM16 (prevents unbounded heap growth)
    const val OWNER_VOICE_LEASE_MS = GeminiConstants.OWNER_VOICE_LEASE_MS

    fun calculateCosineDistance(v1: FloatArray, v2: FloatArray): Float {
        if (v1.isEmpty() || v2.isEmpty() || v1.size != v2.size) return 1.0f

        var dot = 0.0
        var norm1 = 0.0
        var norm2 = 0.0

        for (i in v1.indices) {
            val a = v1[i].toDouble()
            val b = v2[i].toDouble()
            dot += a * b
            norm1 += a * a
            norm2 += b * b
        }

        if (norm1 <= 0.0 || norm2 <= 0.0) return 1.0f

        val cosSim = (dot / (sqrt(norm1) * sqrt(norm2))).coerceIn(-1.0, 1.0)
        return (1.0 - cosSim).toFloat().coerceIn(0.0f, 2.0f)
    }

    fun distanceToSimilarityPercent(distance: Float): Int {
        val sim = (1.0f - (distance / 1.35f)) * 100f
        return sim.toInt().coerceIn(0, 100)
    }

    fun averageVectors(vectors: List<FloatArray>): FloatArray? {
        if (vectors.isEmpty()) return null
        val dim = vectors[0].size
        val avg = FloatArray(dim)

        for (vec in vectors) {
            if (vec.size != dim) continue
            for (i in 0 until dim) {
                avg[i] += vec[i]
            }
        }

        val count = vectors.size.toFloat()
        for (i in 0 until dim) {
            avg[i] /= count
        }

        var norm = 0.0
        for (v in avg) {
            norm += v.toDouble() * v.toDouble()
        }
        val sqrtNorm = sqrt(norm).toFloat()
        if (sqrtNorm > 0f) {
            for (i in 0 until dim) {
                avg[i] /= sqrtNorm
            }
        }

        return avg
    }

    @Synchronized
    fun extractSpeakerVector(pcmAudio: ByteArray): FloatArray? {
        val model = VoskModelManager.model
        val spkModel = VoskModelManager.speakerModel

        if (model == null || spkModel == null) {
            Log.w(TAG, "Cannot extract speaker vector: Vosk model or speaker model is not ready")
            return null
        }
        if (pcmAudio.size < 3200) {
            Log.w(TAG, "Audio buffer too short for speaker extraction (${pcmAudio.size} bytes)")
            return null
        }

        val bounded = if (pcmAudio.size > MAX_VERIFY_PCM_BYTES) {
            pcmAudio.copyOfRange(pcmAudio.size - MAX_VERIFY_PCM_BYTES, pcmAudio.size)
        } else {
            pcmAudio
        }

        var rec: Recognizer? = null
        return try {
            rec = Recognizer(model, 16000.0f, spkModel)
            var offset = 0
            val chunkSize = 4096
            while (offset < bounded.size) {
                val len = minOf(chunkSize, bounded.size - offset)
                rec.acceptWaveForm(bounded.copyOfRange(offset, offset + len), len)
                offset += len
            }

            val silencePadding = ByteArray(12800)
            rec.acceptWaveForm(silencePadding, silencePadding.size)

            val jsonStr = rec.finalResult
            if (jsonStr.isNullOrBlank()) return null

            val json = JSONObject(jsonStr)
            if (json.has("spk")) {
                val arr = json.getJSONArray("spk")
                val vector = FloatArray(arr.length()) { i -> arr.getDouble(i).toFloat() }
                if (vector.isNotEmpty()) vector else null
            } else {
                null
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error extracting speaker vector from PCM: ${e.message}", e)
            null
        } finally {
            try {
                rec?.close()
            } catch (_: Exception) {}
        }
    }

    fun verifySpeakerVector(currentVector: FloatArray, profileSource: OwnerVoiceProfileSource): VoiceMatchResult {
        val masterProfile = profileSource.getOwnerVoiceProfile()
        val sampleProfiles = profileSource.getOwnerVoiceSamples()
        val threshold = profileSource.ownerVoiceThreshold

        if ((masterProfile == null || masterProfile.isEmpty()) && sampleProfiles.isEmpty()) {
            return VoiceMatchResult(
                isMatch = true,
                distance = 0.0f,
                similarityPercent = 100,
                threshold = threshold
            )
        }

        var minDistance = 2.0f
        if (masterProfile != null && masterProfile.isNotEmpty()) {
            val d = calculateCosineDistance(currentVector, masterProfile)
            if (d < minDistance) minDistance = d
        }
        for (sample in sampleProfiles) {
            val d = calculateCosineDistance(currentVector, sample)
            if (d < minDistance) minDistance = d
        }

        return VoiceMatchResult(
            isMatch = minDistance <= threshold,
            distance = minDistance,
            similarityPercent = distanceToSimilarityPercent(minDistance),
            threshold = threshold
        )
    }

    fun verifySpeakerAudio(pcmAudio: ByteArray, profileSource: OwnerVoiceProfileSource): VoiceMatchResult {
        if (!profileSource.isOwnerVoiceEnabled || !profileSource.hasOwnerVoiceProfile()) {
            return VoiceMatchResult(
                isMatch = true,
                distance = 0.0f,
                similarityPercent = 100,
                threshold = profileSource.ownerVoiceThreshold
            )
        }

        val vector = extractSpeakerVector(pcmAudio)
            ?: return VoiceMatchResult(
                isMatch = false,
                distance = 1.0f,
                similarityPercent = 0,
                threshold = profileSource.ownerVoiceThreshold,
                hasExtractedVector = false
            )

        return verifySpeakerVector(vector, profileSource)
    }

    /** `Dispatchers.Default`-এ নিরাপদ অ্যাসিংক্রোনাস স্পিকার যাচাই (IO থ্রেড ব্লক করে না — বাগ #1 ফিক্স)। */
    suspend fun verifySpeakerAudioAsync(
        pcmAudio: ByteArray,
        profileSource: OwnerVoiceProfileSource
    ): VoiceMatchResult = withContext(Dispatchers.Default) {
        verifySpeakerAudio(pcmAudio, profileSource)
    }
}
