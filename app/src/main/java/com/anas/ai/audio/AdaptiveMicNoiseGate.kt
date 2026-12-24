package com.anas.ai.audio

import android.util.Log
import kotlin.math.log10
import kotlin.math.max

/**
 * মাইক নয়েজ ও দূরের ভয়েস ফিল্টার সেন্সিটিভিটি লেভেল।
 */
enum class MicNoiseGateLevel(
    val key: String,
    val labelBn: String,
    val staticThresholdDb: Float,
    val dynamicMarginDb: Float
) {
    LOW("LOW", "হালকা ফিল্টার (ডিফল্ট • নিরবচ্ছিন্ন লাইভ ভয়েস)", 1.6f, 1.2f),
    MEDIUM("MEDIUM", "মাঝারি ফিল্টার (দূরের নয়েজ কমাবে)", 5.5f, 2.8f),
    HIGH("HIGH", "কঠোর ফিল্টার (শুধু খুব কাছের কণ্ঠ)", 6.8f, 3.5f);

    companion object {
        fun fromKey(key: String?): MicNoiseGateLevel =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

data class NoiseGateDecision(
    val gateOpen: Boolean,
    val justOpened: Boolean,
    val justClosed: Boolean,
    val currentRmsDb: Float,
    val peakRmsDb: Float,
    val ambientNoiseFloorDb: Float,
    val effectiveThresholdDb: Float
)

/**
 * দূরের ভয়েস ও ব্যাকগ্রাউন্ড নয়েজ (ফ্যান, টিভি, পাশের মানুষের কথা) ফিল্টার করার জন্য
 * Peak RMS (dB) থ্রেশহোল্ড ও EMA ভিত্তিক Adaptive Noise Floor গেট।
 *
 * - Android SpeechRecognizer-এর `-2f..10f dB` স্কেল এবং SharedMicHub-এর `0..1` PCM16 RMS—দুইই সাপোর্ট করে।
 * - শান্ত সময়ে EMA দিয়ে `ambientNoiseFloor` মাপে এবং কার্যকর থ্রেশহোল্ড = `max(staticThresholdDb, ambientNoiseFloor + dynamicMarginDb)`।
 * - `peakRmsDb` কার্যকর থ্রেশহোল্ডের নিচে থাকলে দূরের আওয়াজ হিসেবে চুপচাপ ইগনোর করে।
 */
class AdaptiveMicNoiseGate(
    @Volatile var level: MicNoiseGateLevel = MicNoiseGateLevel.MEDIUM,
    @Volatile var hangoverMs: Long = DEFAULT_HANGOVER_MS
) {
    private val lock = Any()

    @Volatile
    var ambientNoiseFloorDb: Float = INITIAL_AMBIENT_FLOOR_DB
        private set

    @Volatile
    var peakRmsDb: Float = MIN_RMS_DB
        private set

    @Volatile
    var avgRmsDb: Float = MIN_RMS_DB
        private set

    @Volatile
    private var inSpeechTurn = false

    @Volatile
    private var lastTurnAccepted = false

    @Volatile
    private var gateOpen = false

    @Volatile
    private var lastAboveThresholdMs = 0L

    @Volatile
    private var speechSamplesCount = 0

    fun resetAll() {
        synchronized(lock) {
            ambientNoiseFloorDb = INITIAL_AMBIENT_FLOOR_DB
            resetTurnLocked()
        }
    }

    fun resetTurn() {
        synchronized(lock) {
            resetTurnLocked()
        }
    }

    private fun resetTurnLocked() {
        peakRmsDb = MIN_RMS_DB
        avgRmsDb = MIN_RMS_DB
        inSpeechTurn = false
        lastTurnAccepted = false
        gateOpen = false
        lastAboveThresholdMs = 0L
        speechSamplesCount = 0
    }

    fun currentEffectiveThresholdDb(): Float {
        val cfg = level
        return max(cfg.staticThresholdDb, ambientNoiseFloorDb + cfg.dynamicMarginDb)
    }

    /** SpeechRecognizer `onReadyForSpeech()` হুক: শান্ত অবস্থায় নয়েজ ফ্লোর পরিমাপ শুরু। */
    fun onReadyForSpeech() {
        resetTurn()
    }

    /** SpeechRecognizer `onBeginningOfSpeech()` হুক: আসল বক্তৃতা শুরু চিহ্নিত করা। */
    fun onBeginningOfSpeech() {
        synchronized(lock) {
            inSpeechTurn = true
            peakRmsDb = MIN_RMS_DB
            avgRmsDb = MIN_RMS_DB
            speechSamplesCount = 0
        }
    }

    /** SpeechRecognizer `onRmsChanged(rmsdB)` হুক: `-2f..10f dB` স্কেল থেকে পিক ও অ্যাডাপ্টিভ ফ্লোর আপডেট। */
    fun onRmsChanged(rmsDb: Float, nowMs: Long = System.currentTimeMillis()): NoiseGateDecision =
        evaluateDbInternal(rmsDb.coerceIn(MIN_RMS_DB, MAX_RMS_DB), nowMs)

    /** SharedMicHub PCM16 ফ্রেমের কাঁচা RMS (`0..1`) কে dB স্কেলে রূপান্তর করে মূল্যায়ন। */
    fun evaluatePcmFrame(rawRms: Float, nowMs: Long): NoiseGateDecision {
        val db = rmsToSpeechDb(rawRms)
        return evaluateDbInternal(db, nowMs)
    }

    /** ওয়েক-ওয়ার্ড প্রি-রোল অডিও থেকে শুরুতেই গেট ও নয়েজ রেফারেন্স প্রাইম করে। */
    fun seedFromWakePreRollRms(rawRms: Float, nowMs: Long) {
        val db = rmsToSpeechDb(rawRms)
        synchronized(lock) {
            peakRmsDb = max(peakRmsDb, max(db, currentEffectiveThresholdDb()))
            inSpeechTurn = true
            lastTurnAccepted = true
            gateOpen = true
            lastAboveThresholdMs = nowMs
        }
    }

    private fun evaluateDbInternal(currentDb: Float, nowMs: Long): NoiseGateDecision {
        synchronized(lock) {
            val effectiveThreshold = currentEffectiveThresholdDb()
            val aboveNow = currentDb >= effectiveThreshold

            if (!gateOpen && !inSpeechTurn && !aboveNow) {
                // শান্ত সময়ে (কথা শুরু হওয়ার আগে বা বিরতিতে) EMA দিয়ে ambientNoiseFloor আপডেট
                val alpha = if (currentDb < ambientNoiseFloorDb) EMA_ALPHA_DECAY else EMA_ALPHA_RISE
                ambientNoiseFloorDb = (ambientNoiseFloorDb * (1f - alpha) + currentDb * alpha)
                    .coerceIn(MIN_RMS_DB, MAX_AMBIENT_FLOOR_DB)
            }

            if (aboveNow || inSpeechTurn || gateOpen) {
                peakRmsDb = max(peakRmsDb, currentDb)
                speechSamplesCount++
                avgRmsDb = if (speechSamplesCount == 1) {
                    currentDb
                } else {
                    avgRmsDb * 0.85f + currentDb * 0.15f
                }
            }

            val wasOpen = gateOpen
            if (aboveNow) {
                gateOpen = true
                inSpeechTurn = true
                lastAboveThresholdMs = nowMs
                lastTurnAccepted = true
            } else if (gateOpen && nowMs - lastAboveThresholdMs > hangoverMs) {
                gateOpen = false
                inSpeechTurn = false
                safeLogD(
                    "Gate closed | level=${level.key}, ambientFloor=${fmt(ambientNoiseFloorDb)}dB, " +
                        "peakRms=${fmt(peakRmsDb)}dB, avgRms=${fmt(avgRmsDb)}dB, " +
                        "threshold=${fmt(effectiveThreshold)}dB -> ${if (peakRmsDb >= effectiveThreshold) "accepted" else "rejected"}"
                )
            }

            return NoiseGateDecision(
                gateOpen = gateOpen,
                justOpened = !wasOpen && gateOpen,
                justClosed = wasOpen && !gateOpen,
                currentRmsDb = currentDb,
                peakRmsDb = peakRmsDb,
                ambientNoiseFloorDb = ambientNoiseFloorDb,
                effectiveThresholdDb = effectiveThreshold
            )
        }
    }

    /**
     * `onResults()` বা ট্রান্সক্রিপ্ট আসার সময় পিক RMS কার্যকর থ্রেশহোল্ড পেরিয়েছিল কি না যাচাই করে।
     * নিচে থাকলে দূরের ভয়েস/নয়েজ হিসেবে ইগনোর করবে (`false`)।
     */
    fun shouldAcceptUtterance(sourceTag: String = "turn"): Boolean {
        synchronized(lock) {
            val effectiveThreshold = currentEffectiveThresholdDb()
            val accepted = lastTurnAccepted || peakRmsDb >= effectiveThreshold
            safeLogD(
                "$sourceTag | level=${level.key}, ambientFloor=${fmt(ambientNoiseFloorDb)}dB, " +
                    "peakRms=${fmt(peakRmsDb)}dB, threshold=${fmt(effectiveThreshold)}dB -> " +
                    if (accepted) "accepted" else "rejected"
            )
            return accepted
        }
    }

    private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.2f", v)

    private fun safeLogD(msg: String) {
        try {
            Log.d(TAG, msg)
        } catch (_: Throwable) {
            // Unit tests without Android Log mock
        }
    }

    companion object {
        private const val TAG = "AdaptiveMicNoiseGate"
        const val MIN_RMS_DB = -2.0f
        const val MAX_RMS_DB = 10.0f
        const val DEFAULT_STATIC_THRESHOLD_DB = 5.5f
        const val DEFAULT_DYNAMIC_MARGIN_DB = 2.8f
        const val DEFAULT_HANGOVER_MS = 1_400L

        private const val INITIAL_AMBIENT_FLOOR_DB = -0.5f
        private const val MAX_AMBIENT_FLOOR_DB = 6.5f
        private const val EMA_ALPHA_RISE = 0.04f
        private const val EMA_ALPHA_DECAY = 0.12f

        /**
         * ১৬ kHz PCM16 লিনিয়ার RMS (`0f..1f`) কে Android `SpeechRecognizer`-সমতুল্য `[-2f..10f dB]` স্কেলে রূপান্তর করে।
         * (নীরবতা ~-2dB, ফ্যান/দূরের নয়েজ ~1-3.5dB, কাছের স্পষ্ট কণ্ঠ >= 5.5dB)
         */
        fun rmsToSpeechDb(rms: Float): Float {
            if (rms <= 0.003f) return MIN_RMS_DB
            val dbfs = (20.0 * log10(rms.toDouble())).toFloat().coerceIn(-50f, -8f)
            val norm = (dbfs + 50f) / 42f // -50dBFS -> 0f, -8dBFS -> 1f
            return (MIN_RMS_DB + norm * (MAX_RMS_DB - MIN_RMS_DB)).coerceIn(MIN_RMS_DB, MAX_RMS_DB)
        }
    }
}
