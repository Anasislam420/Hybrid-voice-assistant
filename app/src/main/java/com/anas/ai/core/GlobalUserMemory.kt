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
    fun removeLike(item: String): Boolean
    fun updateLike(oldItem: String, newItem: String): Boolean
    fun getDislikes(): List<String>
    fun addDislike(item: String)
    fun removeDislike(item: String): Boolean
    fun updateDislike(oldItem: String, newItem: String): Boolean
    fun putFact(key: String, value: String)
    fun removeFact(key: String): Boolean
    fun getFacts(): Map<String, String>
    fun extractAndStoreFromUtterance(text: String): List<String>
    fun formatForPrompt(): String
    fun clear()
}

class GlobalUserMemory(context: Context) : UserMemoryProvider {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val semanticStore = SemanticMemoryStore(context)
    private val lock = Any()

    init {
        migrateLegacyPrefsIfNeeded()
    }

    override var userName: String
        get() = synchronized(lock) {
            prefs.getString(KEY_USER_NAME, null)?.trim()?.ifBlank { null } ?: DEFAULT_USER_NAME
        }
        set(value) = synchronized(lock) {
            val clean = value.trim()
            if (clean.isEmpty()) {
                prefs.edit().remove(KEY_USER_NAME).apply()
            } else {
                prefs.edit().putString(KEY_USER_NAME, clean).apply()
            }
        }

    override var dailyRoutine: String
        get() = synchronized(lock) { prefs.getString(KEY_DAILY_ROUTINE, "") ?: "" }
        set(value) = synchronized(lock) {
            val clean = value.trim()
            prefs.edit().putString(KEY_DAILY_ROUTINE, clean).apply()
            if (clean.isNotEmpty()) {
                semanticStore.upsertMemory("রুটিন", clean, "ROUTINE", importance = 1.2f)
            }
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
            semanticStore.upsertMemory(clean, "পছন্দ: $clean", "LIKE", importance = 1.15f)
        }
    }

    override fun removeLike(item: String): Boolean = synchronized(lock) {
        val current = readStringList(KEY_LIKES).toMutableList()
        val removed = current.removeAll { it == item || it.equals(item.trim(), ignoreCase = true) }
        if (removed) writeStringList(KEY_LIKES, current)
        removed
    }

    override fun updateLike(oldItem: String, newItem: String): Boolean {
        val cleanNew = newItem.trim()
        if (cleanNew.isEmpty()) return false
        return synchronized(lock) {
            val current = readStringList(KEY_LIKES).toMutableList()
            val idx = current.indexOfFirst { it == oldItem || it.equals(oldItem.trim(), ignoreCase = true) }
            if (idx < 0) return@synchronized false
            current[idx] = cleanNew
            writeStringList(KEY_LIKES, current.distinctBy { it.lowercase() })
            true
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
            semanticStore.upsertMemory(clean, "অপছন্দ: $clean", "DISLIKE", importance = 1.15f)
        }
    }

    override fun removeDislike(item: String): Boolean = synchronized(lock) {
        val current = readStringList(KEY_DISLIKES).toMutableList()
        val removed = current.removeAll { it == item || it.equals(item.trim(), ignoreCase = true) }
        if (removed) writeStringList(KEY_DISLIKES, current)
        removed
    }

    override fun updateDislike(oldItem: String, newItem: String): Boolean {
        val cleanNew = newItem.trim()
        if (cleanNew.isEmpty()) return false
        return synchronized(lock) {
            val current = readStringList(KEY_DISLIKES).toMutableList()
            val idx = current.indexOfFirst { it == oldItem || it.equals(oldItem.trim(), ignoreCase = true) }
            if (idx < 0) return@synchronized false
            current[idx] = cleanNew
            writeStringList(KEY_DISLIKES, current.distinctBy { it.lowercase() })
            true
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
            semanticStore.upsertMemory(k, "$k: $v", "FACT", importance = 1.25f)
        }
    }

    override fun removeFact(key: String): Boolean = synchronized(lock) {
        val obj = readFactsObject()
        val had = obj.has(key)
        if (had) {
            obj.remove(key)
            prefs.edit().putString(KEY_FACTS, obj.toString()).apply()
        }
        had
    }

    /**
     * কথোপকথন চলাকালীন ব্যবহারকারীর বাক্য থেকে পছন্দ, অপছন্দ, প্রিয় জিনিস, রুটিন বা ব্যক্তিগত তথ্য
     * জিরো-লেটেন্সি ব্যাকগ্রাউন্ড প্যাটার্ন ম্যাচিংয়ের মাধ্যমে স্বয়ংক্রিয়ভাবে সেভ করে।
     */
    override fun extractAndStoreFromUtterance(text: String): List<String> {
        val clean = text.trim()
        if (clean.length < 6) return emptyList()
        val savedLabels = mutableListOf<String>()
        val lower = clean.lowercase()

        // ১. নাম পরিবর্তন/পরিচয় শনাক্তকরণ ("আমার নাম রহিম" / "আমাকে করিম বলে ডাকো" / "call me Alex")
        val namePatterns = listOf(
            Regex("""আমার নাম\s+(?:হলো|হল|হচ্ছে|:)?\s*([^\s,।.!?]{2,25})"""),
            Regex("""আমাকে\s+([^\s,।.!?]{2,25})\s+(?:নামে|বলে)\s+ডাক"""),
            Regex("""(?:my name is|call me)\s+([A-Za-z][A-Za-z\s]{1,24})""", RegexOption.IGNORE_CASE)
        )
        for (rx in namePatterns) {
            val m = rx.find(clean)
            val candidate = m?.groupValues?.getOrNull(1)?.trim()?.trimEnd('।', '.', ',', '!')
            if (!candidate.isNullOrBlank() && candidate.length in 2..25 &&
                !candidate.equals("কি", ignoreCase = true) && !candidate.equals("কী", ignoreCase = true)
            ) {
                userName = candidate
                savedLabels += "নাম: $candidate"
                break
            }
        }

        // ২. অপছন্দ শনাক্তকরণ (পছন্দ চেকের আগে চেক করতে হবে যাতে "পছন্দ করি না" আলাদা হয়)
        val dislikePatterns = listOf(
            Regex("""আমি\s+([^,।.!?]{2,55}?)\s+(?:পছন্দ করি না|ভালো লাগে না|ভালোবাসি না|ঘৃণা করি|অপছন্দ করি)"""),
            Regex("""(?:আমার\s+)?অপছন্দ(?:ের)?(?:\s+হলো|\s+হল|:)?\s+([^,।.!?]{2,55})"""),
            Regex("""I\s+(?:hate|dislike|don't like|do not like)\s+([^,.!?]{2,50})""", RegexOption.IGNORE_CASE)
        )
        for (rx in dislikePatterns) {
            val v = rx.find(clean)?.groupValues?.getOrNull(1)?.trim()
            if (!v.isNullOrBlank() && v.length >= 2) {
                addDislike(v)
                savedLabels += "অপছন্দ: $v"
                break
            }
        }

        // ৩. প্রিয় বিষয় (গান, খাবার, রং, সিনেমা, বই, খেলা) বা সাধারণ পছন্দ
        val favPattern = Regex("""আমার\s+প্রি[য়য]\s+(গান|খাবার|রং|খেলা|বই|সিনেমা|জায়গা|জায়গা|কাজ|শখ)\s*(?:হলো|হল|হচ্ছে|:)?\s+([^,।.!?]{2,60})""")
        val favMatch = favPattern.find(clean)
        if (favMatch != null) {
            val cat = favMatch.groupValues[1].trim()
            val value = favMatch.groupValues[2].trim()
            if (value.isNotEmpty()) {
                putFact("প্রিয় $cat", value)
                addLike("$cat: $value")
                savedLabels += "প্রিয় $cat: $value"
            }
        } else if (!lower.contains("পছন্দ করি না") && !lower.contains("ভালো লাগে না") && !lower.contains("অপছন্দ")) {
            val likePatterns = listOf(
                Regex("""আমি\s+([^,।.!?]{2,55}?)\s+(?:খুব\s+)?(?:পছন্দ করি|ভালোবাসি|খাইতে ভালোবাসি|খেতে ভালোবাসি|শুনতে ভালোবাসি)"""),
                Regex("""আমার\s+(?:খুব\s+)?([^,।.!?]{2,55}?)\s+ভালো লাগে"""),
                Regex("""I\s+(?:really\s+)?(?:like|love|enjoy)\s+([^,.!?]{2,50})""", RegexOption.IGNORE_CASE)
            )
            for (rx in likePatterns) {
                val v = rx.find(clean)?.groupValues?.getOrNull(1)?.trim()
                if (!v.isNullOrBlank() && v.length >= 2) {
                    addLike(v)
                    savedLabels += "পছন্দ: $v"
                    break
                }
            }
        }

        // ৪. দৈনন্দিন রুটিন ও কাজ/প্রজেক্ট/তথ্য
        if (lower.contains("রুটিন") || lower.contains("প্রতিদিন") || lower.contains("ঘুমাই") || lower.contains("উঠি")) {
            val snippet = clean.take(120)
            dailyRoutine = if (dailyRoutine.isBlank()) snippet else "$dailyRoutine; $snippet".take(220)
            putFact("রুটিন", snippet)
            savedLabels += "রুটিন"
        } else if (lower.contains("কাজ করি") || lower.contains("পড়াশোনা") || lower.contains("পড়াশোনা") ||
            lower.contains("প্রজেক্ট") || lower.contains("আমার পেশা") || lower.contains("আমি থাকি") || lower.contains("আমার বাসা")
        ) {
            putFact("ব্যক্তিগত তথ্য", clean.take(120))
            savedLabels += "ব্যক্তিগত তথ্য"
        }

        return savedLabels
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

    /** কথোপকথনের গুরুত্বপূর্ণ বাক্য সিম্যান্টিক মেমরিতে সংরক্ষণ করে (মাসব্যাপী রিকলের জন্য)। */
    fun recordSemanticUtterance(text: String) {
        val clean = text.trim()
        if (clean.length < 18) return
        synchronized(lock) {
            semanticStore.upsertMemory("conv_${clean.hashCode()}", clean.take(240), "CONVERSATION", importance = 0.9f)
        }
    }

    /** বর্তমান প্রসঙ্গ বা প্রশ্নের সাথে প্রাসঙ্গিক পুরনো স্মৃতিগুলো হাইব্রিড FTS5 + ভেক্টর সার্চে খুঁজে আনে। */
    fun recallSemanticContext(query: String, limit: Int = 6): List<MemoryMatch> = synchronized(lock) {
        semanticStore.recallRelevant(query, limit = limit)
    }

    private fun migrateLegacyPrefsIfNeeded() {
        if (prefs.getBoolean(KEY_SEMANTIC_MIGRATED, false)) return
        synchronized(lock) {
            if (prefs.getBoolean(KEY_SEMANTIC_MIGRATED, false)) return
            runCatching {
                getLikes().forEach { semanticStore.upsertMemory(it, "পছন্দ: $it", "LIKE", importance = 1.15f) }
                getDislikes().forEach { semanticStore.upsertMemory(it, "অপছন্দ: $it", "DISLIKE", importance = 1.15f) }
                dailyRoutine.takeIf { it.isNotBlank() }?.let {
                    semanticStore.upsertMemory("রুটিন", it, "ROUTINE", importance = 1.2f)
                }
                getFacts().forEach { (k, v) ->
                    semanticStore.upsertMemory(k, "$k: $v", "FACT", importance = 1.25f)
                }
                prefs.edit().putBoolean(KEY_SEMANTIC_MIGRATED, true).apply()
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            prefs.edit().clear().apply()
            semanticStore.clearAll()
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
        private const val KEY_SEMANTIC_MIGRATED = "semantic_db_migrated_v1"
        const val DEFAULT_USER_NAME = "বস"
        const val DEFAULT_USER_NAME_EN = "Boss"
        private const val MAX_LIST_ITEMS = 30

        fun readUserNameSafely(context: Context?): String {
            if (context == null) return DEFAULT_USER_NAME
            return runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    ?.getString(KEY_USER_NAME, null)
                    ?.trim()
                    ?.ifBlank { null }
            }.getOrNull() ?: DEFAULT_USER_NAME
        }
    }
}
