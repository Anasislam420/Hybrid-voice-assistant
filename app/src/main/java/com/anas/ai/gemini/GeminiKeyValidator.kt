package com.anas.ai.gemini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class LiveModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val isFromServer: Boolean = false
)

sealed interface KeyValidation {
    data object Valid : KeyValidation
    data object ValidModelMissing : KeyValidation
    data class ValidModelNotLive(val modelId: String) : KeyValidation
    data class Invalid(val message: String) : KeyValidation
    data class NetworkError(val message: String) : KeyValidation
}

/** Models list endpoint দিয়ে কী, মডেলের উপস্থিতি এবং শুধুমাত্র লাইভ ভয়েস (`bidiGenerateContent`) মডেল যাচাই। কী header-এ যায়, URL বা লগে নয়। */
object GeminiKeyValidator {

    /** অফিশিয়াল Google Gemini Live ভয়েস মডেলগুলোর ডিফল্ট তালিকা (অফলাইন/লোডিং অবস্থায় দেখানোর জন্য)। */
    val DEFAULT_LIVE_MODELS: List<LiveModelInfo> = listOf(
        LiveModelInfo("gemini-3.8-live", "Gemini 3.8 Live", "সর্বশেষ ও প্রস্তাবিত রিয়েল-টাইম ভয়েস মডেল"),
        LiveModelInfo("gemini-3.8-live-extended-thinking", "Gemini 3.8 Live Extended Thinking", "গভীর যুক্তিসহ রিয়েল-টাইম ভয়েস"),
        LiveModelInfo("gemini-3.1-flash-live-preview", "Gemini 3.1 Flash Live Preview", "দ্রুত লো-লেটেন্সি লাইভ ভয়েস"),
        LiveModelInfo("gemini-2.5-flash-native-audio-preview-12-2025", "Gemini 2.5 Flash Native Audio Preview", "পূর্ববর্তী নেটিভ অডিও লাইভ মডেল"),
        LiveModelInfo("gemini-3.5-live-translate-preview", "Gemini 3.5 Live Translate Preview", "লাইভ অনুবাদ ভয়েস মডেল"),
        LiveModelInfo("gemini-3.5-transcribe-live", "Gemini 3.5 Transcribe Live", "লাইভ ট্রান্সক্রিপশন মডেল")
    )

    suspend fun validate(http: OkHttpClient, apiKey: String, model: String): KeyValidation =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
                .header("x-goog-api-key", apiKey.trim())
                .build()
            try {
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    when {
                        resp.isSuccessful -> {
                            val names = JSONObject(body).optJSONArray("models")
                            val cleanModel = model.trim().removePrefix("models/")
                            val wanted = "models/$cleanModel"
                            var matchedObj: JSONObject? = null
                            if (names != null) {
                                for (i in 0 until names.length()) {
                                    val obj = names.optJSONObject(i) ?: continue
                                    if (obj.optString("name") == wanted) {
                                        matchedObj = obj
                                        break
                                    }
                                }
                            }
                            when {
                                matchedObj == null -> KeyValidation.ValidModelMissing
                                supportsBidiLive(matchedObj) -> KeyValidation.Valid
                                else -> KeyValidation.ValidModelNotLive(cleanModel)
                            }
                        }
                        resp.code in 400..403 -> KeyValidation.Invalid("HTTP ${resp.code}")
                        else -> KeyValidation.NetworkError("HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                KeyValidation.NetworkError(e.javaClass.simpleName)
            }
        }

    /** Google API থেকে শুধুমাত্র `bidiGenerateContent` সমর্থিত সব লাইভ ভয়েস মডেল নিয়ে আসে। */
    suspend fun fetchLiveModels(http: OkHttpClient, apiKey: String): Result<List<LiveModelInfo>> =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) return@withContext Result.failure(IllegalArgumentException("API key empty"))
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
                .header("x-goog-api-key", cleanKey)
                .build()
            try {
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                    }
                    val liveModels = parseLiveModelsFromResponse(body)
                    Result.success(liveModels)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    internal fun parseLiveModelsFromResponse(bodyJson: String): List<LiveModelInfo> {
        val arr = JSONObject(bodyJson).optJSONArray("models") ?: return emptyList()
        val result = mutableListOf<LiveModelInfo>()
        val seenIds = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (!supportsBidiLive(obj)) continue
            val rawName = obj.optString("name").trim()
            val id = rawName.removePrefix("models/").trim()
            if (id.isEmpty() || !seenIds.add(id)) continue
            val display = obj.optString("displayName").trim().ifBlank { id }
            val desc = obj.optString("description").trim()
            result += LiveModelInfo(
                id = id,
                displayName = display,
                description = desc,
                isFromServer = true
            )
        }
        return result.sortedWith(
            compareByDescending<LiveModelInfo> { versionRank(it.id) }
                .thenBy { it.id }
        )
    }

    internal fun supportsBidiLive(modelObj: JSONObject): Boolean {
        val methods = modelObj.optJSONArray("supportedGenerationMethods") ?: return false
        for (i in 0 until methods.length()) {
            if (methods.optString(i).equals("bidiGenerateContent", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun versionRank(id: String): Int {
        val lower = id.lowercase()
        return when {
            lower.startsWith("gemini-3.8-live") && !lower.contains("extended") -> 380
            lower.startsWith("gemini-3.8-live") -> 379
            lower.contains("3.5-live") -> 350
            lower.contains("3.5-transcribe-live") -> 345
            lower.contains("3.1-flash-live") -> 310
            lower.contains("2.5-flash-native-audio") -> 250
            else -> Regex("(\\d+)\\.(\\d+)").find(lower)?.let { mr ->
                val maj = mr.groupValues[1].toIntOrNull() ?: 0
                val min = mr.groupValues[2].toIntOrNull() ?: 0
                maj * 100 + min * 10
            } ?: 0
        }
    }
}
