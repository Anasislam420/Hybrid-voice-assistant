package com.anas.ai.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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

    private sealed interface DbOp {
        val localKey: Long
        val modeId: String
        val role: Role
        val text: String
        val timestamp: Long
        val kind: String

        data class Insert(
            override val localKey: Long,
            override val modeId: String,
            override val role: Role,
            override val text: String,
            override val timestamp: Long
        ) : DbOp {
            override val kind: String get() = "insert"
        }

        data class Update(
            override val localKey: Long,
            override val modeId: String,
            override val role: Role,
            override val text: String,
            override val timestamp: Long
        ) : DbOp {
            override val kind: String get() = "update"
        }
    }

    private class OpenTurnState(
        val localKey: Long,
        val uiId: Long,
        val modeId: String,
        val role: Role,
        val timestamp: Long,
        val buffer: StringBuilder,
        var dbInsertQueued: Boolean = false,
        var lastDbFlushedLen: Int = 0,
        var lastUiPublishedLen: Int = 0
    )

    private val lock = Any()
    private val _activeModeId = MutableStateFlow(initialModeId)
    val activeModeId: StateFlow<String> = _activeModeId.asStateFlow()

    private val uiMessages = mutableListOf<ChatMessage>()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    // সিঙ্গেল-থ্রেডেড IO ডিসপ্যাচার: DB রাইটের ক্রম ঠিক রাখে এবং lock ধরে কোনো ডিস্ক I/O হতে দেয় না
    private val dbExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "anas-chat-db").apply { isDaemon = true }
    }
    private val flushTimerExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "anas-chat-flush").apply { isDaemon = true }
    }
    private val mainHandler: Handler? = runCatching {
        Looper.getMainLooper()?.let { Handler(it) }
    }.getOrNull()

    // শুধুমাত্র dbExecutor থ্রেড থেকে ব্যবহৃত
    private val dbRowIds = HashMap<Long, Long>()

    private var nextTurnSeq = 1L
    private var uiPublishSeq = 0L
    private var activeTurn: OpenTurnState? = null
    private var scheduledFlushFuture: ScheduledFuture<*>? = null

    init {
        val initial = store.getMessages(initialModeId, MAX)
        uiMessages.addAll(initial)
        _messages.value = initial
    }

    /**
     * সক্রিয় মোড পরিবর্তন করে:
     * ১. বর্তমান অসমাপ্ত চাঙ্ক আগে DB-তে ফ্লাশ করে (lock ছাড়াই)।
     * ২. বর্তমান UI মেসেজ তালিকা তৎক্ষণাৎ খালি করে।
     * ৩. সিঙ্গেল-থ্রেডেড IO ডিসপ্যাচার দিয়ে নতুন `modeId`-এর সংরক্ষিত বার্তাগুলো লোড করে।
     */
    fun switchMode(newModeId: String) {
        val pendingOp = flushInternalLocked(sealTurn = true, publishUiSync = false)
        if (pendingOp != null) submitDbOp(pendingOp)

        synchronized(lock) {
            _activeModeId.value = newModeId
            uiMessages.clear()
            uiPublishSeq++
            _messages.value = emptyList()
        }

        val loaded = runCatching {
            dbExecutor.submit(Callable { store.getMessages(newModeId, MAX) }).get()
        }.getOrDefault(emptyList())

        synchronized(lock) {
            if (_activeModeId.value == newModeId) {
                // লোডের ফাঁকে কোনো নতুন বার্তা এসে থাকলে সেটি পেছনে রেখে লোড হওয়া ইতিহাস সামনে বসানো
                val concurrent = uiMessages.toList()
                uiMessages.clear()
                uiMessages.addAll((loaded + concurrent).takeLast(MAX))
                uiPublishSeq++
                _messages.value = uiMessages.toList()
            }
        }
    }

    /**
     * ট্রান্সক্রিপশনের টুকরো প্রথমে দ্রুত মেমরিতে জমা করে।
     * DB রাইট ও UI আপডেট ২০০ms পরপর ব্যাচে চলে (এবং চাঙ্ক থেমে গেলেও শেষ অংশ লেখা নিশ্চিত হয়)।
     */
    fun stream(role: Role, chunk: String, timestamp: Long = System.currentTimeMillis()) {
        if (chunk.isEmpty()) return
        var priorDbOp: DbOp? = null
        var priorUiSnapshot: Pair<List<ChatMessage>, Long>? = null

        synchronized(lock) {
            val modeId = _activeModeId.value
            val cur = activeTurn
            if (cur != null && cur.modeId == modeId && cur.role == role) {
                cur.buffer.append(chunk)
            } else {
                if (cur != null) {
                    val textNow = cur.buffer.toString()
                    if (cur.lastUiPublishedLen != textNow.length) {
                        updateUiMessageLocked(cur.uiId, textNow)
                        cur.lastUiPublishedLen = textNow.length
                        uiPublishSeq++
                        priorUiSnapshot = uiMessages.toList() to uiPublishSeq
                    }
                    if (cur.lastDbFlushedLen != textNow.length) {
                        priorDbOp = buildDbOpLocked(cur, textNow)
                    }
                }
                val seq = nextTurnSeq++
                val uiId = -seq
                val created = OpenTurnState(
                    localKey = seq,
                    uiId = uiId,
                    modeId = modeId,
                    role = role,
                    timestamp = timestamp,
                    buffer = StringBuilder(chunk),
                    dbInsertQueued = false,
                    lastDbFlushedLen = 0,
                    lastUiPublishedLen = 0
                )
                activeTurn = created
                uiMessages.add(ChatMessage(id = uiId, modeId = modeId, role = role, text = chunk, timestamp = timestamp))
                if (uiMessages.size > MAX) {
                    uiMessages.removeAt(0)
                }
            }
            schedulePeriodicFlushLocked()
        }

        if (priorUiSnapshot != null) {
            publishUiOnMain(priorUiSnapshot!!.first, priorUiSnapshot!!.second)
        }
        if (priorDbOp != null) {
            submitDbOp(priorDbOp!!)
        }
    }

    fun endTurn() {
        flush(sealTurn = true, awaitDisk = false)
    }

    /**
     * TurnComplete, Interrupted, reconnect ও service বন্ধের সময় মেমরির বাকি সব চাঙ্ক
     * সাথে সাথে UI ও সিঙ্গেল-থ্রেডেড DB ডিসপ্যাচারে ফ্লাশ করে।
     */
    fun flush(sealTurn: Boolean = false, awaitDisk: Boolean = false) {
        val op = flushInternalLocked(sealTurn = sealTurn, publishUiSync = true)
        if (op != null) {
            submitDbOp(op)
        }
        if (awaitDisk) {
            runCatching {
                dbExecutor.submit {}.get(FLUSH_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun addSystem(text: String, timestamp: Long = System.currentTimeMillis()) {
        val priorOp = flushInternalLocked(sealTurn = true, publishUiSync = false)
        val op: DbOp
        synchronized(lock) {
            val modeId = _activeModeId.value
            val seq = nextTurnSeq++
            val uiId = -seq
            uiMessages.add(ChatMessage(id = uiId, modeId = modeId, role = Role.SYSTEM, text = text, timestamp = timestamp))
            if (uiMessages.size > MAX) {
                uiMessages.removeAt(0)
            }
            uiPublishSeq++
            _messages.value = uiMessages.toList()
            op = DbOp.Insert(seq, modeId, Role.SYSTEM, text, timestamp)
        }
        if (priorOp != null) submitDbOp(priorOp)
        submitDbOp(op)
    }

    /** শুধুমাত্র নির্দিষ্ট (বা সক্রিয়) modeId-এর ইতিহাস মুছে ফেলে; অন্য মোডের ইতিহাস অক্ষত থাকে। */
    fun clear(modeId: String = _activeModeId.value) {
        val pendingOp = flushInternalLocked(sealTurn = true, publishUiSync = false)
        synchronized(lock) {
            if (modeId == _activeModeId.value) {
                activeTurn = null
                uiMessages.clear()
                uiPublishSeq++
                _messages.value = emptyList()
            }
        }
        if (pendingOp != null && pendingOp.modeId != modeId) {
            submitDbOp(pendingOp)
        }
        runCatching {
            dbExecutor.submit { store.deleteByMode(modeId) }.get()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            scheduledFlushFuture?.cancel(false)
            scheduledFlushFuture = null
            activeTurn = null
            uiMessages.clear()
            uiPublishSeq++
            _messages.value = emptyList()
        }
        runCatching {
            dbExecutor.submit {
                dbRowIds.clear()
                store.deleteAll()
            }.get()
        }
    }

    /** সেশনের কনটেক্সট হিসেবে ইনজেক্ট করার জন্য শুধুমাত্র নির্দিষ্ট modeId-এর শেষ Nটি (ডিফল্ট ২০) বার্তা আনে। */
    fun getRecentHistory(modeId: String = _activeModeId.value, limit: Int = CONTEXT_HISTORY_LIMIT): List<ChatMessage> {
        val pendingOp = flushInternalLocked(sealTurn = false, publishUiSync = false)
        if (pendingOp != null) submitDbOp(pendingOp)
        return runCatching {
            dbExecutor.submit(Callable { store.getRecentConversationMessages(modeId, limit) }).get()
        }.getOrDefault(emptyList())
    }

    /** নির্দিষ্ট modeId-এর সর্বশেষ USER/AI বার্তার টাইমস্ট্যাম্প (last_seen_duration গণনার জন্য)। */
    fun getLastInteractionTimestamp(modeId: String = _activeModeId.value): Long? {
        val pendingOp = flushInternalLocked(sealTurn = false, publishUiSync = false)
        if (pendingOp != null) submitDbOp(pendingOp)
        return runCatching {
            dbExecutor.submit(Callable { store.getLastInteractionTimestamp(modeId) }).get()
        }.getOrNull()
    }

    private fun schedulePeriodicFlushLocked() {
        if (scheduledFlushFuture == null) {
            scheduledFlushFuture = flushTimerExecutor.schedule(
                { runPeriodicFlushTick() },
                STREAM_FLUSH_INTERVAL_MS,
                TimeUnit.MILLISECONDS
            )
        }
    }

    private fun runPeriodicFlushTick() {
        var snapshot: List<ChatMessage>? = null
        var epoch = 0L
        var dbOp: DbOp? = null
        synchronized(lock) {
            scheduledFlushFuture = null
            val cur = activeTurn ?: return
            val textNow = cur.buffer.toString()
            if (cur.lastUiPublishedLen != textNow.length) {
                updateUiMessageLocked(cur.uiId, textNow)
                cur.lastUiPublishedLen = textNow.length
                uiPublishSeq++
                epoch = uiPublishSeq
                snapshot = uiMessages.toList()
            }
            if (cur.lastDbFlushedLen != textNow.length) {
                dbOp = buildDbOpLocked(cur, textNow)
            }
        }
        if (snapshot != null) {
            publishUiOnMain(snapshot!!, epoch)
        }
        if (dbOp != null) {
            submitDbOp(dbOp!!)
        }
    }

    private fun flushInternalLocked(sealTurn: Boolean, publishUiSync: Boolean): DbOp? {
        var dbOp: DbOp? = null
        var uiSnapshot: List<ChatMessage>? = null
        synchronized(lock) {
            scheduledFlushFuture?.cancel(false)
            scheduledFlushFuture = null
            val cur = activeTurn
            if (cur != null) {
                val textNow = cur.buffer.toString()
                if (cur.lastUiPublishedLen != textNow.length) {
                    updateUiMessageLocked(cur.uiId, textNow)
                    cur.lastUiPublishedLen = textNow.length
                    uiPublishSeq++
                    uiSnapshot = uiMessages.toList()
                }
                if (cur.lastDbFlushedLen != textNow.length) {
                    dbOp = buildDbOpLocked(cur, textNow)
                }
                if (sealTurn) {
                    activeTurn = null
                }
            }
            if (publishUiSync && uiSnapshot != null) {
                _messages.value = uiSnapshot!!
            }
        }
        return dbOp
    }

    private fun updateUiMessageLocked(uiId: Long, updatedText: String) {
        for (i in uiMessages.indices.reversed()) {
            if (uiMessages[i].id == uiId) {
                uiMessages[i] = uiMessages[i].copy(text = updatedText)
                return
            }
        }
    }

    private fun buildDbOpLocked(cur: OpenTurnState, textNow: String): DbOp {
        cur.lastDbFlushedLen = textNow.length
        return if (!cur.dbInsertQueued) {
            cur.dbInsertQueued = true
            DbOp.Insert(cur.localKey, cur.modeId, cur.role, textNow, cur.timestamp)
        } else {
            DbOp.Update(cur.localKey, cur.modeId, cur.role, textNow, cur.timestamp)
        }
    }

    private fun publishUiOnMain(snapshot: List<ChatMessage>, epoch: Long) {
        val h = mainHandler
        if (h != null && Looper.myLooper() != Looper.getMainLooper()) {
            h.post {
                synchronized(lock) {
                    if (epoch == uiPublishSeq) {
                        _messages.value = snapshot
                    }
                }
            }
        } else {
            _messages.value = snapshot
        }
    }

    private fun submitDbOp(op: DbOp) {
        dbExecutor.execute {
            val startNs = System.nanoTime()
            try {
                when (op) {
                    is DbOp.Insert -> {
                        val inserted = store.insert(op.modeId, op.role, op.text, op.timestamp)
                        dbRowIds[op.localKey] = inserted.id
                    }
                    is DbOp.Update -> {
                        val rowId = dbRowIds[op.localKey]
                        if (rowId != null) {
                            store.updateText(rowId, op.modeId, op.text)
                        } else {
                            val inserted = store.insert(op.modeId, op.role, op.text, op.timestamp)
                            dbRowIds[op.localKey] = inserted.id
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "DB write failed (${op.kind}): ${t.javaClass.simpleName}")
            } finally {
                val durationMs = (System.nanoTime() - startNs) / 1_000_000L
                Log.d(TAG, "[DbWrite] op=${op.kind} mode=${op.modeId} len=${op.text.length} durationMs=$durationMs")
            }
        }
    }

    private companion object {
        const val TAG = "ConversationRepo"
        const val MAX = 200
        const val CONTEXT_HISTORY_LIMIT = 20
        const val STREAM_FLUSH_INTERVAL_MS = 200L
        const val FLUSH_AWAIT_TIMEOUT_MS = 1_500L
    }
}
