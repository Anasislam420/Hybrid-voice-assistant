package com.anas.ai

import com.anas.ai.comic.AnswerVerdict
import com.anas.ai.comic.ComedyCategory
import com.anas.ai.comic.ComicEntertainmentEngine
import com.anas.ai.comic.ComicIntent
import com.anas.ai.comic.InteractiveGameType
import com.anas.ai.comic.RiddleCategory
import com.anas.ai.comic.RiddleDifficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ComicEntertainmentEngineTest {

    @Before
    fun setUp() {
        ComicEntertainmentEngine.resetHistory()
    }

    @Test
    fun testRiddleCategoriesAndDifficultiesCoverage() {
        assertTrue("Riddle categories should have 8 items", RiddleCategory.entries.size >= 8)
        assertTrue("Riddle difficulties should have 4 levels", RiddleDifficulty.entries.size == 4)

        val allCategories = RiddleCategory.entries
        assertTrue(allCategories.contains(RiddleCategory.TRADITIONAL))
        assertTrue(allCategories.contains(RiddleCategory.LOGICAL))
        assertTrue(allCategories.contains(RiddleCategory.FUNNY))
        assertTrue(allCategories.contains(RiddleCategory.TRICK))
        assertTrue(allCategories.contains(RiddleCategory.WORDPLAY))
        assertTrue(allCategories.contains(RiddleCategory.UNEXPECTED))
        assertTrue(allCategories.contains(RiddleCategory.GENERAL_KNOWLEDGE))
        assertTrue(allCategories.contains(RiddleCategory.BRAIN_TEASER))

        val riddles = ComicEntertainmentEngine.riddles
        assertTrue("Riddle bank must not be empty", riddles.isNotEmpty())

        for (riddle in riddles) {
            assertTrue("Question must not be empty", riddle.questionBn.isNotBlank())
            assertTrue("Answer must not be empty", riddle.answerBn.isNotBlank())
            assertTrue("Hint must not be empty", riddle.hintBn.isNotBlank())
            assertTrue("Funny explanation must not be empty", riddle.funnyExplanationBn.isNotBlank())
            assertTrue("Accepted keywords must not be empty", riddle.acceptedKeywords.isNotEmpty())
        }
    }

    @Test
    fun testComedyCategoriesCoverage() {
        assertEquals("Comedy library must have 10 categories (A to J)", 10, ComedyCategory.entries.size)

        val categories = ComedyCategory.entries.map { it.code }
        for (code in listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")) {
            assertTrue("Category code $code must exist", categories.contains(code))
        }

        val comedyBits = ComicEntertainmentEngine.comedyBits
        assertTrue("Comedy bits bank must not be empty", comedyBits.isNotEmpty())
        for (bit in comedyBits) {
            assertTrue("Setup must not be blank", bit.setupBn.isNotBlank())
            assertTrue("Punchline must not be blank", bit.punchlineBn.isNotBlank())
        }
    }

    @Test
    fun testInteractiveGameTypesCoverage() {
        assertEquals("Must support 10 interactive games", 10, InteractiveGameType.entries.size)

        for (game in InteractiveGameType.entries) {
            val prompt = ComicEntertainmentEngine.startInteractiveGame(game, sessionId = "test_${game.name}")
            assertTrue("Game prompt for ${game.name} must not be blank", prompt.isNotBlank())
            val session = ComicEntertainmentEngine.getActiveSession("test_${game.name}")
            assertNotNull("Session must be created for ${game.name}", session)
            assertTrue("Session must be active", session?.active == true)
            ComicEntertainmentEngine.endSession("test_${game.name}")
        }
    }

    @Test
    fun testRiddleEvaluationCorrectAnswer() {
        val riddle = ComicEntertainmentEngine.findRiddle("rid_001")
        assertNotNull("Riddle rid_001 must exist", riddle)

        val eval = ComicEntertainmentEngine.evaluateAnswer(riddle!!, "আমার মনে হয় এটা তোয়ালে")
        assertEquals(AnswerVerdict.CORRECT, eval.verdict)
        assertTrue(eval.answerRevealed)
        assertTrue(eval.scoreDelta > 0)
        assertTrue(eval.messageBn.contains("সাবাশ"))
    }

    @Test
    fun testRiddleEvaluationIncorrectAnswer() {
        val riddle = ComicEntertainmentEngine.findRiddle("rid_001")
        assertNotNull(riddle)

        val eval = ComicEntertainmentEngine.evaluateAnswer(riddle!!, "এটা মনে হয় নদী")
        assertEquals(AnswerVerdict.INCORRECT, eval.verdict)
        assertFalse(eval.answerRevealed)
        assertTrue(eval.scoreDelta < 0)
    }

    @Test
    fun testRiddleEvaluationHintRequested() {
        val riddle = ComicEntertainmentEngine.findRiddle("rid_001")
        assertNotNull(riddle)

        val eval = ComicEntertainmentEngine.evaluateAnswer(riddle!!, "আমাকে একটা ছোট ক্লু বা হিন্ট দাও তো")
        assertEquals(AnswerVerdict.HINT_REQUESTED, eval.verdict)
        assertFalse(eval.answerRevealed)
        assertTrue(eval.messageBn.contains(riddle.hintBn))
    }

    @Test
    fun testRiddleEvaluationGaveUp() {
        val riddle = ComicEntertainmentEngine.findRiddle("rid_001")
        assertNotNull(riddle)

        val eval = ComicEntertainmentEngine.evaluateAnswer(riddle!!, "আমি আর পারছি না, হাল ছেড়ে দিলাম, তুমিই বলো")
        assertEquals(AnswerVerdict.GAVE_UP, eval.verdict)
        assertTrue(eval.answerRevealed)
        assertTrue(eval.messageBn.contains(riddle.answerBn))
    }

    @Test
    fun testRiddleDeduplicationTracking() {
        val seen = mutableSetOf<String>()
        val total = ComicEntertainmentEngine.riddles.size
        for (i in 0 until total) {
            val r = ComicEntertainmentEngine.getNextRiddle()
            assertFalse("Recently pulled riddle should avoid repetition within cycle: ${r.id}", seen.contains(r.id))
            seen.add(r.id)
        }
    }

    @Test
    fun testComedyDeduplicationTracking() {
        val seen = mutableSetOf<String>()
        val total = ComicEntertainmentEngine.comedyBits.size
        for (i in 0 until total) {
            val c = ComicEntertainmentEngine.getRandomComedy()
            assertFalse("Recently pulled comedy bit should avoid repetition within cycle: ${c.id}", seen.contains(c.id))
            seen.add(c.id)
        }
    }

    @Test
    fun testDynamicDifficultyProgression() {
        val riddle = ComicEntertainmentEngine.findRiddle("rid_001")!!
        assertEquals(RiddleDifficulty.EASY, ComicEntertainmentEngine.currentDifficulty)

        // 2 consecutive correct answers elevate difficulty
        ComicEntertainmentEngine.evaluateAnswer(riddle, "তোয়ালে")
        ComicEntertainmentEngine.evaluateAnswer(riddle, "গামছা")
        assertEquals(RiddleDifficulty.MEDIUM, ComicEntertainmentEngine.currentDifficulty)

        ComicEntertainmentEngine.evaluateAnswer(riddle, "তোয়ালে")
        ComicEntertainmentEngine.evaluateAnswer(riddle, "গামছা")
        assertEquals(RiddleDifficulty.CHALLENGING, ComicEntertainmentEngine.currentDifficulty)

        // 2 consecutive wrong answers decrease difficulty
        ComicEntertainmentEngine.evaluateAnswer(riddle, "ভুল উত্তর ১")
        ComicEntertainmentEngine.evaluateAnswer(riddle, "ভুল উত্তর ২")
        assertEquals(RiddleDifficulty.MEDIUM, ComicEntertainmentEngine.currentDifficulty)
    }

    @Test
    fun testIntentDetection() {
        assertEquals(ComicIntent.REQUEST_RIDDLE, ComicEntertainmentEngine.detectIntent("আমাকে একটা কঠিন ধাঁধা দাও"))
        assertEquals(ComicIntent.REQUEST_JOKE, ComicEntertainmentEngine.detectIntent("একটা হাসির কৌতুক বলো তো"))
        assertEquals(ComicIntent.REQUEST_GAME, ComicEntertainmentEngine.detectIntent("চলো একটা মজার খেলা খেলি"))
        assertEquals(ComicIntent.REQUEST_HINT, ComicEntertainmentEngine.detectIntent("একটু হিন্ট বা ক্লু পাওয়া যাবে?"))
        assertEquals(ComicIntent.GIVE_UP, ComicEntertainmentEngine.detectIntent("আমি জানি না, পারলাম না"))
        assertEquals(ComicIntent.SERIOUS_HELP, ComicEntertainmentEngine.detectIntent("আমার খুব মন খারাপ, খুব অসুস্থ লাগছে এবং সাহায্য দরকার"))
        assertEquals(ComicIntent.GENERAL_CHAT, ComicEntertainmentEngine.detectIntent("আজকের আবহাওয়া কেমন?"))
    }
}
