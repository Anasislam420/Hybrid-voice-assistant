package com.anas.ai.wakeword

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * অফিসিয়াল openWakeWord (`utils.py` & `model.py`) অনুযায়ী প্রি-অ্যালোকেটেড স্ট্রিমিং ফিচার পাইপলাইন।
 * কোনো হট-লুপ অ্যালোকেশন ছাড়াই:
 * 1) 1280 sample (80ms) + 480 sample পূর্ববর্তী কনটেক্সট = 1760 sample প্রস্তুত করে
 * 2) Melspectrogram আউটপুট (8 x 32) এ `x / 10.0f + 2.0f` স্কেলিং প্রয়োগ করে
 * 3) 76 x 32 স্লাইডিং মেল-উইন্ডো থেকে 96-dim এম্বেডিং নেয়
 * 4) 16 x 96 ফিচার-উইন্ডো ক্লাসিফায়ারে পাঠায় এবং warmup/patience/cooldown যাচাই করে।
 */
class OpenWakeWordFeaturePipeline(
    val config: WakeWordConfig = WakeWordConfig()
) {
    // 1760 float samples: [0..479] = previous context, [480..1759] = current 1280 samples
    val melInputFloats = FloatArray(config.melContextSamples + config.frameSamples)
    val melInputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(melInputFloats.size * 4).order(ByteOrder.nativeOrder())

    // Sliding 76 x 32 melspectrogram window (initialized to 1.0f matching np.ones((76, 32)))
    val melWindow = Array(config.embeddingWindowFrames) { FloatArray(config.melBins) { 1.0f } }
    val embeddingInputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(config.embeddingWindowFrames * config.melBins * 4)
            .order(ByteOrder.nativeOrder())

    // Sliding 16 x 96 embedding feature window
    val featureWindow = Array(config.classifierInputFrames) { FloatArray(config.embeddingDim) }
    val classifierInputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(config.classifierInputFrames * config.embeddingDim * 4)
            .order(ByteOrder.nativeOrder())

    // Output ByteBuffers reused across frames (zero hot-loop allocation, singleton-dim agnostic)
    val melOutputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(config.melFramesPerChunk * config.melBins * 4)
            .order(ByteOrder.nativeOrder())
    val melOutputFloats = FloatArray(config.melFramesPerChunk * config.melBins)

    val embeddingOutputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(config.embeddingDim * 4)
            .order(ByteOrder.nativeOrder())
    val embeddingOutputFloats = FloatArray(config.embeddingDim)

    val classifierOutputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())

    private var processedFrames = 0
    private var consecutiveHits = 0
    private var lastTriggerMs = 0L

    @Volatile
    var runtimeThreshold: Float = config.threshold

    fun reset() {
        melInputFloats.fill(0f)
        for (row in melWindow) row.fill(1.0f)
        for (row in featureWindow) row.fill(0f)
        processedFrames = 0
        consecutiveHits = 0
        lastTriggerMs = 0L
    }

    /**
     * নতুন 1280-sample ফ্রেম দিয়ে melInputByteBuffer (1760 float32) প্রস্তুত করে।
     * পূর্ববর্তী ফ্রেমের শেষ 480 sample কনটেক্সট হিসেবে সামনে রাখা হয়।
     */
    fun prepareMelInput(frame1280: FloatArray) {
        val ctxLen = config.melContextSamples
        val frameLen = config.frameSamples
        // Copy new 1280 samples after the 480-sample context
        System.arraycopy(frame1280, 0, melInputFloats, ctxLen, frameLen)

        melInputByteBuffer.clear()
        val fb = melInputByteBuffer.asFloatBuffer()
        fb.put(melInputFloats)
        melInputByteBuffer.rewind()

        // Shift last 480 samples into context slot for the NEXT frame
        System.arraycopy(melInputFloats, frameLen, melInputFloats, 0, ctxLen)
    }

    /**
     * melOutputByteBuffer (8 x 32) এ অফিসিয়াল স্কেলিং (`x / 10 + 2`) প্রয়োগ করে 76 x 32 স্লাইডিং উইন্ডো আপডেট করে
     * এবং embeddingInputByteBuffer প্রস্তুত করে।
     */
    fun updateMelWindowAndPrepareEmbeddingInput() {
        melOutputByteBuffer.rewind()
        melOutputByteBuffer.asFloatBuffer().get(melOutputFloats)

        val shift = config.melFramesPerChunk
        val keep = config.embeddingWindowFrames - shift
        // Shift existing rows left by 8 frames (swap references, zero allocation)
        for (i in 0 until keep) {
            val tmp = melWindow[i]
            melWindow[i] = melWindow[i + shift]
            melWindow[i + shift] = tmp
        }
        // Fill last 8 rows with transformed mel values: spec / 10f + 2f
        for (f in 0 until shift) {
            val dst = melWindow[keep + f]
            val base = f * config.melBins
            for (b in 0 until config.melBins) {
                dst[b] = melOutputFloats[base + b] / 10.0f + 2.0f
            }
        }

        embeddingInputByteBuffer.clear()
        val fb = embeddingInputByteBuffer.asFloatBuffer()
        for (r in 0 until config.embeddingWindowFrames) {
            fb.put(melWindow[r])
        }
        embeddingInputByteBuffer.rewind()
    }

    /**
     * embeddingOutputByteBuffer (96) দিয়ে 16 x 96 স্লাইডিং ফিচার উইন্ডো আপডেট করে
     * এবং classifierInputByteBuffer প্রস্তুত করে।
     */
    fun updateFeatureWindowAndPrepareClassifierInput() {
        embeddingOutputByteBuffer.rewind()
        embeddingOutputByteBuffer.asFloatBuffer().get(embeddingOutputFloats)

        val keep = config.classifierInputFrames - 1
        for (i in 0 until keep) {
            val tmp = featureWindow[i]
            featureWindow[i] = featureWindow[i + 1]
            featureWindow[i + 1] = tmp
        }
        val dst = featureWindow[keep]
        System.arraycopy(embeddingOutputFloats, 0, dst, 0, config.embeddingDim)

        classifierInputByteBuffer.clear()
        val fb = classifierInputByteBuffer.asFloatBuffer()
        for (r in 0 until config.classifierInputFrames) {
            fb.put(featureWindow[r])
        }
        classifierInputByteBuffer.rewind()
    }

    /**
     * warmup (প্রথম ৫ ফ্রেম), threshold, consecutiveFrames (patience) এবং cooldownMs যাচাই করে।
     * ট্রিগার হলে কার্যকর score রিটার্ন করে, অন্যথায় null।
     */
    fun evaluateScore(rawScore: Float, nowMs: Long): WakeWordDetection? {
        processedFrames++
        if (processedFrames <= config.warmupFrames) {
            return null
        }
        if (lastTriggerMs > 0L && nowMs - lastTriggerMs < config.cooldownMs) {
            consecutiveHits = 0
            return null
        }
        if (rawScore >= runtimeThreshold) {
            consecutiveHits++
        } else {
            consecutiveHits = 0
            return null
        }
        if (consecutiveHits < config.consecutiveFrames) {
            return null
        }
        lastTriggerMs = nowMs
        consecutiveHits = 0
        return WakeWordDetection(
            modelName = config.modelName,
            score = rawScore,
            timestampMs = nowMs
        )
    }
}
