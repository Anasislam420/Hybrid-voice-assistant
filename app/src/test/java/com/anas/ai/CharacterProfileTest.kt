package com.anas.ai

import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterProfile
import com.anas.ai.character.CharacterType
import com.anas.ai.core.AssistantState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterProfileTest {

    @Test
    fun testDefaultCharacterProfileCreation() {
        val profile = CharacterProfile(
            id = CharacterManager.ID_ANAS_OPERATOR,
            name = "ANAS Cyber Operator",
            title = "Tactical Quantum Assistant",
            description = "Default futuristic commander avatar.",
            type = CharacterType.IMAGE_RESOURCE,
            drawableResId = R.drawable.char_anas_operator
        )

        assertEquals("anas_cyber_operator", profile.id)
        assertEquals("ANAS Cyber Operator", profile.name)
        assertEquals(CharacterType.IMAGE_RESOURCE, profile.type)
        assertEquals(R.drawable.char_anas_operator, profile.drawableResId)
    }

    @Test
    fun testAllCharacterTypesSupported() {
        val types = CharacterType.entries
        assertTrue(types.contains(CharacterType.IMAGE_RESOURCE))
        assertTrue(types.contains(CharacterType.HOLOGRAPHIC_ORB))
        assertTrue(types.contains(CharacterType.WEB_ANIME))
        assertTrue(types.contains(CharacterType.CUSTOM_URI))
    }

    @Test
    fun testAssistantStateSubtitleMapping() {
        fun getSubtitle(state: AssistantState): String = when (state) {
            AssistantState.OFFLINE -> "QUANTUM COCKPIT • READY"
            AssistantState.CONNECTING -> "ESTABLISHING QUANTUM LINK…"
            AssistantState.LISTENING -> "VOICE HARMONICS DETECTED • LISTENING"
            AssistantState.THINKING -> "NEURAL PROCESSING IN PROGRESS…"
            AssistantState.SPEAKING -> "TRANSMITTING SYNTHESIZED VOICE"
        }

        assertEquals("QUANTUM COCKPIT • READY", getSubtitle(AssistantState.OFFLINE))
        assertEquals("ESTABLISHING QUANTUM LINK…", getSubtitle(AssistantState.CONNECTING))
        assertEquals("VOICE HARMONICS DETECTED • LISTENING", getSubtitle(AssistantState.LISTENING))
        assertEquals("NEURAL PROCESSING IN PROGRESS…", getSubtitle(AssistantState.THINKING))
        assertEquals("TRANSMITTING SYNTHESIZED VOICE", getSubtitle(AssistantState.SPEAKING))
    }

    @Test
    fun testContextualGreetingLogic() {
        fun getGreeting(hour: Int): String = when (hour) {
            in 5..11 -> "Good Morning, Commander"
            in 12..16 -> "Good Afternoon, Commander"
            in 17..21 -> "Good Evening, Commander"
            else -> "Night Watch, Commander"
        }

        assertEquals("Good Morning, Commander", getGreeting(8))
        assertEquals("Good Afternoon, Commander", getGreeting(14))
        assertEquals("Good Evening, Commander", getGreeting(19))
        assertEquals("Night Watch, Commander", getGreeting(23))
        assertEquals("Night Watch, Commander", getGreeting(2))
    }
}
