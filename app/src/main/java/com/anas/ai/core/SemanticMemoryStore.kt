package com.anas.ai.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

data class MemoryMatch(
    val id: Long,
    val key: String,
    val content: String,
    val category: String,
    val score: Float,
    val updatedAt: Long
)

/**
 * বাংলা ও ইংরেজির জন্য জিরো-ডিপেন্ডেন্সি অন-ডিভাইস সিম্যান্টিক টেক্সট এম্বেডার (১২৮-ডাইমেনশন L2-নরমালাইজড ভেক্টর)।
 * শব্দ + ক্যারেক্টার ৩-গ্রাম হ্যাশিং ব্যবহার করায় বাংলা বিভক্তি ("ঢাকায়" vs "ঢাকা", "প্রজেক্টে" vs "প্রজেক্ট") ও বানানভেদ ধরতে পারে।
 */
object LocalTextEmbedder {
    const val DIM = 128

    fun embed(text: String): FloatArray {
        val vec = FloatArray(DIM)
        val clean = text.trim().lowercase()
        if (clean.isEmpty()) return vec

        val tokens = clean.split(Regex("[\\s,।.!?;:\"'()\\[\\]{}/\\\\|+\\-_=<>]+"))
            .filter { it.length >= 2 }

        for (tok in tokens) {
            val h = fnv1a32(tok)
            val idx = (h and 0x7FFFFFFF) % DIM
            val sign = if ((h ushr 31) == 0) 1f else -1f
            vec[idx] += 2.0f * sign

            if (tok.length >= 3) {
                for (i in 0..(tok.length - 3)) {
                    val tri = tok.substring(i, i + 3)
                    val th = fnv1a32(tri)
                    val tidx = (th and 0x7FFFFFFF) % DIM
                    val tsign = if ((th ushr 31) == 0) 1f else -1f
                    vec[tidx] += 1.0f * tsign
                }
            }
        }

        var normSq = 0.0
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq).toFloat()
        if (norm > 1e-6f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot.coerceIn(-1f, 1f)
    }

    fun toBytes(vec: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(vec.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vec) bb.putFloat(v)
        return bb.array()
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        if (bytes.size != DIM * 4) return FloatArray(DIM)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(DIM) { bb.float }
    }

    private fun fnv1a32(s: String): Int {
        var h = 0x811C9DC5.toInt()
        for (ch in s) {
            h = h xor ch.code
            h *= 0x01000193
        }
        return h
    }
}

/**
 * SQLite + FTS5 + লোকাল ভেক্টর এম্বেডিং ভিত্তিক হাইব্রিড সিম্যান্টিক মেমরি স্টোর।
 * ব্যবহারকারীর কয়েক মাস আগের তথ্য, পছন্দ ও কথোপকথন প্রাসঙ্গিকতার ভিত্তিতে দ্রুত খুঁজে আনে।
 */
class SemanticMemoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private var fts5Available = true

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                mem_key TEXT NOT NULL,
                content TEXT NOT NULL,
                category TEXT NOT NULL,
                embedding BLOB NOT NULL,
                importance REAL NOT NULL DEFAULT 1.0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                last_recalled_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memories_updated ON memories(updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memories_key_cat ON memories(mem_key, category)")
        tryCreateFts(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    private fun tryCreateFts(db: SQLiteDatabase) {
        fts5Available = try {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts USING fts5(
                    mem_key,
                    content,
                    category,
                    content='memories',
                    content_rowid='id'
                )
                """.trimIndent()
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun upsertMemory(
        key: String,
        content: String,
        category: String = "FACT",
        importance: Float = 1.0f,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val cleanKey = key.trim().ifBlank { category }
        val cleanContent = content.trim()
        if (cleanContent.length < 2) return -1L

        val db = writableDatabase
        val vec = LocalTextEmbedder.embed("$cleanKey $cleanContent")
        val blob = LocalTextEmbedder.toBytes(vec)

        // একই key + category থাকলে আপডেট, না হলে নতুন এন্ট্রি
        var existingId = -1L
        db.rawQuery(
            "SELECT id FROM memories WHERE mem_key = ? AND category = ? LIMIT 1",
            arrayOf(cleanKey, category)
        ).use { c ->
            if (c.moveToFirst()) existingId = c.getLong(0)
        }

        val cv = ContentValues().apply {
            put("mem_key", cleanKey)
            put("content", cleanContent)
            put("category", category)
            put("embedding", blob)
            put("importance", importance)
            put("updated_at", nowMs)
        }

        return if (existingId > 0L) {
            db.update("memories", cv, "id = ?", arrayOf(existingId.toString()))
            syncFtsRow(db, existingId, cleanKey, cleanContent, category)
            existingId
        } else {
            cv.put("created_at", nowMs)
            cv.put("last_recalled_at", 0L)
            val newId = db.insert("memories", null, cv)
            if (newId > 0L) syncFtsRow(db, newId, cleanKey, cleanContent, category)
            newId
        }
    }

    private fun syncFtsRow(db: SQLiteDatabase, rowId: Long, key: String, content: String, category: String) {
        if (!fts5Available) return
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO memories_fts(rowid, mem_key, content, category) VALUES(?, ?, ?, ?)",
                arrayOf<Any>(rowId, key, content, category)
            )
        } catch (_: Throwable) {
            fts5Available = false
        }
    }

    @Synchronized
    fun recallRelevant(
        query: String,
        limit: Int = 8,
        minScore: Float = 0.16f,
        nowMs: Long = System.currentTimeMillis()
    ): List<MemoryMatch> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return emptyList()

        val db = readableDatabase
        val qVec = LocalTextEmbedder.embed(cleanQuery)
        val ftsHitIds = queryFtsIds(db, cleanQuery)
        val queryTokens = cleanQuery.lowercase()
            .split(Regex("[\\s,।.!?;:\"'()\\[\\]]+"))
            .filter { it.length >= 2 }

        val matches = ArrayList<MemoryMatch>()
        db.rawQuery(
            "SELECT id, mem_key, content, category, embedding, importance, updated_at FROM memories ORDER BY updated_at DESC LIMIT 400",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val key = c.getString(1)
                val content = c.getString(2)
                val cat = c.getString(3)
                val vec = LocalTextEmbedder.fromBytes(c.getBlob(4))
                val importance = c.getFloat(5).coerceIn(0.5f, 2.0f)
                val updatedAt = c.getLong(6)

                val cos = LocalTextEmbedder.cosineSimilarity(qVec, vec).coerceAtLeast(0f)
                val combinedLower = "$key $content".lowercase()
                val tokenOverlap = if (queryTokens.isEmpty()) 0f else {
                    queryTokens.count { combinedLower.contains(it) }.toFloat() / queryTokens.size.toFloat()
                }
                val ftsBoost = if (ftsHitIds.contains(id)) 0.20f else 0f
                val ageDays = ((nowMs - updatedAt).coerceAtLeast(0L) / 86_400_000.0).toFloat()
                val recency = exp(-ageDays / 60.0).toFloat() // ~৬০ দিনে অর্ধেক ক্ষয়, মাসব্যাপী স্মৃতি জীবিত থাকে

                val hybrid = (0.60f * cos + 0.25f * max(tokenOverlap, ftsBoost) + 0.15f * recency) *
                    (0.85f + 0.15f * importance)

                if (hybrid >= minScore || tokenOverlap >= 0.34f || ftsHitIds.contains(id)) {
                    matches += MemoryMatch(
                        id = id,
                        key = key,
                        content = content,
                        category = cat,
                        score = hybrid,
                        updatedAt = updatedAt
                    )
                }
            }
        }

        val top = matches.sortedByDescending { it.score }.take(limit)
        if (top.isNotEmpty()) {
            runCatching {
                val wdb = writableDatabase
                top.forEach { m ->
                    wdb.execSQL("UPDATE memories SET last_recalled_at = ? WHERE id = ?", arrayOf<Any>(nowMs, m.id))
                }
            }
        }
        return top
    }

    private fun queryFtsIds(db: SQLiteDatabase, query: String): Set<Long> {
        if (!fts5Available) return emptySet()
        val terms = query.trim()
            .split(Regex("[\\s,।.!?;:\"'()\\[\\]]+"))
            .filter { it.length >= 2 }
            .take(6)
        if (terms.isEmpty()) return emptySet()
        val ftsExpr = terms.joinToString(" OR ") { "\"${it.replace("\"", "")}\"" }
        val ids = HashSet<Long>()
        try {
            db.rawQuery(
                "SELECT rowid FROM memories_fts WHERE memories_fts MATCH ? LIMIT 40",
                arrayOf(ftsExpr)
            ).use { c ->
                while (c.moveToNext()) ids.add(c.getLong(0))
            }
        } catch (_: Throwable) {}
        return ids
    }

    @Synchronized
    fun count(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM memories", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.delete("memories", null, null)
        if (fts5Available) {
            runCatching { db.execSQL("DELETE FROM memories_fts") }
        }
    }

    companion object {
        private const val DB_NAME = "anas_semantic_memory.db"
        private const val DB_VERSION = 1
    }
}
