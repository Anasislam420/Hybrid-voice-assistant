package com.anas.ai.gaming.ludo

import android.util.Log
import com.anas.ai.core.Personality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * লুডো লাইভ আড্ডার একক "ডিরেক্টর" (প্রতি চরিত্রের জন্য আলাদা লাইভ সেশন নয়)।
 *
 * - মডেল: `gemini-3.5-flash-lite` (Interactions API structured JSON output)
 * - ইনপুট: ঘটনা, বোর্ডের সংক্ষেপ, চরিত্রগুলোর স্বভাব ও সাম্প্রতিক গেম-আড্ডা (কোনো ব্যক্তিগত চ্যাট বা মেমোরি নয়!)
 * - আউটপুট: সর্বোচ্চ ৩টি ছোট বাংলা সংলাপ (গালি/অপমান নিষিদ্ধ), প্রত্যেক স্পিকারের নিজস্ব কণ্ঠসহ
 * - খেলার গতি কখনো আটকায় না; পুরনো/দেরি হওয়া রেসপন্স epoch দিয়ে বাদ দেওয়া হয়।
 */
class LudoDirector(
    private val http: OkHttpClient,
    private val apiKeyProvider: () -> String?
) {
    sealed interface DirectorOutcome {
        data class Success(val lines: List<LudoBanterLine>, val epoch: Long, val directorMs: Long) : DirectorOutcome
        data object Skipped : DirectorOutcome
        data class OfflineOrError(val reason: String) : DirectorOutcome
    }

    private val requestEpoch = AtomicLong(0L)

    fun currentEpoch(): Long = requestEpoch.get()

    fun invalidatePending(): Long = requestEpoch.incrementAndGet()

    suspend fun requestReactions(
        event: LudoEvent,
        state: LudoGameState,
        banterLevel: BanterLevel,
        recentLines: List<LudoChatBubble>
    ): DirectorOutcome = withContext(Dispatchers.IO) {
        if (banterLevel == BanterLevel.OFF) return@withContext DirectorOutcome.Skipped
        if (!event.isMajor) return@withContext DirectorOutcome.Skipped

        val aiSeats = state.seats.filter { it.isActive && it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty()) return@withContext DirectorOutcome.Skipped

        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            return@withContext DirectorOutcome.OfflineOrError("Gemini API কী সেট করা নেই")
        }

        val myEpoch = requestEpoch.incrementAndGet()
        val directorStartNs = System.nanoTime()
        val prompt = buildDirectorPrompt(event, state, aiSeats, banterLevel, recentLines)
        val bodyJson = JSONObject()
            .put("model", DIRECTOR_MODEL)
            .put("input", prompt)
            .put(
                "response_format",
                JSONObject()
                    .put("type", "text")
                    .put("mime_type", "application/json")
                    .put("schema", buildResponseSchema())
            )
            .put(
                "generation_config",
                JSONObject()
                    .put("temperature", if (banterLevel == BanterLevel.SPICY) 0.95 else 0.75)
                    .put("max_output_tokens", 360)
            )

        val req = Request.Builder()
            .url(INTERACTIONS_URL)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
            .build()

        val rawResponse = try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.d(TAG, "Director HTTP ${resp.code}")
                    return@withContext DirectorOutcome.OfflineOrError("নেটওয়ার্ক বা API ত্রুটি (${resp.code})")
                }
                resp.body?.string().orEmpty()
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Director network error: ${t.javaClass.simpleName}")
            return@withContext DirectorOutcome.OfflineOrError("ইন্টারনেট সংযোগ নেই")
        }

        // পুরনো/দেরি হওয়া রেসপন্স বাতিল করো
        if (requestEpoch.get() != myEpoch) {
            Log.d(TAG, "Director stale response dropped (epoch=$myEpoch)")
            return@withContext DirectorOutcome.Skipped
        }

        val jsonText = extractOutputText(rawResponse) ?: return@withContext DirectorOutcome.OfflineOrError("অকার্যকর উত্তর")
        val lines = parseBanterLines(jsonText, aiSeats)
        val directorMs = (System.nanoTime() - directorStartNs) / 1_000_000L
        Log.d("LudoLatency", "[Director] event=${event::class.simpleName} ms=$directorMs lines=${lines.size}")
        if (lines.isEmpty()) return@withContext DirectorOutcome.Skipped
        DirectorOutcome.Success(lines, myEpoch, directorMs)
    }

    private fun buildDirectorPrompt(
        event: LudoEvent,
        state: LudoGameState,
        aiSeats: List<LudoSeat>,
        banterLevel: BanterLevel,
        recentLines: List<LudoChatBubble>
    ): String {
        val boardSummary = state.activeSeats.joinToString("\n") { s ->
            "- ${s.displayName} (${s.color.labelBn}, ${if (s.type == SeatType.HUMAN) "মানুষ" else "AI/${s.playStyle.labelBn}"}): " +
                "ঘরে=${s.finishedCount}/4, ইয়ার্ডে=${s.yardCount}/4, কাটা=${s.capturesMade}, কাটা_খেয়েছে=${s.timesCaptured}"
        }
        val roster = aiSeats.joinToString("\n") { s ->
            val pKey = s.personalityKey.orEmpty()
            val roleHint = personaToneGuide(pKey)
            "- key=\"$pKey\", name=\"${s.displayName}\", style=\"${s.playStyle.labelBn}\": $roleHint"
        }
        val recent = if (recentLines.isEmpty()) {
            "এখনো কোনো কথা হয়নি।"
        } else {
            recentLines.takeLast(6).joinToString("\n") { "${it.speakerName}: ${it.text}" }
        }
        val spiceRule = when (banterLevel) {
            BanterLevel.LIGHT -> "খোঁচা হালকা, বন্ধুত্বপূর্ণ ও হাসিখুশি রাখো।"
            BanterLevel.SPICY -> "খোঁচা একটু ঝাল ও মজার রেষারেষিপূর্ণ রাখো, তবে কখনোই গালি, অপমান, বিদ্বেষ বা ব্যক্তিগত আক্রমণ নয়!"
            BanterLevel.OFF -> ""
        }

        return """
তুমি একটি লুডো গেমের লাইভ আড্ডা ডিরেক্টর। শুধু এই গেমের ঘটনা নিয়ে কথা বলবে; কোনো ব্যক্তিগত চ্যাট বা পুরনো মেমোরি ব্যবহার বা উল্লেখ করবে না।

নিয়ম:
- শুধুমাত্র নিচের AI চরিত্রগুলো কথা বলতে পারবে (তালিকার বাইরের speakerKey দেবে না)।
- সর্বোচ্চ ৩টি ছোট ও প্রাণবন্ত চলিত বাংলা লাইন (প্রতিটি ১ বাক্য, সর্বোচ্চ ১৫–২০ শব্দ)।
- AI চরিত্ররা একে অন্যকে ও মানুষের খেলোয়াড়কে খোঁচাবে ও জবাব দেবে, তবে গালি/অপমান সম্পূর্ণ নিষিদ্ধ।
- $spiceRule
- "style" ফিল্ডে ইংরেজিতে ছোট TTS acting tone দেবে (যেমন: "playful teasing", "dramatic royal deep", "calm witty", "cheerful energetic", "pouty affectionate").

AI চরিত্রের তালিকা:
$roster

বর্তমান বোর্ডের সংক্ষেপ (টার্ন #${state.turnNumber}):
$boardSummary

সাম্প্রতিক গেম-আড্ডা:
$recent

ঘটনা:
${event.summaryBn}
        """.trimIndent()
    }

    private fun personaToneGuide(personalityKey: String): String = when (personalityKey) {
        Personality.GIRLFRIEND.key -> "মারি — অভিমানী-দুষ্টু, মিষ্টি খুনসুটি ও প্রাণবন্ত চলিত বাংলা।"
        Personality.BERU.key -> "বিরু — নাটকীয়, গম্ভীর ও আত্মবিশ্বাসী শ্যাডো মার্শাল ভঙ্গি (যুদ্ধের মতো মজার খোঁচা)।"
        Personality.ROOT_PRO.key -> "জার্ভিস — শান্ত, বুদ্ধিদীপ্ত ও সূক্ষ্ম ব্রিটিশ রসিকতা (dry wit)।"
        Personality.COMIC.key -> "লিয়া — চঞ্চল, হাসিখুশি ও কৌতুকপূর্ণ খোঁচা।"
        Personality.ASSISTANT.key -> "আলিয়া — ভদ্র, স্মার্ট ও বন্ধুত্বপূর্ণ কৌশলগত মজা।"
        else -> "নিজস্ব স্বাভাবিক, বন্ধুত্বপূর্ণ ও মজার বাংলা ভঙ্গিতে কথা বলবে।"
    }

    private fun buildResponseSchema(): JSONObject {
        val lineSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("speakerKey", JSONObject().put("type", "string"))
                    .put("target", JSONObject().put("type", "string"))
                    .put("text", JSONObject().put("type", "string"))
                    .put("style", JSONObject().put("type", "string"))
            )
            .put("required", JSONArray().put("speakerKey").put("text").put("style"))

        return JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject().put(
                    "lines",
                    JSONObject()
                        .put("type", "array")
                        .put("items", lineSchema)
                )
            )
            .put("required", JSONArray().put("lines"))
    }

    private fun extractOutputText(raw: String): String? = runCatching {
        val root = JSONObject(raw)
        // Interactions API: steps[].content[].text অথবা সরাসরি outputs[].text
        root.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
        val steps = root.optJSONArray("steps")
        if (steps != null) {
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                val content = step.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val part = content.optJSONObject(j) ?: continue
                    if (part.optString("type") == "text") {
                        part.optString("text").takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            }
        }
        val outputs = root.optJSONArray("outputs")
        if (outputs != null) {
            for (i in outputs.length() - 1 downTo 0) {
                val o = outputs.optJSONObject(i) ?: continue
                o.optString("text").takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        null
    }.getOrNull()

    private fun parseBanterLines(jsonText: String, aiSeats: List<LudoSeat>): List<LudoBanterLine> {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("lines") ?: return emptyList()
        val byKey = aiSeats.associateBy { it.personalityKey }
        val out = mutableListOf<LudoBanterLine>()
        val maxLines = minOf(arr.length(), MAX_LINES_PER_EVENT)

        for (i in 0 until maxLines) {
            val lo = arr.optJSONObject(i) ?: continue
            val key = lo.optString("speakerKey").trim()
            val seat = byKey[key] ?: continue
            val rawText = lo.optString("text").trim()
            if (rawText.isEmpty() || containsBlockedLanguage(rawText)) continue
            val cleanText = rawText.take(140)
            val voice = seat.voiceName ?: Personality.fromKey(key).voice
            out.add(
                LudoBanterLine(
                    speakerKey = key,
                    speakerName = seat.displayName,
                    voiceName = voice,
                    target = lo.optString("target", ""),
                    text = cleanText,
                    style = lo.optString("style", "friendly playful").take(60)
                )
            )
        }
        return out
    }

    private fun containsBlockedLanguage(text: String): Boolean {
        val lower = text.lowercase()
        return BLOCKED_TERMS.any { lower.contains(it) }
    }

    companion object {
        private const val TAG = "LudoDirector"
        const val DIRECTOR_MODEL = "gemini-3.5-flash-lite"
        private const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private const val MAX_LINES_PER_EVENT = 3
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val BLOCKED_TERMS = listOf(
            "হারামি", "কুত্তা", "মাগি", "চোদ", "বাল", "শুয়োর", "fuck", "bitch", "bastard", "asshole"
        )
    }
}
