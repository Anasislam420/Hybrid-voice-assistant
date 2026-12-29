package com.anas.ai.gaming.ludo

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * লুডোর ১২টি গেম সাউন্ড ইফেক্ট (প্রত্যেকটি `res/raw/ludo_*.wav` রিসোর্সে ম্যাপ করা)।
 */
enum class LudoSoundEffect(
    val resName: String,
    val priority: Int,
    val baseGain: Float,
    val minIntervalMs: Long
) {
    DICE_ROLL("ludo_dice_roll", priority = 2, baseGain = 0.85f, minIntervalMs = 180L),
    DICE_RESULT("ludo_dice_result", priority = 2, baseGain = 0.72f, minIntervalMs = 120L),
    TOKEN_RELEASE("ludo_token_release", priority = 3, baseGain = 0.85f, minIntervalMs = 120L),
    TOKEN_HOP("ludo_token_hop", priority = 2, baseGain = 0.74f, minIntervalMs = 60L),
    TOKEN_CAPTURE("ludo_token_capture", priority = 5, baseGain = 0.96f, minIntervalMs = 160L),
    SAFE_ZONE("ludo_safe_zone", priority = 3, baseGain = 0.70f, minIntervalMs = 140L),
    HOME_ENTRY("ludo_home_entry", priority = 4, baseGain = 0.90f, minIntervalMs = 180L),
    TURN_CHANGE("ludo_turn_change", priority = 1, baseGain = 0.55f, minIntervalMs = 180L),
    SIX_BONUS("ludo_six_bonus", priority = 4, baseGain = 0.86f, minIntervalMs = 180L),
    VICTORY("ludo_victory", priority = 6, baseGain = 0.98f, minIntervalMs = 500L),
    BUTTON_CLICK("ludo_button_click", priority = 1, baseGain = 0.48f, minIntervalMs = 55L),
    INVALID_MOVE("ludo_invalid_move", priority = 2, baseGain = 0.62f, minIntervalMs = 140L)
}

/**
 * হালকা ও লো-লেটেন্সি `SoundPool`-ভিত্তিক লুডো সাউন্ড ম্যানেজার।
 *
 * - সব শর্ট SFX আগে থেকেই প্রিলোড থাকে (প্রতি হপে নতুন প্লেয়ার তৈরি হয় না)।
 * - ক্যাপচার সাউন্ডে সর্বোচ্চ প্রায়োরিটি: চলমান হপ সাউন্ড থামিয়ে পরিষ্কারভাবে কাটার সাউন্ড বাজায়।
 * - হপ সাউন্ডে সূক্ষ্ম পিচ ভেরিয়েশন (`0.96f..1.08f`) থাকায় রোল-৬ শুনতে স্বাভাবিক লাগে।
 * - `LudoStorage`-এর মাস্টার/ইফেক্ট/হপ/টার্ন/বাটন সেটিংস ও ভলিউম মেনে চলে।
 * - AudioFocus ও লাইফসাইকেল (`pauseAll`/`resumeAll`/`release`) নিরাপদভাবে পরিচালনা করে।
 */
class LudoSoundManager(
    context: Context,
    private val storage: LudoStorage
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val soundIds = ConcurrentHashMap<LudoSoundEffect, Int>()
    private val loadedSoundIds = ConcurrentHashMap.newKeySet<Int>()
    private val lastPlayedMs = ConcurrentHashMap<LudoSoundEffect, Long>()
    private val missingAssets = mutableListOf<String>()

    @Volatile private var activeHopStreamId: Int = 0
    @Volatile private var activeCaptureStreamId: Int = 0
    @Volatile private var isPaused = false
    @Volatile private var released = false

    /** AI কথা বলার সময় গেমের সাউন্ড ইফেক্ট একটু নিচু রাখার জন্য (ducking)। */
    @Volatile var duckedForAiSpeech: Boolean = false

    private fun effectiveVolume(baseGain: Float): Float {
        val duckFactor = if (duckedForAiSpeech) AI_SPEECH_DUCK_FACTOR else 1.0f
        return (storage.soundVolume * baseGain * duckFactor).coerceIn(0f, 1f)
    }

    private val focusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
    } else null

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_STREAMS)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
        .apply {
            setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    loadedSoundIds.add(sampleId)
                }
            }
        }

    init {
        preloadAll()
    }

    private fun preloadAll() {
        val res = appContext.resources
        val pkg = appContext.packageName
        LudoSoundEffect.entries.forEach { effect ->
            val resId = res.getIdentifier(effect.resName, "raw", pkg)
            if (resId == 0) {
                missingAssets.add("res/raw/${effect.resName}")
                Log.w(TAG, "Missing audio asset: res/raw/${effect.resName}")
                return@forEach
            }
            val sampleId = runCatching { pool.load(appContext, resId, 1) }.getOrDefault(0)
            if (sampleId != 0) {
                soundIds[effect] = sampleId
            }
        }
    }

    fun missingResources(): List<String> = missingAssets.toList()

    /** সাধারণ সাউন্ড ইফেক্ট প্লে করে (প্রায়োরিটি ও কুলডাউনসহ)। */
    fun play(effect: LudoSoundEffect, rate: Float = 1.0f) {
        if (!canPlay(effect)) return
        val now = SystemClock.elapsedRealtime()
        val prev = lastPlayedMs[effect] ?: 0L
        if (now - prev < effect.minIntervalMs) return

        val sampleId = soundIds[effect] ?: return
        if (sampleId !in loadedSoundIds) return

        lastPlayedMs[effect] = now
        val vol = effectiveVolume(effect.baseGain)
        if (vol <= 0.001f) return

        if (effect == LudoSoundEffect.TOKEN_CAPTURE) {
            stopStream(activeHopStreamId)
            activeHopStreamId = 0
        }
        if (effect == LudoSoundEffect.VICTORY) {
            requestVictoryFocus()
        }

        val streamId = runCatching {
            pool.play(sampleId, vol, vol, effect.priority, 0, rate.coerceIn(0.85f, 1.2f))
        }.getOrDefault(0)

        if (effect == LudoSoundEffect.TOKEN_CAPTURE) {
            activeCaptureStreamId = streamId
        }
    }

    /**
     * প্রতিটি সিঙ্গেল সেল ল্যান্ডিংয়ের সাথে সিঙ্ক করা হপ সাউন্ড।
     * ধাপ অনুযায়ী সূক্ষ্ম পিচ ভেরিয়েশন দেয় (`0.96f` → `1.08f`) যাতে একঘেয়ে না লাগে।
     */
    fun playHop(stepIndex: Int, totalSteps: Int) {
        if (!storage.hopSoundEnabled || !canPlay(LudoSoundEffect.TOKEN_HOP)) return
        // ক্যাপচার সাউন্ড বাজলে হপ ওভারল্যাপ করবে না
        val now = SystemClock.elapsedRealtime()
        val lastCap = lastPlayedMs[LudoSoundEffect.TOKEN_CAPTURE] ?: 0L
        if (now - lastCap < 220L) return

        val sampleId = soundIds[LudoSoundEffect.TOKEN_HOP] ?: return
        if (sampleId !in loadedSoundIds) return

        val prev = lastPlayedMs[LudoSoundEffect.TOKEN_HOP] ?: 0L
        if (now - prev < LudoSoundEffect.TOKEN_HOP.minIntervalMs) return
        lastPlayedMs[LudoSoundEffect.TOKEN_HOP] = now

        val progress = if (totalSteps > 1) stepIndex.toFloat() / (totalSteps - 1).toFloat() else 0f
        val jitter = ((stepIndex % 3) - 1) * 0.015f
        val rate = (0.96f + progress * 0.10f + jitter).coerceIn(0.92f, 1.12f)
        val vol = effectiveVolume(LudoSoundEffect.TOKEN_HOP.baseGain)
        if (vol <= 0.001f) return

        stopStream(activeHopStreamId)
        activeHopStreamId = runCatching {
            pool.play(sampleId, vol, vol, LudoSoundEffect.TOKEN_HOP.priority, 0, rate)
        }.getOrDefault(0)
    }

    private fun canPlay(effect: LudoSoundEffect): Boolean {
        if (released || isPaused) return false
        if (!storage.masterSoundEnabled) return false
        if (!storage.sfxEnabled) return false
        if (effect == LudoSoundEffect.TURN_CHANGE && !storage.turnSoundEnabled) return false
        if (effect == LudoSoundEffect.BUTTON_CLICK && !storage.buttonSoundEnabled) return false
        if (effect == LudoSoundEffect.TOKEN_HOP && !storage.hopSoundEnabled) return false
        return audioManager.ringerMode != AudioManager.RINGER_MODE_SILENT
    }

    private fun stopStream(streamId: Int) {
        if (streamId != 0) {
            runCatching { pool.stop(streamId) }
        }
    }

    private fun requestVictoryFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.requestAudioFocus(focusRequest)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    fun pauseAll() {
        isPaused = true
        runCatching { pool.autoPause() }
    }

    fun resumeAll() {
        isPaused = false
        runCatching { pool.autoResume() }
    }

    fun release() {
        if (released) return
        released = true
        isPaused = true
        stopStream(activeHopStreamId)
        stopStream(activeCaptureStreamId)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
        }
        runCatching { pool.release() }
        soundIds.clear()
        loadedSoundIds.clear()
    }

    companion object {
        private const val TAG = "LudoSoundManager"
        private const val MAX_STREAMS = 6
        private const val AI_SPEECH_DUCK_FACTOR = 0.35f
    }
}
