package com.anas.ai.messaging.agent

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * বিভিন্ন লেয়ার (Notification ও Accessibility) থেকে আসা মেসেজ ইভেন্টগুলোকে
 * সমন্বয়, ডুপ্লিকেট দূরীকরণ এবং বৈধতা যাচাইয়ের কেন্দ্রীয় ইঞ্জিন।
 */
class MessageReconciliationEngine(
    val identityResolver: ChatIdentityResolver = ChatIdentityResolver(),
    val outgoingRegistry: OutgoingMessageRegistry = OutgoingMessageRegistry(),
    val fingerprintCache: MessageFingerprintCache = MessageFingerprintCache(),
    val diffEngine: SnapshotDiffEngine = SnapshotDiffEngine(outgoingRegistry),
    val contextStore: PerChatContextStore = PerChatContextStore()
) {

    // ফিচার ফ্ল্যাগ (ডিফল্ট OFF)
    @Volatile
    var isFeatureEnabled: Boolean = false

    // পার-চ্যাট মিউটেক্স (কনকারেন্ট রেস কন্ডিশন প্রতিরোধে)
    private val chatMutexes = ConcurrentHashMap<String, Mutex>()

    // অনুমোদিত চ্যাট অ্যালাউলিস্ট
    private val allowedChats = ConcurrentHashMap.newKeySet<String>()

    // সক্রিয় টাস্কের টার্গেট কনট্যাক্ট ম্যাপিং (chatId -> targetContact)
    private val activeTargetContacts = ConcurrentHashMap<String, String>()

    // ডায়াগনস্টিক হ্যান্ডলার
    var onDiagnostic: ((ReconciliationDiagnostic) -> Unit)? = null

    // নিশ্চিত হওয়া নতুন মেসেজের ইভেন্ট লিসেনার (Layer 1 ও Layer 2 থেকে সমন্বিত)
    var onMessageConfirmed: ((NormalizedMessageEvent, TimingMetrics) -> Unit)? = null

    init {
        diffEngine.onDiagnostic = { diag ->
            onDiagnostic?.invoke(diag)
        }
    }

    sealed interface ReconciliationResult {
        data class NewMessageConfirmed(
            val event: NormalizedMessageEvent,
            val metrics: TimingMetrics
        ) : ReconciliationResult

        data class Ignored(
            val reason: String,
            val source: DetectionSource,
            val chatId: String
        ) : ReconciliationResult

        data class RejectedIdentity(
            val observedTitle: String,
            val expectedContact: String,
            val confidence: Float,
            val reason: String
        ) : ReconciliationResult
    }

    /**
     * একটি সক্রিয় টাস্কের অনুমোদিত চ্যাট রেজিস্টার করে।
     */
    fun registerActiveTaskChat(chatId: String, targetContact: String) {
        val normChat = normalizeKey(chatId)
        val normTarget = targetContact.trim()
        allowedChats.add(normChat)
        activeTargetContacts[normChat] = normTarget
    }

    /**
     * টাস্ক সমাপ্ত হলে চ্যাট ডি-রেজিস্টার করে।
     */
    fun unregisterActiveTaskChat(chatId: String) {
        val normChat = normalizeKey(chatId)
        allowedChats.remove(normChat)
        activeTargetContacts.remove(normChat)
        diffEngine.clear(normChat)
    }

    /**
     * টাস্ক শুরুর মুহূর্তে দৃশ্যমান চ্যাট স্ক্রিনের বেসলাইন স্ন্যাপশট গ্রহণ।
     */
    fun captureBaselineSnapshot(chatId: String, snapshot: VisibleMessageSnapshot) {
        val normChat = normalizeKey(chatId)
        diffEngine.captureBaseline(normChat, snapshot)
    }

    /**
     * সহকারীর পাঠানো মেসেজ রেজিস্টার করা যাতে তা পরবর্তীতে ইনকামিং হিসেবে না আসে।
     */
    fun registerSentReply(chatId: String, text: String, senderName: String = "Anas") {
        val normChat = normalizeKey(chatId)
        outgoingRegistry.registerSent(normChat, text)
        contextStore.appendMessage(
            chatId = normChat,
            sender = senderName,
            text = text,
            isSelf = true
        )
    }

    /**
     * Layer 1: নোটিফিকেশন ইভেন্ট জমা দেওয়া।
     */
    suspend fun submitNotificationEvent(event: NormalizedMessageEvent): ReconciliationResult {
        val normChat = normalizeKey(event.chatId)
        val mutex = chatMutexes.computeIfAbsent(normChat) { Mutex() }

        return mutex.withLock {
            val detectionTime = event.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()
            val metrics = TimingMetrics(detectionTimestamp = detectionTime)

            // ১. অ্যালাউলিস্ট ও পরিচয় যাচাই
            val targetContact = activeTargetContacts[normChat]
            val identityRes = if (targetContact != null) {
                identityResolver.resolve(event.chatId, targetContact)
            } else {
                activeTargetContacts.values.map { target ->
                    identityResolver.resolve(event.chatId, target)
                }.maxByOrNull { it.confidence } ?: IdentityResolutionResult(
                    isMatch = false,
                    confidence = 0.0f,
                    matchedContact = "",
                    reason = "Chat '${event.chatId}' does not match any active approved contact"
                )
            }

            if (!identityRes.isMatch) {
                emitDiag("NOTIF_IDENTITY_MISMATCH", "Identity mismatch for notification: ${identityRes.reason}", normChat)
                return@withLock ReconciliationResult.RejectedIdentity(
                    observedTitle = event.chatId,
                    expectedContact = targetContact ?: activeTargetContacts.values.joinToString(),
                    confidence = identityRes.confidence,
                    reason = identityRes.reason
                )
            }

            // ২. আউটগোয়িং ফিল্টার
            if (event.direction == MessageDirection.OUTGOING || outgoingRegistry.isRecentlySent(normChat, event.text)) {
                return@withLock ReconciliationResult.Ignored("Outgoing message ignored", event.source, normChat)
            }

            // ৩. খালি টেক্সট ফিল্টার
            if (event.text.isBlank()) {
                emitDiag("EMPTY_NOTIF_TEXT", "Empty notification text received", normChat)
                return@withLock ReconciliationResult.Ignored("Empty message text", event.source, normChat)
            }

            // ৪. ফিঙ্গারপ্রিন্ট ডুপ্লিকেট ক্যাশ চেক (Secondary Guard)
            val isNew = fingerprintCache.checkAndPut(
                chatId = normChat,
                sender = event.sender,
                text = event.text,
                anchor = event.anchor
            )
            if (!isNew) {
                emitDiag("NOTIF_DUPLICATE", "Duplicate notification blocked by fingerprint cache", normChat)
                return@withLock ReconciliationResult.Ignored("Duplicate notification within TTL", event.source, normChat)
            }

            // ৫. কনটেক্সট স্টোরে ইনকামিং মেসেজ রেকর্ড করা
            metrics.reconciliationTimestamp = System.currentTimeMillis()
            contextStore.appendMessage(
                chatId = normChat,
                sender = event.sender,
                text = event.text,
                isSelf = false,
                timestamp = event.timestamp
            )

            emitDiag("NOTIF_CONFIRMED", "Notification message confirmed from ${event.sender}", normChat)
            val result = ReconciliationResult.NewMessageConfirmed(event, metrics)
            onMessageConfirmed?.invoke(event, metrics)
            result
        }
    }

    /**
     * Layer 2: অ্যাক্সেসিবিলিটি স্ন্যাপশট জমা দেওয়া।
     */
    suspend fun submitAccessibilitySnapshot(snapshot: VisibleMessageSnapshot): List<ReconciliationResult> {
        val normChat = normalizeKey(snapshot.chatId)
        val mutex = chatMutexes.computeIfAbsent(normChat) { Mutex() }

        return mutex.withLock {
            val results = mutableListOf<ReconciliationResult>()

            // ১. সক্রিয় টার্গেট ও অ্যালাউলিস্ট মিলানো
            val targetContact = activeTargetContacts[normChat]
            val identityRes = if (targetContact != null) {
                identityResolver.resolve(snapshot.observedTitle, targetContact)
            } else {
                activeTargetContacts.values.map { target ->
                    identityResolver.resolve(snapshot.observedTitle, target)
                }.maxByOrNull { it.confidence } ?: IdentityResolutionResult(
                    isMatch = false,
                    confidence = 0.0f,
                    matchedContact = "",
                    reason = "Observed UI '${snapshot.observedTitle}' does not match any active approved contact"
                )
            }

            if (!identityRes.isMatch) {
                emitDiag("A11Y_IDENTITY_MISMATCH", "Identity mismatch in UI: ${identityRes.reason}", normChat)
                results.add(
                    ReconciliationResult.RejectedIdentity(
                        observedTitle = snapshot.observedTitle,
                        expectedContact = targetContact ?: activeTargetContacts.values.joinToString(),
                        confidence = identityRes.confidence,
                        reason = identityRes.reason
                    )
                )
                return@withLock results
            }

            // ২. স্ন্যাপশট ডিফারেনশিয়াল ইঞ্জিন চালানো
            val targetSender = targetContact ?: snapshot.observedTitle
            val detectedEvents = diffEngine.processSnapshot(snapshot, senderOverride = targetSender)

            for (event in detectedEvents) {
                val metrics = TimingMetrics(detectionTimestamp = event.timestamp)

                // ৩. ফিঙ্গারপ্রিন্ট ডুপ্লিকেট ক্যাশ চেক (Secondary Guard)
                val isNew = fingerprintCache.checkAndPut(
                    chatId = normChat,
                    sender = event.sender,
                    text = event.text,
                    anchor = event.anchor
                )
                if (!isNew) {
                    emitDiag("A11Y_DUPLICATE", "Duplicate accessibility message blocked by fingerprint cache", normChat)
                    results.add(ReconciliationResult.Ignored("Duplicate UI message within TTL", event.source, normChat))
                    continue
                }

                metrics.reconciliationTimestamp = System.currentTimeMillis()

                // ৪. কনটেক্সট স্টোরে যুক্ত করা
                contextStore.appendMessage(
                    chatId = normChat,
                    sender = event.sender,
                    text = event.text,
                    isSelf = false,
                    timestamp = event.timestamp
                )

                emitDiag("A11Y_CONFIRMED", "Accessibility UI message confirmed: '${event.text.take(30)}'", normChat)
                val confirmedResult = ReconciliationResult.NewMessageConfirmed(event, metrics)
                results.add(confirmedResult)
                onMessageConfirmed?.invoke(event, metrics)
            }

            results
        }
    }

    private fun emitDiag(code: String, message: String, chatId: String?) {
        onDiagnostic?.invoke(ReconciliationDiagnostic(code = code, message = message, chatId = chatId))
    }

    private fun normalizeKey(key: String): String = key.trim().lowercase()
}
