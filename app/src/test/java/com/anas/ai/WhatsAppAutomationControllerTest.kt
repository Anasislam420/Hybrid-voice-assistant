package com.anas.ai

import android.content.ContextWrapper
import com.anas.ai.core.KeyStoreProvider
import com.anas.ai.messaging.AIReplyGenerator
import com.anas.ai.messaging.AutomationEventLogger
import com.anas.ai.messaging.ChatMessageItem
import com.anas.ai.messaging.ConversationTaskState
import com.anas.ai.messaging.DetectedMessage
import com.anas.ai.messaging.ReplyActionDispatcher
import com.anas.ai.messaging.RootWhatsAppSender
import com.anas.ai.messaging.agent.ConversationState
import com.anas.ai.messaging.agent.DetectionSource
import com.anas.ai.messaging.agent.MessageDirection
import com.anas.ai.messaging.agent.MessageReconciliationEngine
import com.anas.ai.messaging.agent.NormalizedMessageEvent
import com.anas.ai.messaging.agent.RectData
import com.anas.ai.messaging.agent.RootDiagnosticEvaluator
import com.anas.ai.messaging.agent.TimingMetrics
import com.anas.ai.messaging.agent.WhatsAppAutomationController
import com.anas.ai.messaging.agent.WhatsAppChatUiObserver
import com.anas.ai.messaging.agent.WhatsAppUiParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WhatsAppAutomationControllerTest {

    private lateinit var dummyContext: DummyContext
    private lateinit var fakePrefs: FakeAutomationPreferences
    private lateinit var eventLogger: AutomationEventLogger
    private lateinit var rootSender: RootWhatsAppSender
    private lateinit var aiGenerator: AIReplyGenerator

    private class DummyContext : ContextWrapper(null)

    private class MockKeyStore : KeyStoreProvider {
        override val isSecureAvailable: Boolean = true
        override var apiKey: String? = null
        override var model: String = "gemini-1.5-flash"
    }

    @Before
    fun setup() {
        ReplyActionDispatcher.clearRecentDispatches()
        dummyContext = DummyContext()
        fakePrefs = FakeAutomationPreferences(
            a11yFallbackEnabled = true,
            rootFallbackEnabled = false
        )
        eventLogger = AutomationEventLogger(maxEntries = 50)
        rootSender = RootWhatsAppSender(dummyContext, isRootEnabled = { false })
        aiGenerator = AIReplyGenerator(OkHttpClient(), MockKeyStore())
    }

    private fun buildStandardWhatsAppTree(
        chatTitle: String = "Rahim",
        subtitleText: String = "online",
        listHeight: Int = 2000,
        bubblesBuilder: (FakeUiNode) -> Unit
    ): FakeUiNode {
        val root = FakeUiNode(
            packageName = "com.whatsapp",
            bounds = RectData(0, 0, 1080, 2400)
        )
        val toolbar = FakeUiNode(bounds = RectData(0, 0, 1080, 200))
        toolbar.addChild(
            FakeUiNode(
                text = chatTitle,
                className = "android.widget.TextView",
                bounds = RectData(120, 40, 600, 120)
            )
        )
        if (subtitleText.isNotEmpty()) {
            toolbar.addChild(
                FakeUiNode(
                    text = subtitleText,
                    className = "android.widget.TextView",
                    bounds = RectData(120, 120, 400, 180)
                )
            )
        }
        root.addChild(toolbar)

        val recyclerView = FakeUiNode(
            className = "androidx.recyclerview.widget.RecyclerView",
            isScrollable = true,
            bounds = RectData(0, 200, 1080, 200 + listHeight)
        )
        bubblesBuilder(recyclerView)
        root.addChild(recyclerView)

        val composer = FakeUiNode(bounds = RectData(0, 2200, 1080, 2400))
        composer.addChild(
            FakeUiNode(
                className = "android.widget.EditText",
                isEditable = true,
                bounds = RectData(20, 2220, 900, 2380)
            )
        )
        root.addChild(composer)

        return root
    }

    @Test
    fun testStartConversationCreatesSessionAndAddressesAnas() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = controller.startConversation(
                contact = "01711223344",
                initialMessage = "শুভ সকাল, কেমন আছেন?",
                maxTurns = 3,
                timeoutMinutes = 5
            )

            delay(200)

            assertNotNull(task)
            assertEquals("01711223344", task.contact)
            assertEquals(3, task.maxTurns)
            assertEquals(5 * 60 * 1000L, task.timeoutMs)
            assertEquals("শুভ সকাল, কেমন আছেন?", task.initialMessage)

            assertTrue("Status updates should contain 'আনাস'", statusUpdates.any { it.contains("আনাস") })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testLayer1NotificationProcessingAndTurnProgression() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = controller.startConversation(
                contact = "Rahim",
                initialMessage = "কেমন আছেন?",
                maxTurns = 2,
                timeoutMinutes = 10
            )

            // Simulate ready state
            task.state = ConversationTaskState.WAITING_FOR_REPLY
            task.turnsCompleted = 1

            val incomingMessage = DetectedMessage(
                notificationKey = "wa_notif_1",
                packageName = "com.whatsapp",
                sender = "Rahim",
                conversationId = "Rahim",
                messageText = "ভালো আছি, আপনি কেমন?",
                timestamp = System.currentTimeMillis(),
                isGroup = false,
                replyAction = null,
                isOutgoing = false,
                contentIntent = null,
                history = listOf(
                    ChatMessageItem(sender = "Rahim", text = "ভালো আছি, আপনি কেমন?", timestamp = System.currentTimeMillis())
                )
            )

            val handled = controller.handleIncomingNotification(incomingMessage)
            assertTrue("Continuous conversation controller should handle active task message", handled)

            assertTrue(task.history.any { it.sender == "Rahim" && it.text == "ভালো আছি, আপনি কেমন?" })

            // Deduplication within TTL
            val historyCountBefore = task.history.size
            val duplicateHandled = controller.handleIncomingNotification(incomingMessage)
            assertTrue(duplicateHandled)
            assertEquals("Duplicate message should not alter history count", historyCountBefore, task.history.size)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testLayer2AccessibilitySnapshotDetectionAndReplyLoop() = runBlocking {
        var activeTree: FakeUiNode? = null
        val statusUpdates = mutableListOf<String>()

        val reconEngine = MessageReconciliationEngine()
        reconEngine.isFeatureEnabled = true

        val observer = WhatsAppChatUiObserver(
            scope = this,
            reconciliationEngine = reconEngine,
            parser = WhatsAppUiParser(),
            isFeatureEnabled = { true },
            getRootWrapper = { activeTree }
        )

        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            reconciliationEngine = reconEngine,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) },
            chatObserverProvider = { observer }
        )

        try {
            val task = controller.startConversation(
                contact = "Rahim",
                initialMessage = "কেমন আছ?",
                maxTurns = 3,
                timeoutMinutes = 5
            )

            val session = controller.getSession(task.taskId)
            assertNotNull(session)
            session!!.currentJob?.cancel()

            // Legitimate state machine progression to MONITORING state
            session.stateMachine.transitionTo(ConversationState.OPENING_CHAT)
            session.stateMachine.transitionTo(ConversationState.SENDING_MESSAGE)
            session.stateMachine.transitionTo(ConversationState.VERIFYING_SEND)
            session.stateMachine.recordTurnCompletedAndProgress()
            assertEquals(ConversationState.MONITORING, session.stateMachine.currentState)

            task.state = ConversationTaskState.WAITING_FOR_REPLY
            task.turnsCompleted = session.stateMachine.turnsCompleted

            // 1. Baseline screen capture (initial sent message)
            activeTree = buildStandardWhatsAppTree(chatTitle = "Rahim") { list ->
                val b1 = FakeUiNode(bounds = RectData(550, 200, 1040, 280))
                b1.addChild(FakeUiNode(text = "কেমন আছ?", bounds = RectData(570, 220, 1020, 260)))
                list.addChild(b1)
            }
            observer.processActiveScreen(isPolling = false)

            // 2. Updated screen snapshot with incoming bubble from Rahim
            activeTree = buildStandardWhatsAppTree(chatTitle = "Rahim") { list ->
                val b1 = FakeUiNode(bounds = RectData(550, 200, 1040, 280))
                b1.addChild(FakeUiNode(text = "কেমন আছ?", bounds = RectData(570, 220, 1020, 260)))
                list.addChild(b1)

                val b2 = FakeUiNode(bounds = RectData(40, 300, 500, 420))
                b2.addChild(FakeUiNode(text = "সব ঠিকঠাক চলছে", bounds = RectData(60, 320, 480, 400)))
                list.addChild(b2)
            }

            // Process active screen via Accessibility Observer
            observer.processActiveScreen(isPolling = false)
            delay(1500)

            // Confirm incoming message was captured in task history
            assertTrue(task.history.any { it.text == "সব ঠিকঠাক চলছে" && !it.isSelf })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testCrossLayerDeduplicationAcrossNotificationAndAccessibility() = runBlocking {
        val reconEngine = MessageReconciliationEngine()
        reconEngine.isFeatureEnabled = true
        reconEngine.registerActiveTaskChat("Karim", "Karim")

        val eventTime = System.currentTimeMillis()

        // 1. First event arrives via Notification (Layer 1)
        val notifEvent = NormalizedMessageEvent(
            source = DetectionSource.NOTIFICATION,
            timestamp = eventTime,
            chatId = "Karim",
            sender = "Karim",
            text = "কোথায় আছো?",
            direction = MessageDirection.INCOMING,
            confidence = 1.0f,
            anchor = "Karim:$eventTime"
        )
        val r1 = reconEngine.submitNotificationEvent(notifEvent)
        assertTrue("First notification event should be confirmed", r1 is MessageReconciliationEngine.ReconciliationResult.NewMessageConfirmed)

        // 2. Second event arrives via Accessibility (Layer 2) with same sender, text, anchor
        val a11yEvent = notifEvent.copy(source = DetectionSource.ACCESSIBILITY_EVENT)
        // Check fingerprint directly
        val isNew = reconEngine.fingerprintCache.checkAndPut(
            chatId = a11yEvent.chatId,
            sender = a11yEvent.sender,
            text = a11yEvent.text,
            anchor = a11yEvent.anchor
        )
        assertFalse("Duplicate incoming message across layers must be blocked by fingerprint cache", isNew)
    }

    @Test
    fun testStopConversationCommandStopsActiveSession() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = controller.startConversation(
                contact = "Karim",
                initialMessage = "কবে ফিরবেন?",
                maxTurns = 5
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY

            val stopped = controller.stopConversation(target = "Karim", reason = "User said থামো")
            assertTrue("stopConversation should return true for active task", stopped)
            assertEquals(ConversationTaskState.STOPPED, task.state)
            assertEquals("User said থামো", task.stopReason)

            assertTrue(statusUpdates.any { it.contains("আনাস") && it.contains("বন্ধ করা হয়েছে") })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testWatchdogInactivityTimeoutTransitionsToStopped() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = controller.startConversation(
                contact = "Sujon",
                initialMessage = "ফাইলগুলো পাঠিয়েছি",
                maxTurns = 4,
                timeoutMinutes = 1
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY
            task.lastActivityTimestamp = System.currentTimeMillis() - (2 * 60 * 1000L)

            controller.checkTasksTimeout()

            assertEquals(ConversationTaskState.STOPPED, task.state)
            assertEquals("Inactivity timeout", task.stopReason)
            assertTrue(statusUpdates.any { it.contains("আনাস") && it.contains("বিরতিতে রয়েছে") })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testMaxTurnsLimitTransitionsToCompleted() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val controller = WhatsAppAutomationController(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = controller.startConversation(
                contact = "Tanvir",
                initialMessage = "হাই",
                maxTurns = 2
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY
            task.turnsCompleted = 2

            val incomingMessage = DetectedMessage(
                notificationKey = "wa_notif_2",
                packageName = "com.whatsapp",
                sender = "Tanvir",
                conversationId = "Tanvir",
                messageText = "হ্যালো",
                timestamp = System.currentTimeMillis() + 100,
                isGroup = false,
                replyAction = null,
                isOutgoing = false,
                contentIntent = null,
                history = emptyList()
            )

            controller.handleIncomingNotification(incomingMessage)

            assertEquals(ConversationTaskState.COMPLETED, task.state)
            assertTrue(statusUpdates.any { it.contains("আনাস") && it.contains("কথোপকথন শেষ হয়েছে") })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun testRootDiagnosticEvaluatorSecurityPolicy() = runBlocking {
        val evaluatorDisabled = RootDiagnosticEvaluator(isRootEnabled = { false })
        val reportDisabled = evaluatorDisabled.evaluateLayer3()

        assertEquals("ROOT_DISABLED_IN_SETTINGS", reportDisabled.diagnosticCode)
        assertFalse(reportDisabled.isRootGranted)
        assertFalse(reportDisabled.uiDumpSuccess)
        assertFalse("Direct DB access must be strictly forbidden", evaluatorDisabled.isDatabaseAccessPermitted())
    }
}
