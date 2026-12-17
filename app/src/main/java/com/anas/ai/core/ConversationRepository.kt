package com.anas.ai.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * মোড-ভিত্তিক চ্যাট স্টোরেজ ইন্টারফেস।
 * প্রতিটি বার্তা বাধ্যতামূলকভাবে একটি নির্দিষ্ট `modeId`-এর অধীনে সংরক্ষিত ও ফিল্টার করা হয়।
 */
interface ChatMessageStore {
    fun insert(modeId: String, role: Role, text: String, timestamp: Long): ChatMessage
    fun updateText(id: Long, modeId: String, text: String)
    fun getMessages(modeId: String, limit: Int = 200): List<ChatMessage>
    fun getRecentConversationMessages(modeId: String, limit: Int = 20): List<ChatMessage>
    fun getLastInteractionTimestamp(modeId: String): Long?
    fun deleteByMode(modeId: String)
    fun deleteAll()
}

/**
 * SQLite-ভিত্তিক মোড-আইসোলেটেড চ্যাট মেসেজ স্টোর।
 * প্রতিটি insert ও select কোয়েরিতে `mode_id` কলাম বাধ্যতামূলকভাবে ব্যবহৃত হয়।
 */
class SqliteChatMessageStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION), ChatMessageStore {

    init {
        migrateLegacyHistoryIfNeeded(context)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MESSAGES (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_MODE_ID TEXT NOT NULL,
                $COL_ROLE TEXT NOT NULL,
                $COL_TEXT TEXT NOT NULL,
                $COL_TIMESTAMP INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_messages_mode_ts ON $TABLE_MESSAGES($COL_MODE_ID, $COL_TIMESTAMP, $COL_ID)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    override fun insert(modeId: String, role: Role, text: String, timestamp: Long): ChatMessage {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_MODE_ID, modeId)
            put(COL_ROLE, role.name)
            put(COL_TEXT, text)
            put(COL_TIMESTAMP, timestamp)
        }
        val rowId = db.insert(TABLE_MESSAGES, null, values)
        trimModeHistory(db, modeId, MAX_PER_MODE)
        return ChatMessage(id = rowId, modeId = modeId, role = role, text = text, timestamp = timestamp)
    }

    override fun updateText(id: Long, modeId: String, text: String) {
        val db = writableDatabase
        val values = ContentValues().apply { put(COL_TEXT, text) }
        db.update(
            TABLE_MESSAGES,
            values,
            "$COL_ID = ? AND $COL_MODE_ID = ?",
            arrayOf(id.toString(), modeId)
        )
    }

    override fun getMessages(modeId: String, limit: Int): List<ChatMessage> {
        val db = readableDatabase
        val list = mutableListOf<ChatMessage>()
        val sql = "SELECT $COL_ID, $COL_MODE_ID, $COL_ROLE, $COL_TEXT, $COL_TIMESTAMP " +
            "FROM $TABLE_MESSAGES WHERE $COL_MODE_ID = ? ORDER BY $COL_TIMESTAMP ASC, $COL_ID ASC"
        db.rawQuery(sql, arrayOf(modeId)).use { cursor ->
            while (cursor.moveToNext()) {
                val role = runCatching { Role.valueOf(cursor.getString(2)) }.getOrNull() ?: continue
                list.add(
                    ChatMessage(
                        id = cursor.getLong(0),
                        modeId = cursor.getString(1),
                        role = role,
                        text = cursor.getString(3),
                        timestamp = cursor.getLong(4)
                    )
                )
            }
        }
        return if (list.size > limit) list.takeLast(limit) else list
    }

    override fun getRecentConversationMessages(modeId: String, limit: Int): List<ChatMessage> {
        val db = readableDatabase
        val list = mutableListOf<ChatMessage>()
        val sql = "SELECT $COL_ID, $COL_MODE_ID, $COL_ROLE, $COL_TEXT, $COL_TIMESTAMP " +
            "FROM $TABLE_MESSAGES WHERE $COL_MODE_ID = ? AND $COL_ROLE != ? " +
            "ORDER BY $COL_TIMESTAMP DESC, $COL_ID DESC LIMIT ?"
        db.rawQuery(sql, arrayOf(modeId, Role.SYSTEM.name, limit.toString())).use { cursor ->
            while (cursor.moveToNext()) {
                val role = runCatching { Role.valueOf(cursor.getString(2)) }.getOrNull() ?: continue
                list.add(
                    ChatMessage(
                        id = cursor.getLong(0),
                        modeId = cursor.getString(1),
                        role = role,
                        text = cursor.getString(3),
                        timestamp = cursor.getLong(4)
                    )
                )
            }
        }
        return list.asReversed()
    }

    override fun getLastInteractionTimestamp(modeId: String): Long? {
        val db = readableDatabase
        val sql = "SELECT MAX($COL_TIMESTAMP) FROM $TABLE_MESSAGES WHERE $COL_MODE_ID = ? AND $COL_ROLE != ?"
        db.rawQuery(sql, arrayOf(modeId, Role.SYSTEM.name)).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0)
            }
        }
        return null
    }

    override fun deleteByMode(modeId: String) {
        writableDatabase.delete(TABLE_MESSAGES, "$COL_MODE_ID = ?", arrayOf(modeId))
    }

    override fun deleteAll() {
        writableDatabase.delete(TABLE_MESSAGES, null, null)
    }

    private fun trimModeHistory(db: SQLiteDatabase, modeId: String, maxRows: Int) {
        db.execSQL(
            """
            DELETE FROM $TABLE_MESSAGES
            WHERE $COL_MODE_ID = ? AND $COL_ID NOT IN (
                SELECT $COL_ID FROM $TABLE_MESSAGES
                WHERE $COL_MODE_ID = ?
                ORDER BY $COL_TIMESTAMP DESC, $COL_ID DESC
                LIMIT ?
            )
            """.trimIndent(),
            arrayOf(modeId, modeId, maxRows.toString())
        )
    }

    private fun migrateLegacyHistoryIfNeeded(context: Context) {
        try {
            val legacyPrefs = context.getSharedPreferences("anas_history", Context.MODE_PRIVATE)
            val raw = legacyPrefs.getString("items", null) ?: return
            if (raw == "[]" || legacyPrefs.getBoolean("migrated_v2", false)) return
            val arr = JSONArray(raw)
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val role = runCatching { Role.valueOf(o.getString("r")) }.getOrNull() ?: continue
                    val values = ContentValues().apply {
                        put(COL_MODE_ID, Personality.ASSISTANT.key)
                        put(COL_ROLE, role.name)
                        put(COL_TEXT, o.getString("t"))
                        put(COL_TIMESTAMP, o.getLong("ts"))
                    }
                    db.insert(TABLE_MESSAGES, null, values)
                }
                db.setTransactionSuccessful()
                legacyPrefs.edit().putBoolean("migrated_v2", true).remove("items").apply()
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) {
            // Ignore malformed legacy data
        }
    }

    companion object {
        private const val DB_NAME = "anas_chat_history.db"
        private const val DB_VERSION = 1
        private const val TABLE_MESSAGES = "messages"
        private const val COL_ID = "id"
        private const val COL_MODE_ID = "mode_id"
        private const val COL_ROLE = "role"
        private const val COL_TEXT = "text"
        private const val COL_TIMESTAMP = "timestamp"
        private const val MAX_PER_MODE = 200
    }
}

/**
 * ইউনিট টেস্টের জন্য ইন-মেমরি মোড-স্কোপড চ্যাট স্টোর।
 */
class InMemoryChatMessageStore : ChatMessageStore {
    private val items = mutableListOf<ChatMessage>()
    private var nextId = 1L

    @Synchronized
    override fun insert(modeId: String, role: Role, text: String, timestamp: Long): ChatMessage {
        val msg = ChatMessage(id = nextId++, modeId = modeId, role = role, text = text, timestamp = timestamp)
        items.add(msg)
        return msg
    }

    @Synchronized
    override fun updateText(id: Long, modeId: String, text: String) {
        val idx = items.indexOfFirst { it.id == id && it.modeId == modeId }
        if (idx >= 0) {
            items[idx] = items[idx].copy(text = text)
        }
    }

    @Synchronized
    override fun getMessages(modeId: String, limit: Int): List<ChatMessage> {
        return items
            .filter { it.modeId == modeId }
            .sortedWith(compareBy<ChatMessage> { it.timestamp }.thenBy { it.id })
            .takeLast(limit)
    }

    @Synchronized
    override fun getRecentConversationMessages(modeId: String, limit: Int): List<ChatMessage> {
        return items
            .filter { it.modeId == modeId && it.role != Role.SYSTEM }
            .sortedWith(compareBy<ChatMessage> { it.timestamp }.thenBy { it.id })
            .takeLast(limit)
    }

    @Synchronized
    override fun getLastInteractionTimestamp(modeId: String): Long? {
        return items
            .filter { it.modeId == modeId && it.role != Role.SYSTEM }
            .maxOfOrNull { it.timestamp }
    }

    @Synchronized
    override fun deleteByMode(modeId: String) {
        items.removeAll { it.modeId == modeId }
    }

    @Synchronized
    override fun deleteAll() {
        items.clear()
    }
}

/**
 * মোড-স্কোপড কথোপকথনের ইতিহাস রিপোজিটরি।
 * প্রতিটি মোডের (assistant, girlfriend, comic ইত্যাদি) চ্যাট ইতিহাস সম্পূর্ণ আলাদাভাবে সংরক্ষিত ও লোড হয়।
 */
class ConversationRepository(
    context: Context? = null,
    initialModeId: String = Personality.ASSISTANT.key,
    private val store: ChatMessageStore = if (context != null) SqliteChatMessageStore(context) else InMemoryChatMessageStore()
) {

    private val lock = Any()
    private val _activeModeId = MutableStateFlow(initialModeId)
    val activeModeId: StateFlow<String> = _activeModeId.asStateFlow()

    private val _messages = MutableStateFlow(store.getMessages(initialModeId, MAX))
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private var openRole: Role? = null
    private var openMessageId: Long? = null

    /**
     * সক্রিয় মোড পরিবর্তন করে:
     * ১. বর্তমান UI মেসেজ তালিকা তৎক্ষণাৎ খালি করে।
     * ২. শুধুমাত্র নতুন `modeId`-এর সংরক্ষিত বার্তাগুলো লোড করে।
     */
    fun switchMode(newModeId: String) {
        synchronized(lock) {
            openRole = null
            openMessageId = null
            _activeModeId.value = newModeId
            _messages.value = emptyList()
            _messages.value = store.getMessages(newModeId, MAX)
        }
    }

    /** ট্রান্সক্রিপশনের টুকরো সক্রিয় modeId-এর একই টার্নের বার্তায় জুড়ে দেয়। */
    fun stream(role: Role, chunk: String, timestamp: Long = System.currentTimeMillis()) {
        if (chunk.isEmpty()) return
        synchronized(lock) {
            val modeId = _activeModeId.value
            val list = _messages.value
            val last = list.lastOrNull()
            if (openRole == role && openMessageId != null && last != null &&
                last.id == openMessageId && last.modeId == modeId && last.role == role
            ) {
                val updatedText = last.text + chunk
                store.updateText(last.id, modeId, updatedText)
                _messages.value = list.dropLast(1) + last.copy(text = updatedText)
            } else {
                val inserted = store.insert(modeId, role, chunk, timestamp)
                openRole = role
                openMessageId = inserted.id
                _messages.value = (list + inserted).takeLast(MAX)
            }
        }
    }

    fun endTurn() {
        synchronized(lock) {
            openRole = null
            openMessageId = null
        }
    }

    fun addSystem(text: String, timestamp: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            openRole = null
            openMessageId = null
            val modeId = _activeModeId.value
            val inserted = store.insert(modeId, Role.SYSTEM, text, timestamp)
            _messages.value = (_messages.value + inserted).takeLast(MAX)
        }
    }

    /** শুধুমাত্র নির্দিষ্ট (বা সক্রিয়) modeId-এর ইতিহাস মুছে ফেলে; অন্য মোডের ইতিহাস অক্ষত থাকে। */
    fun clear(modeId: String = _activeModeId.value) {
        synchronized(lock) {
            if (modeId == _activeModeId.value) {
                openRole = null
                openMessageId = null
                _messages.value = emptyList()
            }
            store.deleteByMode(modeId)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            openRole = null
            openMessageId = null
            _messages.value = emptyList()
            store.deleteAll()
        }
    }

    /** সেশনের কনটেক্সট হিসেবে ইনজেক্ট করার জন্য শুধুমাত্র নির্দিষ্ট modeId-এর শেষ Nটি (ডিফল্ট ২০) বার্তা আনে। */
    fun getRecentHistory(modeId: String = _activeModeId.value, limit: Int = CONTEXT_HISTORY_LIMIT): List<ChatMessage> {
        synchronized(lock) {
            return store.getRecentConversationMessages(modeId, limit)
        }
    }

    /** নির্দিষ্ট modeId-এর সর্বশেষ USER/AI বার্তার টাইমস্ট্যাম্প (last_seen_duration গণনার জন্য)। */
    fun getLastInteractionTimestamp(modeId: String = _activeModeId.value): Long? {
        synchronized(lock) {
            return store.getLastInteractionTimestamp(modeId)
        }
    }

    private companion object {
        const val MAX = 200
        const val CONTEXT_HISTORY_LIMIT = 20
    }
}
