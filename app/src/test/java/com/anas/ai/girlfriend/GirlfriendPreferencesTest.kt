package com.anas.ai.girlfriend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GirlfriendPreferencesTest {

    private lateinit var repo: GirlfriendPreferencesRepository

    @Before
    fun setup() {
        repo = GirlfriendPreferencesRepository(context = null)
    }

    @Test
    fun testDefaults() {
        assertFalse(repo.proactiveConversationEnabled)
        assertEquals(InitiativeLevel.MEDIUM, repo.initiativeLevel)
        assertEquals(QuietTimeBehavior.STAY_SILENT, repo.quietTimeBehavior)
        assertEquals(3, repo.maxUnsolicitedFollowUpPerHour)
        assertTrue(repo.memoryEnabled)
        assertEquals(EmotionSensitivity.MEDIUM, repo.emotionSensitivity)
    }

    @Test
    fun testSetters() {
        repo.proactiveConversationEnabled = true
        repo.initiativeLevel = InitiativeLevel.HIGH
        repo.quietTimeBehavior = QuietTimeBehavior.GENTLE_FOLLOWUP
        repo.maxUnsolicitedFollowUpPerHour = 5
        repo.memoryEnabled = false

        assertTrue(repo.proactiveConversationEnabled)
        assertEquals(InitiativeLevel.HIGH, repo.initiativeLevel)
        assertEquals(QuietTimeBehavior.GENTLE_FOLLOWUP, repo.quietTimeBehavior)
        assertEquals(5, repo.maxUnsolicitedFollowUpPerHour)
        assertFalse(repo.memoryEnabled)
    }

    @Test
    fun testDataClassConversion() {
        val prefs = GirlfriendPreferences(
            proactiveConversationEnabled = true,
            initiativeLevel = InitiativeLevel.HIGH,
            quietTimeBehavior = QuietTimeBehavior.GENTLE_FOLLOWUP,
            maxUnsolicitedFollowUpPerHour = 4,
            memoryEnabled = true,
            emotionSensitivity = EmotionSensitivity.HIGH
        )
        repo.fromDataClass(prefs)
        val converted = repo.toDataClass()
        assertEquals(prefs, converted)
    }

    @Test
    fun testRateLimitCheck() {
        val prefs = GirlfriendPreferences(
            proactiveConversationEnabled = true,
            maxUnsolicitedFollowUpPerHour = 2 // max 2 per hour = 30 min cooldown
        )
        val now = 1_000_000L
        val lastRecent = now - (15 * 60 * 1000L) // 15 mins ago
        val lastOld = now - (35 * 60 * 1000L) // 35 mins ago

        assertFalse(prefs.canSendUnsolicited(now, lastRecent))
        assertTrue(prefs.canSendUnsolicited(now, lastOld))
    }

    @Test
    fun testIsProactiveDisabled() {
        val disabledPrefs = GirlfriendPreferences(proactiveConversationEnabled = false)
        assertTrue(disabledPrefs.isProactiveDisabled())

        val lowInitiativePrefs = GirlfriendPreferences(
            proactiveConversationEnabled = true,
            initiativeLevel = InitiativeLevel.LOW
        )
        assertTrue(lowInitiativePrefs.isProactiveDisabled())

        val enabledPrefs = GirlfriendPreferences(
            proactiveConversationEnabled = true,
            initiativeLevel = InitiativeLevel.MEDIUM
        )
        assertFalse(enabledPrefs.isProactiveDisabled())
    }
}
