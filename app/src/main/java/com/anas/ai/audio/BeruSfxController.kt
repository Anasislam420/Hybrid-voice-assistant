package com.anas.ai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log
import com.anas.ai.R
import java.util.concurrent.ConcurrentHashMap

/**
 * বিরু (Beru) মোডের ডায়নামিক SFX পুল (SoundPool):
 * বড় রেইড, হুমকি বা যুদ্ধের ডায়লগ চলাকালীন `res/raw/beru_sfx_thunder.mp3` বা
 * `res/raw/beru_sfx_burst.mp3` থাকলে কম ভলিউমে (0.30f) প্লে করে।
 * ফাইল না থাকলে ক্র্যাশ না করে নিরাপদে লগ করে স্কিপ করে।
 */
class BeruSfxController(private val context: Context) {

    enum class SfxCue { THUNDER, AURA_BURST }

    private var soundPool: SoundPool? = null
    private var thunderSoundId = 0
    private var burstSoundId = 0
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()
    private var initialized = false
    private var lastPlayedAtMs = 0L

    fun prepareIfAvailable() {
        if (initialized) return
        initialized = true

        val thunderRes = resolveRaw("beru_sfx_thunder")
        val burstRes = resolveRaw("beru_sfx_burst")
        if (thunderRes == 0 && burstRes == 0) {
            Log.i(TAG, "beru_sfx_thunder.mp3 / beru_sfx_burst.mp3 not found in res/raw; SFX pool disabled cleanly.")
            return
        }

        try {
            val pool = SoundPool.Builder()
                .setMaxStreams(2)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()

            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) loadedIds.add(sampleId)
            }

            if (thunderRes != 0) {
                thunderSoundId = pool.load(context, thunderRes, 1)
            } else {
                Log.i(TAG, "beru_sfx_thunder.mp3 not found in res/raw; thunder SFX skipped.")
            }
            if (burstRes != 0) {
                burstSoundId = pool.load(context, burstRes, 1)
            } else {
                Log.i(TAG, "beru_sfx_burst.mp3 not found in res/raw; aura burst SFX skipped.")
            }
            soundPool = pool
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize SoundPool for Beru SFX: ${t.message}")
            release()
        }
    }

    /**
     * বিরুর ডায়লগে যুদ্ধ/হুমকিমূলক কীওয়ার্ড থাকলে কুলডাউন মেনে হালকা SFX চালায়।
     * @return কোনো নাটকীয় কীওয়ার্ড শনাক্ত হয়ে ট্রিগার হয়েছে কি না (হ্যাপটিক পালসের জন্য)।
     */
    fun onBeruSpeechText(accumulatedTurnText: String): Boolean {
        val cue = classifyDramaticCue(accumulatedTurnText) ?: return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastPlayedAtMs < SFX_COOLDOWN_MS) return false
        lastPlayedAtMs = now

        prepareIfAvailable()
        val pool = soundPool ?: return true
        val targetId = when (cue) {
            SfxCue.THUNDER -> if (thunderSoundId != 0) thunderSoundId else burstSoundId
            SfxCue.AURA_BURST -> if (burstSoundId != 0) burstSoundId else thunderSoundId
        }
        if (targetId != 0 && loadedIds.contains(targetId)) {
            try {
                pool.play(targetId, DEFAULT_SFX_VOLUME, DEFAULT_SFX_VOLUME, 1, 0, 1.0f)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to play Beru SFX: ${t.message}")
            }
        }
        return true
    }

    fun resetTurnCooldown() {
        // Keep time-based cooldown so rapid consecutive turns don't overlap harshly
    }

    fun release() {
        try {
            soundPool?.release()
        } catch (_: Throwable) {}
        soundPool = null
        thunderSoundId = 0
        burstSoundId = 0
        loadedIds.clear()
        initialized = false
    }

    private fun resolveRaw(name: String): Int {
        try {
            val field = R.raw::class.java.getField(name)
            val id = field.getInt(null)
            if (id != 0) return id
        } catch (_: Throwable) {}
        return context.resources.getIdentifier(name, "raw", context.packageName)
    }

    companion object {
        private const val TAG = "BeruSfx"
        const val DEFAULT_SFX_VOLUME = 0.30f
        const val SFX_COOLDOWN_MS = 4_500L

        private val THUNDER_KEYWORDS = listOf(
            "রেইড", "ধ্বংস", "যুদ্ধ", "ডানজন", "বস মন্সটার", "raid", "destroy", "war"
        )
        private val BURST_KEYWORDS = listOf(
            "শত্রু", "কিয়েক", "হুমকি", "খতম", "মৃত্যু", "রক্ত", "শিকার", "নিশ্চিহ্ন"
        )

        fun classifyDramaticCue(text: String): SfxCue? {
            if (text.isBlank()) return null
            val lower = text.lowercase()
            if (THUNDER_KEYWORDS.any { lower.contains(it) }) return SfxCue.THUNDER
            if (BURST_KEYWORDS.any { lower.contains(it) }) return SfxCue.AURA_BURST
            return null
        }
    }
}
