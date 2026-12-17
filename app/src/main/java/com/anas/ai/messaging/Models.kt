package com.anas.ai.messaging

import android.app.PendingIntent

enum class AutomationMode {
    SUGGESTION_ONLY,
    AUTO_REPLY
}

enum class EventStatus {
    DETECTED,
    SUGGESTION_GENERATED,
    AUTO_REPLY_SCHEDULED,
    AUTO_REPLY_SENT,
    CANCELLED_BY_USER_REPLY,
    SKIPPED_COOLDOWN,
    SKIPPED_DUPLICATE,
    SKIPPED_SENSITIVE,
    SKIPPED_SELF,
    SKIPPED_DISABLED,
    SKIPPED_NO_CONTENT,
    ERROR
}

data class RemoteReplyAction(
    val actionIntent: PendingIntent,
    val resultKey: String,
    val actionTitle: CharSequence? = null
)

data class ChatMessageItem(
    val sender: String,
    val text: String,
    val timestamp: Long = 0,
    val isSelf: Boolean = false
)

data class DetectedMessage(
    val notificationKey: String,
    val packageName: String,
    val sender: String,
    val conversationId: String,
    val messageText: String,
    val timestamp: Long,
    val isGroup: Boolean,
    val replyAction: RemoteReplyAction? = null,
    val isOutgoing: Boolean = false,
    val contentIntent: PendingIntent? = null,
    val history: List<ChatMessageItem> = emptyList()
)

data class AutomationEvent(
    val id: String,
    val timestamp: Long,
    val packageName: String,
    val sender: String,
    val summary: String,
    val status: EventStatus,
    val details: String = ""
)
