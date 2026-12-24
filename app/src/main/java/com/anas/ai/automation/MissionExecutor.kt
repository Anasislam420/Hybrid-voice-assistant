package com.anas.ai.automation

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Maya-র মতো Autonomous Observe -> Act -> Verify স্টেপ-বাই-স্টেপ ফোন মিশন এক্সিকিউটর।
 * Gemini `gemini-2.5-flash` REST Function Calling দিয়ে প্রতিটি ধাপ চালিয়ে স্ক্রিন যাচাই না করে
 * কখনো "কাজ হয়েছে" ঘোষণা করে না।
 */
class MissionExecutor(
    private val http: OkHttpClient,
    private val apiKeyProvider: () -> String?,
    private val executePrimitive: suspend (name: String, args: JSONObject) -> JSONObject,
    private val onProgress: (String) -> Unit = {}
) {

    data class MissionResult(
        val success: Boolean,
        val summary: String,
        val reason: String? = null,
        val needsUser: Boolean = false,
        val stepsTaken: Int = 0,
        val trace: List<String> = emptyList()
    ) {
        fun toToolJson(): JSONObject = JSONObject()
            .put("ok", success)
            .put("success", success)
            .put("summary", summary)
            .put("needs_user", needsUser)
            .put("steps_taken", stepsTaken)
            .put("trace", JSONArray(trace))
            .apply {
                if (!reason.isNullOrBlank()) {
                    put("reason", reason)
                    if (!success) put("error", reason)
                }
            }
    }

    suspend fun runMission(
        goal: String,
        targetApp: String? = null,
        maxSteps: Int = DEFAULT_MAX_STEPS
    ): MissionResult {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) {
            return MissionResult(false, "মিশন লক্ষ্য খালি ছিল", reason = "goal দেওয়া হয়নি", stepsTaken = 0)
        }
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            return MissionResult(false, "Gemini API কী সেট করা নেই", reason = "API key missing", stepsTaken = 0)
        }

        val cappedSteps = maxSteps.coerceIn(1, MAX_ALLOWED_STEPS)
        val contents = JSONArray()
        val initialText = buildString {
            append("Mission Goal: ").append(cleanGoal)
            if (!targetApp.isNullOrBlank()) {
                append("\nTarget App: ").append(targetApp.trim())
            }
            append("\nStart by observing the current screen or opening the target app, then strictly follow Observe -> Act -> Verify until 100% verified.")
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", initialText)))
        )

        val trace = mutableListOf<String>()
        var mutatingActionPendingVerify = false
        var verifiedRejectionUsed = false

        for (step in 1..cappedSteps) {
            onProgress("মিশন ধাপ $step/$cappedSteps…")
            val responseJson = callGeminiRest(apiKey, contents)
                ?: return MissionResult(
                    success = false,
                    summary = "নেটওয়ার্ক বা Gemini API-তে সংযোগ ব্যর্থ হয়েছে",
                    reason = "Gemini REST request failed at step $step",
                    stepsTaken = step - 1,
                    trace = trace
                )

            val candidate = responseJson.optJSONArray("candidates")?.optJSONObject(0)
            val content = candidate?.optJSONObject("content")
            val parts = content?.optJSONArray("parts")
            if (content == null || parts == null || parts.length() == 0) {
                return MissionResult(
                    success = false,
                    summary = "মডেল থেকে বৈধ উত্তর পাওয়া যায়নি",
                    reason = "Empty candidate parts at step $step",
                    stepsTaken = step - 1,
                    trace = trace
                )
            }
            contents.put(content)

            var callName: String? = null
            var callArgs = JSONObject()
            for (i in 0 until parts.length()) {
                val fc = parts.getJSONObject(i).optJSONObject("functionCall")
                if (fc != null) {
                    callName = fc.optString("name")
                    callArgs = fc.optJSONObject("args") ?: JSONObject()
                    break
                }
            }

            if (callName.isNullOrBlank()) {
                val modelText = (0 until parts.length())
                    .mapNotNull { parts.getJSONObject(it).optString("text").takeIf { t -> t.isNotBlank() } }
                    .joinToString(" ")
                trace += "step$step:no_tool(${modelText.take(60)})"
                contents.put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put(
                                    "text",
                                    "নিয়ম অনুযায়ী প্রতিটি ধাপে অবশ্যই একটি টুল কল করো (কাজ যাচাই করতে get_screen বা শেষ করতে done)।"
                                )
                            )
                        )
                )
                continue
            }

            if (callName == "done") {
                val success = callArgs.optBoolean("success", false)
                val needsUser = callArgs.optBoolean("needs_user", false)
                val summary = callArgs.optString("summary").ifBlank { "মিশন সম্পন্ন হয়েছে" }
                val reason = callArgs.optString("reason").takeIf { it.isNotBlank() }

                // কোড-লেভেল ভেরিফিকেশন গার্ড: শেষ অ্যাকশনের পর get_screen না দেখলে একবার প্রত্যাখ্যান করে যাচাই করায়
                if (success && mutatingActionPendingVerify && !verifiedRejectionUsed) {
                    verifiedRejectionUsed = true
                    trace += "step$step:done_blocked_unverified"
                    contents.put(
                        buildFunctionResponseTurn(
                            "done",
                            JSONObject()
                                .put("ok", false)
                                .put("error", "VERIFICATION_REQUIRED: শেষ অ্যাকশনের পর অবশ্যই get_screen() কল করে ফলাফল স্ক্রিনে যাচাই করো, তারপর done(success=true) দাও।")
                        )
                    )
                    continue
                }

                trace += "step$step:done(success=$success,needsUser=$needsUser)"
                return MissionResult(
                    success = success,
                    summary = summary,
                    reason = reason,
                    needsUser = needsUser,
                    stepsTaken = step,
                    trace = trace
                )
            }

            val resultObj = executeMissionTool(callName, callArgs)
            trace += "step$step:$callName(ok=${resultObj.optBoolean("ok")})"

            if (callName == "get_screen" || callName == "wait_for_screen_text" || callName == "look_at_screen") {
                mutatingActionPendingVerify = false
            } else if (callName in MUTATING_TOOLS) {
                mutatingActionPendingVerify = true
            }

            val screenshotB64 = resultObj.optString("_vision_jpeg_b64", "").takeIf { it.isNotBlank() }
            if (screenshotB64 != null) {
                resultObj.remove("_vision_jpeg_b64")
            }

            val respTurn = buildFunctionResponseTurn(callName, resultObj)
            if (screenshotB64 != null) {
                respTurn.getJSONArray("parts").put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", screenshotB64)
                    )
                )
            }
            contents.put(respTurn)
        }

        return MissionResult(
            success = false,
            summary = "সর্বোচ্চ $cappedSteps ধাপের মধ্যে কাজটি সম্পূর্ণ নিশ্চিত করা যায়নি",
            reason = "Step limit reached ($cappedSteps)",
            stepsTaken = cappedSteps,
            trace = trace
        )
    }

    private suspend fun executeMissionTool(name: String, args: JSONObject): JSONObject {
        if (name == "look_at_screen") {
            val svc = JarvisAccessibilityService.instance
                ?: return JSONObject().put("ok", false).put("error", "Accessibility Service চালু নেই")
            val captured = svc.captureScreenJpeg(maxDim = 1024, quality = 70)
                ?: return JSONObject().put("ok", false).put("error", "স্ক্রিনশট নেওয়া যায়নি (API < 30 বা সুরক্ষিত স্ক্রিন)")
            val (_, jpeg) = captured
            val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            return JSONObject()
                .put("ok", true)
                .put("question", args.optString("question", "স্ক্রিনে কী দেখা যাচ্ছে?"))
                .put("_vision_jpeg_b64", b64)
        }
        return executePrimitive(name, args)
    }

    private suspend fun callGeminiRest(apiKey: String, contents: JSONArray): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject()
                    .put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", MISSION_SYSTEM_PROMPT)))
                    )
                    .put("contents", contents)
                    .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", missionToolDeclarations())))
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", 0.2)
                            .put("maxOutputTokens", 1024)
                    )

                val url = "https://generativelanguage.googleapis.com/v1beta/models/$MISSION_MODEL:generateContent"
                val req = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                http.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "Gemini REST HTTP ${resp.code}: ${bodyStr.take(240)}")
                        return@withContext null
                    }
                    JSONObject(bodyStr)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Gemini REST error: ${t.message}")
                null
            }
        }

    private fun buildFunctionResponseTurn(name: String, responseObj: JSONObject): JSONObject =
        JSONObject()
            .put("role", "user")
            .put(
                "parts",
                JSONArray().put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject()
                            .put("name", name)
                            .put("response", responseObj)
                    )
                )
            )

    companion object {
        private const val TAG = "MissionExecutor"
        const val MISSION_MODEL = "gemini-2.5-flash"
        const val DEFAULT_MAX_STEPS = 22
        const val MAX_ALLOWED_STEPS = 25

        private val MUTATING_TOOLS = setOf(
            "tap_index", "tap_text", "long_press_text", "tap_xy", "type_text", "scroll", "swipe", "open_app", "open_url"
        )

        private fun p(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)
        private fun fn(name: String, desc: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()): JSONObject {
            val o = JSONObject().put("name", name).put("description", desc)
            if (props.isNotEmpty()) {
                val pr = JSONObject()
                props.forEach { (k, v) -> pr.put(k, v) }
                val schema = JSONObject().put("type", "OBJECT").put("properties", pr)
                if (required.isNotEmpty()) schema.put("required", JSONArray(required))
                o.put("parameters", schema)
            }
            return o
        }

        fun missionToolDeclarations(): JSONArray = JSONArray()
            .put(fn("get_screen", "বর্তমান স্ক্রিনের সব এলিমেন্ট #N ইনডেক্স, [editable/clickable/scrollable], text, desc, id সহ পড়ে।"))
            .put(fn("look_at_screen", "আইকন-ভিত্তিক বা অস্পষ্ট বাটন বুঝতে স্ক্রিনের ছবি সরাসরি দেখে।", mapOf("question" to p("STRING", "স্ক্রিনে কী দেখতে চাও")), listOf("question")))
            .put(fn("open_app", "অ্যাপ খোলে।", mapOf("name" to p("STRING", "অ্যাপের নাম")), listOf("name")))
            .put(fn("open_url", "URL খোলে।", mapOf("url" to p("STRING", "http/https লিংক")), listOf("url")))
            .put(fn("tap_index", "#N ইনডেক্স দিয়ে নির্দিষ্ট এলিমেন্টে ট্যাপ করে।", mapOf("index" to p("INTEGER", "1-based index"), "long_press" to p("BOOLEAN", "লং-প্রেস কি না")), listOf("index")))
            .put(fn("tap_text", "লেবেল বা #N দিয়ে ট্যাপ করে।", mapOf("text" to p("STRING", "লেখা বা #N")), listOf("text")))
            .put(fn("type_text", "ফোকাসড ইনপুট ফিল্ডে লেখে।", mapOf("text" to p("STRING", "যা লিখতে হবে"), "submit" to p("BOOLEAN", "লেখার পর Enter চাপবে কি না")), listOf("text")))
            .put(fn("scroll", "স্ক্রিন স্ক্রল করে।", mapOf("direction" to p("STRING", "down অথবা up")), listOf("direction")))
            .put(fn("swipe", "সোয়াইপ করে।", mapOf("direction" to p("STRING", "up, down, left, right")), listOf("direction")))
            .put(fn("wait_for_screen_text", "নির্দিষ্ট লেখা স্ক্রিনে আসা পর্যন্ত অপেক্ষা করে।", mapOf("text" to p("STRING", "অপেক্ষিত লেখা"), "timeout_seconds" to p("NUMBER", "সর্বোচ্চ ১৫ সেকেন্ড")), listOf("text")))
            .put(fn("wait", "১-৫ সেকেন্ড অপেক্ষা করে।", mapOf("seconds" to p("NUMBER", "সেকেন্ড")), listOf("seconds")))
            .put(fn("press_system", "back, home, recents বোতাম চাপে।", mapOf("button" to p("STRING", "back/home/recents")), listOf("button")))
            .put(fn(
                "done",
                "মিশন শেষ হলে (১০০% যাচাইয়ের পর বা আটকে গেলে) চূড়ান্ত ফলাফল জানায়।",
                mapOf(
                    "success" to p("BOOLEAN", "কাজটি ১০০% যাচাইকৃতভাবে সফল কি না"),
                    "summary" to p("STRING", "ব্যবহারকারীকে বলার মতো বাংলা সারাংশ"),
                    "reason" to p("STRING", "ব্যর্থ হলে ঠিক কোন ধাপে কেন আটকেছে"),
                    "needs_user" to p("BOOLEAN", "পেমেন্ট/ডিলিট/ফাইনাল সাবমিটে ইউজারের অনুমোদন বা পদক্ষেপ দরকার কি না")
                ),
                listOf("success", "summary")
            ))

        val MISSION_SYSTEM_PROMPT = """
তুমি ANAS AI-এর স্বয়ংক্রিয় Phone Mission Executor (Observe -> Act -> Verify এজেন্ট)।
তোমার কঠোর নিয়মাবলি:
১. প্রতি ধাপে কেবল একটি (১টি) টুল কল করবে। প্রতিটি অ্যাকশনের (ট্যাপ, টাইপ, ওপেন, স্ক্রল) পর অবশ্যই `get_screen()` (অথবা আইকন বোঝা না গেলে `look_at_screen`) কল করে আসল ফলাফল যাচাই করবে।
২. কন্টাক্ট বা আইটেম খোঁজা: তালিকা বা সার্চে না পেলে হাল ছাড়বে না—`scroll("down")` করে সর্বোচ্চ ৩-৪ বার স্ক্রল করে আবার `get_screen()` দিয়ে খুঁজবে।
৩. লেখা যাচাই (`type_text`): মেসেজ বা সার্চ টেক্সট লেখার পর `get_screen()` দিয়ে নিশ্চিত করবে ইনপুট ফিল্ডে লেখা উঠেছে। না উঠলে আগে `[editable]` নোডের `#N` ইনডেক্সে `tap_index` করে ফোকাস দেবে, তারপর আবার `type_text` করবে।
৪. Send বাটন যাচাই ও চূড়ান্ত নিশ্চিতকরণ: Send বাটনের `#N` ইনডেক্স (বা "Send"/"পাঠান") ট্যাপ করার পর অবশ্যই আবার `get_screen()` কল করে যাচাই করবে যে ইনপুট বক্স খালি হয়েছে এবং পাঠানো মেসেজ স্ক্রিনে দেখা যাচ্ছে।
৫. সৎ রিপোর্টিং: কাজ ১০০% যাচাইকৃতভাবে শেষ না হওয়া পর্যন্ত কখনোই `done(success=true)` কল করবে না। কোনো ধাপে আটকে গেলে `done(success=false, reason="...")` কল করে ঠিক কোথায় আটকেছে তা সৎভাবে জানাবে।
৬. নিরাপত্তা গার্ড: পেমেন্ট, টাকা পাঠানো, অ্যাকাউন্ট/ডেটা ডিলিট বা চূড়ান্ত সাবমিটের মতো ঝুঁকিপূর্ণ বাটনে নিজে ক্লিক না করে `done(success=false, needs_user=true, reason="...")` দিয়ে ব্যবহারকারীর অনুমতি চাইবে।
        """.trimIndent()
    }
}
