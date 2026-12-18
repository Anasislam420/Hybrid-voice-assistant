package com.anas.ai.audio

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * বিরু (Beru) মোডের এপিক ব্যাকগ্রাউন্ড মিউজিক (res/raw/beru_bgm.mp3) ও অডিও ডাকিং কন্ট্রোলার।
 * - ফাইল না থাকলে ক্র্যাশ না করে লগ করে নিরাপদভাবে স্কিপ করে।
 * - বিরু কথা বলার সময় বা মাইক্রোফোন সক্রিয় থাকলে ভলিউম 0.14f-এ ডাকে (0.12f-0.18f)।
 * - মোড পরিবর্তন করলে স্মুথ ফেড-আউট হয়ে বন্ধ হয়।
 */
class BeruBgmController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var player: MediaPlayer? = null
    private var fadeJob: Job? = null
    private var currentVolume = 0f
    @Volatile private var isDucked = false
    @Volatile private var isSuppressed = false

    fun startIfAvailable(initiallyDucked: Boolean = false) {
        isDucked = initiallyDucked
        fadeJob?.cancel()
        if (player != null) {
            applyTargetVolume()
            return
        }

        val resId = context.resources.getIdentifier("beru_bgm", "raw", context.packageName)
        if (resId == 0) {
            Log.i(TAG, "beru_bgm.mp3 not found in res/raw; skipping BGM.")
            return
        }

        try {
            val mp = MediaPlayer.create(context, resId) ?: run {
                Log.w(TAG, "MediaPlayer.create returned null for beru_bgm.")
                return
            }
            mp.isLooping = true
            currentVolume = if (isSuppressed) 0f else 0.02f
            mp.setVolume(currentVolume, currentVolume)
            mp.start()
            player = mp
            applyTargetVolume()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to start beru_bgm: ${t.message}")
            releaseNow()
        }
    }

    fun updateDucking(ducked: Boolean) {
        isDucked = ducked
        if (player == null) return
        applyTargetVolume()
    }

    /** এন্ট্রি ভিডিও সাউন্ডসহ চলার সময় BGM সাময়িকভাবে নিঃশব্দ/বন্ধ রাখে। */
    fun setSuppressed(suppressed: Boolean) {
        isSuppressed = suppressed
        if (player == null) return
        applyTargetVolume()
    }

    fun fadeOutAndStop() {
        val mp = player ?: return
        fadeJob?.cancel()
        fadeJob = scope.launch {
            try {
                val startVol = currentVolume
                for (i in 1..10) {
                    val v = startVol * (1f - i / 10f)
                    currentVolume = v.coerceAtLeast(0f)
                    mp.setVolume(currentVolume, currentVolume)
                    delay(45L)
                }
            } catch (_: Throwable) {
            } finally {
                releaseNow()
            }
        }
    }

    private fun fadeTo(target: Float, steps: Int, stepDelayMs: Long) {
        val mp = player ?: return
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val start = currentVolume
            for (i in 1..steps) {
                val v = start + (target - start) * (i.toFloat() / steps.toFloat())
                currentVolume = v.coerceIn(0f, 1f)
                try {
                    mp.setVolume(currentVolume, currentVolume)
                } catch (_: Throwable) {
                    break
                }
                delay(stepDelayMs)
            }
        }
    }

    private fun applyTargetVolume() {
        val target = when {
            isSuppressed -> 0f
            isDucked -> DUCKED_VOLUME
            else -> IDLE_VOLUME
        }
        fadeTo(target, steps = 6, stepDelayMs = 35L)
    }

    fun releaseNow() {
        fadeJob?.cancel()
        fadeJob = null
        try {
            player?.stop()
        } catch (_: Throwable) {}
        try {
            player?.release()
        } catch (_: Throwable) {}
        player = null
        currentVolume = 0f
    }

    companion object {
        private const val TAG = "BeruBgm"
        const val DUCKED_VOLUME = 0.14f
        const val IDLE_VOLUME = 0.34f
    }
}
