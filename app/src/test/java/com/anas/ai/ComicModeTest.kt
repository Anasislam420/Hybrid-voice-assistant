package com.anas.ai

import com.anas.ai.comic.*
import com.anas.ai.core.Personality
import com.anas.ai.core.SystemPromptBuilder
import com.anas.ai.proactive.ProactiveCategory
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ComicModeTest {

    @Before
    fun setUp() {
        ComicEntertainmentEngine.resetHistory()
    }

    @Test
    fun testComicPersonalityConfig() {
        val comic = Personality.COMIC
        assertEquals("comic", comic.key)
        assertEquals("Aoede", comic.voice)
        assertFalse("Comic mode should use female voice (Aoede)", comic.isMaleVoice)
        assertEquals(comic, Personality.fromKey("comic"))
    }

    @Test
    fun testComicSystemPromptBuilder() {
        val prompt = SystemPromptBuilder.build(Personality.COMIC, accessibilityOn = false, rootOn = false)
        assertTrue("Identity should be Liya", prompt.contains("তোমার নাম লিয়া"))
        assertTrue(
            "Developer should be Md. Gazi Anas",
            prompt.contains("মোঃ গাজী আনাস") && prompt.contains("Md. Gazi Anas")
        )
        assertTrue("Should contain Comic persona header", prompt.contains("হাস্যরস ও ধাঁধা (লিয়া)"))
        assertTrue("Bengali default", prompt.contains("ডিফল্ট ভাষা বাংলা"))
        assertTrue("Riddle strict rules", prompt.contains("ধাঁধার কঠোর নিয়ম"))
        assertTrue("One riddle at a time", prompt.contains("একবারে কেবল একটি ধাঁধা"))
        assertTrue("Hint instruction", prompt.contains("হিন্ট"))
        assertTrue("Serious conversation fallback", prompt.contains("গুরুত্বপূর্ণ সতর্কতা ও গম্ভীর মুহূর্তের নিয়ম"))
        assertTrue("Mode isolation from girlfriend mode", prompt.contains("এটি গার্লফ্রেন্ড মোড নয়"))
    }

    @Test
    fun testAllEightRiddleCategoriesExist() {
        val categories = RiddleCategory.entries
        assertEquals(8, categories.size)
        assertTrue(categories.contains(RiddleCategory.TRADITIONAL))
        assertTrue(categories.contains(RiddleCategory.LOGICAL))
        assertTrue(categories.contains(RiddleCategory.FUNNY))
        assertTrue(categories.contains(RiddleCategory.TRICK))
        assertTrue(categories.contains(RiddleCategory.WORDPLAY))
        assertTrue(categories.contains(RiddleCategory.UNEXPECTED))
        assertTrue(categories.contains(RiddleCategory.GENERAL_KNOWLEDGE))
        assertTrue(categories.contains(RiddleCategory.BRAIN_TEASER))

        // Ensure engine has riddles populated
        assertTrue("Riddle library should not be empty", ComicEntertainmentEngine.riddles.isNotEmpty())
    }

    @Test
    fun testFourRiddleDifficulties() {
        val difficulties = RiddleDifficulty.entries
        assertEquals(4, difficulties.size)
        assertTrue(difficulties.contains(RiddleDifficulty.EASY))
        assertTrue(difficulties.contains(RiddleDifficulty.MEDIUM))
        assertTrue(difficulties.contains(RiddleDifficulty.CHALLENGING))
        assertTrue(difficulties.contains(RiddleDifficulty.TRICK))
    }

    @Test
    fun testRiddleDeliveryAndHintWithoutSpoilingAnswer() {
        val riddle = ComicEntertainmentEngine.getNextRiddle()
        assertNotNull(riddle)
        assertTrue("Question should not be empty", riddle.questionBn.isNotBlank())
        assertTrue("Answer should not be empty", riddle.answerBn.isNotBlank())
        assertTrue("Hint should not be empty", riddle.hintBn.isNotBlank())
        assertFalse(
            "Question text must not contain the exact answer",
            riddle.questionBn.contains(riddle.answerBn)
        )
    }

    @Test
    fun testRiddleEvaluationCorrectAndIncorrect() {
        val riddle = ComicEntertainmentEngine.riddles.first()
        val accepted = riddle.acceptedKeywords.first()

        val evalCorrect = ComicEntertainmentEngine.evaluateAnswer(riddle, accepted)
        assertEquals(AnswerVerdict.CORRECT, evalCorrect.verdict)
        assertTrue(evalCorrect.messageBn.isNotBlank())

        val evalWrong = ComicEntertainmentEngine.evaluateAnswer(riddle, "সম্পূর্ণ ভুল উত্তর যা মিলবে না")
        assertEquals(AnswerVerdict.INCORRECT, evalWrong.verdict)
    }

    @Test
    fun testAdaptiveDifficultyProgression() {
        ComicEntertainmentEngine.resetHistory()
        assertEquals(RiddleDifficulty.EASY, ComicEntertainmentEngine.currentDifficulty)

        val riddleEasy = ComicEntertainmentEngine.getNextRiddle(difficulty = RiddleDifficulty.EASY)
        // 2 consecutive correct answers should advance difficulty
        ComicEntertainmentEngine.evaluateAnswer(riddleEasy, riddleEasy.acceptedKeywords.first())
        ComicEntertainmentEngine.evaluateAnswer(riddleEasy, riddleEasy.acceptedKeywords.first())
        assertEquals(RiddleDifficulty.MEDIUM, ComicEntertainmentEngine.currentDifficulty)

        // Wrong answers drop difficulty back down
        ComicEntertainmentEngine.evaluateAnswer(riddleEasy, "ভুল উত্তর")
        ComicEntertainmentEngine.evaluateAnswer(riddleEasy, "আবার ভুল উত্তর")
        assertEquals(RiddleDifficulty.EASY, ComicEntertainmentEngine.currentDifficulty)
    }

    @Test
    fun testDeduplicationAvoidsImmediateRepeat() {
        ComicEntertainmentEngine.resetHistory()
        val r1 = ComicEntertainmentEngine.getNextRiddle()
        val r2 = ComicEntertainmentEngine.getNextRiddle()
        assertNotEquals("Subsequent riddles should not be identical immediately", r1.id, r2.id)
    }

    @Test
    fun testTenComedyCategoriesAthroughJ() {
        val cats = ComedyCategory.entries
        assertEquals(10, cats.size)
        val expectedCodes = listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
        assertEquals(expectedCodes, cats.map { it.code })

        // Check random comedy delivery
        val comedy = ComicEntertainmentEngine.getRandomComedy()
        assertNotNull(comedy)
        assertTrue(comedy.setupBn.isNotBlank())
        assertTrue(comedy.punchlineBn.isNotBlank())
    }

    @Test
    fun testTenInteractiveGames() {
        val games = InteractiveGameType.entries
        assertEquals(10, games.size)
        games.forEachIndexed { idx, game ->
            assertEquals(idx + 1, game.index)
            assertTrue(game.nameBn.isNotBlank())
            assertTrue(game.descriptionBn.isNotBlank())
        }

        // Start a game session
        val intro = ComicEntertainmentEngine.startInteractiveGame(InteractiveGameType.TEN_SECOND_RIDDLE, "sess_1")
        assertTrue(intro.contains("১০ সেকেন্ডের ধাঁধা"))
        val session = ComicEntertainmentEngine.getActiveSession("sess_1")
        assertNotNull(session)
        assertEquals(InteractiveGameType.TEN_SECOND_RIDDLE, session?.gameType)

        // End session
        ComicEntertainmentEngine.endSession("sess_1")
        assertNull(ComicEntertainmentEngine.getActiveSession("sess_1"))
    }

    @Test
    fun testIntentDetection() {
        assertEquals(ComicIntent.SERIOUS_HELP, ComicEntertainmentEngine.detectIntent("আমার মন খুব খারাপ"))
        assertEquals(ComicIntent.SERIOUS_HELP, ComicEntertainmentEngine.detectIntent("আমি অনেক অসুস্থ"))
        assertEquals(ComicIntent.SERIOUS_HELP, ComicEntertainmentEngine.detectIntent("বিপদে পড়েছি সাহায্য করো"))

        assertEquals(ComicIntent.REQUEST_RIDDLE, ComicEntertainmentEngine.detectIntent("আমাকে একটা ধাঁধা ধরো"))
        assertEquals(ComicIntent.REQUEST_JOKE, ComicEntertainmentEngine.detectIntent("একটা হাসির জোক শোনাও"))
        assertEquals(ComicIntent.REQUEST_GAME, ComicEntertainmentEngine.detectIntent("চল কোনো মজার খেলা খেলি"))
        assertEquals(ComicIntent.REQUEST_HINT, ComicEntertainmentEngine.detectIntent("একটু হিন্ট বা ক্লু দাও তো"))
        assertEquals(ComicIntent.GIVE_UP, ComicEntertainmentEngine.detectIntent("আমি জানি না বলে দাও"))
    }

    @Test
    fun testProactiveCategoryComicIntegration() {
        assertTrue(ProactiveCategory.entries.contains(ProactiveCategory.COMIC_ENTERTAINMENT))
    }
}
