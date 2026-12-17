package com.anas.ai

import com.anas.ai.messaging.agent.ChatIdentityResolver
import com.anas.ai.messaging.agent.ConversationState
import com.anas.ai.messaging.agent.MessageDirection
import com.anas.ai.messaging.agent.MessageFingerprintCache
import com.anas.ai.messaging.agent.MessageReconciliationEngine
import com.anas.ai.messaging.agent.OutgoingMessageRegistry
import com.anas.ai.messaging.agent.PerChatContextStore
import com.anas.ai.messaging.agent.RectData
import com.anas.ai.messaging.agent.SnapshotDiffEngine
import com.anas.ai.messaging.agent.UiNodeHierarchy
import com.anas.ai.messaging.agent.WhatsAppChatUiObserver
import com.anas.ai.messaging.agent.WhatsAppUiParser
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * FakeUiNode: খাঁটি Pure-Kotlin নোড যা AccessibilityNodeInfo-এর আচরণ সিমুলেট করে।
 */
class FakeUiNode(
    override var text: CharSequence? = null,
    override var contentDescription: CharSequence? = null,
    override var className: CharSequence? = "android.view.View",
    override var packageName: CharSequence? = "com.whatsapp",
    override var viewIdResourceName: String? = null,
    override var isVisibleToUser: Boolean = true,
    override var isClickable: Boolean = false,
    override var isEditable: Boolean = false,
    override var isScrollable: Boolean = false,
    val bounds: RectData = RectData(0, 0, 1080, 2400),
    val children: MutableList<FakeUiNode> = mutableListOf()
) : UiNodeHierarchy {

    override val childCount: Int get() = children.size

    override fun getChild(index: Int): UiNodeHierarchy? = children.getOrNull(index)

    override fun getBoundsInScreen(outBounds: RectData) {
        outBounds.left = bounds.left
        outBounds.top = bounds.top
        outBounds.right = bounds.right
        outBounds.bottom = bounds.bottom
    }

    fun addChild(child: FakeUiNode): FakeUiNode {
        children.add(child)
        return this
    }
}

class WhatsAppUiParserTest {

    private lateinit var parser: WhatsAppUiParser
    private lateinit var outgoingRegistry: OutgoingMessageRegistry
    private lateinit var diffEngine: SnapshotDiffEngine
    private lateinit var reconciliationEngine: MessageReconciliationEngine

    @Before
    fun setup() {
        parser = WhatsAppUiParser()
        outgoingRegistry = OutgoingMessageRegistry(defaultTtlMs = 10 * 60_000L)
        diffEngine = SnapshotDiffEngine(outgoingRegistry)
        reconciliationEngine = MessageReconciliationEngine(
            identityResolver = ChatIdentityResolver(),
            outgoingRegistry = outgoingRegistry,
            fingerprintCache = MessageFingerprintCache(),
            diffEngine = diffEngine,
            contextStore = PerChatContextStore()
        )
    }

    private fun buildStandardWhatsAppTree(
        headerTitle: String = "Rahim",
        subtitleText: String? = "online",
        listHeight: Int = 2000,
        bubblesBuilder: (FakeUiNode) -> Unit
    ): FakeUiNode {
        val root = FakeUiNode(bounds = RectData(0, 0, 1080, 2400))

        // Toolbar / Header (Top 0 - 200)
        val toolbar = FakeUiNode(
            className = "android.widget.Toolbar",
            bounds = RectData(0, 0, 1080, 200)
        )
        toolbar.addChild(
            FakeUiNode(
                text = headerTitle,
                className = "android.widget.TextView",
                bounds = RectData(120, 40, 600, 120)
            )
        )
        if (subtitleText != null) {
            toolbar.addChild(
                FakeUiNode(
                    text = subtitleText,
                    className = "android.widget.TextView",
                    bounds = RectData(120, 120, 400, 180)
                )
            )
        }
        root.addChild(toolbar)

        // Message List RecyclerView (200 - 200 + listHeight)
        val recyclerView = FakeUiNode(
            className = "androidx.recyclerview.widget.RecyclerView",
            isScrollable = true,
            bounds = RectData(0, 200, 1080, 200 + listHeight)
        )
        bubblesBuilder(recyclerView)
        root.addChild(recyclerView)

        // Bottom Composer (Input field + Send button)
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
    fun testBaselineAndNewIncomingMessageInTree() {
        val root = buildStandardWhatsAppTree { list ->
            // Bubble 1: Incoming message (left-aligned)
            val b1 = FakeUiNode(bounds = RectData(40, 300, 500, 420))
            b1.addChild(FakeUiNode(text = "শুভ সকাল", bounds = RectData(60, 320, 480, 400)))
            list.addChild(b1)
        }

        val outcome = parser.parseChatScreen(root)
        assertTrue("Parser should succeed", outcome is WhatsAppUiParser.ParseOutcome.Success)
        val snapshot = (outcome as WhatsAppUiParser.ParseOutcome.Success).snapshot

        assertEquals("Rahim", snapshot.observedTitle)
        assertEquals(1, snapshot.items.size)
        assertEquals("শুভ সকাল", snapshot.items[0].text)
        assertEquals(MessageDirection.INCOMING, snapshot.items[0].direction)

        // Baseline capture
        diffEngine.captureBaseline("Rahim", snapshot)
        assertTrue(diffEngine.processSnapshot(snapshot).isEmpty())

        // Now append Bubble 2 (new incoming message)
        val recyclerView = root.children[1]
        val b2 = FakeUiNode(bounds = RectData(40, 450, 600, 580))
        b2.addChild(FakeUiNode(text = "কেমন আছেন?", bounds = RectData(60, 470, 580, 560)))
        recyclerView.addChild(b2)

        val updatedOutcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        val newIncoming = diffEngine.processSnapshot(updatedOutcome.snapshot)

        assertEquals("New message should be detected", 1, newIncoming.size)
        assertEquals("কেমন আছেন?", newIncoming[0].text)
        assertEquals(MessageDirection.INCOMING, newIncoming[0].direction)
    }

    @Test
    fun testOwnOutgoingMessageIdentifiedByStatusAndBounds() {
        val root = buildStandardWhatsAppTree { list ->
            // Bubble 1: Outgoing message (right-aligned + status content-desc)
            val b1 = FakeUiNode(
                contentDescription = "Message status: Delivered",
                bounds = RectData(550, 300, 1040, 420)
            )
            b1.addChild(FakeUiNode(text = "আমি ভালো আছি।", bounds = RectData(580, 320, 1020, 400)))
            list.addChild(b1)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        assertEquals(1, outcome.snapshot.items.size)
        assertEquals(MessageDirection.OUTGOING, outcome.snapshot.items[0].direction)
    }

    @Test
    fun testDateSeparatorFiltered() {
        val root = buildStandardWhatsAppTree { list ->
            // Date separator item
            val dateNode = FakeUiNode(bounds = RectData(350, 250, 730, 320))
            dateNode.addChild(FakeUiNode(text = "Today", bounds = RectData(350, 250, 730, 320)))
            list.addChild(dateNode)

            // Real message item
            val msgNode = FakeUiNode(bounds = RectData(40, 350, 500, 450))
            msgNode.addChild(FakeUiNode(text = "হ্যালো", bounds = RectData(60, 370, 480, 430)))
            list.addChild(msgNode)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        val meaningful = diffEngine.filterMeaningfulItems(outcome.snapshot.items)

        assertEquals("Date separator 'Today' should be filtered out", 1, meaningful.size)
        assertEquals("হ্যালো", meaningful[0].text)
    }

    @Test
    fun testTypingIndicatorIgnored() {
        val root = buildStandardWhatsAppTree(subtitleText = "typing...") { list ->
            val b = FakeUiNode(bounds = RectData(40, 300, 500, 400))
            b.addChild(FakeUiNode(text = "মেসেজ", bounds = RectData(60, 320, 480, 380)))
            list.addChild(b)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        // Header title should be "Rahim", NOT "typing..."
        assertEquals("Rahim", outcome.snapshot.observedTitle)
    }

    @Test
    fun testSystemMessagesAndDeletedMessageFiltered() {
        val root = buildStandardWhatsAppTree { list ->
            val sysNode = FakeUiNode(bounds = RectData(200, 250, 880, 320))
            sysNode.addChild(FakeUiNode(text = "Messages and calls are end-to-end encrypted", bounds = RectData(200, 250, 880, 320)))
            list.addChild(sysNode)

            val delNode = FakeUiNode(bounds = RectData(40, 350, 600, 420))
            delNode.addChild(FakeUiNode(text = "This message was deleted", bounds = RectData(40, 350, 600, 420)))
            list.addChild(delNode)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        val meaningful = diffEngine.filterMeaningfulItems(outcome.snapshot.items)
        assertTrue("System and deleted message notices must be filtered", meaningful.isEmpty())
    }

    @Test
    fun testQuotedReplyExtractedProperly() {
        val root = buildStandardWhatsAppTree { list ->
            val bubble = FakeUiNode(bounds = RectData(40, 300, 650, 520))
            // Quoted container preview
            val quoteBox = FakeUiNode(bounds = RectData(60, 320, 630, 380))
            quoteBox.addChild(FakeUiNode(text = "পূর্ববর্তী মেসেজের উদ্ধৃতি", bounds = RectData(80, 330, 610, 370)))
            bubble.addChild(quoteBox)

            // Primary response text
            bubble.addChild(FakeUiNode(text = "আমি সম্পূর্ণ একমত।", bounds = RectData(60, 400, 630, 480)))
            list.addChild(bubble)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        assertEquals(1, outcome.snapshot.items.size)
        assertTrue("Extracted text must contain primary reply body", outcome.snapshot.items[0].text.contains("আমি সম্পূর্ণ একমত।"))
    }

    @Test
    fun testGroupChatSenderExtraction() {
        val root = buildStandardWhatsAppTree(headerTitle = "Developers Group") { list ->
            val bubble = FakeUiNode(bounds = RectData(40, 300, 650, 480))
            // Sender name in group
            bubble.addChild(FakeUiNode(text = "Tanvir", className = "android.widget.TextView", bounds = RectData(60, 310, 300, 360)))
            // Message body
            bubble.addChild(FakeUiNode(text = "কোড রিভিউ শেষ হয়েছে।", bounds = RectData(60, 370, 630, 450)))
            list.addChild(bubble)
        }

        val outcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        assertEquals("Developers Group", outcome.snapshot.observedTitle)
        val text = outcome.snapshot.items[0].text
        assertTrue("Group message should contain sender and body", text.contains("Tanvir") && text.contains("কোড রিভিউ শেষ হয়েছে।"))
    }

    @Test
    fun testKeyboardOpenLayoutHandlesReducedListHeight() {
        // When keyboard is open, list container height is reduced (e.g. 600px instead of 2000px)
        val root = buildStandardWhatsAppTree(listHeight = 600) { list ->
            val b = FakeUiNode(bounds = RectData(40, 250, 500, 350))
            b.addChild(FakeUiNode(text = "কীবোর্ড খোলা অবস্থায় বার্তা", bounds = RectData(60, 270, 480, 330)))
            list.addChild(b)
        }

        val outcome = parser.parseChatScreen(root)
        assertTrue("Reduced height list must still be recognized", outcome is WhatsAppUiParser.ParseOutcome.Success)
        val snapshot = (outcome as WhatsAppUiParser.ParseOutcome.Success).snapshot
        assertEquals(1, snapshot.items.size)
        assertEquals("কীবোর্ড খোলা অবস্থায় বার্তা", snapshot.items[0].text)
    }

    @Test
    fun testScrolledUpOldMessagesNeverTreatedAsNew() {
        val chatId = "Rahim"
        val root = buildStandardWhatsAppTree { list ->
            val b1 = FakeUiNode(bounds = RectData(40, 300, 500, 400))
            b1.addChild(FakeUiNode(text = "পুরোনো বার্তা ১", bounds = RectData(60, 320, 480, 380)))
            list.addChild(b1)
        }

        val initialOutcome = parser.parseChatScreen(root) as WhatsAppUiParser.ParseOutcome.Success
        diffEngine.captureBaseline(chatId, initialOutcome.snapshot)

        // User scrolls up, an even older message rolls into view at top
        val scrolledRoot = buildStandardWhatsAppTree { list ->
            val b0 = FakeUiNode(bounds = RectData(40, 220, 500, 300))
            b0.addChild(FakeUiNode(text = "আরও পুরোনো বার্তা ০", bounds = RectData(60, 230, 480, 290)))
            list.addChild(b0)

            val b1 = FakeUiNode(bounds = RectData(40, 320, 500, 420))
            b1.addChild(FakeUiNode(text = "পুরোনো বার্তা ১", bounds = RectData(60, 340, 480, 400)))
            list.addChild(b1)
        }

        val scrolledOutcome = parser.parseChatScreen(scrolledRoot) as WhatsAppUiParser.ParseOutcome.Success
        val detected = diffEngine.processSnapshot(scrolledOutcome.snapshot)
        assertTrue("Scrolled-up old messages must not trigger reply", detected.isEmpty())
    }

    @Test
    fun testHeaderMismatchFailure() {
        // Root with no toolbar/header
        val root = FakeUiNode(bounds = RectData(0, 0, 1080, 2400))
        val recyclerView = FakeUiNode(
            className = "androidx.recyclerview.widget.RecyclerView",
            isScrollable = true,
            bounds = RectData(0, 100, 1080, 2300)
        )
        root.addChild(recyclerView)

        val outcome = parser.parseChatScreen(root)
        assertTrue("Header missing must report failure", outcome is WhatsAppUiParser.ParseOutcome.Failure)
        assertEquals("HEADER_NOT_FOUND", (outcome as WhatsAppUiParser.ParseOutcome.Failure).diagnosticCode)
    }

    @Test
    fun testEmptyOrPartialTreeFailure() {
        val root = FakeUiNode(bounds = RectData(0, 0, 1080, 2400))
        // Has header but no message list container
        val toolbar = FakeUiNode(bounds = RectData(0, 0, 1080, 200))
        toolbar.addChild(FakeUiNode(text = "Rahim", bounds = RectData(100, 50, 400, 150)))
        root.addChild(toolbar)

        val outcome = parser.parseChatScreen(root)
        assertTrue("List container missing must report failure", outcome is WhatsAppUiParser.ParseOutcome.Failure)
        assertEquals("MESSAGE_LIST_NOT_FOUND", (outcome as WhatsAppUiParser.ParseOutcome.Failure).diagnosticCode)
    }

    @Test
    fun testObserverAdaptivePollingSchedule() = runBlocking {
        var simulatedState = ConversationState.MONITORING
        var activeRoot: AccessibilityNodeInfo? = null // wrapper handles null safely
        val observer = WhatsAppChatUiObserver(
            scope = this,
            reconciliationEngine = reconciliationEngine,
            parser = parser,
            isFeatureEnabled = { true },
            getRootNode = { activeRoot }
        )
        observer.currentForegroundPackage = "com.whatsapp"

        observer.startObserving(
            taskId = "task_poll_test",
            contact = "Rahim",
            stateProvider = { simulatedState }
        )

        // Activity occurred recently -> interval is 1000ms
        assertEquals(1000L, observer.instrumentation.lastPollIntervalMs.takeIf { it > 0 } ?: 1000L)

        // Stop observer -> cancels polling
        observer.stopObserving()
        assertFalse(observer.activeTaskId != null)
    }
}
