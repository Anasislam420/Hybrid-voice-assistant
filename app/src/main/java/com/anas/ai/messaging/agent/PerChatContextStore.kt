package com.anas.ai.messaging.agent

import com.anas.ai.messaging.ChatMessageItem
import java.util.concurrent.ConcurrentHashMap

/**
 * প্রতিটি চ্যাটের জন্য আলাদা ও পৃথক মেমরি-অনলি কথোপকথন কনটেক্সট স্টোর।
 * কোনো চ্যাটের প্রসঙ্গ অন্য চ্যাটে কখনো লিক হবে না।
 * কনটেক্সটের আকার সীমাবদ্ধ (Sliding Window) এবং সংবেদনশীল তথ্য মাস্কিং যুক্ত।
 */
class PerChatContextStore(
    private val maxHistorySize: Int = 10
) {

    // normalizedChatId -> MutableList<ChatMessageItem>
    private val store = ConcurrentHashMap<String, MutableList<ChatMessageItem>>()

    companion object {
        private val SENSITIVE_PATTERNS = listOf(
            Regex("""(?i)\b(\d{4}[-\s]?\d{4}[-\s]?\d{4}[-\s]?\d{4})\b"""), // Credit Card
            Regex("""(?i)\b(otp|pin|cvv|password|পাসওয়ার্ড|কোড)[:\s]+([a-zA-Z0-9]{3,8})\b"""),
            Regex("""(?i)\b(bKash|Nagad|Rocket|Upay)[:\s]+(\d{4,5})\b""")
        )

        /**
         * সংবেদনশীল তথ্য গোপন (Redact) করা।
         */
        fun sanitizeText(text: String): String {
            var result = text
            for (p in SENSITIVE_PATTERNS) {
                result = p.replace(result, "[সংবেদনশীল তথ্য সুরক্ষিত]")
            }
            return result
        }
    }

    /**
     * নির্দিষ্ট চ্যাটে একটি মেসেজ যুক্ত করে।
     */
    fun appendMessage(
        chatId: String,
        sender: String,
        text: String,
        isSelf: Boolean,
        timestamp: Long = System.currentTimeMillis()
    ) {
        val normChat = normalizeChatId(chatId)
        val list = store.computeIfAbsent(normChat) { mutableListOf() }
        val item = ChatMessageItem(
            sender = sender,
            text = text,
            timestamp = timestamp,
            isSelf = isSelf
        )

        synchronized(list) {
            list.add(item)
            while (list.size > maxHistorySize) {
                list.removeAt(0) // প্রাচীনতম মেসেজ সরানো (স্লাইডিং উইন্ডো)
            }
        }
    }

    /**
     * চ্যাটের সাম্প্রতিক ইতিহাস (সর্বোচ্চ maxHistorySize সংখ্যক) ফেরত দেয়।
     */
    fun getHistory(chatId: String): List<ChatMessageItem> {
        val normChat = normalizeChatId(chatId)
        val list = store[normChat] ?: return emptyList()
        synchronized(list) {
            return list.toList()
        }
    }

    /**
     * AI প্রম্পট বা লগে ব্যবহারের জন্য সংবেদনশীল তথ্য মাস্ক করা ইতিহাস ফেরত দেয়।
     */
    fun getSanitizedHistory(chatId: String): List<ChatMessageItem> {
        return getHistory(chatId).map { item ->
            item.copy(text = sanitizeText(item.text))
        }
    }

    /**
     * একটি নির্দিষ্ট চ্যাটের মেমরি পরিষ্কার করা।
     */
    fun clearChat(chatId: String) {
        store.remove(normalizeChatId(chatId))
    }

    /**
     * সমস্ত চ্যাটের ইতিহাস পরিষ্কার করা।
     */
    fun clearAll() {
        store.clear()
    }

    private fun normalizeChatId(chatId: String): String =
        chatId.trim().lowercase()
}
