package com.anas.ai.messaging.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * সম্প্রতি সহকারীর নিজের বা ব্যবহারকারীর পাঠানো আউটগোয়িং বার্তার রেজিস্ট্রি।
 * উদ্দেশ্য: নিজের পাঠানো কোনো মেসেজ যাতে অসাবধানতাবশত ইনকামিং মেসেজ হিসেবে গণ্য না হয়।
 * স্লো নেটওয়ার্ক বা দেরিতে UI রেন্ডার হলেও যাতে বিভ্রান্তি না ঘটে, সেজন্য ডিফল্ট TTL ১০ মিনিট।
 */
class OutgoingMessageRegistry(
    val defaultTtlMs: Long = 10 * 60_000L // ১০ মিনিট (৬০০,০০০ মিলিসেকেন্ড)
) {

    data class Entry(
        val normalizedText: String,
        val timestamp: Long,
        var consumed: Boolean = false
    )

    // chatId -> List of entries
    private val chatEntries = ConcurrentHashMap<String, MutableList<Entry>>()

    /**
     * একটি নতুন পাঠানো মেসেজ রেজিস্ট্রিতে যুক্ত করে।
     */
    fun registerSent(chatId: String, text: String, timestamp: Long = System.currentTimeMillis()) {
        val normChat = normalizeKey(chatId)
        val normText = normalizeText(text)
        if (normText.isBlank()) return

        val list = chatEntries.computeIfAbsent(normChat) { mutableListOf() }
        synchronized(list) {
            list.add(Entry(normText, timestamp, consumed = false))
            cleanExpired(list, timestamp)
        }
    }

    /**
     * কোনো মেসেজ সম্প্রতি আউটগোয়িং হিসেবে পাঠানো হয়েছিল কি না তা যাচাই করে।
     * ১০ মিনিট পর্যন্ত দেরিতে UI-তে আসা মেসেজও আউটগোয়িং হিসেবে চেনা যায়।
     */
    fun isRecentlySent(chatId: String, text: String, windowMs: Long = defaultTtlMs): Boolean {
        val normChat = normalizeKey(chatId)
        val normText = normalizeText(text)
        if (normText.isBlank()) return false

        val list = chatEntries[normChat] ?: return false
        val now = System.currentTimeMillis()

        synchronized(list) {
            cleanExpired(list, now)
            return list.any { entry ->
                (now - entry.timestamp <= windowMs) &&
                (entry.normalizedText == normText ||
                 entry.normalizedText.contains(normText) ||
                 normText.contains(entry.normalizedText))
            }
        }
    }

    /**
     * চ্যাটে কোনো আউটগোয়িং বাবল শনাক্ত হলে সেই এন্ট্রিটিকে consumed চিহ্নিত করা যায়।
     */
    fun markConsumed(chatId: String, text: String) {
        val normChat = normalizeKey(chatId)
        val normText = normalizeText(text)
        if (normText.isBlank()) return

        val list = chatEntries[normChat] ?: return
        synchronized(list) {
            list.firstOrNull {
                !it.consumed && (it.normalizedText == normText || it.normalizedText.contains(normText))
            }?.consumed = true
        }
    }

    /**
     * নির্দিষ্ট চ্যাটের হিস্ট্রি মুছে ফেলা।
     */
    fun clear(chatId: String? = null) {
        if (chatId != null) {
            chatEntries.remove(normalizeKey(chatId))
        } else {
            chatEntries.clear()
        }
    }

    private fun cleanExpired(list: MutableList<Entry>, now: Long) {
        list.removeAll { now - it.timestamp > (defaultTtlMs * 2) }
    }

    private fun normalizeKey(key: String): String = key.trim().lowercase()

    private fun normalizeText(text: String): String =
        text.trim().lowercase().replace(Regex("\\s+"), " ")
}
