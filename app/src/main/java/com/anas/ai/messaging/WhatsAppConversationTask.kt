package com.anas.ai.messaging

/**
 * WhatsApp ধারাবাহিক কথোপকথন টাস্ক স্টেট মেশিন (Task State Machine).
 */
enum class ConversationTaskState {
    CREATED,
    OPENING_CHAT,
    SENDING_MESSAGE,
    WAITING_FOR_REPLY,
    PROCESSING_REPLY,
    SENDING_RESPONSE,
    COMPLETED,
    STOPPED,
    ERROR
}

/**
 * একটি নির্দিষ্ট WhatsApp চ্যাটের ধারাবাহিক মাল্টি-টার্ন কথোপকথন টাস্ক।
 */
data class WhatsAppConversationTask(
    val taskId: String,
    val contact: String,
    var conversationId: String? = null,
    var state: ConversationTaskState = ConversationTaskState.CREATED,
    val initialMessage: String,
    val maxTurns: Int = 5,
    val timeoutMs: Long = 10 * 60 * 1000L, // ডিফল্ট ১০ মিনিট নিষ্ক্রিয়তা টাইমআউট
    var turnsCompleted: Int = 0,
    var lastActivityTimestamp: Long = System.currentTimeMillis(),
    var lastProcessedMessageFingerprint: String? = null,
    val history: MutableList<ChatMessageItem> = mutableListOf(),
    var stopReason: String? = null,
    var lastStatusMessage: String? = null
)
