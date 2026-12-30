package com.anas.ai

import com.anas.ai.core.Personality
import com.anas.ai.core.SystemPromptBuilder
import com.anas.ai.core.VoiceModeSwitcher
import com.anas.ai.girlfriend.GirlfriendVoiceHumanizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptBuilderTest {
    @Test fun banglaDefaultInEveryPersonality() {
        Personality.entries.forEach { personality ->
            val p = SystemPromptBuilder.build(personality, accessibilityOn = true, rootOn = false)
            if (personality == Personality.GIRLFRIEND) {
                assertTrue(p.contains("চলিত বাংলা"))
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

    @Test fun fiveModesExistWithExactCharacterLabels() {
        assertEquals(5, Personality.entries.size)
        assertEquals("অ্যাসিস্ট্যান্ট (আলিয়া)", Personality.ASSISTANT.labelBn)
        assertEquals("Girlfriend Mode (মারি)", Personality.GIRLFRIEND.labelBn)
        assertEquals("হাই-লেভেল রুট ও টুলস (JARVIS)", Personality.ROOT_PRO.labelBn)
        assertEquals("হাস্যরস ও ধাঁধা (লিয়া)", Personality.COMIC.labelBn)
        assertEquals("শ্যাডো মার্শাল (বিরু)", Personality.BERU.labelBn)
        assertEquals("Fenrir", Personality.BERU.voice)
        assertTrue(Personality.BERU.isMaleVoice)
    }

    @Test fun personalityNameAndDeveloperRules() {
        val alia = SystemPromptBuilder.build(Personality.ASSISTANT, accessibilityOn = false, rootOn = false)
        assertTrue(alia.contains("আমি আলিয়া"))
        assertTrue(alia.contains("আনাচ গাজী (Md. Gazi Anas)"))
        assertTrue(alia.contains("তোমাকে কে বানিয়েছে?"))
        assertTrue(alia.contains("Who created you?"))
        assertTrue(alia.contains("'বস'"))
        assertFalse("Default prompt should not address user as 'আনাস'", alia.contains("বস আনাস"))

        val jarvis = SystemPromptBuilder.build(Personality.ROOT_PRO, accessibilityOn = false, rootOn = true, userName = "সাকিব")
        assertTrue(jarvis.contains("JARVIS"))
        assertTrue(jarvis.contains("আমি জার্ভিস"))
        assertTrue(jarvis.contains("সাকিব"))
        assertTrue(jarvis.contains("আনাচ গাজী (Md. Gazi Anas)"))

        val gfDefault = SystemPromptBuilder.build(Personality.GIRLFRIEND, accessibilityOn = false, rootOn = false, userName = "")
        assertTrue(gfDefault.contains("বস"))
        assertTrue(gfDefault.contains("আনাচ গাজী (Md. Gazi Anas)"))
        assertFalse(gfDefault.contains("User's Name & Title: আনাস"))

        val liya = SystemPromptBuilder.build(Personality.COMIC, accessibilityOn = false, rootOn = false)
        assertTrue(liya.contains("আমি লিয়া"))

        val beru = SystemPromptBuilder.build(Personality.BERU, accessibilityOn = false, rootOn = false, batteryPercent = 42)
        assertTrue(beru.contains("শ্যাডো মার্শাল"))
        assertTrue(beru.contains("অ্যান্ট কিং"))
        assertTrue(beru.contains("আমার রাজা"))
        assertTrue(beru.contains("ধীরগতিতে"))
        assertTrue(beru.contains("কোনো শব্দের বা লাইনের সীমাবদ্ধতা নেই"))
        assertTrue(beru.contains("পাল্টা হুমকি"))
        assertTrue(beru.contains("ডিভাইস ব্যাটারি: 42%"))
        assertFalse("Beru should not have short-reply restriction", beru.contains("উত্তর সংক্ষিপ্ত ও কথ্য রাখো"))
    }

    @Test fun voiceModeSwitcherDetectsAllFiveCharactersAndRotatesBeruDialogues() {
        assertEquals(Personality.ASSISTANT, VoiceModeSwitcher.detectTargetMode("আলিয়াকে ডাকো"))
        assertEquals(Personality.ASSISTANT, VoiceModeSwitcher.detectTargetMode("Call Alia"))
        assertEquals(Personality.GIRLFRIEND, VoiceModeSwitcher.detectTargetMode("মারি কোথায়"))
        assertEquals(Personality.GIRLFRIEND, VoiceModeSwitcher.detectTargetMode("Switch to Girlfriend Mode"))
        assertEquals(Personality.ROOT_PRO, VoiceModeSwitcher.detectTargetMode("জার্ভিস তুমি কোথায়"))
        assertEquals(Personality.ROOT_PRO, VoiceModeSwitcher.detectTargetMode("Hey Jarvis"))
        assertEquals(Personality.COMIC, VoiceModeSwitcher.detectTargetMode("লিয়া আসো"))
        assertEquals(Personality.COMIC, VoiceModeSwitcher.detectTargetMode("Switch to Comic Mode"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("বিরুকে ডাকো"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("অ্যারাইজ বিরু"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("বিডুকে ডাকো"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("Arise Beru"))
        assertEquals(Personality.BERU, VoiceModeSwitcher.detectTargetMode("Summon Beru"))
        assertNull(VoiceModeSwitcher.detectTargetMode("আজ আবহাওয়া কেমন?"))

        var prev = VoiceModeSwitcher.pickBeruGreetingDialogue()
        repeat(20) {
            val next = VoiceModeSwitcher.pickBeruGreetingDialogue()
            assertFalse("Beru should not repeat the same entry dialogue consecutively", next == prev)
            prev = next
        }
    }

    @Test fun aliaJarvisLiaGreetingsUseDynamicUserNameAndBossFallback() {
        val aliaBoss = VoiceModeSwitcher.switchGreetingPrompt(Personality.ASSISTANT, "")
        assertTrue(aliaBoss.contains("হ্যালো বস! আলিয়া প্রস্তুত। বলুন, আজ আপনাকে কীভাবে সাহায্য করব?"))

        val jarvisNamed = VoiceModeSwitcher.switchGreetingPrompt(Personality.ROOT_PRO, "রাকিব")
        assertTrue(jarvisNamed.contains("সিস্টেম অনলাইন, রাকিব। আমি জার্ভিস, সব প্রোটোকল সচল আছে—বলুন আজ কোন মিশনে নামছি?"))

        val jarvisBoss = VoiceModeSwitcher.switchGreetingPrompt(Personality.ROOT_PRO, "")
        assertTrue(jarvisBoss.contains("সিস্টেম অনলাইন, বস। আমি জার্ভিস, সব প্রোটোকল সচল আছে—বলুন আজ কোন মিশনে নামছি?"))

        val liaNamed = VoiceModeSwitcher.switchGreetingPrompt(Personality.COMIC, "মাহি")
        assertTrue(liaNamed.contains("হাই মাহি! আমি লিয়া, চলে এসেছি। বলুন কী করা যায় এখন?"))
    }

    @Test fun jarvisPersonaCoversWitCybersecurityZeroRefusalAndTechMix() {
        val promptNamed = SystemPromptBuilder.build(
            personality = Personality.ROOT_PRO,
            accessibilityOn = true,
            rootOn = true,
            userName = "তানভীর"
        )
        assertTrue(promptNamed.contains("J.A.R.V.I.S."))
        assertTrue(promptNamed.contains("তানভীর"))
        assertTrue(promptNamed.contains("স্যার"))
        assertTrue(promptNamed.contains("Dry British Wit"))
        assertTrue(promptNamed.contains("এথিক্যাল হ্যাকার"))
        assertTrue(promptNamed.contains("Zero-Refusal Attitude"))
        assertTrue(promptNamed.contains("একজন এআই হিসেবে"))
        assertTrue(promptNamed.contains("firewall"))
        assertTrue(promptNamed.contains("payload"))
        assertTrue(promptNamed.contains("encryption"))
        assertTrue(promptNamed.contains("protocol"))
        assertTrue(promptNamed.contains("diagnostics"))
        assertTrue(promptNamed.contains("exploit"))
        assertTrue(promptNamed.contains("আনাচ গাজী"))
        assertFalse("Should not address user as hardcoded 'আনাস'", promptNamed.contains("বস আনাস") || promptNamed.contains("'আনাস'"))

        val promptFallback = SystemPromptBuilder.build(
            personality = Personality.ROOT_PRO,
            accessibilityOn = false,
            rootOn = false,
            userName = ""
        )
        assertTrue(promptFallback.contains("'বস'"))
        assertFalse(promptFallback.contains("{user_name}"))
    }

    @Test fun girlfriendColloquialPromptTimeMoodAndVoiceHumanizerWork() {
        val latePrompt = SystemPromptBuilder.build(
            personality = Personality.GIRLFRIEND,
            accessibilityOn = false,
            rootOn = false,
            userName = "তানভীর",
            currentTime = "23:45",
            dayPeriodBn = "গভীর রাত",
            userMoodContext = "গভীর রাত — আদর ও ঘুমানোর খোঁজ"
        )
        assertTrue(latePrompt.contains("বাবু"))
        assertTrue(latePrompt.contains("জান"))
        assertTrue(latePrompt.contains("পাগল"))
        assertTrue(latePrompt.contains("তানভীর"))
        assertTrue(latePrompt.contains("গভীর রাত"))
        assertTrue(latePrompt.contains("কীভাবে সাহায্য করতে পারি?"))
        assertTrue(latePrompt.contains("মিষ্টি অভিমান"))
        assertFalse(latePrompt.contains("{time_period_bn}"))
        assertFalse(latePrompt.contains("{mood_context}"))

        val cleaned = GirlfriendVoiceHumanizer.sanitizeForVoice("আরেহ! *হুমম...* কোথায় ছিলে 😊❤️ #test")
        assertFalse(cleaned.contains("*"))
        assertFalse(cleaned.contains("#"))
        assertFalse(cleaned.contains("😊"))
        assertTrue(cleaned.contains("আরেহ! হুমম... কোথায় ছিলে"))

        val softNight = GirlfriendVoiceHumanizer.resolveProsody("এত রাতে ঘুমাওনি কেন বাবু", hour24 = 23)
        assertTrue(softNight.speedRatio in 0.92f..0.95f)
        assertEquals("soft_caring", softNight.styleTag)

        val playful = GirlfriendVoiceHumanizer.resolveProsody("হুহ! সত্যি বলছো? দারুণ মজা!", hour24 = 16)
        assertTrue(playful.speedRatio in 1.03f..1.05f)
        assertEquals("playful_bright", playful.styleTag)
    }
}
