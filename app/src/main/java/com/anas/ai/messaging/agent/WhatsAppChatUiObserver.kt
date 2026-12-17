package com.anas.ai.messaging.agent

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * WhatsApp স্ক্রিন পর্যবেক্ষণকারী কম্পোনেন্ট (Accessibility Chat Observer)।
 * শুধুমাত্র ব্যবহারকারীর অনুমোদিত ও সক্রিয় WhatsApp চ্যাট পর্যবেক্ষণ করে।
 * ইভেন্ট-চালিত (Content Changed / Scrolled / Window State) এবং বাউন্ডেড অ্যাডাপ্টিভ পোলিং সমন্বিত।
 */
class WhatsAppChatUiObserver(
    private val scope: CoroutineScope,
    val reconciliationEngine: MessageReconciliationEngine,
    val parser: WhatsAppUiParser = WhatsAppUiParser(),
    private val isFeatureEnabled: () -> Boolean = { true },
    private val getRootNode: () -> AccessibilityNodeInfo? = { null },
    private val getRootWrapper: (() -> UiNodeHierarchy?)? = null
) {

    data class ObserverInstrumentation(
        var eventCount: Long = 0L,
        var pollCount: Long = 0L,
        var lastPollIntervalMs: Long = 0L,
        var totalSnapshotsSubmitted: Long = 0L,
        var lastDiagnostic: String? = null
    )

    companion object {
        val TARGET_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private const val EVENT_DEBOUNCE_MS = 250L
    }

    val instrumentation = ObserverInstrumentation()

    // প্রসেস হওয়া স্ন্যাপশট রিকনসিলিয়েশন ফলাফলের লিসেনার
    var onSnapshotsProcessed: ((List<MessageReconciliationEngine.ReconciliationResult>) -> Unit)? = null

    // সক্রিয় পর্যবেক্ষণ স্টেট
    @Volatile
    var activeTaskId: String? = null
        private set

    @Volatile
    var targetContact: String? = null
        private set

    @Volatile
    var stateProvider: (() -> ConversationState)? = null
        private set

    @Volatile
    var currentForegroundPackage: String? = null

    private var pollingJob: Job? = null
    private val observerMutex = Mutex()

    @Volatile
    private var lastEventHandledTime = 0L

    @Volatile
    private var lastActivityResetTime = 0L

    init {
        parser.onDiagnostic = { diag ->
            instrumentation.lastDiagnostic = "[${diag.code}] ${diag.message}"
            reconciliationEngine.onDiagnostic?.invoke(diag)
        }
    }

    /**
     * নির্দিষ্ট অনুমোদিত চ্যাটের জন্য পর্যবেক্ষণ শুরু করে।
     */
    fun startObserving(
        taskId: String,
        contact: String,
        stateProvider: () -> ConversationState
    ) {
        if (!isFeatureEnabled()) return

        activeTaskId = taskId
        targetContact = contact
        this.stateProvider = stateProvider
        lastActivityResetTime = System.currentTimeMillis()

        reconciliationEngine.registerActiveTaskChat(contact, contact)

        startAdaptivePolling()
    }

    /**
     * পর্যবেক্ষণ তাৎক্ষণিক বন্ধ করে ও রিসোর্স মুক্ত করে।
     */
    fun stopObserving(taskId: String? = null) {
        if (taskId != null && activeTaskId != taskId) return

        stopPolling()
        activeTaskId?.let { reconciliationEngine.unregisterActiveTaskChat(targetContact ?: it) }
        activeTaskId = null
        targetContact = null
        stateProvider = null
    }

    /**
     * নতুন মেসেজ এলে বা পাঠানোর পর অ্যাডাপ্টিভ পোলিং টাইমার রিসেট করা (যাতে দ্রুত ১ সেকেন্ডে রেসপন্স পাওয়া যায়)।
     */
    fun notifyMessageActivity() {
        lastActivityResetTime = System.currentTimeMillis()
    }

    /**
     * Accessibility ইভেন্ট হ্যান্ডলার (Event-Driven detection)।
     */
    fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isFeatureEnabled() || activeTaskId == null) return
        if (event == null) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg !in TARGET_PACKAGES) return

        val state = stateProvider?.invoke()
        if (state != ConversationState.MONITORING) return

        val eventType = event.eventType
        val isRelevant = eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED

        if (!isRelevant) return

        val now = System.currentTimeMillis()
        if (now - lastEventHandledTime < EVENT_DEBOUNCE_MS) return
        lastEventHandledTime = now

        instrumentation.eventCount++

        scope.launch {
            processActiveScreen(isPolling = false)
        }
    }

    /**
     * বাউন্ডেড অ্যাডাপ্টিভ পোলিং লুপ।
     * শিডিউল: প্রথম ১০ সেকেন্ড ১ সেকেন্ড পর পর -> পরবর্তী ২০ সেকেন্ড ২ সেকেন্ড পর পর -> অলস অবস্থায় ৫ সেকেন্ড পর পর।
     */
    private fun startAdaptivePolling() {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                if (activeTaskId == null) break

                val state = stateProvider?.invoke()
                if (state != ConversationState.MONITORING) {
                    delay(1000)
                    continue
                }

                // হোয়াটসঅ্যাপ ফোরগ্রাউন্ডে না থাকলে পোলিং বিরতি
                val isForeground = currentForegroundPackage in TARGET_PACKAGES
                if (!isForeground) {
                    delay(1500)
                    continue
                }

                val now = System.currentTimeMillis()
                val elapsedSinceActivity = now - lastActivityResetTime

                val intervalMs = when {
                    elapsedSinceActivity <= 10_000L -> 1000L  // প্রথম ১০ সেকেন্ড: ১ সেকেন্ড ইন্টারভাল
                    elapsedSinceActivity <= 30_000L -> 2000L  // পরবর্তী ২০ সেকেন্ড: ২ সেকেন্ড ইন্টারভাল
                    else -> 5000L                             // অলস অবস্থায়: ৫ সেকেন্ড ইন্টারভাল
                }
                instrumentation.lastPollIntervalMs = intervalMs

                delay(intervalMs)

                if (isActive && activeTaskId != null && stateProvider?.invoke() == ConversationState.MONITORING) {
                    instrumentation.pollCount++
                    processActiveScreen(isPolling = true)
                }
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    /**
     * স্ক্রিনের নোড ট্রি পড়ে পার্স করে রিকনসিলিয়েশন ইঞ্জিনে পাঠায়।
     * সেফটি গ্যারান্টি: নোড রেফারেন্স কখনোই ফ্রেমের বাইরে ধরে রাখা হয় না; ট্রাই-ক্যাচ নিশ্চিত করে সার্ভিস ক্র্যাশ করবে না।
     */
    suspend fun processActiveScreen(isPolling: Boolean) {
        observerMutex.withLock {
            val contact = targetContact ?: return@withLock
            val rootWrapper = try {
                getRootWrapper?.invoke() ?: getRootNode()?.let { AndroidAccessibilityNodeWrapper(it) }
            } catch (_: Throwable) {
                null
            } ?: return@withLock

            try {
                val outcome = parser.parseChatScreen(rootWrapper)

                when (outcome) {
                    is WhatsAppUiParser.ParseOutcome.Success -> {
                        val snapshot = outcome.snapshot

                        // পরিচয় যাচাই: শুধুমাত্র অনুমোদিত টার্গেট কন্টাক্টের চ্যাট প্রসেস করা হবে
                        val identityRes = reconciliationEngine.identityResolver.resolve(
                            observedTitle = snapshot.observedTitle,
                            targetContact = contact
                        )

                        if (identityRes.isMatch) {
                            instrumentation.totalSnapshotsSubmitted++
                            val results = reconciliationEngine.submitAccessibilitySnapshot(snapshot)
                            onSnapshotsProcessed?.invoke(results)
                        } else {
                            instrumentation.lastDiagnostic = "Observed chat '${snapshot.observedTitle}' mismatch with target '$contact'"
                        }
                    }
                    is WhatsAppUiParser.ParseOutcome.Failure -> {
                        instrumentation.lastDiagnostic = "[${outcome.diagnosticCode}] ${outcome.reason}"
                    }
                }
            } catch (t: Throwable) {
                instrumentation.lastDiagnostic = "Unexpected parse exception: ${t.message}"
            }
        }
    }
}
