package com.anas.ai

import com.anas.ai.messaging.agent.ChatIdentityResolver
import com.anas.ai.messaging.agent.ConversationState
import com.anas.ai.messaging.agent.ConversationStateMachine
import com.anas.ai.messaging.agent.DetectionSource
import com.anas.ai.messaging.agent.MessageDirection
import com.anas.ai.messaging.agent.MessageFingerprintCache
import com.anas.ai.messaging.agent.MessageReconciliationEngine
import com.anas.ai.messaging.agent.NormalizedMessageEvent
import com.anas.ai.messaging.agent.OutgoingMessageRegistry
import com.anas.ai.messaging.agent.PerChatContextStore
import com.anas.ai.messaging.agent.RawMessageItem
import com.anas.ai.messaging.agent.SnapshotDiffEngine
import com.anas.ai.messaging.agent.VisibleMessageSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ContinuousAgentCoreTest {

    private lateinit var identityResolver: ChatIdentityResolver
    private lateinit var outgoingRegistry: OutgoingMessageRegistry
    private lateinit var fingerprintCache: MessageFingerprintCache
    private lateinit var diffEngine: SnapshotDiffEngine
    private lateinit var contextStore: PerChatContextStore
    private lateinit var engine: MessageReconciliationEngine

    @Before
    fun setup() {
        identityResolver = ChatIdentityResolver(confidenceThreshold = 0.80f)
        outgoingRegistry = OutgoingMessageRegistry()
        fingerprintCache = MessageFingerprintCache(defaultTtlMs = 30_000L)
        diffEngine = SnapshotDiffEngine(outgoingRegistry)
        contextStore = PerChatContextStore(maxHistorySize = 5)
        engine = MessageReconciliationEngine(
            identityResolver = identityResolver,
            outgoingRegistry = outgoingRegistry,
            fingerprintCache = fingerprintCache,
            diffEngine = diffEngine,
            contextStore = contextStore
        )
    }

    // ==========================================
    // 1. ChatIdentityResolver Tests
    // ==========================================

    @Test
    fun testChatIdentityExactPhoneMatch() {
        val res = identityResolver.resolve(
            observedTitle = "+880 1711-223344",
            targetContact = "01711223344"
        )
        assertTrue("Phone numbers should match with 1.0 confidence", res.isMatch)
        assertEquals(1.0f, res.confidence, 0.01f)
        assertTrue("Phone match must authorize send", res.isStrictMatchForSend)
        assertTrue(identityResolver.isStrictlyAuthorizedForSend("+880 1711-223344", "01711223344"))
    }

    @Test
    fun testChatIdentityExactNameMatch() {
        val res = identityResolver.resolve(
            observedTitle = "Rahim Ahmed",
            targetContact = "  rahim ahmed  "
        )
        assertTrue("Exact name match should pass", res.isMatch)
        assertTrue(res.confidence >= 0.90f)
        assertTrue("Exact name match must authorize send", res.isStrictMatchForSend)
        assertTrue(identityResolver.isStrictlyAuthorizedForSend("Rahim Ahmed", "rahim ahmed"))
    }

    @Test
    fun testStrictMatchForSendDisallowsPartialTokenMatch() {
        // "Rahim" vs "Rahim Uddin" must NOT authorize a send!
        val res = identityResolver.resolve(
            observedTitle = "Rahim Uddin",
            targetContact = "Rahim"
        )
        assertFalse("Partial/token match must NOT authorize send", res.isStrictMatchForSend)
        assertFalse(identityResolver.isStrictlyAuthorizedForSend("Rahim Uddin", "Rahim"))
    }

    @Test
    fun testChatIdentityTokenMatch() {
        val res = identityResolver.resolve(
            observedTitle = "Rahim Ahmed (Office)",
            targetContact = "Rahim Ahmed"
        )
        assertTrue("Token match should be above 0.80 threshold for diagnostics", res.isMatch)
        assertTrue(res.confidence >= 0.80f)
        assertFalse("Token match must NOT authorize a send", res.isStrictMatchForSend)
    }

    @Test
    fun testChatIdentityMismatchRejection() {
        val res = identityResolver.resolve(
            observedTitle = "Karim Ullah",
            targetContact = "Rahim Ahmed"
        )
        assertFalse("Different names must not match", res.isMatch)
        assertEquals(0.0f, res.confidence, 0.01f)
    }

    @Test
    fun testChatIdentityBlankInput() {
        val res = identityResolver.resolve("", "Rahim")
        assertFalse(res.isMatch)
        assertEquals(0.0f, res.confidence, 0.01f)
    }

    // ==========================================
    // 2. OutgoingMessageRegistry Tests
    // ==========================================

    @Test
    fun testOutgoingRegistryRegistrationAndLookup() {
        val chatId = "01711223344"
        val message = "আমি একটু ব্যস্ত আছি।"

        assertFalse(outgoingRegistry.isRecentlySent(chatId, message))

        outgoingRegistry.registerSent(chatId, message)
        assertTrue("Message should be recognized as recently sent", outgoingRegistry.isRecentlySent(chatId, message))
        assertTrue("Whitespace differences should still match", outgoingRegistry.isRecentlySent(chatId, "  আমি একটু ব্যস্ত আছি।  "))
    }

    @Test
    fun testOutgoingRegistryIsolationBetweenChats() {
        outgoingRegistry.registerSent("Chat_A", "Hello there")
        assertTrue(outgoingRegistry.isRecentlySent("Chat_A", "Hello there"))
        assertFalse("Chat_B should not see Chat_A's outgoing messages", outgoingRegistry.isRecentlySent("Chat_B", "Hello there"))
    }

    @Test
    fun testLateAppearingSentMessageProtectedByExtendedTtl() {
        val chatId = "01711223344"
        val message = "১০ মিনিট আগের বার্তা"
        val eightMinutesAgo = System.currentTimeMillis() - (8 * 60_000L)

        // Register message sent 8 minutes ago
        outgoingRegistry.registerSent(chatId, message, timestamp = eightMinutesAgo)

        // Since default TTL is 10 minutes, an 8-minute-old message is STILL recognized as outgoing!
        assertTrue("8-minute-old sent message must still be recognized as recently sent", outgoingRegistry.isRecentlySent(chatId, message))

        // Snapshot diff should suppress it even if it appears late on UI
        diffEngine.captureBaseline(chatId, VisibleMessageSnapshot(chatId, "Rahim", emptyList()))
        val lateUiItem = RawMessageItem(
            text = message,
            direction = MessageDirection.INCOMING, // Even if UI wrongly guessed incoming or uncertain
            anchor = "late_item_1",
            timestamp = System.currentTimeMillis()
        )
        val detected = diffEngine.processSnapshot(VisibleMessageSnapshot(chatId, "Rahim", listOf(lateUiItem)))
        assertTrue("Late-appearing own message must NOT trigger a reply", detected.isEmpty())
    }

    // ==========================================
    // 3. MessageFingerprintCache Tests
    // ==========================================

    @Test
    fun testFingerprintDeduplication() {
        val chatId = "rahim"
        val sender = "Rahim"
        val text = "কেমন আছেন?"
        val anchor = "anchor_1"

        val firstCheck = fingerprintCache.checkAndPut(chatId, sender, text, anchor)
        assertTrue("First occurrence must be new", firstCheck)

        val secondCheck = fingerprintCache.checkAndPut(chatId, sender, text, anchor)
        assertFalse("Second occurrence within TTL must be blocked as duplicate", secondCheck)

        // Different anchor represents a different message
        val differentAnchor = fingerprintCache.checkAndPut(chatId, sender, text, "anchor_2")
        assertTrue("Different anchor must be treated as new message", differentAnchor)
    }

    // ==========================================
    // 4. SnapshotDiffEngine Tests
    // ==========================================

    @Test
    fun testBaselineSnapshotNeverGeneratesReplies() {
        val chatId = "rahim"
        val baselineItems = listOf(
            RawMessageItem(text = "পুরোনো মেসেজ ১", direction = MessageDirection.INCOMING, anchor = "a1"),
            RawMessageItem(text = "পুরোনো মেসেজ ২", direction = MessageDirection.INCOMING, anchor = "a2")
        )

        val baselineSnapshot = VisibleMessageSnapshot(
            chatId = chatId,
            observedTitle = "Rahim",
            items = baselineItems
        )

        diffEngine.captureBaseline(chatId, baselineSnapshot)

        // Submitting same snapshot again should produce 0 new messages
        val newMessages = diffEngine.processSnapshot(baselineSnapshot)
        assertEquals("Baseline messages must never be treated as new incoming", 0, newMessages.size)
    }

    @Test
    fun testNewIncomingMessageAppendedAfterBaseline() {
        val chatId = "rahim"
        val initialItems = listOf(
            RawMessageItem(text = "শুভ সকাল", direction = MessageDirection.OUTGOING, anchor = "a1")
        )
        val initialSnapshot = VisibleMessageSnapshot(chatId = chatId, observedTitle = "Rahim", items = initialItems)
        diffEngine.captureBaseline(chatId, initialSnapshot)

        // Now new reply arrives from contact
        val updatedItems = listOf(
            RawMessageItem(text = "শুভ সকাল", direction = MessageDirection.OUTGOING, anchor = "a1"),
            RawMessageItem(text = "শুভ সকাল! কেমন আছেন?", direction = MessageDirection.INCOMING, anchor = "a2")
        )
        val updatedSnapshot = VisibleMessageSnapshot(chatId = chatId, observedTitle = "Rahim", items = updatedItems)

        val detected = diffEngine.processSnapshot(updatedSnapshot)
        assertEquals("Exactly one new incoming message should be detected", 1, detected.size)
        assertEquals("শুভ সকাল! কেমন আছেন?", detected[0].text)
        assertEquals(MessageDirection.INCOMING, detected[0].direction)
    }

    @Test
    fun testLegitimateRepeatedShortMessageDetected() {
        val chatId = "rahim"
        val initialItems = listOf(
            RawMessageItem(text = "আপনি কি আসছেন?", direction = MessageDirection.OUTGOING, anchor = "a1"),
            RawMessageItem(text = "হ্যাঁ", direction = MessageDirection.INCOMING, anchor = "a2")
        )
        diffEngine.captureBaseline(chatId, VisibleMessageSnapshot(chatId, "Rahim", initialItems))

        // Contact sends "হ্যাঁ" a second time (e.g. repeated confirmation)
        val updatedItems = listOf(
            RawMessageItem(text = "আপনি কি আসছেন?", direction = MessageDirection.OUTGOING, anchor = "a1"),
            RawMessageItem(text = "হ্যাঁ", direction = MessageDirection.INCOMING, anchor = "a2"),
            RawMessageItem(text = "হ্যাঁ", direction = MessageDirection.INCOMING, anchor = "a3")
        )
        val detected = diffEngine.processSnapshot(VisibleMessageSnapshot(chatId, "Rahim", updatedItems))

        assertEquals("Second 'হ্যাঁ' must be detected as a new trailing item", 1, detected.size)
        assertEquals("হ্যাঁ", detected[0].text)
    }

    @Test
    fun testOutgoingMessageAndSystemNoiseSuppressed() {
        val chatId = "rahim"
        outgoingRegistry.registerSent(chatId, "আমার পাঠানো মেসেজ")

        diffEngine.captureBaseline(chatId, VisibleMessageSnapshot(chatId, "Rahim", emptyList()))

        val items = listOf(
            RawMessageItem(text = "Today", direction = MessageDirection.UNCERTAIN, anchor = "date1"),
            RawMessageItem(text = "Messages are end-to-end encrypted", direction = MessageDirection.UNCERTAIN, anchor = "sys1"),
            RawMessageItem(text = "আমার পাঠানো মেসেজ", direction = MessageDirection.UNCERTAIN, anchor = "out1"),
            RawMessageItem(text = "প্রকৃত ইনকামিং বার্তা", direction = MessageDirection.INCOMING, anchor = "in1")
        )

        val detected = diffEngine.processSnapshot(VisibleMessageSnapshot(chatId, "Rahim", items))
        assertEquals("Only real incoming message should be detected", 1, detected.size)
        assertEquals("প্রকৃত ইনকামিং বার্তা", detected[0].text)
    }

    // ==========================================
    // 5. ConversationStateMachine Tests
    // ==========================================

    @Test
    fun testStateMachineStandardLifecycle() {
        val sm = ConversationStateMachine(taskId = "t1", contact = "Rahim", maxTurns = 2)
        assertEquals(ConversationState.IDLE, sm.currentState)

        assertTrue(sm.transitionTo(ConversationState.OPENING_CHAT))
        assertTrue(sm.transitionTo(ConversationState.SENDING_MESSAGE))
        assertTrue(sm.transitionTo(ConversationState.VERIFYING_SEND))
        assertTrue(sm.transitionTo(ConversationState.MONITORING))

        // Incoming message triggers processing
        assertTrue(sm.transitionTo(ConversationState.PROCESSING_REPLY))
        assertTrue(sm.transitionTo(ConversationState.SENDING_RESPONSE))
        assertTrue(sm.transitionTo(ConversationState.VERIFYING_RESPONSE))

        // Record turn 1 -> returns to MONITORING
        val nextState = sm.recordTurnCompletedAndProgress()
        assertEquals(ConversationState.MONITORING, nextState)
        assertEquals(1, sm.turnsCompleted)

        // Turn 2
        assertTrue(sm.transitionTo(ConversationState.PROCESSING_REPLY))
        assertTrue(sm.transitionTo(ConversationState.SENDING_RESPONSE))
        assertTrue(sm.transitionTo(ConversationState.VERIFYING_RESPONSE))

        // Record turn 2 -> reaches maxTurns (2) -> COMPLETED
        val finalState = sm.recordTurnCompletedAndProgress()
        assertEquals(ConversationState.COMPLETED, finalState)
        assertEquals(2, sm.turnsCompleted)
    }

    @Test
    fun testStateMachineInstantStopFromAnyState() {
        val sm = ConversationStateMachine(taskId = "t2", contact = "Rahim")
        sm.transitionTo(ConversationState.OPENING_CHAT)
        sm.transitionTo(ConversationState.SENDING_MESSAGE)

        // User says "Stop" while typing/sending
        assertTrue(sm.triggerStop("User voice stop"))
        assertEquals(ConversationState.STOPPED, sm.currentState)
        assertEquals("User voice stop", sm.stopReason)

        // Cannot transition after stop
        assertFalse(sm.transitionTo(ConversationState.MONITORING))
    }

    @Test
    fun testStateMachineIllegalTransitionBlocked() {
        val sm = ConversationStateMachine(taskId = "t3", contact = "Rahim")
        assertFalse("Cannot jump directly from IDLE to SENDING_RESPONSE", sm.transitionTo(ConversationState.SENDING_RESPONSE))
    }

    // ==========================================
    // 6. PerChatContextStore Tests
    // ==========================================

    @Test
    fun testContextStoreIsolationAndSlidingWindow() {
        val store = PerChatContextStore(maxHistorySize = 3)

        store.appendMessage("Chat1", "User", "M1", false)
        store.appendMessage("Chat1", "Anas", "M2", true)
        store.appendMessage("Chat1", "User", "M3", false)
        store.appendMessage("Chat1", "Anas", "M4", true) // exceeds maxHistorySize 3 -> M1 should be dropped

        val history1 = store.getHistory("Chat1")
        assertEquals(3, history1.size)
        assertEquals("M2", history1[0].text)
        assertEquals("M4", history1[2].text)

        val history2 = store.getHistory("Chat2")
        assertTrue("Chat2 should be empty and isolated", history2.isEmpty())
    }

    @Test
    fun testContextStoreRedactsSensitiveInfo() {
        val store = PerChatContextStore(maxHistorySize = 5)
        store.appendMessage("Chat1", "User", "আমার bKash PIN: 12345 এবং OTP: 987654", false)

        val sanitized = store.getSanitizedHistory("Chat1")
        assertEquals(1, sanitized.size)
        assertFalse("PIN should be redacted", sanitized[0].text.contains("12345"))
        assertFalse("OTP should be redacted", sanitized[0].text.contains("987654"))
        assertTrue("Redaction placeholder present", sanitized[0].text.contains("[সংবেদনশীল তথ্য সুরক্ষিত]"))
    }

    // ==========================================
    // 7. MessageReconciliationEngine Tests
    // ==========================================

    @Test
    fun testReconciliationMultiSourceDeduplication() = runBlocking {
        val chatId = "Rahim"
        engine.registerActiveTaskChat(chatId, "Rahim")

        // 1. Layer 1 (Notification) arrives
        val notifEvent = NormalizedMessageEvent(
            source = DetectionSource.NOTIFICATION,
            timestamp = System.currentTimeMillis(),
            chatId = chatId,
            sender = "Rahim",
            text = "আমি পৌঁছে গেছি।",
            direction = MessageDirection.INCOMING,
            confidence = 1.0f,
            anchor = "notif_anchor_1"
        )

        val result1 = engine.submitNotificationEvent(notifEvent)
        assertTrue("Notification should be confirmed as new message", result1 is MessageReconciliationEngine.ReconciliationResult.NewMessageConfirmed)

        // 2. Layer 2 (Accessibility snapshot) arrives 10ms later with same text and anchor
        val a11ySnapshot = VisibleMessageSnapshot(
            chatId = chatId,
            observedTitle = "Rahim",
            items = listOf(
                RawMessageItem(text = "আমি পৌঁছে গেছি।", direction = MessageDirection.INCOMING, anchor = "notif_anchor_1")
            )
        )

        val results2 = engine.submitAccessibilitySnapshot(a11ySnapshot)
        // Since it's the exact same message already processed via notification, secondary fingerprint cache suppresses it
        val anyConfirmed = results2.any { it is MessageReconciliationEngine.ReconciliationResult.NewMessageConfirmed }
        assertFalse("Duplicate message from accessibility must NOT be confirmed again", anyConfirmed)
    }

    @Test
    fun testReconciliationRejectsUncertainIdentity() = runBlocking {
        engine.registerActiveTaskChat("Rahim", "Rahim")

        val event = NormalizedMessageEvent(
            source = DetectionSource.NOTIFICATION,
            timestamp = System.currentTimeMillis(),
            chatId = "Unknown Group",
            sender = "Stranger",
            text = "হ্যালো",
            direction = MessageDirection.INCOMING,
            confidence = 0.0f,
            anchor = "anchor_x"
        )

        val res = engine.submitNotificationEvent(event)
        assertTrue("Identity mismatch should reject message", res is MessageReconciliationEngine.ReconciliationResult.RejectedIdentity)
    }
}
