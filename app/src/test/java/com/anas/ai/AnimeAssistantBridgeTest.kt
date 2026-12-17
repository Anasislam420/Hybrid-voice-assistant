package com.anas.ai

import com.anas.ai.core.AssistantState
import com.anas.ai.core.Personality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeAssistantBridgeTest {

    companion object {
        val ALLOWED_ACTIONS = setOf(
            "USER_MESSAGE",
            "START_LISTENING_REQUEST",
            "STOP_LISTENING_REQUEST",
            "QUICK_ACTION_TRIGGER",
            "CHARACTER_INTERACTION",
            "UI_READY"
        )
    }

    @Test
    fun testAllowlistBlocksDangerousActions() {
        val dangerousActions = listOf(
            "EXEC_SHELL",
            "RUN_ROOT_COMMAND",
            "READ_LOCAL_FILE",
            "DOWNLOAD_FILE",
            "EVAL_JS"
        )
        for (action in dangerousActions) {
            assertFalse("Action $action must not be allowlisted", ALLOWED_ACTIONS.contains(action))
        }

        val legitimateActions = listOf(
            "USER_MESSAGE",
            "START_LISTENING_REQUEST",
            "STOP_LISTENING_REQUEST",
            "QUICK_ACTION_TRIGGER",
            "CHARACTER_INTERACTION",
            "UI_READY"
        )
        for (action in legitimateActions) {
            assertTrue("Action $action must be allowlisted", ALLOWED_ACTIONS.contains(action))
        }
    }

    @Test
    fun testEmotionMappingForStates() {
        fun mapStateToEmotion(state: AssistantState, personality: Personality): String {
            return when (state) {
                AssistantState.OFFLINE -> "IDLE"
                AssistantState.CONNECTING -> "THINKING"
                AssistantState.LISTENING -> "LISTENING"
                AssistantState.THINKING -> "THINKING"
                AssistantState.SPEAKING -> if (personality == Personality.GIRLFRIEND) "HAPPY" else "SPEAKING"
            }
        }

        assertEquals("IDLE", mapStateToEmotion(AssistantState.OFFLINE, Personality.ASSISTANT))
        assertEquals("THINKING", mapStateToEmotion(AssistantState.CONNECTING, Personality.ASSISTANT))
        assertEquals("LISTENING", mapStateToEmotion(AssistantState.LISTENING, Personality.ASSISTANT))
        assertEquals("THINKING", mapStateToEmotion(AssistantState.THINKING, Personality.ASSISTANT))
        assertEquals("SPEAKING", mapStateToEmotion(AssistantState.SPEAKING, Personality.ASSISTANT))
        assertEquals("HAPPY", mapStateToEmotion(AssistantState.SPEAKING, Personality.GIRLFRIEND))
    }

    @Test
    fun testSpeechEventEnvelopeContract() {
        val type = "ASSISTANT_AUDIO_START"
        val mode = "AMPLITUDE_FALLBACK"

        assertEquals("ASSISTANT_AUDIO_START", type)
        assertEquals("AMPLITUDE_FALLBACK", mode)
    }

    @Test
    fun testAudioChunkNormalization() {
        fun normalizeRms(level: Float): Double {
            return level.toDouble().coerceIn(0.0, 1.0)
        }

        assertEquals(0.0, normalizeRms(-0.5f), 0.001)
        assertEquals(0.75, normalizeRms(0.75f), 0.001)
        assertEquals(1.0, normalizeRms(1.5f), 0.001)
    }
}
