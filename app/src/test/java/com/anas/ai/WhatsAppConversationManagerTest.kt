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
import com.anas.ai.messaging.WhatsAppConversationManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WhatsAppConversationManagerTest {

    private lateinit var dummyContext: DummyContext
    private lateinit var fakePrefs: FakeAutomationPreferences
    private lateinit var eventLogger: AutomationEventLogger
    private lateinit var rootSender: RootWhatsAppSender
    private lateinit var aiGenerator: AIReplyGenerator

    private class DummyContext : ContextWrapper(null)

    private class MockKeyStore : KeyStoreProvider {
        override val isSecureAvailable: Boolean = true
        override var apiKey: String? = "mock_api_key"
        override var model: String = "gemini-1.5-flash"
    }

    @Before
    fun setup() {
        ReplyActionDispatcher.clearRecentDispatches()
        dummyContext = DummyContext()
        fakePrefs = FakeAutomationPreferences(
            a11yFallbackEnabled = false,
            rootFallbackEnabled = false
        )
        eventLogger = AutomationEventLogger(maxEntries = 50)
        rootSender = RootWhatsAppSender(dummyContext, isRootEnabled = { false })
        aiGenerator = AIReplyGenerator(OkHttpClient(), MockKeyStore())
    }

    @Test
    fun testStartConversationCreatesTaskAndAddressesAnas() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val manager = WhatsAppConversationManager(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = manager.startConversation(
                contact = "01711223344",
                initialMessage = "শুভ সকাল, কেমন আছেন?",
                maxTurns = 3,
                timeoutMinutes = 5
            )

            // Allow initial coroutine step to dispatch and notify
            kotlinx.coroutines.delay(200)

            assertNotNull(task)
            assertEquals("01711223344", task.contact)
            assertEquals(3, task.maxTurns)
            assertEquals(5 * 60 * 1000L, task.timeoutMs)
            assertEquals("শুভ সকাল, কেমন আছেন?", task.initialMessage)

            // Status updates should address the user as "বস" when no custom user_name is set
            assertTrue("Status updates should contain 'বস'", statusUpdates.any { it.contains("বস") })
        } finally {
            manager.destroy()
        }
    }

    @Test
    fun testIncomingNotificationMatchingAndTurnProgression() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val manager = WhatsAppConversationManager(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = manager.startConversation(
                contact = "Rahim",
                initialMessage = "কেমন আছেন?",
                maxTurns = 2,
                timeoutMinutes = 10
            )

            // Force state to WAITING_FOR_REPLY for incoming turn simulation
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

            val handled = manager.handleIncomingNotification(incomingMessage)
            assertTrue("Continuous conversation manager should handle active task message", handled)

            // Verify history captured incoming message
            assertTrue(task.history.any { it.sender == "Rahim" && it.text == "ভালো আছি, আপনি কেমন?" })

            // Check deduplication: sending identical message fingerprint again should not append duplicate
            val historyCountBefore = task.history.size
            val duplicateHandled = manager.handleIncomingNotification(incomingMessage)
            assertTrue(duplicateHandled)
            assertEquals("Duplicate message should not alter history count", historyCountBefore, task.history.size)
        } finally {
            manager.destroy()
        }
    }

    @Test
    fun testStopConversationCommandStopsActiveTask() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val manager = WhatsAppConversationManager(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = manager.startConversation(
                contact = "Karim",
                initialMessage = "কবে ফিরবেন?",
                maxTurns = 5
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY

            val stopped = manager.stopConversation(target = "Karim", reason = "User said থামো")
            assertTrue("stopConversation should return true for active task", stopped)
            assertEquals(ConversationTaskState.STOPPED, task.state)
            assertEquals("User said থামো", task.stopReason)

            assertTrue(statusUpdates.any { it.contains("বস") && it.contains("বন্ধ করা হয়েছে") })
        } finally {
            manager.destroy()
        }
    }

    @Test
    fun testWatchdogInactivityTimeoutTransitionsToStopped() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val manager = WhatsAppConversationManager(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = manager.startConversation(
                contact = "Sujon",
                initialMessage = "ফাইলগুলো পাঠিয়েছি",
                maxTurns = 4,
                timeoutMinutes = 1
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY
            // Set lastActivityTimestamp to 2 minutes in the past (> 1 minute timeout)
            task.lastActivityTimestamp = System.currentTimeMillis() - (2 * 60 * 1000L)

            manager.checkTasksTimeout()

            assertEquals(ConversationTaskState.STOPPED, task.state)
            assertEquals("Inactivity timeout", task.stopReason)
            assertTrue(statusUpdates.any { it.contains("বস") && it.contains("বিরতিতে রয়েছে") })
        } finally {
            manager.destroy()
        }
    }

    @Test
    fun testMaxTurnsLimitTransitionsToCompleted() = runBlocking {
        val statusUpdates = mutableListOf<String>()
        val manager = WhatsAppConversationManager(
            context = dummyContext,
            scope = this,
            aiGenerator = aiGenerator,
            rootSender = rootSender,
            prefs = fakePrefs,
            logger = eventLogger,
            onStatusCallback = { _, status -> statusUpdates.add(status) }
        )
        try {
            val task = manager.startConversation(
                contact = "Tanvir",
                initialMessage = "হাই",
                maxTurns = 2
            )
            task.state = ConversationTaskState.WAITING_FOR_REPLY
            task.turnsCompleted = 2 // Already reached turn limit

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

            manager.handleIncomingNotification(incomingMessage)

            assertEquals(ConversationTaskState.COMPLETED, task.state)
            assertTrue(statusUpdates.any { it.contains("বস") && it.contains("কথোপকথন শেষ হয়েছে") })
        } finally {
            manager.destroy()
        }
    }
}
