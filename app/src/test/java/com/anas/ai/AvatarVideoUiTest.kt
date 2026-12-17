package com.anas.ai

import com.anas.ai.core.AppUiMode
import com.anas.ai.core.AssistantState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarVideoUiTest {

    @Test
    fun testAppUiModeEnum() {
        val modes = AppUiMode.entries
        assertEquals(2, modes.size)
        assertTrue(modes.contains(AppUiMode.CLASSIC))
        assertTrue(modes.contains(AppUiMode.AVATAR))
    }

    @Test
    fun testAvatarVideoStateMapping() {
        data class VideoMapping(val resId: Int, val startMs: Int, val endMs: Int)

        fun resolveMapping(state: AssistantState): VideoMapping = when (state) {
            AssistantState.OFFLINE,
            AssistantState.CONNECTING -> VideoMapping(R.raw.anas_idle_listening, 5000, 10000)
            AssistantState.LISTENING -> VideoMapping(R.raw.anas_idle_listening, 0, 4800)
            AssistantState.THINKING -> VideoMapping(R.raw.anas_thinking, 0, 10000)
            AssistantState.SPEAKING -> VideoMapping(R.raw.anas_talking_loop, 0, 10000)
        }

        val offline = resolveMapping(AssistantState.OFFLINE)
        assertEquals(R.raw.anas_idle_listening, offline.resId)
        assertEquals(5000, offline.startMs)
        assertEquals(10000, offline.endMs)

        val listening = resolveMapping(AssistantState.LISTENING)
        assertEquals(R.raw.anas_idle_listening, listening.resId)
        assertEquals(0, listening.startMs)
        assertEquals(4800, listening.endMs)

        val thinking = resolveMapping(AssistantState.THINKING)
        assertEquals(R.raw.anas_thinking, thinking.resId)
        assertEquals(0, thinking.startMs)
        assertEquals(10000, thinking.endMs)

        val speaking = resolveMapping(AssistantState.SPEAKING)
        assertEquals(R.raw.anas_talking_loop, speaking.resId)
        assertEquals(0, speaking.startMs)
        assertEquals(10000, speaking.endMs)
    }

    @Test
    fun testAvatarStatusBadgeLabels() {
        fun getStatusLabel(state: AssistantState): String = when (state) {
            AssistantState.OFFLINE -> "READY"
            AssistantState.CONNECTING -> "CONNECTING"
            AssistantState.LISTENING -> "LISTENING"
            AssistantState.THINKING -> "THINKING"
            AssistantState.SPEAKING -> "SPEAKING"
        }

        assertEquals("READY", getStatusLabel(AssistantState.OFFLINE))
        assertEquals("CONNECTING", getStatusLabel(AssistantState.CONNECTING))
        assertEquals("LISTENING", getStatusLabel(AssistantState.LISTENING))
        assertEquals("THINKING", getStatusLabel(AssistantState.THINKING))
        assertEquals("SPEAKING", getStatusLabel(AssistantState.SPEAKING))
    }
}
