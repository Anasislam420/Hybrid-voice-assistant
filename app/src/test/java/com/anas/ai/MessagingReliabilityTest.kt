package com.anas.ai

import com.anas.ai.messaging.AutomationEventLogger
import com.anas.ai.messaging.EventStatus
import com.anas.ai.messaging.ReplyActionDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessagingReliabilityTest {

    @Before
    fun setup() {
        ReplyActionDispatcher.clearRecentDispatches()
    }

    @Test
    fun testBlankMessageValidation() = runBlocking {
        // Validation check happens before context is used
        // Passing a mock/dummy or checking validation logic directly
        val dummyContext = DummyContext()
        val result = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "   ",
            fallbackToAccessibility = false
        )
        assertTrue(result is ReplyActionDispatcher.DispatchResult.Failure)
        val failure = result as ReplyActionDispatcher.DispatchResult.Failure
        assertEquals(ReplyActionDispatcher.SendStage.VALIDATION, failure.stage)
        assertEquals("Reply text is blank", failure.reason)
    }

    @Test
    fun testDuplicateDispatchBlockedWithinCooldown() = runBlocking {
        val dummyContext = DummyContext()
        // First dispatch with no action and no fallback will fail with no action, but mark the duplicate key
        val res1 = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "Hello world",
            fallbackToAccessibility = false,
            targetPackage = "com.whatsapp",
            conversationId = "User123"
        )
        assertTrue(res1 is ReplyActionDispatcher.DispatchResult.Failure)
        assertEquals(ReplyActionDispatcher.SendStage.VALIDATION, (res1 as ReplyActionDispatcher.DispatchResult.Failure).stage)

        // Second immediate dispatch with the identical text and conversation should be caught by duplicate check
        val res2 = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "Hello world",
            fallbackToAccessibility = false,
            targetPackage = "com.whatsapp",
            conversationId = "User123"
        )
        assertTrue(res2 is ReplyActionDispatcher.DispatchResult.Failure)
        val failure2 = res2 as ReplyActionDispatcher.DispatchResult.Failure
        assertEquals(ReplyActionDispatcher.SendStage.DUPLICATE_CHECK, failure2.stage)
        assertTrue(failure2.reason.contains("Duplicate reply dispatch blocked"))
    }

    @Test
    fun testLoggerSanitizesSensitiveData() {
        val logger = AutomationEventLogger()

        val event = logger.log(
            packageName = "com.whatsapp",
            sender = "Security Alert",
            summary = "Login verification",
            status = EventStatus.DETECTED,
            details = "Your secret code is 849201. Do not share your password: myPassword123 with credit card 4111-2222-3333-4444"
        )

        assertFalse("Raw OTP must be redacted", event.details.contains("849201"))
        assertTrue("Redacted number placeholder present", event.details.contains("[REDACTED_NUM]"))
        assertFalse("Raw password must not be logged", event.details.contains("myPassword123"))
        assertFalse("Raw credit card number must not be logged", event.details.contains("4111-2222-3333-4444"))
    }

    private class DummyContext : android.content.ContextWrapper(null)
}
