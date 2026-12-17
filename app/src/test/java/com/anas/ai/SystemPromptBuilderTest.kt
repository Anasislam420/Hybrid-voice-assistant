package com.anas.ai

import com.anas.ai.core.Personality
import com.anas.ai.core.SystemPromptBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptBuilderTest {
    @Test fun banglaDefaultInEveryPersonality() {
        Personality.entries.forEach { personality ->
            val p = SystemPromptBuilder.build(personality, accessibilityOn = true, rootOn = false)
            if (personality == Personality.GIRLFRIEND) {
                assertTrue(p.contains("চলতি বাংলা"))
                assertTrue(p.contains("তুমি"))
            } else {
                assertTrue(p.contains("ডিফল্ট ভাষা বাংলা"))
                assertTrue(p.contains("Hinglish"))
            }
        }
    }

    @Test fun girlfriendModeIsUltraRealisticAndNeverBreaksCharacter() {
        val p = SystemPromptBuilder.build(
            personality = Personality.GIRLFRIEND,
            accessibilityOn = false,
            rootOn = false,
            userName = "আনাস",
            currentTime = "23:45",
            lastSeenDuration = "5 hours ago",
            userPreferences = "Likes: Biryani, Coffee"
        )
        assertTrue(p.contains("real-life girlfriend"))
        assertTrue(p.contains("You are NOT an AI, assistant, or chatbot"))
        assertTrue(p.contains("অভিমান"))
        assertTrue(p.contains("[SYSTEM_EVENT:"))
        assertFalse(p.contains("{user_name}"))
        assertFalse(p.contains("{current_time}"))
        assertFalse(p.contains("{last_seen_duration}"))
        assertFalse(p.contains("{user_preferences}"))
    }

    @Test fun girlfriendModeInjectsDynamicContextAndMemory() {
        val memory = "প্রিয় খাবার: বিরিয়ানি"
        val p = SystemPromptBuilder.build(
            personality = Personality.GIRLFRIEND,
            accessibilityOn = false,
            rootOn = false,
            memorySummary = memory,
            userName = "রাকিব",
            currentTime = "14:30",
            lastSeenDuration = "2 hours ago",
            userPreferences = "Likes: কফি; Dislikes: দেরি করা"
        )
        assertTrue(p.contains("রাকিব"))
        assertTrue(p.contains("14:30"))
        assertTrue(p.contains("2 hours ago"))
        assertTrue(p.contains("কফি"))
        assertTrue(p.contains("বিরিয়ানি"))
    }

    @Test fun girlfriendPromptIsStrictlyBoundOnlyToGirlfriendMode() {
        Personality.entries.filter { it != Personality.GIRLFRIEND }.forEach { personality ->
            val p = SystemPromptBuilder.build(personality, accessibilityOn = false, rootOn = false)
            assertFalse("$personality must not contain girlfriend persona", p.contains("real-life girlfriend"))
        }
    }

    @Test fun everyPersonalityHasAVoice() {
        Personality.entries.forEach { assertTrue(it.voice.isNotBlank()) }
    }

    @Test fun rootWarningWhenUnavailable() {
        val p = SystemPromptBuilder.build(Personality.ASSISTANT, accessibilityOn = false, rootOn = false)
        assertTrue(p.contains("Root ব্যবহারযোগ্য নয়"))
    }

    @Test fun personalityNameAndDeveloperRules() {
        Personality.entries.filter { it != Personality.GIRLFRIEND }.forEach { personality ->
            val p = SystemPromptBuilder.build(personality, accessibilityOn = false, rootOn = false)
            assertTrue("Developer name must be in prompt for $personality", p.contains("আমার ডেভলপার মোঃ গাজী আনাস"))
            if (personality.isMaleVoice) {
                assertTrue("Male voice $personality should state আমি আনাস", p.contains("আমি আনাস"))
            } else {
                assertTrue("Female voice $personality should state আমার নাম মারি", p.contains("আমার নাম মারি"))
            }
        }
    }
}
