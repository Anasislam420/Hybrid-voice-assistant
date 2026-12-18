package com.anas.ai

import com.anas.ai.audio.BeruBgmController
import com.anas.ai.audio.BeruSfxController
import com.anas.ai.core.AssistantEngine
import com.anas.ai.core.DeviceStatusProvider
import com.anas.ai.core.DeviceStatusSnapshot
import com.anas.ai.core.Personality
import com.anas.ai.core.SystemPromptBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeruRealismTest {

    @Test
    fun sfxKeywordClassifierDetectsBattleAndThreatCues() {
        assertEquals(
            BeruSfxController.SfxCue.THUNDER,
            BeruSfxController.classifyDramaticCue("আমার রাজা, নতুন রেইড গেট খুলে গেছে!")
        )
        assertEquals(
            BeruSfxController.SfxCue.THUNDER,
            BeruSfxController.classifyDramaticCue("সব শত্রুকে আমি একাই ধ্বংস করে দেব!")
        )
        assertEquals(
            BeruSfxController.SfxCue.AURA_BURST,
            BeruSfxController.classifyDramaticCue("কিয়েক... শত্রু আমাদের সীমানায় ঢুকেছে!")
        )
        assertEquals(
            BeruSfxController.SfxCue.AURA_BURST,
            BeruSfxController.classifyDramaticCue("বসকে হুমকি দিলে তাকে খতম করে ফেলব!")
        )
        assertNull(
            BeruSfxController.classifyDramaticCue("বস, আপনার দিন কেমন কাটল?")
        )
        assertTrue(BeruSfxController.DEFAULT_SFX_VOLUME in 0.25f..0.35f)
        assertTrue(BeruBgmController.DUCKED_VOLUME in 0.12f..0.18f)
    }

    @Test
    fun beruDynamicIdleCooldownFollowsProgressiveSchedule() {
        assertEquals(4, AssistantEngine.MAX_BERU_IDLE_STREAK)
        assertEquals(5_000L, AssistantEngine.beruIdleDelayMsForStreak(0))
        assertEquals(12_000L, AssistantEngine.beruIdleDelayMsForStreak(1))
        assertEquals(25_000L, AssistantEngine.beruIdleDelayMsForStreak(2))
        assertEquals(40_000L, AssistantEngine.beruIdleDelayMsForStreak(3))
        assertEquals(40_000L, AssistantEngine.beruIdleDelayMsForStreak(9))
    }

    @Test
    fun deviceStatusSnapshotFormatsPromptAndIdleContextAccurately() {
        assertEquals("গভীর রাত", DeviceStatusProvider.resolveDayPeriodBn(2))
        assertEquals("ভোর", DeviceStatusProvider.resolveDayPeriodBn(5))
        assertEquals("সকাল", DeviceStatusProvider.resolveDayPeriodBn(9))
        assertEquals("দুপুর", DeviceStatusProvider.resolveDayPeriodBn(13))
        assertEquals("বিকাল", DeviceStatusProvider.resolveDayPeriodBn(17))
        assertEquals("সন্ধ্যা", DeviceStatusProvider.resolveDayPeriodBn(19))
        assertEquals("রাত", DeviceStatusProvider.resolveDayPeriodBn(22))

        val snap = DeviceStatusSnapshot(
            batteryPercent = 18,
            isCharging = false,
            networkLabel = "Wi-Fi (দুর্বল সংযোগ)",
            networkWeakOrOffline = true,
            timeFormatted = "02:45",
            dayPeriodBn = "গভীর রাত"
        )
        val promptCtx = snap.toPromptContextLine()
        assertTrue(promptCtx.contains("02:45"))
        assertTrue(promptCtx.contains("গভীর রাত"))
        assertTrue(promptCtx.contains("ডিভাইস ব্যাটারি: 18%"))
        assertTrue(promptCtx.contains("চার্জে নেই"))
        assertTrue(promptCtx.contains("Wi-Fi (দুর্বল সংযোগ)"))

        val idleNote = snap.toIdleCheckInNote()
        assertTrue(idleNote.contains("ব্যাটারি কম!"))
        assertTrue(idleNote.contains("Wi-Fi (দুর্বল সংযোগ)"))
    }

    @Test
    fun beruSystemPromptInjectsLiveDeviceContextAndWarriorLines() {
        val snap = DeviceStatusSnapshot(
            batteryPercent = 64,
            isCharging = true,
            networkLabel = "Mobile Data (ভালো সংযোগ)",
            networkWeakOrOffline = false,
            timeFormatted = "23:10",
            dayPeriodBn = "রাত"
        )
        val prompt = SystemPromptBuilder.build(
            personality = Personality.BERU,
            accessibilityOn = false,
            rootOn = false,
            deviceStatusContext = snap.toPromptContextLine()
        )
        assertTrue(prompt.contains("অস্ত্রের শক্তি কমে আসছে"))
        assertTrue(prompt.contains("ছায়া-যোগাযোগে বিঘ্ন ঘটছে"))
        assertTrue(prompt.contains("ডিভাইস ব্যাটারি: 64% (চার্জ হচ্ছে)"))
        assertTrue(prompt.contains("Mobile Data (ভালো সংযোগ)"))
        assertFalse(prompt.contains("উত্তর সংক্ষিপ্ত ও কথ্য রাখো"))
    }
}
