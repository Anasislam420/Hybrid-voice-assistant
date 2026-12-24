package com.anas.ai.wakeword

/**
 * openWakeWord ডিটেকশন পাইপলাইনের কনফিগারেশন।
 * অফিসিয়াল openWakeWord স্পেক অনুযায়ী ১৬ kHz PCM16, 1280 sample (80ms) স্ট্রিমিং।
 */
data class WakeWordConfig(
    val modelName: String = "hey_anas",
    val threshold: Float = 0.35f,
    val consecutiveFrames: Int = 1,
    val cooldownMs: Long = 2_000L,
    val sampleRate: Int = 16_000,
    val frameSamples: Int = 1280,
    val melContextSamples: Int = 480, // 160 * 3 samples overlap context
    val melFramesPerChunk: Int = 8,
    val melBins: Int = 32,
    val embeddingWindowFrames: Int = 76,
    val embeddingDim: Int = 96,
    val classifierInputFrames: Int = 16,
    val warmupFrames: Int = 5,
    val numThreads: Int = 2,
    val minInferenceRms: Float = 0f,
) {
    init {
        require(threshold in 0f..1f) { "threshold must be in [0, 1]" }
        require(consecutiveFrames >= 1) { "consecutiveFrames must be >= 1" }
        require(cooldownMs >= 0L) { "cooldownMs must be >= 0" }
        require(frameSamples == 1280) { "openWakeWord requires 1280 samples (80ms) per frame" }
        require(minInferenceRms >= 0f) { "minInferenceRms must be >= 0" }
    }
}
