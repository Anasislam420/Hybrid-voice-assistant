package com.anas.ai.gaming.ludo

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * লুডোর চলমান খেলা, আলাদা গেম চ্যাট হিস্ট্রি ও সেটিংস (ভয়েস অন/অফ, মাইক অন/অফ, খোঁচা লেভেল)
 * লোকাল SharedPreferences (`anas_ludo_storage`)-এ সংরক্ষণ করে — মূল চ্যাটের সাথে কখনো মেশে না।
 */
class LudoStorage(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var voiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICE_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_VOICE_ENABLED, v).apply()

    var micEnabled: Boolean
        get() = prefs.getBoolean(KEY_MIC_ENABLED, false)
        set(v) = prefs.edit().putBoolean(KEY_MIC_ENABLED, v).apply()

    var banterLevel: BanterLevel
        get() = BanterLevel.fromKey(prefs.getString(KEY_BANTER_LEVEL, BanterLevel.LIGHT.key))
        set(v) = prefs.edit().putString(KEY_BANTER_LEVEL, v.key).apply()

    // --- গেম সাউন্ড সেটিংস (ডিফল্টে আরামদায়ক ভলিউমে চালু) ---
    var masterSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_SOUND, true)
        set(v) = prefs.edit().putBoolean(KEY_MASTER_SOUND, v).apply()

    var sfxEnabled: Boolean
        get() = prefs.getBoolean(KEY_SFX_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_SFX_ENABLED, v).apply()

    var hopSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_HOP_SOUND, true)
        set(v) = prefs.edit().putBoolean(KEY_HOP_SOUND, v).apply()

    var turnSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_TURN_SOUND, true)
        set(v) = prefs.edit().putBoolean(KEY_TURN_SOUND, v).apply()

    var buttonSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_BUTTON_SOUND, true)
        set(v) = prefs.edit().putBoolean(KEY_BUTTON_SOUND, v).apply()

    var soundVolume: Float
        get() = prefs.getFloat(KEY_SOUND_VOLUME, 0.80f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat(KEY_SOUND_VOLUME, v.coerceIn(0f, 1f)).apply()

    fun saveGame(state: LudoGameState) {
        if (state.phase == TurnPhase.GAME_OVER) {
            clearSavedGame()
            return
        }
        prefs.edit().putString(KEY_SAVED_GAME, state.toJson().toString()).apply()
    }

    fun loadGame(): LudoGameState? {
        val raw = prefs.getString(KEY_SAVED_GAME, null) ?: return null
        return runCatching { LudoGameState.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun hasSavedGame(): Boolean = loadGame() != null

    fun clearSavedGame() {
        prefs.edit()
            .remove(KEY_SAVED_GAME)
            .remove(KEY_GAME_CHAT_JSON)
            .apply()
    }

    /** শুধুমাত্র লুডো মোডের আলাদা গেম চ্যাট হিস্ট্রি সংরক্ষণ করে (সর্বশেষ ২০টি বার্তা)। */
    fun saveChatHistory(bubbles: List<LudoChatBubble>) {
        val arr = JSONArray()
        bubbles.takeLast(MAX_SAVED_CHAT).forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("speaker", b.speakerName)
                    .put("text", b.text)
                    .put("accent", b.accentColor)
                    .put("isUser", b.isUser)
            )
        }
        prefs.edit().putString(KEY_GAME_CHAT_JSON, arr.toString()).apply()
    }

    fun loadChatHistory(): List<LudoChatBubble> {
        val raw = prefs.getString(KEY_GAME_CHAT_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LudoChatBubble(
                    id = o.optLong("id", i.toLong()),
                    speakerName = o.optString("speaker", ""),
                    text = o.optString("text", ""),
                    accentColor = o.optInt("accent", 0xFF3656C9.toInt()),
                    isUser = o.optBoolean("isUser", false)
                )
            }.filter { it.text.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun clearChatHistory() {
        prefs.edit().remove(KEY_GAME_CHAT_JSON).apply()
    }

    companion object {
        private const val PREFS_NAME = "anas_ludo_storage"
        private const val KEY_VOICE_ENABLED = "voice_enabled"
        private const val KEY_MIC_ENABLED = "mic_enabled"
        private const val KEY_BANTER_LEVEL = "banter_level"
        private const val KEY_MASTER_SOUND = "sound_master_enabled"
        private const val KEY_SFX_ENABLED = "sound_sfx_enabled"
        private const val KEY_HOP_SOUND = "sound_hop_enabled"
        private const val KEY_TURN_SOUND = "sound_turn_enabled"
        private const val KEY_BUTTON_SOUND = "sound_button_enabled"
        private const val KEY_SOUND_VOLUME = "sound_volume"
        private const val KEY_SAVED_GAME = "saved_game_json"
        private const val KEY_GAME_CHAT_JSON = "saved_game_chat_json"
        private const val MAX_SAVED_CHAT = 20
    }
}
