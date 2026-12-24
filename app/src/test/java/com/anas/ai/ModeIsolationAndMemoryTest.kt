package com.anas.ai

import com.anas.ai.core.ConversationRepository
import com.anas.ai.core.InMemoryChatMessageStore
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.SystemPromptBuilder
import com.anas.ai.core.VoiceModeSwitcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeIsolationAndMemoryTest {

    @Test fun messagesAreStrictlyIsolatedByModeId() {
        val repo = ConversationRepository(
            context = null,
            initialModeId = Personality.ASSISTANT.key,
            store = InMemoryChatMessageStore()
        )

        repo.stream(Role.USER, "Hello Assistant", timestamp = 1000L)
        repo.endTurn()
        repo.stream(Role.AI, "Hi, how can I help?", timestamp = 2000L)
        repo.endTurn()

        assertEquals(2, repo.messages.value.size)
        assertTrue(repo.messages.value.all { it.modeId == Personality.ASSISTANT.key })

        // Switch to Girlfriend mode -> UI list must immediately clear and load only girlfriend messages
        repo.switchMode(Personality.GIRLFRIEND.key)
        assertEquals(Personality.GIRLFRIEND.key, repo.activeModeId.value)
        assertTrue(repo.messages.value.isEmpty())

        repo.stream(Role.USER, "কী করছো?", timestamp = 3000L)
        repo.endTurn()
        assertEquals(1, repo.messages.value.size)
        assertEquals(Personality.GIRLFRIEND.key, repo.messages.value.first().modeId)

        // Switch back to Assistant -> only assistant messages are loaded
        repo.switchMode(Personality.ASSISTANT.key)
        assertEquals(2, repo.messages.value.size)
        assertEquals("Hello Assistant", repo.messages.value[0].text)
    }

    @Test fun recentHistoryFiltersSystemMessagesAndCapsAtLimit() {
        val repo = ConversationRepository(
            context = null,
            initialModeId = Personality.GIRLFRIEND.key,
            store = InMemoryChatMessageStore()
        )

        repo.addSystem("System notice", timestamp = 500L)
        for (i in 1..25) {
            repo.stream(Role.USER, "Msg $i", timestamp = 1000L + i)
            repo.endTurn()
        }

        val recent = repo.getRecentHistory(Personality.GIRLFRIEND.key, limit = 20)
        assertEquals(20, recent.size)
        assertEquals("Msg 6", recent.first().text)
        assertEquals("Msg 25", recent.last().text)
        assertTrue(recent.none { it.role == Role.SYSTEM })
    }

    @Test fun clearOnlyClearsTargetModeId() {
        val repo = ConversationRepository(
            context = null,
            initialModeId = Personality.ASSISTANT.key,
            store = InMemoryChatMessageStore()
        )
        repo.stream(Role.USER, "Assistant msg", timestamp = 1000L)
        repo.endTurn()

        repo.switchMode(Personality.GIRLFRIEND.key)
        repo.stream(Role.USER, "Girlfriend msg", timestamp = 2000L)
        repo.endTurn()

        repo.clear(Personality.GIRLFRIEND.key)
        assertTrue(repo.messages.value.isEmpty())

        repo.switchMode(Personality.ASSISTANT.key)
        assertEquals(1, repo.messages.value.size)
        assertEquals("Assistant msg", repo.messages.value.first().text)
    }

    @Test fun lastInteractionTimestampAndDurationFormatting() {
        val repo = ConversationRepository(
            context = null,
            initialModeId = Personality.GIRLFRIEND.key,
            store = InMemoryChatMessageStore()
        )
        assertNull(repo.getLastInteractionTimestamp(Personality.GIRLFRIEND.key))

        repo.addSystem("Ignore system timestamp", timestamp = 10_000L)
        assertNull(repo.getLastInteractionTimestamp(Personality.GIRLFRIEND.key))

        repo.stream(Role.USER, "হ্যালো", timestamp = 5_000L)
        repo.endTurn()
        assertEquals(5_000L, repo.getLastInteractionTimestamp(Personality.GIRLFRIEND.key))

        val now = 5_000L + 3 * 60 * 60 * 1000L // 3 hours later
        assertEquals("3 hours ago", SystemPromptBuilder.formatLastSeenDuration(5_000L, now))
        assertEquals("First conversation in this mode", SystemPromptBuilder.formatLastSeenDuration(null, now))
    }

    @Test fun voiceModeSwitcherDetectsAllPersonasAndResolvesToolArgs() {
        assertEquals(Personality.ROOT_PRO, VoiceModeSwitcher.detectTargetMode("জার্ভিসকে ডাকো"))
        assertEquals(Personality.ROOT_PRO, VoiceModeSwitcher.detectTargetMode("জার্বিসকে আনো তো"))
        assertEquals(Personality.ASSISTANT, VoiceModeSwitcher.detectTargetMode("আলিয়াকে ডাকো"))
        assertEquals(Personality.GIRLFRIEND, VoiceModeSwitcher.detectTargetMode("মারিকে ডেকে দাও"))
        assertEquals(Personality.COMIC, VoiceModeSwitcher.detectTargetMode("লিয়াকে পাঠাও"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("বিরুকে ডাকো"))

        // আলিয়ার ভেতর "লিয়া" সাবস্ট্রিং থাকা সত্ত্বেও কখনো COMIC-এ ভুল ম্যাচ হবে না
        assertEquals(Personality.ASSISTANT, VoiceModeSwitcher.resolvePersonality("আলিয়া"))
        assertEquals(Personality.ROOT_PRO, VoiceModeSwitcher.resolvePersonality("jarvis"))
        assertEquals(Personality.GIRLFRIEND, VoiceModeSwitcher.resolvePersonality("মারিয়া"))
        assertEquals(Personality.COMIC, VoiceModeSwitcher.resolvePersonality("liya"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.resolvePersonality("beru"))
    }
}
