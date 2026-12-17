package com.anas.ai.messaging

import android.app.Notification
import android.app.RemoteInput
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification

object NotificationMessageParser {

    val TARGET_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.facebook.orca",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.google.android.gm"
    )

    fun isTargetNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg !in TARGET_PACKAGES) return false
        val n = sbn.notification ?: return false

        // Discard group summary notifications that contain no text
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 &&
            n.extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() &&
            n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).isNullOrBlank() &&
            n.extras.getParcelableArray(Notification.EXTRA_MESSAGES).isNullOrEmpty()
        ) {
            return false
        }

        // Discard ongoing notifications (e.g. active call, voice recording in progress)
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            return false
        }

        return true
    }

    fun parse(sbn: StatusBarNotification): DetectedMessage? {
        if (!isTargetNotification(sbn)) return null
        val n = sbn.notification ?: return null
        val extras = n.extras ?: return null
        val pkg = sbn.packageName

        // Extract title and text
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val selfDisplayName = extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()?.trim()
        val history = extractMessageHistory(extras, selfDisplayName)

        val (messagingText, messagingSender) = extractMessagingStyleInfo(extras)

        val text = messagingText
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: ""

        if (title.isBlank() && text.isBlank()) return null

        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val isGroupExplicit = extras.getBoolean("android.isGroupConversation", false)
        val isGroup = isGroupExplicit || !conversationTitle.isNullOrBlank() || title.contains(":")

        // Sender determination
        val sender = when {
            !messagingSender.isNullOrBlank() -> messagingSender
            !conversationTitle.isNullOrBlank() -> {
                extractSenderFromGroupMessage(title, text) ?: title
            }
            title.isNotBlank() -> title
            else -> pkg
        }

        val conversationId = conversationTitle ?: title.ifBlank { pkg }

        // Check if message is from user himself (outgoing)
        val lastHistoryItem = history.lastOrNull()
        val isOutgoing = (lastHistoryItem != null && lastHistoryItem.isSelf) ||
            isSelfMessage(sender, text, selfDisplayName) ||
            (messagingSender != null && isSelfMessage(messagingSender, text, selfDisplayName))

        // Find RemoteInput reply action
        val replyAction = findReplyAction(n)

        val stableKey = sbn.key?.takeIf { it.isNotBlank() } ?: "${pkg}_${sbn.id}_${sbn.tag.orEmpty()}"

        return DetectedMessage(
            notificationKey = stableKey,
            packageName = pkg,
            sender = sender,
            conversationId = conversationId,
            messageText = text,
            timestamp = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis(),
            isGroup = isGroup,
            replyAction = replyAction,
            isOutgoing = isOutgoing,
            contentIntent = n.contentIntent,
            history = history
        )
    }

    fun findReplyAction(notification: Notification): RemoteReplyAction? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val remoteInputs = action.remoteInputs ?: continue
            for (ri in remoteInputs) {
                val key = ri.resultKey
                if (!key.isNullOrBlank() && action.actionIntent != null) {
                    return RemoteReplyAction(
                        actionIntent = action.actionIntent,
                        resultKey = key,
                        actionTitle = action.title
                    )
                }
            }
        }
        return null
    }

    fun extractMessageHistory(extras: Bundle, selfDisplayName: String? = null): List<ChatMessageItem> {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        val list = mutableListOf<ChatMessageItem>()
        for (item in messages) {
            val b = item as? Bundle ?: continue
            val text = b.getCharSequence("text")?.toString()?.trim() ?: continue
            if (text.isBlank()) continue
            val sender = b.getCharSequence("sender")?.toString()?.trim().orEmpty()
            val time = b.getLong("time", 0L)
            val isSelf = isSelfMessage(sender, text, selfDisplayName)
            list.add(ChatMessageItem(sender = sender, text = text, timestamp = time, isSelf = isSelf))
        }
        return list
    }

    private fun extractMessagingStyleInfo(extras: Bundle): Pair<String?, String?> {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return Pair(null, null)
        if (messages.isEmpty()) return Pair(null, null)
        val lastMsg = messages.lastOrNull() as? Bundle ?: return Pair(null, null)
        val text = lastMsg.getCharSequence("text")?.toString()?.trim()
        val sender = lastMsg.getCharSequence("sender")?.toString()?.trim()
        return Pair(text, sender)
    }

    private fun extractSenderFromGroupMessage(title: String, text: String): String? {
        val colonIdx = text.indexOf(':')
        if (colonIdx in 1..30) {
            return text.substring(0, colonIdx).trim()
        }
        return null
    }

    fun isSelfMessage(sender: String?, text: String = "", selfDisplayName: String? = null): Boolean {
        if (sender.isNullOrBlank()) return false
        val s = sender.trim().lowercase()
        if (s == "you" || s == "apni" || s == "tumi" || s == "me" || s == "আমি" || s == "আপনি" || s == "তুমি") {
            return true
        }
        if (!selfDisplayName.isNullOrBlank() && sender.trim().equals(selfDisplayName.trim(), ignoreCase = true)) {
            return true
        }
        return false
    }
}
