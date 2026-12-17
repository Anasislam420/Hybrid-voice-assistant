package com.anas.ai.wakeword

/**
 * কনফিগারযোগ্য ও অ্যাডাপ্টিভ এনার্জি গেট (Hangover ও ~2s Pre-roll সহ)।
 *
 * - নীরবতার সময় ধীরগতিতে noise floor (EMA) পরিমাপ করে কার্যকর থ্রেশহোল্ড ঠিক করে
 * - RMS থ্রেশহোল্ড পেরোলে গেট খুলে দেয় (`justOpened = true`)
 * - শব্দের মাঝে ছোট বিরতিতে যেন গেট বন্ধ না হয় সেজন্য `hangoverMs` পর্যন্ত খোলা রাখে
 */
class AdaptiveEnergyGate(
    @Volatile var baseThresholdRms: Float = DEFAULT_BASE_THRESHOLD_RMS,
    @Volatile var adaptiveEnabled: Boolean = true,
    @Volatile var hangoverMs: Long = DEFAULT_HANGOVER_MS,
    val preRollBytes: Int = DEFAULT_PRE_ROLL_BYTES,
    private val noiseMultiplier: Float = 1.8f,
    private val maxAdaptiveThresholdRms: Float = 0.025f,
) {
    data class Decision(
        val isOpen: Boolean,
        val justOpened: Boolean,
        val effectiveThreshold: Float,
        val noiseFloor: Float,
    )

    @Volatile
    private var noiseFloor = baseThresholdRms * 0.5f

    @Volatile
    private var open = false

    @Volatile
    private var lastAboveMs = 0L

    fun reset() {
        open = false
        lastAboveMs = 0L
        noiseFloor = baseThresholdRms * 0.5f
    }

    fun currentThreshold(): Float {
        if (!adaptiveEnabled) return baseThresholdRms
        val adapted = noiseFloor * noiseMultiplier
        return adapted.coerceIn(baseThresholdRms, maxAdaptiveThresholdRms)
    }

    fun evaluate(rawRms: Float, nowMs: Long): Decision {
        val threshold = currentThreshold()
        val above = rawRms >= threshold

        // Update noise floor slowly only when gate is closed and signal is below threshold
        if (!open && !above && rawRms > 0f) {
            noiseFloor = noiseFloor * 0.96f + rawRms * 0.04f
        }

        val wasOpen = open
        if (above) {
            lastAboveMs = nowMs
            open = true
        } else if (open && nowMs - lastAboveMs > hangoverMs) {
            open = false
        }

        return Decision(
            isOpen = open,
            justOpened = !wasOpen && open,
            effectiveThreshold = threshold,
            noiseFloor = noiseFloor,
        )
    }

    companion object {
        const val DEFAULT_BASE_THRESHOLD_RMS = 0.0025f
        const val DEFAULT_HANGOVER_MS = 1_800L
        // ~2 seconds at 16 kHz, mono, PCM16 = 16,000 * 2 * 2 = 64,000 bytes
        const val DEFAULT_PRE_ROLL_BYTES = 64_000
    }
}
