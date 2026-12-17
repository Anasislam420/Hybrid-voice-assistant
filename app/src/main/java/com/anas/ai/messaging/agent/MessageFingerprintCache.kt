package com.anas.ai.messaging.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * সেকেন্ডারি সেফটি গার্ড হিসেবে সংক্ষিপ্ত-TTL বিশিষ্ট স্লাইডিং-উইন্ডো ফিঙ্গারপ্রিন্ট ক্যাশ।
 * কোনো ফিক্সড টাইম-বাকেট ব্যবহার করা হয় না (যাতে বাকেট সীমানায় ডুপ্লিকেট না হয়)।
 * ফিঙ্গারপ্রিন্ট গঠন: SHA-256(chatId + "|" + sender + "|" + normalizedText + "|" + anchor)
 */
class MessageFingerprintCache(
    private val defaultTtlMs: Long = 30_000L // ৩০ সেকেন্ড
) {

    private data class CachedRecord(
        val timestamp: Long
    )

    // fingerprint -> CachedRecord
    private val cache = ConcurrentHashMap<String, CachedRecord>()

    /**
     * ফিঙ্গারপ্রিন্ট তৈরি করে।
     */
    fun computeFingerprint(chatId: String, sender: String, text: String, anchor: String): String {
        val normChat = chatId.trim().lowercase()
        val normSender = sender.trim().lowercase()
        val normText = text.trim().lowercase().replace(Regex("\\s+"), " ")
        val normAnchor = anchor.trim()
        val raw = "$normChat|$normSender|$normText|$normAnchor"
        return AgentCryptoUtils.sha256(raw)
    }

    /**
     * চেক করে ফিঙ্গারপ্রিন্ট ক্যাশে আছে কি না; না থাকলে ক্যাশে রেকর্ড করে true রিটার্ন করে (New Message)।
     * ইতিমধ্যে থাকলে false রিটার্ন করে (Duplicate Blocked)।
     */
    fun checkAndPut(
        chatId: String,
        sender: String,
        text: String,
        anchor: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        val fp = computeFingerprint(chatId, sender, text, anchor)
        cleanExpired(now)

        val existing = cache[fp]
        if (existing != null && (now - existing.timestamp) < defaultTtlMs) {
            return false // Duplicate
        }

        cache[fp] = CachedRecord(now)
        return true // New
    }

    /**
     * ক্যাশে আছে কি না শুধু পরীক্ষা করা।
     */
    fun contains(
        chatId: String,
        sender: String,
        text: String,
        anchor: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        val fp = computeFingerprint(chatId, sender, text, anchor)
        val existing = cache[fp] ?: return false
        return (now - existing.timestamp) < defaultTtlMs
    }

    fun clear() {
        cache.clear()
    }

    private fun cleanExpired(now: Long) {
        if (cache.size > 150) {
            val it = cache.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (now - entry.value.timestamp > defaultTtlMs) {
                    it.remove()
                }
            }
        }
    }
}
