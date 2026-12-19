package com.anas.ai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.anas.ai.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * বিরু (Beru) মোডের এপিক ব্যাকগ্রাউন্ড মিউজিক (res/raw/beru_bgm.mp3) ও অডিও ডাকিং কন্ট্রোলার।
 * - সরাসরি R.raw ও getIdentifier দিয়ে রিসোর্স খুঁজে না পেলে ক্র্যাশ না করে Log.e দিয়ে নিরাপদভাবে স্কিপ করে।
 * - এন্ট্রি ভিডিও সাউন্ডসহ চলার সময় সাময়িকভাবে নিঃশব্দ (suppressed) থাকে এবং ভিডিও শেষ হলেই আবার বাজে।
 * - বিরু কথা বলার সময় বা মাইক্রোফোন সক্রিয় থাকলে ভলিউম 0.15f-এ ডাকে (0.12f-0.18f)।
 * - মোড পরিবর্তন করলে স্মুথ ফেড-আউট হয়ে বন্ধ হয়।
 */
class BeruBgmController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val lock = Any()
    private var player: MediaPlayer? = null
    private var fadeJob: Job? = null
    @Volatile private var currentVolume = 0f
    @Volatile private var isDucked = false
    @Volatile private var isSuppressed = false
    @Volatile private var pausedByLifecycle = false

    fun startIfAvailable(initiallyDucked: Boolean = false) {
        isDucked = initiallyDucked
        pausedByLifecycle = false
        fadeJob?.cancel()

        synchronized(lock) {
            val existing = player
            if (existing != null) {
                try {
                    if (!existing.isPlaying) existing.start()
                } catch (t: Throwable) {
                    Log.w(TAG, "Existing BGM resume failed: ${t.message}")
                }
                applyTargetVolume()
                return
            }
        }

        val resId = resolveBgmResId()
        if (resId == 0) {
            Log.e(TAG, "beru_bgm.mp3 not found in res/raw (resId=0); verify file permissions (644) and APK bundling.")
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                val afd = context.resources.openRawResourceFd(resId)
                if (afd != null) {
                    afd.use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                } else {
                    Log.e(TAG, "openRawResourceFd returned null for resId=$resId")
                    release()
                    return
                }
                isLooping = true
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "beru_bgm MediaPlayer error: what=$what, extra=$extra")
                    releaseNow()
                    true
                }
                prepare()
                val startVol = if (isSuppressed) 0f else 0.04f
                currentVolume = startVol
                setVolume(startVol, startVol)
                start()
            }
            synchronized(lock) {
                player = mp
            }
            Log.i(TAG, "beru_bgm started (resId=$resId, suppressed=$isSuppressed, ducked=$isDucked)")
            applyTargetVolume()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start beru_bgm: ${t.message}", t)
            releaseNow()
        }
    }

    fun updateDucking(ducked: Boolean) {
        isDucked = ducked
        if (player == null) return
        applyTargetVolume()
    }

    /** এন্ট্রি ভিডিও সাউন্ডসহ চলার সময় BGM সাময়িকভাবে নিঃশব্দ রাখে। */
    fun setSuppressed(suppressed: Boolean) {
        isSuppressed = suppressed
        if (player == null) return
        applyTargetVolume()
    }

    fun pauseForLifecycle() {
        pausedByLifecycle = true
        fadeJob?.cancel()
        synchronized(lock) {
            try {
                if (player?.isPlaying == true) player?.pause()
            } catch (_: Throwable) {}
        }
    }

    fun resumeForLifecycle(ducked: Boolean) {
        pausedByLifecycle = false
        isDucked = ducked
        val hasPlayer = synchronized(lock) { player != null }
        if (hasPlayer) {
            synchronized(lock) {
                try {
                    if (player?.isPlaying == false) player?.start()
                } catch (_: Throwable) {}
            }
            applyTargetVolume()
        } else {
            startIfAvailable(initiallyDucked = ducked)
        }
    }

    fun fadeOutAndStop() {
        val mp = synchronized(lock) { player } ?: return
        fadeJob?.cancel()
        fadeJob = scope.launch {
            try {
                val startVol = currentVolume
                for (i in 1..10) {
                    val v = startVol * (1f - i / 10f)
                    currentVolume = v.coerceAtLeast(0f)
                    synchronized(lock) {
                        if (player === mp) mp.setVolume(currentVolume, currentVolume)
                    }
                    delay(45L)
                }
            } catch (_: Throwable) {
            } finally {
                releaseNow()
            }
        }
    }

    private fun fadeTo(target: Float, steps: Int, stepDelayMs: Long) {
        val mp = synchronized(lock) { player } ?: return
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val start = currentVolume
            for (i in 1..steps) {
                if (pausedByLifecycle) break
                val v = start + (target - start) * (i.toFloat() / steps.toFloat())
                currentVolume = v.coerceIn(0f, 1f)
                val ok = synchronized(lock) {
                    try {
                        if (player === mp) {
                            mp.setVolume(currentVolume, currentVolume)
                            true
                        } else {
                            false
                        }
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (!ok) break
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
        synchronized(lock) {
            try { player?.stop() } catch (_: Throwable) {}
            try { player?.release() } catch (_: Throwable) {}
            player = null
            currentVolume = 0f
        }
    }

    private fun resolveBgmResId(): Int {
        try {
            val field = R.raw::class.java.getField("beru_bgm")
            val id = field.getInt(null)
            if (id != 0) return id
        } catch (_: Throwable) {}
        return context.resources.getIdentifier("beru_bgm", "raw", context.packageName)
    }

    companion object {
        private const val TAG = "BeruBgm"
        const val DUCKED_VOLUME = 0.15f
        const val IDLE_VOLUME = 0.42f
    }
}
