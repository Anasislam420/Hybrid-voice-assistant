package com.anas.ai.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DualAecResult(
    val cleanedPcm: ByteArray,
    val cleanRms: Float,
    val rawRms: Float,
    val farEndRms: Float,
    val echoSuppressedDb: Float,
    val isNearEndDoubleTalk: Boolean
)

/**
 * ডুয়াল ইকো-ক্যান্সেলেশন ও ডাবল-টক ডিটেক্টর (Hardware AEC + Software NLMS Adaptive AEC + Double-Talk)।
 * - AudioPlayer-এর ২৪ kHz আউটপুট রেফারেন্স ১৬ kHz সার্কুলার বাফারে সংরক্ষণ করে।
 * - স্পিকারে AI কথা বলার সময় রেফারেন্সের সাথে ইকো টেইল মিলিয়ে NLMS ফিল্টারের মাধ্যমে অবশিষ্ট প্রতিধ্বনি দমন করে।
 * - ডাবল-টক ডিটেক্টর (Double-Talk) আসল ব্যবহারকারীর কণ্ঠ বনাম স্পিকারের ইকো আলাদা করে
 *   যাতে হেডফোন ছাড়াও তাৎক্ষণিক Full-Duplex Barge-in সম্ভব হয়।
 */
class DualEchoCanceller(
    private val neuralAec: DtlnAecRunner? = null
) {

    private val refLock = Any()
    private val aecLock = Any()

    // ১৬ kHz ১ সেকেন্ডের রেফারেন্স রিং বাফার (স্পিকার আউটপুট)
    private val refRing = FloatArray(REF_CAPACITY_SAMPLES)
    private var refWritePos = 0L
    @Volatile private var lastPlaybackMs = 0L

    // ৯৬-ট্যাপ (6ms) NLMS ফিল্টার + ডিসি/হাম হাই-পাস ফিল্টার স্টেট
    private val weights = FloatArray(FILTER_TAPS)
    private val micScratch = FloatArray(MAX_FRAME_SAMPLES)
    private val cleanScratch = FloatArray(MAX_FRAME_SAMPLES)
    private val outBytes = ByteArray(MAX_FRAME_SAMPLES * 2)
    private val lagWindowScratch = FloatArray(MAX_FRAME_SAMPLES + FILTER_TAPS)
    private var hpPrevIn = 0f
    private var hpPrevOut = 0f

    @Volatile
    private var smoothedFarEndRms = 0f

    fun reset() {
        synchronized(refLock) {
            refRing.fill(0f)
            refWritePos = 0L
            lastPlaybackMs = 0L
        }
        synchronized(aecLock) {
            weights.fill(0f)
            smoothedFarEndRms = 0f
            hpPrevIn = 0f
            hpPrevOut = 0f
        }
        neuralAec?.reset()
    }

    fun close() {
        neuralAec?.close()
    }

    /** AudioPlayer থেকে প্রতিটি ২৪ kHz PCM16 চাঙ্ক রেফারেন্স বাফারে যোগ করে (২৪→১৬ kHz লিনিয়ার রিস্যাম্পল)। */
    fun onPlaybackChunk24k(pcm24k: ByteArray, nowMs: Long = System.currentTimeMillis()) {
        val inSamples = pcm24k.size / 2
        if (inSamples < 2) return
        val outSamples = (inSamples * 2) / 3
        if (outSamples <= 0) return

        synchronized(refLock) {
            for (k in 0 until outSamples) {
                val srcPos = k * 1.5f
                val i0 = srcPos.toInt().coerceIn(0, inSamples - 1)
                val i1 = (i0 + 1).coerceIn(0, inSamples - 1)
                val frac = srcPos - i0
                val s0 = readPcmSample(pcm24k, i0)
                val s1 = readPcmSample(pcm24k, i1)
                val sample = s0 + (s1 - s0) * frac
                val idx = (refWritePos % REF_CAPACITY_SAMPLES).toInt()
                refRing[idx] = sample
                refWritePos++
            }
            lastPlaybackMs = nowMs
        }
    }

    /** প্লেব্যাক ফ্লাশ বা বন্ধ হলে রেফারেন্স ও ফিল্টার রিসেট করে। */
    fun onPlaybackFlushed() {
        synchronized(aecLock) {
            weights.fill(0f)
            smoothedFarEndRms = 0f
            hpPrevIn = 0f
            hpPrevOut = 0f
        }
        neuralAec?.reset()
    }

    /**
     * মাইকের ১৬ kHz ফ্রেম প্রসেস করে। হেডফোন যুক্ত থাকলে বা স্পিকার নীরব থাকলে মূল ফ্রেম অপরিবর্তিত থাকে।
     */
    fun processMicFrame(
        micPcm16k: ByteArray,
        nowMs: Long,
        isSpeakerOutputActive: Boolean,
        headsetConnected: Boolean
    ): DualAecResult {
        val rawRms = AudioRecorder.rawRms(micPcm16k)
        if (headsetConnected) {
            return DualAecResult(
                cleanedPcm = micPcm16k,
                cleanRms = rawRms,
                rawRms = rawRms,
                farEndRms = 0f,
                echoSuppressedDb = 0f,
                isNearEndDoubleTalk = rawRms >= HEADSET_BARGE_IN_RMS
            )
        }

        val inEchoWindow = isSpeakerOutputActive || (nowMs - lastPlaybackMs in 0..ECHO_TAIL_WINDOW_MS)
        if (!inEchoWindow) {
            smoothedFarEndRms *= 0.6f
            return DualAecResult(
                cleanedPcm = micPcm16k,
                cleanRms = rawRms,
                rawRms = rawRms,
                farEndRms = 0f,
                echoSuppressedDb = 0f,
                isNearEndDoubleTalk = false
            )
        }

        val n = min(micPcm16k.size / 2, MAX_FRAME_SAMPLES)
        if (n < 16) {
            return DualAecResult(micPcm16k, rawRms, rawRms, 0f, 0f, false)
        }

        synchronized(aecLock) {
            // ডিসি ও লো-ফ্রিকোয়েন্সি রুম হাম (৯০ Hz হাই-পাস) রিমুভাল
            for (i in 0 until n) {
                val x = readPcmSample(micPcm16k, i)
                val y = 0.965f * (hpPrevOut + x - hpPrevIn)
                hpPrevIn = x
                hpPrevOut = y
                micScratch[i] = y
            }

            // রেফারেন্স বাফার থেকে সাম্প্রতিক ২৩০ms ইকো উইন্ডো পড়া ও সেরা কো-রিলেশন ল্যাগ খোঁজা
            val recentFarRms: Float
            val bestLagSamples: Int
            val bestCorr: Float

            synchronized(refLock) {
                val available = min(refWritePos, REF_CAPACITY_SAMPLES.toLong()).toInt()
                if (available < n + FILTER_TAPS) {
                    return DualAecResult(
                        cleanedPcm = micPcm16k,
                        cleanRms = rawRms,
                        rawRms = rawRms,
                        farEndRms = 0f,
                        echoSuppressedDb = 0f,
                        isNearEndDoubleTalk = rawRms >= SPEAKER_FALLBACK_BARGE_IN_RMS
                    )
                }

                // ফ্রেম + সর্বোচ্চ ইকো ল্যাগ (১৬০ms = ২৫৬০ স্যাম্পল)
                val maxLag = min(MAX_ECHO_LAG_SAMPLES, available - n - FILTER_TAPS)
                var peakRefSq = 0.0
                for (i in 0 until min(available, n + maxLag)) {
                    val idx = ((refWritePos - 1 - i) % REF_CAPACITY_SAMPLES).toInt()
                    val v = refRing[idx]
                    peakRefSq += v * v
                }
                recentFarRms = sqrt(peakRefSq / max(1, min(available, n + maxLag))).toFloat()
                smoothedFarEndRms = max(recentFarRms, smoothedFarEndRms * 0.80f)

                var topCorr = 0f
                var topLag = 0
                val stepSamples = 32 // 2ms granularity
                var lag = 0
                while (lag <= maxLag) {
                    var dot = 0.0
                    var refPow = 0.0
                    var micPow = 0.0
                    val stepIdx = 4
                    var i = 0
                    while (i < n) {
                        val refPos = refWritePos - n - lag + i
                        val r = refRing[((refPos % REF_CAPACITY_SAMPLES) + REF_CAPACITY_SAMPLES).toInt() % REF_CAPACITY_SAMPLES]
                        val m = micScratch[i]
                        dot += m * r
                        refPow += r * r
                        micPow += m * m
                        i += stepIdx
                    }
                    val denom = sqrt(refPow * micPow) + 1e-9
                    val corr = (dot / denom).toFloat()
                    if (abs(corr) > abs(topCorr)) {
                        topCorr = corr
                        topLag = lag
                    }
                    lag += stepSamples
                }
                bestLagSamples = topLag
                bestCorr = abs(topCorr)

                val totalWin = n + FILTER_TAPS
                for (j in 0 until totalWin) {
                    val refPos = refWritePos - n - bestLagSamples - FILTER_TAPS + j
                    val idx = (((refPos % REF_CAPACITY_SAMPLES) + REF_CAPACITY_SAMPLES) % REF_CAPACITY_SAMPLES).toInt()
                    lagWindowScratch[j] = refRing[idx]
                }
            }

            if (smoothedFarEndRms < MIN_FAR_END_ACTIVE_RMS) {
                return DualAecResult(
                    cleanedPcm = micPcm16k,
                    cleanRms = rawRms,
                    rawRms = rawRms,
                    farEndRms = smoothedFarEndRms,
                    echoSuppressedDb = 0f,
                    isNearEndDoubleTalk = rawRms >= 0.025f
                )
            }

            // ডাবল-টক (Geigel-অনুপ্রাণিত + কোরিলেশন) যাচাই:
            // স্পিকারে ইকো সাধারণত রেফারেন্সের সাথে উচ্চ কোরিলেশন দেখায় এবং অ্যাম্প্লিটিউড সীমিত থাকে;
            // আসল মানুষের কণ্ঠ ঢুকলে কোরিলেশন কমে ও এনার্জি ইকো অনুমানের চেয়ে অনেক বাড়ে।
            val echoFloor = max(0.018f, smoothedFarEndRms * 0.76f)
            val likelyDoubleTalk = (rawRms > echoFloor * 1.95f && bestCorr < 0.58f) ||
                (rawRms > echoFloor * 2.40f)

            var cleanSumSq = 0.0
            val useNeural = neuralAec?.isAvailable == true
            if (useNeural) {
                val micFrame = FloatArray(n) { micScratch[it] }
                val farFrame = FloatArray(n) { lagWindowScratch[FILTER_TAPS + it] }
                val neuralOut = neuralAec!!.process(micFrame, farFrame)
                for (i in 0 until n) {
                    val v = neuralOut[i]
                    cleanScratch[i] = v
                    cleanSumSq += v * v
                }
            } else {
                // ৯৬-ট্যাপ (6ms) NLMS ফিল্টার চালানো (DTLN-AEC না থাকলে ফ্যালব্যাক)
                for (i in 0 until n) {
                    var echoEst = 0.0
                    var refNorm = 1e-4
                    val base = i + FILTER_TAPS
                    for (k in 0 until FILTER_TAPS) {
                        val r = lagWindowScratch[base - k]
                        echoEst += weights[k] * r
                        refNorm += r * r
                    }
                    val err = (micScratch[i] - echoEst).toFloat()
                    cleanScratch[i] = err
                    cleanSumSq += err * err

                    // শুধু পরিষ্কার সিঙ্গেল-টক ইকোর সময় ওয়েট আপডেট (ডাবল-টকে ফ্রিজ)
                    if (!likelyDoubleTalk && bestCorr > 0.18f) {
                        val mu = NLMS_STEP_SIZE / refNorm.toFloat()
                        for (k in 0 until FILTER_TAPS) {
                            val r = lagWindowScratch[base - k]
                            weights[k] = (weights[k] + mu * err * r).coerceIn(-1.5f, 1.5f)
                        }
                    }
                }
            }

            var cleanRms = sqrt(cleanSumSq / n).toFloat()
            val erle = if (cleanRms > 1e-5f) rawRms / cleanRms else 1f

            // উচ্চ ভলিউমে স্পিকার ইকো থাকলেও ভুল Barge-in রোধে ERLE + কোরিলেশন-ভিত্তিক ডাবল-টক যাচাই
            val postDoubleTalk = likelyDoubleTalk ||
                (cleanRms > max(MIN_NEAR_END_DOUBLE_TALK_RMS, echoFloor * 1.45f) &&
                    (bestCorr < 0.62f || erle < 2.2f))
            if (!postDoubleTalk) {
                val gain = if (bestCorr > 0.55f) STRONG_RESIDUAL_ECHO_ATTENUATION else RESIDUAL_ECHO_ATTENUATION
                for (i in 0 until n) {
                    cleanScratch[i] *= gain
                }
                cleanRms *= gain
            }

            val outSlice = if (n * 2 == outBytes.size) outBytes.copyOf() else ByteArray(n * 2)
            for (i in 0 until n) {
                val s = (cleanScratch[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
                outSlice[2 * i] = (s and 0xFF).toByte()
                outSlice[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
            }

            val suppressedDb = if (cleanRms > 1e-5f && rawRms > cleanRms) {
                (20.0 * kotlin.math.log10((rawRms / cleanRms).toDouble())).toFloat()
            } else 0f

            return DualAecResult(
                cleanedPcm = outSlice,
                cleanRms = cleanRms,
                rawRms = rawRms,
                farEndRms = smoothedFarEndRms,
                echoSuppressedDb = suppressedDb,
                isNearEndDoubleTalk = postDoubleTalk && cleanRms >= MIN_NEAR_END_DOUBLE_TALK_RMS
            )
        }
    }

    private fun readPcmSample(pcm: ByteArray, sampleIndex: Int): Float {
        val idx = sampleIndex * 2
        val lo = pcm[idx].toInt() and 0xFF
        val hi = pcm[idx + 1].toInt()
        val s = (hi shl 8) or lo
        return (s / 32768f).coerceIn(-1f, 1f)
    }

    companion object {
        private const val SAMPLE_RATE_16K = 16_000
        private const val REF_CAPACITY_SAMPLES = SAMPLE_RATE_16K // 1 second reference @ 16 kHz
        private const val MAX_FRAME_SAMPLES = 1024
        private const val FILTER_TAPS = 96
        private const val MAX_ECHO_LAG_SAMPLES = 4000 // 250ms
        private const val ECHO_TAIL_WINDOW_MS = 260L
        private const val MIN_FAR_END_ACTIVE_RMS = 0.008f
        private const val MIN_NEAR_END_DOUBLE_TALK_RMS = 0.052f
        private const val HEADSET_BARGE_IN_RMS = 0.038f
        private const val SPEAKER_FALLBACK_BARGE_IN_RMS = 0.115f
        private const val NLMS_STEP_SIZE = 0.30f
        private const val RESIDUAL_ECHO_ATTENUATION = 0.20f
        private const val STRONG_RESIDUAL_ECHO_ATTENUATION = 0.12f
    }
}
