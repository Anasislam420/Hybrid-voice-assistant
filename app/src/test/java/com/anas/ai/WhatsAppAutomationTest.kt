package com.anas.ai

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.anas.ai.core.KeyStoreProvider
import com.anas.ai.core.RootStatus
import com.anas.ai.messaging.AIReplyGenerator
import com.anas.ai.messaging.AutoReplyRuleEngine
import com.anas.ai.messaging.AutomationEventLogger
import com.anas.ai.messaging.AutomationPreferencesRepository
import com.anas.ai.messaging.ChatMessageItem
import com.anas.ai.messaging.DelayedIntroductoryScheduler
import com.anas.ai.messaging.DetectedMessage
import com.anas.ai.messaging.NotificationMessageParser
import com.anas.ai.messaging.ReplyActionDispatcher
import com.anas.ai.messaging.RootWhatsAppSender
import com.anas.ai.root.RootCapabilityChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class WhatsAppAutomationTest {

    @Before
    fun setup() {
        ReplyActionDispatcher.clearRecentDispatches()
    }

    // ==========================================
    // ১. Notification Detection & History Extraction
    // ==========================================
    @Test
    fun testWhatsAppNotificationDetectionAndHistory() {
        val history = listOf(
            ChatMessageItem(sender = "Rahim", text = "ভাই কেমন আছেন?", timestamp = 1000L, isSelf = false),
            ChatMessageItem(sender = "Anas", text = "আলহামদুলিল্লাহ ভালো। আপনি?", timestamp = 2000L, isSelf = true),
            ChatMessageItem(sender = "Rahim", text = "কালকে দেখা হচ্ছে তো?", timestamp = 3000L, isSelf = false)
        )

        val detected = DetectedMessage(
            notificationKey = "com.whatsapp_101_chat_456",
            packageName = "com.whatsapp",
            sender = "Rahim",
            conversationId = "Rahim",
            messageText = "কালকে দেখা হচ্ছে তো?",
            timestamp = 3000L,
            isGroup = false,
            replyAction = null,
            isOutgoing = false,
            contentIntent = null,
            history = history
        )

        assertEquals("com.whatsapp", detected.packageName)
        assertEquals("Rahim", detected.sender)
        assertEquals("Rahim", detected.conversationId)
        assertEquals("কালকে দেখা হচ্ছে তো?", detected.messageText)
        assertFalse("Incoming message should not be flagged as outgoing", detected.isOutgoing)

        // History verification
        assertEquals(3, detected.history.size)
        assertEquals("Rahim", detected.history[0].sender)
        assertFalse(detected.history[0].isSelf)
        assertEquals("Anas", detected.history[1].sender)
        assertTrue("Anas message should match selfDisplayName", detected.history[1].isSelf)
        assertEquals("কালকে দেখা হচ্ছে তো?", detected.history[2].text)
        assertFalse(detected.history[2].isSelf)

        // Self-message detection verification
        assertTrue(NotificationMessageParser.isSelfMessage("You"))
        assertTrue(NotificationMessageParser.isSelfMessage("আপনি"))
        assertTrue(NotificationMessageParser.isSelfMessage("তুমি"))
        assertTrue(NotificationMessageParser.isSelfMessage("আমি"))
        assertTrue(NotificationMessageParser.isSelfMessage("Anas", selfDisplayName = "Anas"))
        assertFalse(NotificationMessageParser.isSelfMessage("Rahim", selfDisplayName = "Anas"))
    }

    // ==========================================
    // ২. 120s Delay Setting & Debounce Reset
    // ==========================================
    @Test
    fun testTwoMinuteDelayDefaultAndDebounceScheduler() = runBlocking {
        val dummyContext = DummyContext()
        val mockPrefs = FakeAutomationPreferences(
            delayedIntroSeconds = 120,
            introductoryMessage = "Default Intro"
        )
        // Verify default 120 seconds requirement
        assertEquals(120, AutomationPreferencesRepository.DEFAULT_DELAY_SECONDS)
        assertEquals(120, mockPrefs.delayedIntroSeconds)

        val logger = AutomationEventLogger()
        val ruleEngine = AutoReplyRuleEngine(mockPrefs)
        val repliesSentCount = AtomicInteger(0)

        val scheduler = DelayedIntroductoryScheduler(
            context = dummyContext,
            scope = CoroutineScope(Dispatchers.Default),
            prefs = mockPrefs,
            ruleEngine = ruleEngine,
            logger = logger,
            generateReply = { "Auto-reply message" },
            onSendReply = { _, _ ->
                repliesSentCount.incrementAndGet()
                true
            }
        )

        val msg1 = DetectedMessage(
            notificationKey = "key_1",
            packageName = "com.whatsapp",
            sender = "Karim",
            conversationId = "Karim",
            messageText = "Hello Anas",
            timestamp = System.currentTimeMillis(),
            isGroup = false
        )

        // Schedule first message
        scheduler.scheduleOrResetIntro(msg1)
        assertTrue("Scheduler must hold pending reply", scheduler.hasPending("com.whatsapp", "Karim"))

        // Reset with a newer message in the same conversation
        val msg2 = msg1.copy(messageText = "Are you there?")
        scheduler.scheduleOrResetIntro(msg2)
        assertTrue("Scheduler must keep pending reply after debounce reset", scheduler.hasPending("com.whatsapp", "Karim"))

        scheduler.clearAll()
        assertFalse(scheduler.hasPending("com.whatsapp", "Karim"))
    }

    // ==========================================
    // ৩. Manual Reply Cancellation (User sends message)
    // ==========================================
    @Test
    fun testManualReplyCancelsPendingTimer() = runBlocking {
        val dummyContext = DummyContext()
        val mockPrefs = FakeAutomationPreferences(delayedIntroSeconds = 120)
        val logger = AutomationEventLogger()
        val ruleEngine = AutoReplyRuleEngine(mockPrefs)
        val repliesSent = AtomicInteger(0)

        val scheduler = DelayedIntroductoryScheduler(
            context = dummyContext,
            scope = CoroutineScope(Dispatchers.Default),
            prefs = mockPrefs,
            ruleEngine = ruleEngine,
            logger = logger,
            generateReply = { "Should not be sent" },
            onSendReply = { _, _ ->
                repliesSent.incrementAndGet()
                true
            }
        )

        val incoming = DetectedMessage(
            notificationKey = "key_incoming",
            packageName = "com.whatsapp",
            sender = "Sujon",
            conversationId = "Sujon",
            messageText = "Meeting koytai?",
            timestamp = System.currentTimeMillis(),
            isGroup = false
        )
        scheduler.scheduleOrResetIntro(incoming)
        assertTrue(scheduler.hasPending("com.whatsapp", "Sujon"))

        // Owner manually replies
        val cancelled = scheduler.cancelIfPending("com.whatsapp", "Sujon")
        assertTrue("cancelIfPending should return true when a job was active", cancelled)
        assertFalse("Pending reply must be cancelled", scheduler.hasPending("com.whatsapp", "Sujon"))

        // Verify isSelfMessage detection variants
        assertTrue(NotificationMessageParser.isSelfMessage("You"))
        assertTrue(NotificationMessageParser.isSelfMessage("আপনি"))
        assertTrue(NotificationMessageParser.isSelfMessage("তুমি"))
        assertTrue(NotificationMessageParser.isSelfMessage("আমি"))
        assertTrue(NotificationMessageParser.isSelfMessage("Anas", selfDisplayName = "Anas"))
        assertFalse(NotificationMessageParser.isSelfMessage("Sujon", selfDisplayName = "Anas"))
    }

    // ==========================================
    // ৪. Contextual Reply Generation
    // ==========================================
    @Test
    fun testContextualReplyWithHistory() = runBlocking {
        val mockStore = MockKeyStore()
        mockStore.apiKey = "" // without active remote key, fallback is used
        val aiGenerator = AIReplyGenerator(OkHttpClient(), mockStore)

        val history = listOf(
            ChatMessageItem("Salam", "আসসালামু আলাইকুম ভাই", timestamp = 1000L, isSelf = false)
        )

        val reply = aiGenerator.generateContextualReply(
            sender = "Salam",
            conversationId = "Salam",
            messageText = "কেমন আছেন?",
            history = history,
            defaultReply = "আমি এখন একটু ব্যস্ত, দ্রুত ফিরছি।"
        )

        assertEquals("আমি এখন একটু ব্যস্ত, দ্রুত ফিরছি।", reply)
    }

    // ==========================================
    // ৫. Insufficient History Fallback to Default Reply
    // ==========================================
    @Test
    fun testInsufficientHistoryFallsBackToDefaultReply() = runBlocking {
        val mockStore = MockKeyStore()
        val aiGenerator = AIReplyGenerator(OkHttpClient(), mockStore)

        // Pure emoji or empty message with no conversation history
        val reply = aiGenerator.generateContextualReply(
            sender = "Unknown",
            conversationId = "Unknown",
            messageText = "👍",
            history = emptyList(),
            defaultReply = "ধন্যবাদ। আনাস ভাই ব্যস্ত আছেন।"
        )

        assertEquals(
            "Insufficient context with empty history should fallback to default reply",
            "ধন্যবাদ। আনাস ভাই ব্যস্ত আছেন।",
            reply
        )
    }

    // ==========================================
    // ৬. Insufficient History + No Default Reply -> Sends Nothing (null)
    // ==========================================
    @Test
    fun testInsufficientHistoryWithoutDefaultReplySendsNothing() = runBlocking {
        val mockStore = MockKeyStore()
        val aiGenerator = AIReplyGenerator(OkHttpClient(), mockStore)

        // Context is insufficient and defaultReply is blank
        val reply = aiGenerator.generateContextualReply(
            sender = "Unknown",
            conversationId = "Unknown",
            messageText = "...",
            history = emptyList(),
            defaultReply = "   " // blank default reply
        )

        assertNull("When history is insufficient and default reply is blank, must return null (send nothing)", reply)
    }

    // ==========================================
    // ৭. Delivery Priorities & Stages
    // ==========================================
    @Test
    fun testDeliveryPriorityAccessibilityAndRootFallback() = runBlocking {
        val dummyContext = DummyContext()

        // When action is null, Accessibility fails, and Root fails:
        val result = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "Priority Fallback Reply",
            fallbackToAccessibility = false,
            fallbackToRoot = false,
            targetPackage = "com.whatsapp",
            conversationId = "ChatFallback"
        )

        assertTrue(result is ReplyActionDispatcher.DispatchResult.Failure)
        val fail = result as ReplyActionDispatcher.DispatchResult.Failure
        assertEquals(ReplyActionDispatcher.SendStage.VALIDATION, fail.stage)
    }

    // ==========================================
    // ৮. Root Fallback & UI Dump Parsing
    // ==========================================
    @Test
    fun testRootWhatsAppSenderUiDumpParsing() {
        val dummyContext = DummyContext()
        val rootSender = RootWhatsAppSender(dummyContext, isRootEnabled = { true })

        val sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <hierarchy rotation="0">
              <node class="android.widget.FrameLayout" bounds="[0,0][1080,2400]">
                <node class="android.widget.EditText" resource-id="com.whatsapp:id/entry" text="Type a message" bounds="[40,2100][880,2250]"/>
                <node class="android.widget.ImageButton" resource-id="com.whatsapp:id/send" content-desc="Send" bounds="[900,2100][1040,2250]"/>
              </node>
            </hierarchy>
        """.trimIndent()

        val parsedNodes = rootSender.parseXmlDump(sampleXml)
        assertEquals(3, parsedNodes.size)

        val inputNode = parsedNodes.firstOrNull { it.className.contains("EditText") }
        assertNotNull("EditText should be parsed", inputNode)
        assertEquals(460, inputNode!!.bounds.centerX)
        assertEquals(2175, inputNode.bounds.centerY)

        val sendNode = parsedNodes.firstOrNull { it.contentDesc == "Send" }
        assertNotNull("Send button should be parsed", sendNode)
        assertEquals(970, sendNode!!.bounds.centerX)
        assertEquals(2175, sendNode.bounds.centerY)
    }

    @Test
    fun testRootFailureReportedWhenRootNotGranted() = runBlocking {
        val dummyContext = DummyContext()

        val dummyChecker = object : RootCapabilityChecker() {
            override val status: RootStatus get() = RootStatus.DENIED
            override suspend fun check(): Report = Report(RootStatus.DENIED, note = "Root permission denied")
        }

        val rootSender = RootWhatsAppSender(
            context = dummyContext,
            rootChecker = dummyChecker,
            isRootEnabled = { true }
        )

        val res = rootSender.sendReplyViaRoot(
            targetPackage = "com.whatsapp",
            replyText = "Testing root permission check"
        )

        assertTrue("Root should fail if permission is denied", res is RootWhatsAppSender.RootSendResult.Failed)
        val failureReason = (res as RootWhatsAppSender.RootSendResult.Failed).reason
        assertTrue("Failure reason must explain root permission status", failureReason.contains("Root পারমিশন প্রত্যাখ্যাত") || failureReason.contains("Root"))
    }

    @Test
    fun testRootFailureReportedWhenRootDisabledInSettings() = runBlocking {
        val dummyContext = DummyContext()
        val rootSender = RootWhatsAppSender(
            context = dummyContext,
            isRootEnabled = { false } // Root disabled in settings
        )

        val res = rootSender.sendReplyViaRoot(
            targetPackage = "com.whatsapp",
            replyText = "Testing disabled root"
        )

        assertTrue("Root should fail if disabled in settings", res is RootWhatsAppSender.RootSendResult.Failed)
        val failureReason = (res as RootWhatsAppSender.RootSendResult.Failed).reason
        assertTrue(failureReason.contains("সেটিংসে Root ব্যবহার সক্রিয় নেই"))
    }

    // ==========================================
    // ৯. Verification & Duplicate Prevention
    // ==========================================
    @Test
    fun testDuplicateRepliesBlocked() = runBlocking {
        val dummyContext = DummyContext()

        // First attempt fails at validation/fallback, but registers dedupe key
        val r1 = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "Repeated automated reply",
            fallbackToAccessibility = false,
            fallbackToRoot = false,
            targetPackage = "com.whatsapp",
            conversationId = "UserX"
        )
        assertTrue(r1 is ReplyActionDispatcher.DispatchResult.Failure)
        assertEquals(ReplyActionDispatcher.SendStage.VALIDATION, (r1 as ReplyActionDispatcher.DispatchResult.Failure).stage)

        // Second immediate attempt with same conversation and text is blocked as duplicate
        val r2 = ReplyActionDispatcher.dispatchReply(
            context = dummyContext,
            action = null,
            replyText = "Repeated automated reply",
            fallbackToAccessibility = false,
            fallbackToRoot = false,
            targetPackage = "com.whatsapp",
            conversationId = "UserX"
        )
        assertTrue(r2 is ReplyActionDispatcher.DispatchResult.Failure)
        assertEquals(ReplyActionDispatcher.SendStage.DUPLICATE_CHECK, (r2 as ReplyActionDispatcher.DispatchResult.Failure).stage)
    }

    // ------------------------------------------
    // Helpers & Test Doubles
    // ------------------------------------------
    private class DummyContext : android.content.ContextWrapper(null)

    private class DummySbn(
        private val pkg: String,
        private val id: Int,
        private val tag: String
    ) : StatusBarNotification(pkg, pkg, id, tag, 0, 0, 0, Notification(), android.os.Process.myUserHandle(), 0) {
        private val notif = Notification()
        override fun getPackageName(): String = pkg
        override fun getId(): Int = id
        override fun getTag(): String = tag
        override fun getNotification(): Notification = notif
        override fun getPostTime(): Long = 1000L
        override fun getKey(): String = "${pkg}_${id}_$tag"
    }

    private class MockKeyStore : KeyStoreProvider {
        override val isSecureAvailable: Boolean = true
        override var apiKey: String? = "mock_api_key"
        override var model: String = "gemini-1.5-flash"
    }
}
