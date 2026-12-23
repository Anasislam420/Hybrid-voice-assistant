package com.anas.ai.voiceid

import android.content.Context
import android.content.res.AssetManager
import android.os.SystemClock
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs

data class SpeakerVerifyResult(
    val isOwner: Boolean,
    val rawCosine: Float,
    val asNormScore: Float,
    val inferenceMs: Long,
    val usedCohort: Boolean
)

/**
 * ReDimNet2 (`owner_voice_model.tflite`) + `owner_cohort.bin` রানার।
 * - ইনপুট শেপ: `[1, 47440]` FLOAT32 (16 kHz Mono PCM normalized to `[-1f, 1f]`)
 * - আউটপুট শেপ: `[1, 192]` FLOAT32 (L2-Normalized Speaker Embedding)
 */
class SpeakerModelRunner(private val context: Context) {

    private val appContext = context.applicationContext
    private val modelLock = Any()

    private var interpreter: Interpreter? = null
    private var cohortScorer: CohortScorer = CohortScorer.empty()
    private var loaded = false

    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(INPUT_SAMPLES * 4).order(ByteOrder.nativeOrder())
    private val outputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(EMBEDDING_DIM * 4).order(ByteOrder.nativeOrder())
    private val outputScratch = FloatArray(EMBEDDING_DIM)

    fun ensureLoaded(): Boolean {
        if (!OWNER_VOICE_MODEL_ENABLED) {
            // ভারী ReDimNet2 মডেল (~25.8 MB) সাময়িকভাবে APK থেকে বাদ দেওয়া হয়েছে
            return false
        }
        synchronized(modelLock) {
            if (loaded && interpreter != null) return true
            return try {
                val am = appContext.assets
                val modelBuf = mapAsset(am, MODEL_ASSET_PATH)
                val opts = Interpreter.Options().apply {
                    numThreads = 2
                }
                val tfl = Interpreter(modelBuf, opts)
                val cohort = runCatching {
                    am.open(COHORT_ASSET_PATH).use { CohortScorer.fromStream(it) }
                }.onFailure { err ->
                    Log.w(TAG, "Cohort load fallback (cosine only): ${err.message}")
                }.getOrElse { CohortScorer.empty() }

                interpreter = tfl
                cohortScorer = cohort
                loaded = true
                Log.i(TAG, "Owner voice model ready (cohort=${cohort.cohortCount}x${cohort.embeddingDim})")
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to load owner voice model: ${t.message}", t)
                closeLocked()
                false
            }
        }
    }

    fun extractEmbedding(pcm16Bytes: ByteArray): FloatArray? {
        if (pcm16Bytes.size < MIN_PCM_BYTES) return null
        val floats = pcm16ToModelFloats(pcm16Bytes)
        synchronized(modelLock) {
            if (!ensureLoaded()) return null
            val tfl = interpreter ?: return null
            inputBuffer.clear()
            inputBuffer.asFloatBuffer().put(floats)
            inputBuffer.rewind()

            outputBuffer.clear()
            tfl.run(inputBuffer, outputBuffer)
            outputBuffer.rewind()
            outputBuffer.asFloatBuffer().get(outputScratch)
            return CohortScorer.l2Normalize(outputScratch)
        }
    }

    fun enrollFromSamples(samplesPcm16: List<ByteArray>): FloatArray? {
        val embeddings = samplesPcm16.mapNotNull { extractEmbedding(it) }
        return CohortScorer.averageAndNormalize(embeddings)
    }

    fun verify(
        pcm16Bytes: ByteArray,
        ownerEmbedding: FloatArray,
        sensitivity: OwnerVoiceSensitivity
    ): SpeakerVerifyResult? {
        val t0 = SystemClock.elapsedRealtime()
        val probe = extractEmbedding(pcm16Bytes) ?: return null
        val match = cohortScorer.score(ownerEmbedding, probe, sensitivity)
        val dt = SystemClock.elapsedRealtime() - t0
        return SpeakerVerifyResult(
            isOwner = match.isOwner,
            rawCosine = match.rawCosine,
            asNormScore = match.asNormScore,
            inferenceMs = dt,
            usedCohort = match.usedCohort
        )
    }

    fun close() {
        synchronized(modelLock) {
            closeLocked()
        }
    }

    private fun closeLocked() {
        try { interpreter?.close() } catch (_: Throwable) {}
        interpreter = null
        cohortScorer = CohortScorer.empty()
        loaded = false
    }

    private fun mapAsset(assets: AssetManager, path: String): ByteBuffer {
        assets.openFd(path).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength
                )
            }
        }
    }

    companion object {
        private const val TAG = "SpeakerModelRunner"
        /** APK সাইজ কমানোর জন্য সাময়িকভাবে false রাখা হয়েছে; পরের বিল্ডে মডেল যুক্ত করে true করা হবে। */
        const val OWNER_VOICE_MODEL_ENABLED = false
        const val MODEL_ASSET_PATH = "speaker/owner_voice_model.tflite"
        const val COHORT_ASSET_PATH = "speaker/owner_cohort.bin"
        const val SAMPLE_RATE_HZ = 16_000
        const val INPUT_SAMPLES = 47_440
        const val INPUT_BYTES = INPUT_SAMPLES * 2
        const val EMBEDDING_DIM = 192
        const val MIN_PCM_BYTES = SAMPLE_RATE_HZ * 2 / 2 // 0.5s minimum

        /**
         * ১৬ kHz PCM16 লিটল-এন্ডিয়ান বাইট থেকে ঠিক [INPUT_SAMPLES] (47,440) স্যাম্পলের
         * `[-1f, 1f]` অ্যারে তৈরি করে। অডিও ২.৯৬৫ সেকেন্ডের কম হলে সক্রিয় কথা অংশটি
         * সুন্দরভাবে লুপ/রিপিট করে দেয় যাতে খালি সাইলেন্স মডেলের গুণমান নষ্ট না করে।
         */
        fun pcm16ToModelFloats(pcmBytes: ByteArray): FloatArray {
            val totalSamples = pcmBytes.size / 2
            val out = FloatArray(INPUT_SAMPLES)
            if (totalSamples <= 0) return out

            if (totalSamples >= INPUT_SAMPLES) {
                val startSample = totalSamples - INPUT_SAMPLES
                val startByte = startSample * 2
                for (i in 0 until INPUT_SAMPLES) {
                    val idx = startByte + i * 2
                    val lo = pcmBytes[idx].toInt() and 0xFF
                    val hi = pcmBytes[idx + 1].toInt()
                    val s = (hi shl 8) or lo
                    out[i] = (s / 32768f).coerceIn(-1f, 1f)
                }
                return out
            }

            // কম দৈর্ঘ্যের অডিও: শুরুর/শেষের নিঃশব্দ অংশ বাদ দিয়ে সক্রিয় অডিও লুপ করে 47,440 পূর্ণ করা
            val raw = FloatArray(totalSamples)
            for (i in 0 until totalSamples) {
                val idx = i * 2
                val lo = pcmBytes[idx].toInt() and 0xFF
                val hi = pcmBytes[idx + 1].toInt()
                val s = (hi shl 8) or lo
                raw[i] = (s / 32768f).coerceIn(-1f, 1f)
            }

            var firstVoiced = 0
            while (firstVoiced < totalSamples && abs(raw[firstVoiced]) < 0.008f) firstVoiced++
            var lastVoiced = totalSamples - 1
            while (lastVoiced > firstVoiced && abs(raw[lastVoiced]) < 0.008f) lastVoiced--

            val srcStart: Int
            val srcLen: Int
            if (lastVoiced - firstVoiced >= SAMPLE_RATE_HZ / 3) {
                srcStart = (firstVoiced - 800).coerceAtLeast(0)
                val srcEnd = (lastVoiced + 800).coerceAtMost(totalSamples)
                srcLen = (srcEnd - srcStart).coerceAtLeast(1)
            } else {
                srcStart = 0
                srcLen = totalSamples
            }

            for (i in 0 until INPUT_SAMPLES) {
                out[i] = raw[srcStart + (i % srcLen)]
            }
            return out
        }
    }
}
