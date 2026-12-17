package com.anas.ai.character

import android.content.Context
import android.content.SharedPreferences
import com.anas.ai.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CharacterManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val defaultCharacters = listOf(
        CharacterProfile(
            id = ID_ANAS_OPERATOR,
            name = "ANAS Cyber Operator",
            title = "Tactical Quantum Assistant",
            description = "Default futuristic commander avatar with cyan/magenta neural HUD.",
            type = CharacterType.IMAGE_RESOURCE,
            drawableResId = R.drawable.char_anas_operator
        ),
        CharacterProfile(
            id = ID_QUANTUM_ORB,
            name = "Quantum Neural Core",
            title = "Pure Holographic AI",
            description = "Pulsating holographic energy sphere responsive to voice harmonics.",
            type = CharacterType.HOLOGRAPHIC_ORB,
            drawableResId = R.drawable.ic_orb
        ),
        CharacterProfile(
            id = ID_ANIME_COMPANION,
            name = "Cyber Anime Companion",
            title = "Interactive Live Avatar",
            description = "Expressive companion avatar with emotional feedback and animated expressions.",
            type = CharacterType.WEB_ANIME,
            drawableResId = R.drawable.char_anas_operator
        )
    )

    private val _activeProfile = MutableStateFlow(loadInitialProfile())
    val activeProfile: StateFlow<CharacterProfile> = _activeProfile.asStateFlow()

    fun getAllProfiles(): List<CharacterProfile> {
        val list = defaultCharacters.toMutableList()
        val customUri = prefs.getString(KEY_CUSTOM_URI, null)
        if (!customUri.isNullOrEmpty()) {
            list.add(
                CharacterProfile(
                    id = ID_CUSTOM,
                    name = "Custom Operator",
                    title = "User Designated Avatar",
                    description = "Custom image loaded from local device gallery.",
                    type = CharacterType.CUSTOM_URI,
                    customUriString = customUri
                )
            )
        }
        return list
    }

    fun setActiveProfile(profileId: String) {
        val found = getAllProfiles().find { it.id == profileId } ?: defaultCharacters.first()
        prefs.edit().putString(KEY_ACTIVE_ID, found.id).apply()
        _activeProfile.value = found
    }

    fun setCustomAvatarUri(uriString: String) {
        prefs.edit()
            .putString(KEY_CUSTOM_URI, uriString)
            .putString(KEY_ACTIVE_ID, ID_CUSTOM)
            .apply()
        val custom = CharacterProfile(
            id = ID_CUSTOM,
            name = "Custom Operator",
            title = "User Designated Avatar",
            description = "Custom image loaded from local device gallery.",
            type = CharacterType.CUSTOM_URI,
            customUriString = uriString
        )
        _activeProfile.value = custom
    }

    private fun loadInitialProfile(): CharacterProfile {
        val activeId = prefs.getString(KEY_ACTIVE_ID, ID_ANAS_OPERATOR) ?: ID_ANAS_OPERATOR
        val customUri = prefs.getString(KEY_CUSTOM_URI, null)
        if (activeId == ID_CUSTOM && !customUri.isNullOrEmpty()) {
            return CharacterProfile(
                id = ID_CUSTOM,
                name = "Custom Operator",
                title = "User Designated Avatar",
                description = "Custom image loaded from local device gallery.",
                type = CharacterType.CUSTOM_URI,
                customUriString = customUri
            )
        }
        return defaultCharacters.find { it.id == activeId } ?: defaultCharacters.first()
    }

    companion object {
        private const val PREFS_NAME = "anas_character_prefs"
        private const val KEY_ACTIVE_ID = "active_character_id"
        private const val KEY_CUSTOM_URI = "custom_character_uri"

        const val ID_ANAS_OPERATOR = "anas_cyber_operator"
        const val ID_QUANTUM_ORB = "quantum_orb"
        const val ID_ANIME_COMPANION = "anime_companion"
        const val ID_CUSTOM = "custom_operator"

        @Volatile
        private var instance: CharacterManager? = null

        fun getInstance(context: Context): CharacterManager {
            return instance ?: synchronized(this) {
                instance ?: CharacterManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
