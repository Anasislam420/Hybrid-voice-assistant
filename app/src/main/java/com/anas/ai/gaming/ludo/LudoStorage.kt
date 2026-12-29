package com.anas.ai.gaming.ludo

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * লুডোর চলমান খেলা ও সেটিংস (ভয়েস অন/অফ, মাইক অন/অফ, খোঁচা লেভেল) লোকাল SharedPreferences-এ সংরক্ষণ করে।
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
        prefs.edit().remove(KEY_SAVED_GAME).apply()
    }

    companion object {
        private const val PREFS_NAME = "anas_ludo_storage"
        private const val KEY_VOICE_ENABLED = "voice_enabled"
        private const val KEY_MIC_ENABLED = "mic_enabled"
        private const val KEY_BANTER_LEVEL = "banter_level"
        private const val KEY_SAVED_GAME = "saved_game_json"
    }
}
