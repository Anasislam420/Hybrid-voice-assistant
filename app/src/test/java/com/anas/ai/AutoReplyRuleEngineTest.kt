package com.anas.ai

import com.anas.ai.messaging.AutoReplyRuleEngine
import com.anas.ai.messaging.AutomationMode
import com.anas.ai.messaging.AutomationPreferencesProvider
import com.anas.ai.messaging.DetectedMessage
import com.anas.ai.messaging.EventStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeAutomationPreferences(
    override var isAutomationEnabled: Boolean = true,
    override var automationMode: AutomationMode = AutomationMode.SUGGESTION_ONLY,
    override var delayedIntroEnabled: Boolean = true,
    override var delayedIntroSeconds: Int = 180,
    override var introductoryMessage: String = "আসসালামু আলাইকুম!",
    override var whatsappEnabled: Boolean = true,
    override var messengerEnabled: Boolean = true,
    override var facebookEnabled: Boolean = true,
    override var gmailEnabled: Boolean = true,
    override var cooldownMinutes: Int = 15,
    override var sessionPeriodHours: Int = 4,
    override var aiReplySuggestionsEnabled: Boolean = true,
    override var a11yFallbackEnabled: Boolean = false,
    override var rootFallbackEnabled: Boolean = true
) : AutomationPreferencesProvider {
    override fun isAppEnabled(packageName: String): Boolean = when (packageName) {
        "com.whatsapp" -> whatsappEnabled
        "com.facebook.orca" -> messengerEnabled
        "com.facebook.katana" -> facebookEnabled
        "com.google.android.gm" -> gmailEnabled
        else -> false
    }
}

class AutoReplyRuleEngineTest {

    private lateinit var prefs: FakeAutomationPreferences
    private lateinit var engine: AutoReplyRuleEngine

    @Before
    fun setup() {
        prefs = FakeAutomationPreferences()
        engine = AutoReplyRuleEngine(prefs)
    }

    private fun createMessage(
        pkg: String = "com.whatsapp",
        sender: String = "Rahim",
        convId: String = "Rahim",
        text: String = "Hello there",
        isOutgoing: Boolean = false
    ) = DetectedMessage(
        notificationKey = "key_1",
        packageName = pkg,
        sender = sender,
        conversationId = convId,
        messageText = text,
        timestamp = System.currentTimeMillis(),
        isGroup = false,
        replyAction = null,
        isOutgoing = isOutgoing
    )

    @Test
    fun skipsWhenGloballyDisabled() {
        prefs.isAutomationEnabled = false
        val msg = createMessage()
        val result = engine.evaluate(msg)
        assertTrue(result is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_DISABLED, (result as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun skipsWhenAppDisabled() {
        prefs.whatsappEnabled = false
        val msg = createMessage(pkg = "com.whatsapp")
        val result = engine.evaluate(msg)
        assertTrue(result is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_DISABLED, (result as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun skipsOutgoingOrSelfMessage() {
        val msg = createMessage(isOutgoing = true)
        val result = engine.evaluate(msg)
        assertTrue(result is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_SELF, (result as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun skipsSensitiveKeywords() {
        val otpMsg = createMessage(text = "Your OTP is 492810. Do not share.")
        val result = engine.evaluate(otpMsg)
        assertTrue(result is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_SENSITIVE, (result as AutoReplyRuleEngine.EvaluationResult.Skipped).status)

        val bankMsg = createMessage(text = "Please send to bank account number 1029384")
        val bankResult = engine.evaluate(bankMsg)
        assertTrue(bankResult is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_SENSITIVE, (bankResult as AutoReplyRuleEngine.EvaluationResult.Skipped).status)

        val bkashMsg = createMessage(text = "আপনার bKash PIN কারো সাথে শেয়ার করবেন না")
        val bkashResult = engine.evaluate(bkashMsg)
        assertTrue(bkashResult is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_SENSITIVE, (bkashResult as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun skipsDuplicateWithinWindow() {
        val msg = createMessage(text = "Are you available?")
        val first = engine.evaluate(msg)
        assertEquals(AutoReplyRuleEngine.EvaluationResult.Proceed, first)

        val duplicate = createMessage(text = "Are you available?")
        val second = engine.evaluate(duplicate)
        assertTrue(second is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_DUPLICATE, (second as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun limitsIntroductoryMessageToOncePerSession() {
        val msg = createMessage(sender = "Karim", convId = "Karim", text = "Hi")
        val first = engine.evaluate(msg, isIntroductory = true)
        assertEquals(AutoReplyRuleEngine.EvaluationResult.Proceed, first)

        engine.recordReplySent("com.whatsapp", "Karim", isIntroductory = true)

        val nextMsg = createMessage(sender = "Karim", convId = "Karim", text = "Are you there?")
        val second = engine.evaluate(nextMsg, isIntroductory = true)
        assertTrue(second is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_COOLDOWN, (second as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }

    @Test
    fun respectsCooldownPeriod() {
        val msg = createMessage(sender = "Sadik", convId = "Sadik", text = "Ping")
        val first = engine.evaluate(msg, isIntroductory = false)
        assertEquals(AutoReplyRuleEngine.EvaluationResult.Proceed, first)

        engine.recordReplySent("com.whatsapp", "Sadik", isIntroductory = false)

        val nextMsg = createMessage(sender = "Sadik", convId = "Sadik", text = "Ping 2")
        val second = engine.evaluate(nextMsg, isIntroductory = false)
        assertTrue(second is AutoReplyRuleEngine.EvaluationResult.Skipped)
        assertEquals(EventStatus.SKIPPED_COOLDOWN, (second as AutoReplyRuleEngine.EvaluationResult.Skipped).status)
    }
}
