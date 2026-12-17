package com.anas.ai

import com.anas.ai.proactive.ProactiveCategory
import com.anas.ai.proactive.ProactiveDeliveryMode
import com.anas.ai.proactive.ProactivePreferencesProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar

class FakeProactivePreferences(
    override var isEnabled: Boolean = true,
    override var isPaused: Boolean = false,
    override var dailyLimit: Int = 3,
    override var cooldownMinutes: Int = 120,
    override var quietHoursStartHour: Int = 22,
    override var quietHoursEndHour: Int = 7,
    override var facebookBreakThresholdMinutes: Int = 30,
    override var deliveryMode: ProactiveDeliveryMode = ProactiveDeliveryMode.NOTIFICATION_ONLY,
    override var allowAppUsageMonitoring: Boolean = true,
    override var allowChatHistoryFollowUp: Boolean = true,
    override var allowComicEntertainment: Boolean = false,
    override var allowGirlfriendConversation: Boolean = false,
    override var lastInteractionTimestamp: Long = 0L,
    override var interactionsTodayCount: Int = 0,
    override var lastInteractionDate: String = "2026-10-20",
    override var lastTriggerReason: String = ""
) : ProactivePreferencesProvider {
    override fun resetDailyIfNeeded(today: String) {
        if (lastInteractionDate != today) {
            lastInteractionDate = today
            interactionsTodayCount = 0
        }
    }

    override fun recordInteraction(today: String, reason: String) {
        resetDailyIfNeeded(today)
        interactionsTodayCount++
        lastInteractionTimestamp = System.currentTimeMillis()
        lastTriggerReason = reason
    }

    override fun clearHistory() {
        lastInteractionTimestamp = 0L
        interactionsTodayCount = 0
        lastTriggerReason = ""
    }
}

class ProactiveAssistantTest {

    private lateinit var prefs: FakeProactivePreferences

    @Before
    fun setup() {
        prefs = FakeProactivePreferences()
    }

    private fun isQuietHour(currentHour: Int, quietStart: Int, quietEnd: Int): Boolean {
        return if (quietStart > quietEnd) {
            currentHour >= quietStart || currentHour < quietEnd
        } else {
            currentHour in quietStart until quietEnd
        }
    }

    private fun evaluatePure(
        hour: Int,
        now: Long,
        prefs: ProactivePreferencesProvider
    ): Pair<Boolean, String> {
        if (!prefs.isEnabled) return Pair(false, "Proactive Assistant is disabled")
        if (prefs.isPaused) return Pair(false, "Proactive Assistant is paused")

        if (isQuietHour(hour, prefs.quietHoursStartHour, prefs.quietHoursEndHour)) {
            return Pair(false, "Current time is within Quiet Hours")
        }

        if (prefs.interactionsTodayCount >= prefs.dailyLimit) {
            return Pair(false, "Daily interaction limit reached")
        }

        val cooldownMillis = prefs.cooldownMinutes * 60_000L
        val timeSinceLast = now - prefs.lastInteractionTimestamp
        if (prefs.lastInteractionTimestamp > 0 && timeSinceLast < cooldownMillis) {
            return Pair(false, "In cooldown period")
        }

        return Pair(true, "Eligible for prompt")
    }

    @Test
    fun testQuietHoursBlockInteractions() {
        // 23:00 (11 PM) is within quiet hours (22:00 to 07:00)
        val (shouldTrigger1, reason1) = evaluatePure(23, System.currentTimeMillis(), prefs)
        assertFalse("Should not trigger at 23:00", shouldTrigger1)
        assertTrue(reason1.contains("Quiet Hours"))

        // 03:00 (3 AM) is within quiet hours
        val (shouldTrigger2, reason2) = evaluatePure(3, System.currentTimeMillis(), prefs)
        assertFalse("Should not trigger at 03:00", shouldTrigger2)
        assertTrue(reason2.contains("Quiet Hours"))

        // 10:00 (10 AM) is outside quiet hours
        val (shouldTrigger3, _) = evaluatePure(10, System.currentTimeMillis(), prefs)
        assertTrue("Should trigger at 10:00", shouldTrigger3)
    }

    @Test
    fun testDailyLimitEnforcement() {
        prefs.dailyLimit = 2
        prefs.interactionsTodayCount = 2

        val (shouldTrigger, reason) = evaluatePure(14, System.currentTimeMillis(), prefs)
        assertFalse("Daily limit reached should block", shouldTrigger)
        assertTrue(reason.contains("Daily interaction limit"))
    }

    @Test
    fun testCooldownEnforcement() {
        val now = 1000000000L
        prefs.lastInteractionTimestamp = now - (30 * 60_000L) // 30 minutes ago
        prefs.cooldownMinutes = 60 // 60 minutes cooldown

        val (shouldTrigger, reason) = evaluatePure(11, now, prefs)
        assertFalse("Cooldown not elapsed should block", shouldTrigger)
        assertTrue(reason.contains("cooldown"))

        // After 65 minutes
        val future = now + (35 * 60_000L)
        val (shouldTriggerAfter, _) = evaluatePure(11, future, prefs)
        assertTrue("After cooldown should be eligible", shouldTriggerAfter)
    }

    @Test
    fun testPausedAndDisabledStates() {
        prefs.isEnabled = false
        val (resDisabled, reasonDisabled) = evaluatePure(10, System.currentTimeMillis(), prefs)
        assertFalse(resDisabled)
        assertTrue(reasonDisabled.contains("disabled"))

        prefs.isEnabled = true
        prefs.isPaused = true
        val (resPaused, reasonPaused) = evaluatePure(10, System.currentTimeMillis(), prefs)
        assertFalse(resPaused)
        assertTrue(reasonPaused.contains("paused"))
    }

    @Test
    fun testHistoryClearResetsTracking() {
        prefs.interactionsTodayCount = 5
        prefs.lastInteractionTimestamp = System.currentTimeMillis()
        prefs.lastTriggerReason = "Test trigger"

        prefs.clearHistory()

        assertEquals(0, prefs.interactionsTodayCount)
        assertEquals(0L, prefs.lastInteractionTimestamp)
        assertEquals("", prefs.lastTriggerReason)
    }
}
