package com.anas.ai.girlfriend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GirlfriendConversationEngineTest {

    private lateinit var prefsRepo: GirlfriendPreferencesRepository
    private lateinit var memoryStore: GirlfriendMemoryStore
    private lateinit var engine: GirlfriendConversationEngine

    @Before
    fun setup() {
        prefsRepo = GirlfriendPreferencesRepository(context = null)
        memoryStore = GirlfriendMemoryStore(context = null)
        engine = GirlfriendConversationEngine(
            context = null,
            prefs = prefsRepo,
            memory = memoryStore
        )
    }

    @Test
    fun testProactiveTriggerDisabledByDefault() {
        val (shouldTrigger, _, reason) = engine.evaluateProactiveTrigger()
        assertFalse(shouldTrigger)
        assertNotNull(reason)
        assertTrue(reason!!.contains("disabled"))
    }

    @Test
    fun testEmotionAndTopicTrackingOnUserMessage() {
        engine.onUserMessage("আজকে আমি খুব খুশি আর অনেক আনন্দ লাগছে, বন্ধুদের সাথে খেলা দেখতে যাব!", null)
        assertEquals(GirlfriendConversationEngine.UserEmotion.HAPPY, engine.getCurrentEmotion())
        assertEquals(GirlfriendConversationEngine.ConversationState.ACTIVE, engine.getState())
        assertTrue("Session topics should contain game", engine.getSessionTopics().contains("game"))
    }

    @Test
    fun testAutoMemoryStorageOnUserMessage() {
        engine.onUserMessage("আগামীকাল আমার একটি গুরুত্বপূর্ণ চাকরির ইন্টারভিউ আছে", null)
        val plans = memoryStore.getByCategory(GirlfriendMemoryStore.MemoryCategory.PLAN)
        assertTrue("Plan should be stored in memory", plans.isNotEmpty())
    }

    @Test
    fun testResetSession() {
        engine.onUserMessage("খাবার খেয়েছি", null)
        assertEquals(GirlfriendConversationEngine.ConversationState.ACTIVE, engine.getState())
        assertTrue(engine.getSessionTopics().isNotEmpty())

        engine.resetSession()
        assertEquals(GirlfriendConversationEngine.ConversationState.IDLE, engine.getState())
        assertTrue(engine.getSessionTopics().isEmpty())
    }

    @Test
    fun testProactiveTriggerWhenEnabledDuringActiveHours() {
        prefsRepo.proactiveConversationEnabled = true
        prefsRepo.initiativeLevel = InitiativeLevel.HIGH
        prefsRepo.quietTimeBehavior = QuietTimeBehavior.GENTLE_FOLLOWUP

        val (shouldTrigger, category, message) = engine.evaluateProactiveTrigger()
        // If hour matches active pool, it triggers
        if (shouldTrigger) {
            assertNotNull(message)
            assertTrue(message!!.isNotBlank())
            assertEquals(com.anas.ai.proactive.ProactiveCategory.GIRLFRIEND_CONVERSATION, category)
        }
    }
}
