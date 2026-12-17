package com.anas.ai.girlfriend

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Girlfriend Mode এর জন্য কনভারসেশন মেমরি স্টোর।
 * ব্যবহারকারীর আগ্রহ, পরিকল্পনা, পছন্দ, চলমান প্রজেক্ট ও আলোচনার বিষয় মনে রাখে।
 * TTL-ভিত্তিক এটি মান gem stored entries so that stale data isn't kept forever.
 * Thread-safe operations using ConcurrentHashMap + ReentrantReadWriteLock.
 */
class GirlfriendMemoryStore(
    private val context: Context? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    // In-memory cache for fast access
    private val memoryCache = ConcurrentHashMap<String, MemoryEntry>()
    private val lock = ReentrantReadWriteLock()

    // Persistent storage (optional when context is provided)
    private val prefs: SharedPreferences? =
        context?.getSharedPreferences("anas_girlfriend_memory", Context.MODE_PRIVATE)

    // Default TTL: 30 days for user preferences/interests, 7 days for transient topics
    private val defaultTtlMs = 30L * 24 * 60 * 60 * 1000 // 30 days
    private val transientTtlMs = 7L * 24 * 60 * 60 * 1000 // 7 days

    private val maxEntries = 200

    /**
     * মেমরি এন্ট্রি ডেটা ক্লাস
     */
    data class MemoryEntry(
        val key: String,
        val value: String,
        val category: MemoryCategory,
        val createdAt: Long = System.currentTimeMillis(),
        val ttlMs: Long = 30L * 24 * 60 * 60 * 1000
    ) {
        val isExpired: Boolean get() = System.currentTimeMillis() - createdAt > ttlMs
    }

    enum class MemoryCategory {
        INTEREST,       // ব্যবহারকারীর আগ্রহ (গান, বই, খেলা ইত্যাদি)
        PLAN,           // ভবিষ্যতের পরিকল্পনা (যাত্রা, কোর্স, প্রজেক্ট)
        PREFERENCE,     // পছন্দ (খাবার, সিনেমা, মুজিক জেনার)
        PROJECT,        // চলমান প্রজেক্ট
        TOPIC,          // আজকের আলোচনার বিষয়
        PERSONAL_INFO,  // ব্যক্তিগত তথ্য (জন্মদিন, পছন্দের রঙ, এলাকা)
        FOLLOW_UP       // ফলো-আপের জন্য নোট
    }

    init {
        loadFromPrefs()
        startCleanupJob()
    }

    /**
     * শেয়ার্ড প্রিফারেন্স থেকে লোড করুন
     */
    private fun loadFromPrefs() {
        val p = prefs ?: return
        scope.launch {
            try {
                val keys = p.getStringSet("memory_keys", emptySet()) ?: emptySet()
                for (key in keys) {
                    val json = p.getString(key, null) ?: continue
                    // Simple JSON parsing (in production, use Moshi/Gson)
                    val parts = json.split("|", limit = 5)
                    if (parts.size >= 5) {
                        val category = MemoryCategory.valueOf(parts[0])
                        val value = parts[1]
                        val createdAt = parts[2].toLongOrNull() ?: System.currentTimeMillis()
                        val ttlMs = parts[3].toLongOrNull() ?: defaultTtlMs
                        memoryCache[key] = MemoryEntry(key, value, category, createdAt, ttlMs)
                    }
                }
            } catch (e: Exception) {
                // Ignore corruption, start fresh
            }
        }
    }

    /**
     * পর্যায়ক্রমে এক্সপায়ার্ড এন্ট্রি পরিষ্কার করুন
     */
    private fun startCleanupJob() {
        scope.launch {
            while (true) {
                try {
                    Thread.sleep(60 * 60 * 1000) // Every hour
                    cleanupExpired()
                } catch (_: Exception) {
                    // Continue
                }
            }
        }
    }

    private fun cleanupExpired() {
        lock.writeLock().lock()
        try {
            val keysToRemove = memoryCache.entries.filter { it.value.isExpired }.map { it.key }
            for (key in keysToRemove) {
                memoryCache.remove(key)
            }
            if (keysToRemove.isNotEmpty()) {
                persistAll()
            }
        } finally {
            lock.writeLock().unlock()
        }
    }

    /**
     * মেমরি সংরক্ষণ করুন
     */
    fun put(
        key: String,
        value: String,
        category: MemoryCategory = MemoryCategory.TOPIC,
        customTtlMs: Long? = null
    ) {
        lock.writeLock().lock()
        try {
            // Enforce max entries by removing oldest expired or LRU
            if (memoryCache.size >= maxEntries) {
                val oldest = memoryCache.entries.minByOrNull { it.value.createdAt }?.key
                oldest?.let { memoryCache.remove(it) }
            }

            val ttl = customTtlMs ?: when (category) {
                MemoryCategory.INTEREST, MemoryCategory.PREFERENCE, MemoryCategory.PERSONAL_INFO -> defaultTtlMs
                else -> transientTtlMs
            }

            val entry = MemoryEntry(key, value, category, System.currentTimeMillis(), ttl)
            memoryCache[key] = entry
            persistKey(key, entry)
        } finally {
            lock.writeLock().unlock()
        }
    }

    /**
     * মেমরি পান
     */
    fun get(key: String): String? {
        lock.readLock().lock()
        try {
            val entry = memoryCache[key]
            return if (entry != null && !entry.isExpired) entry.value else null
        } finally {
            lock.readLock().unlock()
        }
    }

    /**
     * ক্যাটাগরি অনুযায়ী সব মেমরি পান
     */
    fun getByCategory(category: MemoryCategory): List<MemoryEntry> {
        lock.readLock().lock()
        try {
            return memoryCache.values
                .filter { it.category == category && !it.isExpired }
                .sortedByDescending { it.createdAt }
                .toList()
        } finally {
            lock.readLock().unlock()
        }
    }

    /**
     * সব মেমরি পান (সাম্প্রতিক আগে)
     */
    fun getAllRecent(limit: Int = 20): List<MemoryEntry> {
        lock.readLock().lock()
        try {
            return memoryCache.values
                .filter { !it.isExpired }
                .sortedByDescending { it.createdAt }
                .take(limit)
                .toList()
        } finally {
            lock.readLock().unlock()
        }
    }

    /**
     * কী-ওয়ার্ড খুঁজে মেমরি খুঁজুন
     */
    fun search(query: String): List<MemoryEntry> {
        val lowerQuery = query.lowercase()
        lock.readLock().lock()
        try {
            return memoryCache.values
                .filter { !it.isExpired && (it.key.lowercase().contains(lowerQuery) || it.value.lowercase().contains(lowerQuery)) }
                .sortedByDescending { it.createdAt }
                .toList()
        } finally {
            lock.readLock().unlock()
        }
    }

    /**
     * মেমরি মুছুন
     */
    fun remove(key: String) {
        lock.writeLock().lock()
        try {
            memoryCache.remove(key)
            prefs?.edit()?.remove(key)?.apply()
            updateKeysSet()
        } finally {
            lock.writeLock().unlock()
        }
    }

    /**
     * পুরো মেমরি পরিষ্কার করুন
     */
    fun clear() {
        lock.writeLock().lock()
        try {
            memoryCache.clear()
            prefs?.edit()?.clear()?.apply()
        } finally {
            lock.writeLock().unlock()
        }
    }

    /**
     * ব্যবহারকারীর বার্তা থেকে স্বয়ংক্রিয়ভাবে গুরুত্বপূর্ণ তথ্য চিনে মেমরি তৈরি করুন।
     */
    fun extractAndStoreMemories(text: String) {
        if (text.isBlank()) return
        val lower = text.lowercase()

        // ১. ভবিষ্যতের পরিকল্পনা (Plan)
        if (lower.contains("পরিকল্পনা") || lower.contains("প্ল্যান") || lower.contains("কালকে") ||
            lower.contains("আগামীকাল") || lower.contains("পরশু") || lower.contains("যাব ভাবছি") ||
            lower.contains("করব ভাবছি") || lower.contains("কেনার ইচ্ছা")
        ) {
            val key = "পরিকল্পনা_${(System.currentTimeMillis() / 1000) % 100000}"
            put(key, text.trim().take(120), MemoryCategory.PLAN)
        }

        // ২. পছন্দ ও আগ্রহ (Preference / Interest)
        if (lower.contains("আমার পছন্দ") || lower.contains("আমার প্রিয়") || lower.contains("আমার প্রিয়") ||
            lower.contains("ভালোবাসি") || lower.contains("ভালো লাগে") || lower.contains("পছন্দ করি")
        ) {
            val key = "পছন্দ_${(System.currentTimeMillis() / 1000) % 100000}"
            put(key, text.trim().take(120), MemoryCategory.PREFERENCE)
        }

        // ৩. প্রজেক্ট বা চলমান কাজ (Project)
        if (lower.contains("প্রজেক্ট") || lower.contains("অ্যাসাইনমেন্ট") || lower.contains("কাজ করছি") ||
            lower.contains("তৈরি করছি") || lower.contains("বানাচ্ছি")
        ) {
            val key = "প্রজেক্ট_${(System.currentTimeMillis() / 1000) % 100000}"
            put(key, text.trim().take(120), MemoryCategory.PROJECT)
        }

        // ৪. ব্যক্তিগত তথ্য (Personal Info)
        if (lower.contains("আমার নাম") || lower.contains("আমার বয়স") || lower.contains("আমার বয়স") ||
            lower.contains("আমার জন্মদিন") || lower.contains("আমি থাকি") || lower.contains("আমার বাসা")
        ) {
            val key = "তথ্য_${(System.currentTimeMillis() / 1000) % 100000}"
            put(key, text.trim().take(120), MemoryCategory.PERSONAL_INFO)
        }
    }

    /**
     * কনটেক্সটে ব্যবহার করার জন্য সংক্ষিপ্ত সারাংশ পান
     */
    fun getContextSummary(maxItems: Int = 10): String {
        val entries = getAllRecent(maxItems)
        if (entries.isEmpty()) return "কোনো পূর্বের মেমরি নেই।"

        val sb = StringBuilder("ব্যবহারকারীর সাম্প্রতিক প্রসঙ্গ:\n")
        for ((index, entry) in entries.withIndex()) {
            val catLabel = when (entry.category) {
                MemoryCategory.INTEREST -> "আগ্রহ"
                MemoryCategory.PLAN -> "পরিকল্পনা"
                MemoryCategory.PREFERENCE -> "পছন্দ"
                MemoryCategory.PROJECT -> "প্রজেক্ট"
                MemoryCategory.TOPIC -> "আলোচনা"
                MemoryCategory.PERSONAL_INFO -> "তথ্য"
                MemoryCategory.FOLLOW_UP -> "ফলো-আপ"
            }
            sb.append("  ${index + 1}. [$catLabel] ${entry.key}: ${entry.value}\n")
        }
        return sb.toString()
    }

    /**
     * নির্দিষ্ট কী-এন্ট্রি সংরক্ষণ
     */
    private fun persistKey(key: String, entry: MemoryEntry) {
        val p = prefs ?: return
        val json = "${entry.category.name}|${entry.value}|${entry.createdAt}|${entry.ttlMs}"
        p.edit()
            .putString(key, json)
            .apply()
        updateKeysSet()
    }

    /**
     * সব মেমরি সংরক্ষণ
     */
    private fun persistAll() {
        val p = prefs ?: return
        val editor = p.edit()
        for ((key, entry) in memoryCache) {
            val json = "${entry.category.name}|${entry.value}|${entry.createdAt}|${entry.ttlMs}"
            editor.putString(key, json)
        }
        updateKeysSet(editor)
        editor.apply()
    }

    private fun updateKeysSet(editor: SharedPreferences.Editor? = null) {
        val p = prefs ?: return
        val keys = memoryCache.keys.toSet()
        val target = editor ?: p.edit()
        target.putStringSet("memory_keys", keys).apply()
    }

    fun shutdown() {
        scope.cancel()
        persistAll()
    }
}