package com.anas.ai.messaging.agent

import java.security.MessageDigest

/**
 * ডিটেকশন সোর্স (Layer 1, Layer 2, Layer 3).
 */
enum class DetectionSource {
    NOTIFICATION,           // Layer 1: NotificationListenerService
    ACCESSIBILITY_EVENT,    // Layer 2: Event-driven Accessibility
    ACCESSIBILITY_POLL,     // Layer 2: Bounded Adaptive Polling
    ROOT_STUB              // Layer 3: Evaluated / Disabled stub
}

/**
 * মেসেজের দিক (Incoming, Outgoing বা Uncertain).
 */
enum class MessageDirection {
    INCOMING,
    OUTGOING,
    UNCERTAIN
}

/**
 * Accessibility UI থেকে পড়া একটি একক দৃশ্যমান মেসেজ নোড।
 */
data class RawMessageItem(
    val text: String,
    val direction: MessageDirection,
    val anchor: String,
    val timestamp: Long = System.currentTimeMillis(),
    val contentDesc: String? = null,
    val boundsLeft: Int = 0,
    val boundsRight: Int = 0,
    val boundsTop: Int = 0,
    val boundsBottom: Int = 0
)

/**
 * কোনো নির্দিষ্ট মুহূর্তে চ্যাট স্ক্রিনের দৃশ্যমান মেসেজের স্ন্যাপশট।
 */
data class VisibleMessageSnapshot(
    val chatId: String,
    val observedTitle: String,
    val items: List<RawMessageItem>,
    val capturedAt: Long = System.currentTimeMillis()
)

/**
 * বিভিন্ন লেয়ার থেকে পাওয়া সমন্বিত নরম্যালাইজড মেসেজ ইভেন্ট।
 */
data class NormalizedMessageEvent(
    val source: DetectionSource,
    val timestamp: Long,
    val chatId: String,
    val sender: String,
    val text: String,
    val direction: MessageDirection,
    val confidence: Float,
    val anchor: String,
    val rawRef: String? = null
)

/**
 * চ্যাট আইডেন্টিটি যাচাইয়ের ফলাফল।
 */
data class IdentityResolutionResult(
    val isMatch: Boolean,
    val confidence: Float,
    val matchedContact: String,
    val reason: String,
    val isStrictMatchForSend: Boolean = false
)

/**
 * ধারাবাহিক কথোপকথনের সুনির্দিষ্ট স্টেট মেশিন দশা।
 */
enum class ConversationState {
    IDLE,
    OPENING_CHAT,
    SENDING_MESSAGE,
    VERIFYING_SEND,
    MONITORING,
    PROCESSING_REPLY,
    SENDING_RESPONSE,
    VERIFYING_RESPONSE,
    PAUSED,
    STOPPED,
    COMPLETED,
    ERROR
}

/**
 * প্রতিটি স্টেজের লেটেন্সি ও টাইমিং মেট্রিক্স।
 */
data class TimingMetrics(
    var detectionTimestamp: Long = 0L,
    var reconciliationTimestamp: Long = 0L,
    var aiStartTimestamp: Long = 0L,
    var aiCompleteTimestamp: Long = 0L,
    var sendTimestamp: Long = 0L,
    var verifiedTimestamp: Long = 0L
) {
    fun reconciliationLatencyMs(): Long =
        if (reconciliationTimestamp >= detectionTimestamp && detectionTimestamp > 0) reconciliationTimestamp - detectionTimestamp else 0L

    fun aiLatencyMs(): Long =
        if (aiCompleteTimestamp >= aiStartTimestamp && aiStartTimestamp > 0) aiCompleteTimestamp - aiStartTimestamp else 0L

    fun sendLatencyMs(): Long =
        if (verifiedTimestamp >= sendTimestamp && sendTimestamp > 0) verifiedTimestamp - sendTimestamp else 0L

    fun totalTurnLatencyMs(): Long =
        if (verifiedTimestamp >= detectionTimestamp && detectionTimestamp > 0) verifiedTimestamp - detectionTimestamp else 0L
}

/**
 * ডায়াগনস্টিক রিপোর্ট।
 */
data class ReconciliationDiagnostic(
    val timestamp: Long = System.currentTimeMillis(),
    val code: String,
    val message: String,
    val chatId: String? = null
)

/**
 * SHA-256 সাহায্যকারী মেথড (Android SDK-স্বাধীন)।
 */
object AgentCryptoUtils {
    fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
