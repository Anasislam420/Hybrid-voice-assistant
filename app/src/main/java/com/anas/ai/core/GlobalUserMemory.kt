package com.anas.ai.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * ক্রস-মোড গ্লোবাল ইউজার মেমরি (GlobalUserMemory)।
 * এটি কোনো নির্দিষ্ট modeId-এর সাথে যুক্ত নয়; বরং ব্যবহারকারীর নাম, পছন্দ, অপছন্দ,
 * দৈনন্দিন রুটিন ও ব্যক্তিগত তথ্য সংরক্ষণ করে যাতে পার্সোনাল মোডগুলোতে (বিশেষ করে Girlfriend Mode)
 * চ্যাট হিস্ট্রি আলাদা থাকলেও AI ব্যবহারকারীকে মনে রাখতে পারে।
 */
interface UserMemoryProvider {
    var userName: String
    var dailyRoutine: String
    fun getLikes(): List<String>
    fun addLike(item: String)
    fun getDislikes(): List<String>
    fun addDislike(item: String)
    fun putFact(key: String, value: String)
    fun getFacts(): Map<String, String>
    fun formatForPrompt(): String
    fun clear()
}

class GlobalUserMemory(context: Context) : UserMemoryProvider {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override var userName: String
        get() = synchronized(lock) { prefs.getString(KEY_USER_NAME, DEFAULT_USER_NAME) ?: DEFAULT_USER_NAME }
        set(value) = synchronized(lock) {
            prefs.edit().putString(KEY_USER_NAME, value.trim().ifEmpty { DEFAULT_USER_NAME }).apply()
        }

    override var dailyRoutine: String
        get() = synchronized(lock) { prefs.getString(KEY_DAILY_ROUTINE, "") ?: "" }
        set(value) = synchronized(lock) {
            prefs.edit().putString(KEY_DAILY_ROUTINE, value.trim()).apply()
        }

    override fun getLikes(): List<String> = synchronized(lock) { readStringList(KEY_LIKES) }

    override fun addLike(item: String) {
        val clean = item.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_LIKES).toMutableList()
            if (current.none { it.equals(clean, ignoreCase = true) }) {
                current.add(clean)
                writeStringList(KEY_LIKES, current.takeLast(MAX_LIST_ITEMS))
            }
        }
    }

    override fun getDislikes(): List<String> = synchronized(lock) { readStringList(KEY_DISLIKES) }

    override fun addDislike(item: String) {
        val clean = item.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_DISLIKES).toMutableList()
            if (current.none { it.equals(clean, ignoreCase = true) }) {
                current.add(clean)
                writeStringList(KEY_DISLIKES, current.takeLast(MAX_LIST_ITEMS))
            }
        }
    }

    override fun putFact(key: String, value: String) {
        val k = key.trim()
        val v = value.trim()
        if (k.isEmpty() || v.isEmpty()) return
        synchronized(lock) {
            val obj = readFactsObject()
            obj.put(k, v)
            prefs.edit().putString(KEY_FACTS, obj.toString()).apply()
        }
    }

    override fun getFacts(): Map<String, String> = synchronized(lock) {
        val obj = readFactsObject()
        val map = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k)
            if (v.isNotBlank()) map[k] = v
        }
        map
    }

    override fun formatForPrompt(): String = synchronized(lock) {
        val parts = mutableListOf<String>()
        val name = userName
        if (name.isNotBlank()) parts.add("Name: $name")
        val likes = getLikes()
        if (likes.isNotEmpty()) parts.add("Likes: ${likes.joinToString(", ")}")
        val dislikes = getDislikes()
        if (dislikes.isNotEmpty()) parts.add("Dislikes: ${dislikes.joinToString(", ")}")
        val routine = dailyRoutine
        if (routine.isNotBlank()) parts.add("Daily Routine: $routine")
        val facts = getFacts()
        if (facts.isNotEmpty()) {
            val factsStr = facts.entries.take(10).joinToString("; ") { "${it.key}: ${it.value}" }
            parts.add("Other Details: $factsStr")
        }
        if (parts.isEmpty()) "No saved preferences yet." else parts.joinToString(" | ")
    }

    override fun clear() {
        synchronized(lock) {
            prefs.edit().clear().apply()
        }
    }

    private fun readStringList(key: String): List<String> = try {
        val arr = JSONArray(prefs.getString(key, "[]"))
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeStringList(key: String, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun readFactsObject(): JSONObject = try {
        JSONObject(prefs.getString(KEY_FACTS, "{}") ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    companion object {
        private const val PREFS_NAME = "anas_global_user_memory"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_LIKES = "likes"
        private const val KEY_DISLIKES = "dislikes"
        private const val KEY_DAILY_ROUTINE = "daily_routine"
        private const val KEY_FACTS = "extra_facts"
        private const val DEFAULT_USER_NAME = "আনাস"
        private const val MAX_LIST_ITEMS = 30
    }
}
