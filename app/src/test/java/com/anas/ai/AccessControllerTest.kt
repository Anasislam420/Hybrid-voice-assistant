package com.anas.ai

import com.anas.ai.access.AccessDecision
import com.anas.ai.access.AccessPolicyEvaluator
import com.anas.ai.access.AppConfig
import com.anas.ai.access.CacheValidity
import com.anas.ai.access.CachedAccessSnapshot
import com.anas.ai.access.UserAccessState
import com.anas.ai.automation.AutomationCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessControllerTest {

    private val day = AccessPolicyEvaluator.DAY_MS

    @Test
    fun appDisabledHasHighestPriorityEvenIfBlockedAndOutdated() {
        val decision = AccessPolicyEvaluator.evaluate(
            config = AppConfig(
                appEnabled = false,
                minVersionCode = 999,
                maintenanceMessage = "সার্ভার রক্ষণাবেক্ষণ চলছে"
            ),
            userState = UserAccessState(uid = "u1", blocked = true, blockedReason = "Violation"),
            isSignedIn = true,
            currentVersionCode = 10
        )
        assertTrue(decision is AccessDecision.AppDisabled)
        assertEquals("সার্ভার রক্ষণাবেক্ষণ চলছে", (decision as AccessDecision.AppDisabled).message)
    }

    @Test
    fun blockedUserTakesPriorityOverOutdatedVersion() {
        val decision = AccessPolicyEvaluator.evaluate(
            config = AppConfig(appEnabled = true, minVersionCode = 999, updateUrl = "https://example.com"),
            userState = UserAccessState(uid = "u1", blocked = true, blockedReason = "অপব্যবহার"),
            isSignedIn = true,
            currentVersionCode = 10
        )
        assertTrue(decision is AccessDecision.UserBlocked)
        assertEquals("অপব্যবহার", (decision as AccessDecision.UserBlocked).reason)
    }

    @Test
    fun outdatedVersionForcesUpdateWhenAppEnabledAndUserNotBlocked() {
        val decision = AccessPolicyEvaluator.evaluate(
            config = AppConfig(
                appEnabled = true,
                minVersionCode = 50,
                updateUrl = "https://github.com/rakibffgamer300-hub/ANAS-AI/releases/latest",
                maintenanceMessage = "নতুন ভার্সন ইনস্টল করুন"
            ),
            userState = UserAccessState(uid = "u1", blocked = false),
            isSignedIn = true,
            currentVersionCode = 46
        )
        assertTrue(decision is AccessDecision.UpdateRequired)
        val upd = decision as AccessDecision.UpdateRequired
        assertEquals(50, upd.minVersionCode)
        assertEquals("https://github.com/rakibffgamer300-hub/ANAS-AI/releases/latest", upd.updateUrl)
        assertEquals("নতুন ভার্সন ইনস্টল করুন", upd.message)
    }

    @Test
    fun requiresSignInWhenEnabledAndUserNotSignedIn() {
        val decision = AccessPolicyEvaluator.evaluate(
            config = AppConfig(appEnabled = true, signInRequired = true, minVersionCode = 0),
            userState = null,
            isSignedIn = false,
            currentVersionCode = 46
        )
        assertTrue(decision is AccessDecision.RequireSignIn)
    }

    @Test
    fun allowsAccessWithAnnouncementWhenChecksPass() {
        val decision = AccessPolicyEvaluator.evaluate(
            config = AppConfig(
                appEnabled = true,
                minVersionCode = 40,
                signInRequired = true,
                announcement = "স্বাগতম নতুন আপডেটে!"
            ),
            userState = UserAccessState(uid = "u1", blocked = false),
            isSignedIn = true,
            currentVersionCode = 46
        )
        assertTrue(decision is AccessDecision.Allow)
        assertEquals("স্বাগতম নতুন আপডেটে!", (decision as AccessDecision.Allow).announcement)
    }

    @Test
    fun offlineCacheAllowsWithinSevenDaysAndEnforcesCachedBlock() {
        val t0Wall = 1_700_000_000_000L
        val t0Elapsed = 100_000L

        val validSnap = CachedAccessSnapshot(
            uid = "u1",
            config = AppConfig(appEnabled = true, minVersionCode = 10),
            userBlocked = false,
            cachedWallMs = t0Wall,
            cachedElapsedMs = t0Elapsed,
            lastObservedWallMs = t0Wall,
            hasServerCheck = true
        )
        val day6Decision = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = validSnap,
            isSignedIn = true,
            currentUid = "u1",
            currentVersionCode = 46,
            nowWallMs = t0Wall + 6L * day,
            nowElapsedMs = t0Elapsed + 6L * day
        )
        assertTrue(day6Decision is AccessDecision.Allow)
        assertTrue((day6Decision as AccessDecision.Allow).fromOfflineCache)

        val blockedSnap = validSnap.copy(userBlocked = true, blockedReason = "Cached Block")
        val blockedDecision = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = blockedSnap,
            isSignedIn = true,
            currentUid = "u1",
            currentVersionCode = 46,
            nowWallMs = t0Wall + 1L * day,
            nowElapsedMs = t0Elapsed + 1L * day
        )
        assertTrue(blockedDecision is AccessDecision.UserBlocked)
    }

    @Test
    fun offlineCacheExpiresAfterSevenDaysByWallOrMonotonicElapsedClock() {
        val t0Wall = 1_700_000_000_000L
        val t0Elapsed = 50_000L
        val snap = CachedAccessSnapshot(
            uid = "u1",
            config = AppConfig(appEnabled = true),
            userBlocked = false,
            cachedWallMs = t0Wall,
            cachedElapsedMs = t0Elapsed,
            lastObservedWallMs = t0Wall,
            hasServerCheck = true
        )

        // Wall clock exceeded 7 days
        val expiredWall = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = snap,
            isSignedIn = true,
            currentUid = "u1",
            currentVersionCode = 46,
            nowWallMs = t0Wall + 8L * day,
            nowElapsedMs = t0Elapsed + 10_000L
        )
        assertTrue(expiredWall is AccessDecision.OfflineVerificationRequired)
        assertFalse((expiredWall as AccessDecision.OfflineVerificationRequired).clockTampered)

        // Wall clock frozen, but elapsedRealtime exceeded 7 days
        val expiredElapsed = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = snap,
            isSignedIn = true,
            currentUid = "u1",
            currentVersionCode = 46,
            nowWallMs = t0Wall + 1000L,
            nowElapsedMs = t0Elapsed + 7L * day + 60_000L
        )
        assertTrue(expiredElapsed is AccessDecision.OfflineVerificationRequired)
    }

    @Test
    fun offlineCacheRejectsClockRollbackAndUidMismatch() {
        val t0Wall = 1_700_000_000_000L
        val t0Elapsed = 50_000L
        val snap = CachedAccessSnapshot(
            uid = "u1",
            config = AppConfig(appEnabled = true),
            cachedWallMs = t0Wall,
            cachedElapsedMs = t0Elapsed,
            lastObservedWallMs = t0Wall + day,
            hasServerCheck = true
        )

        // User turns system clock backward by 1 hour from cachedWallMs
        val validity = AccessPolicyEvaluator.checkOfflineCacheValidity(
            snapshot = snap,
            currentUid = "u1",
            nowWallMs = t0Wall - 3_600_000L,
            nowElapsedMs = t0Elapsed + 5_000L
        )
        assertEquals(CacheValidity.ClockTampered, validity)

        val decision = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = snap,
            isSignedIn = true,
            currentUid = "u1",
            currentVersionCode = 46,
            nowWallMs = t0Wall - 3_600_000L,
            nowElapsedMs = t0Elapsed + 5_000L
        )
        assertTrue(decision is AccessDecision.OfflineVerificationRequired)
        assertTrue((decision as AccessDecision.OfflineVerificationRequired).clockTampered)

        // Different user UID cannot reuse previous user's cache
        val wrongUid = AccessPolicyEvaluator.checkOfflineCacheValidity(
            snapshot = snap,
            currentUid = "u2",
            nowWallMs = t0Wall + 2L * day,
            nowElapsedMs = t0Elapsed + 1_000L
        )
        assertEquals(CacheValidity.Missing, wrongUid)
    }

    @Test
    fun accessLockDoesNotLeaveAutomationStuckPausedAfterAllow() {
        assertFalse(AutomationCoordinator.computeEffectivePaused(userPaused = false, accessLocked = false))
        assertTrue(AutomationCoordinator.computeEffectivePaused(userPaused = false, accessLocked = true))
        // AccessDecision.Allow ফিরে এলে accessLocked=false হলেই অটোমেশন আবার সচল হবে
        assertFalse(AutomationCoordinator.computeEffectivePaused(userPaused = false, accessLocked = false))
        // ইউজার নিজে বিরতিতে রাখলে access unlock হলেও paused থাকবে
        assertTrue(AutomationCoordinator.computeEffectivePaused(userPaused = true, accessLocked = false))
    }

    @Test
    fun openAppExpandsBengaliAliasesForSettingsAndWhatsApp() {
        val settingsAliases = AutomationCoordinator.expandAppQueryAliases("সেটিংস")
        assertTrue(settingsAliases.contains("Settings"))
        assertTrue(AutomationCoordinator.isSettingsAlias("সেটিং ওপেন"))

        val waAliases = AutomationCoordinator.expandAppQueryAliases("হোয়াটসঅ্যাপ")
        assertTrue(waAliases.contains("WhatsApp"))
    }
}
