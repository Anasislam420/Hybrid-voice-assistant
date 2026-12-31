package com.anas.ai.voice.network

import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.VoiceLatencyTracker
import com.anas.ai.voice.models.GeminiConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * JARVIS-Part-7 (`GeminiLiveWebSocket.kt`) থেকে মাইগ্রেট করা অথরিটেটিভ লো-লেটেন্সি
 * Gemini Live (BidiGenerateContent) WebSocket ইঞ্জিন।
 *
 * মূল বৈশিষ্ট্য:
 * - ইনপুট: `16 kHz mono PCM16` (`20 ms / 640 B`) সরাসরি `realtimeInput.audio` দিয়ে
 * - আউটপুট: `24 kHz mono PCM16`
 * - `sharedClient` connection pool + DNS cache + TLS session reuse
 * - `9`-মিনিট seamless session renewal ও `500 ms` দ্রুত পুনঃসংযোগ
 * - `sendAudioStreamEnd()` no-op (সার্ভার-সাইড নিউরাল VAD টার্ন শেষ ধরে)
 *
 * ANAS AI নিরাপত্তা ও সামঞ্জস্যতা সমন্বয়:
 * - API key `?key=` URL query-এর বদলে `x-goog-api-key` হেডারে পাঠানো হয়।
 * - ANAS AI-এর নিজস্ব `ToolDispatcher` টুলস ও ঐচ্ছিক `googleSearch` যুক্ত করা হয় (বাহ্যিক 21 Jarvis টুল বাদ দেওয়া হয়েছে)।
 * - `input_audio_transcription` ও `output_audio_transcription` সক্রিয় রাখা হয়েছে যাতে চ্যাট UI-তে লাইভ ট্রান্সক্রিপ্ট আসে।
 * - `gemini-3.1-flash-live-preview`-এ `1007` রোধে `realtimeInput` টেক্সট/ইমেজ ব্যবহার ও `clientContent.turns` ইতিহাস স্কিপ করা হয়।
 */
class GeminiLiveWebSocket(
    private val apiKey: String,
    private val model: String,
    private val voiceName: String,
    private val systemPrompt: String,
    private val listener: Listener,
    private val tools: JSONArray = JSONArray(),
    private val enableGoogleSearch: Boolean = true,
    private val temperature: Double = DEFAULT_TEMPERATURE,
    private val httpClient: OkHttpClient = sharedClient,
    private val autoReconnect: Boolean = true,
    initialResumptionHandle: String? = null
) {
    interface Listener {
        fun onConnectionStateChanged(status: String)
        fun onAudioDataReceived(pcmData: ByteArray)
        fun onAssistantTextReceived(textChunk: String)
        fun onUserTextReceived(textChunk: String)
        fun onInterrupted()
        fun onTurnCompleted()
        fun onError(message: String, isFatal: Boolean = false, errorCode: String? = null)
        fun onToolCall(callId: String, name: String, args: JSONObject)
        fun onGoAway() {}
        fun onClosed(code: Int, reason: String, isFatal: Boolean) {}
    }

    companion object {
        private const val TAG = "GeminiLiveWebSocket"
        const val OUTPUT_SAMPLE_RATE_HZ = 24_000
        const val DEFAULT_TEMPERATURE = 0.65
        const val DEFAULT_TOP_P = 0.95
        const val RECONNECT_DELAY_MS = 500L

        // Shared OkHttpClient across all sessions — reuses connection pool, DNS cache, and TLS sessions
        val sharedClient: OkHttpClient = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .pingInterval(60, TimeUnit.SECONDS)
            .build()

        fun temperatureForPersonality(personality: Personality): Double = when (personality) {
            Personality.GIRLFRIEND -> 0.80
            Personality.COMIC -> 0.85
            Personality.BERU -> 0.80
            Personality.ASSISTANT -> 0.75
            Personality.ROOT_PRO -> 0.70
        }

        fun normalizeModelPath(rawModel: String): String {
            val trimmed = rawModel.trim()
            if (trimmed.isBlank()) return GeminiConstants.DEFAULT_MODEL
            return if (trimmed.startsWith("models/")) trimmed else "models/$trimmed"
        }

        /** `googleSearch` ও ANAS AI `functionDeclarations` একসাথে তৈরি করে। */
        fun buildToolsArray(tools: JSONArray, enableGoogleSearch: Boolean): JSONArray {
            val arr = JSONArray()
            if (enableGoogleSearch) {
                arr.put(JSONObject().put("googleSearch", JSONObject()))
            }
            if (tools.length() > 0) {
                arr.put(JSONObject().put("functionDeclarations", tools))
            }
            return arr
        }

        fun buildImageFrameJson(base64Jpeg: String): String =
            "{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"$base64Jpeg\"}}}"

        fun buildImageTurnJson(base64Jpeg: String, prompt: String? = null): String {
            val parts = JSONArray().put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", base64Jpeg)
                )
            )
            if (!prompt.isNullOrBlank()) {
                parts.put(JSONObject().put("text", prompt.trim()))
            }
            return JSONObject().put(
                "clientContent",
                JSONObject()
                    .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                    .put("turnComplete", true)
            ).toString()
        }
    }

    private var activeModel: String = normalizeModelPath(model)

    private val connectionSeq = AtomicLong(0L)
    @Volatile private var webSocket: WebSocket? = null
    private val isConnected = AtomicBoolean(false)
    private val isSetupComplete = AtomicBoolean(false)
    private val isManuallyStopped = AtomicBoolean(false)
    private var coroutineScope: CoroutineScope? = null

    private var sessionRenewalJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile private var minimalSetupAttempted = false
    @Volatile var resumptionHandle: String? = initialResumptionHandle
    @Volatile var lastDiagnosticError: String? = null
        private set

    private var mediaChunksSent = 0
    private val lastVideoFrameSentAt = AtomicLong(0L)
    @Volatile private var connectStartNs = 0L

    fun isSessionReady(): Boolean = isConnected.get() && isSetupComplete.get()

    fun currentModelPath(): String = activeModel

    private fun isGemini31Live(): Boolean = activeModel.lowercase().contains("3.1")

    fun connect(scope: CoroutineScope) {
        coroutineScope = scope
        isManuallyStopped.set(false)
        minimalSetupAttempted = false
        lastDiagnosticError = null
        initiateConnection(minimalCompat = false)
    }

    private fun initiateConnection(minimalCompat: Boolean) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            Log.e(TAG, "Gemini API Key is empty. Aborting connection.")
            lastDiagnosticError = "API_KEY_MISSING"
            listener.onError("Gemini API Key is missing. Please configure it in Settings.", isFatal = true, errorCode = "API_KEY_MISSING")
            listener.onConnectionStateChanged("OFFLINE")
            listener.onClosed(-1, "API key missing", isFatal = true)
            return
        }

        listener.onConnectionStateChanged("CONNECTING...")
        val connId = connectionSeq.incrementAndGet()
        connectStartNs = System.nanoTime()

        try {
            // Security: pass API key in header instead of URL query string
            val request = Request.Builder()
                .url(GeminiConstants.WS_BASE_URL)
                .header("x-goog-api-key", cleanKey)
                .build()

            val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (connId != connectionSeq.get()) return
                    val openMs = (System.nanoTime() - connectStartNs) / 1_000_000L
                    Log.i(TAG, "WebSocket opened in ${openMs}ms (model=$activeModel, voice=$voiceName, minimal=$minimalCompat)")
                    isConnected.set(true)
                    isSetupComplete.set(false)
                    listener.onConnectionStateChanged("CONFIGURING...")
                    sendSetupMessage(webSocket, minimalCompat)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (connId == connectionSeq.get()) handleIncomingMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (connId == connectionSeq.get()) handleIncomingMessage(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (connId != connectionSeq.get()) return
                    Log.d(TAG, "WebSocket closing: $code / $reason")
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (connId != connectionSeq.get()) return
                    val cleanReason = reason.trim().take(240)
                    val wasSetupDone = isSetupComplete.get()
                    Log.w(TAG, "WebSocket closed: code=$code, reason=$cleanReason, setupDone=$wasSetupDone, minimal=$minimalCompat")
                    isConnected.set(false)
                    isSetupComplete.set(false)
                    stopTimers()
                    lastDiagnosticError = "WS $code${if (cleanReason.isNotEmpty()) ": $cleanReason" else ""}"

                    // setupComplete-এর আগে 1007 পেলে একবার মিনিমাল কনফিগে নিরাপদ রিট্রাই
                    if (!wasSetupDone && code == 1007 && !minimalSetupAttempted && !isManuallyStopped.get()) {
                        minimalSetupAttempted = true
                        Log.i(TAG, "Retrying once with minimal compatibility setup for $activeModel")
                        coroutineScope?.launch(Dispatchers.IO) {
                            if (!isManuallyStopped.get()) initiateConnection(minimalCompat = true)
                        }
                        return
                    }

                    val isApiKeyError = cleanReason.contains("API_KEY_INVALID", ignoreCase = true) ||
                        cleanReason.contains("API key not valid", ignoreCase = true) ||
                        cleanReason.contains("API key", ignoreCase = true) ||
                        cleanReason.contains("key invalid", ignoreCase = true)
                    if (isApiKeyError) {
                        listener.onError("Invalid API Key: $cleanReason", isFatal = true, errorCode = "API_KEY_INVALID")
                        listener.onConnectionStateChanged("ERROR • INVALID KEY")
                        listener.onClosed(code, cleanReason, isFatal = true)
                        return
                    }

                    val isQuotaError = cleanReason.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                        cleanReason.contains("quota", ignoreCase = true) ||
                        cleanReason.contains("billing", ignoreCase = true)
                    if (isQuotaError) {
                        listener.onError("API Quota Exceeded: $cleanReason", isFatal = true, errorCode = "QUOTA_EXCEEDED")
                        listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                        listener.onClosed(code, cleanReason, isFatal = true)
                        return
                    }

                    if (code == 1008) {
                        val isModelError = cleanReason.contains("BidiGenerateContent", ignoreCase = true) ||
                            cleanReason.contains("not found", ignoreCase = true) ||
                            cleanReason.contains("not supported", ignoreCase = true)
                        if (isModelError && activeModel != GeminiConstants.MODEL_3_8_LIVE && autoReconnect && !isManuallyStopped.get()) {
                            Log.w(TAG, "Model $activeModel rejected ($cleanReason). Auto-falling back to ${GeminiConstants.MODEL_3_8_LIVE}")
                            activeModel = GeminiConstants.MODEL_3_8_LIVE
                            listener.onConnectionStateChanged("RECONNECTING...")
                            scheduleReconnect()
                            return
                        }
                        listener.onError("Gemini setup was rejected: $cleanReason", isFatal = true, errorCode = "SETUP_REJECTED")
                        listener.onConnectionStateChanged("OFFLINE")
                        listener.onClosed(code, cleanReason, isFatal = true)
                        return
                    }

                    val fatal = code == 1007 || code == 1003 || code in 4000..4999
                    listener.onClosed(code, cleanReason, isFatal = fatal)
                    if (autoReconnect && !fatal && !isManuallyStopped.get()) {
                        listener.onConnectionStateChanged("RECONNECTING...")
                        scheduleReconnect()
                    } else if (isManuallyStopped.get() || fatal) {
                        listener.onConnectionStateChanged("OFFLINE")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (connId != connectionSeq.get()) return
                    val httpCode = response?.code ?: 0
                    val responseBody = try { response?.body?.string()?.take(240) } catch (_: Exception) { null }
                    val errorMsg = t.message?.take(160) ?: "WebSocket connection failure"
                    val diag = if (httpCode > 0) "HTTP $httpCode ($errorMsg)" else "${t.javaClass.simpleName}: $errorMsg"
                    Log.e(TAG, "WebSocket failure: $diag, body=$responseBody", t)
                    isConnected.set(false)
                    isSetupComplete.set(false)
                    stopTimers()
                    lastDiagnosticError = diag

                    val isApiKeyError = httpCode == 400 || httpCode == 401 || httpCode == 403 ||
                        errorMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                        errorMsg.contains("API key not valid", ignoreCase = true) ||
                        (responseBody?.contains("API_KEY_INVALID", ignoreCase = true) == true) ||
                        (responseBody?.contains("API key not valid", ignoreCase = true) == true)

                    val isQuotaError = httpCode == 429 ||
                        errorMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                        errorMsg.contains("quota", ignoreCase = true) ||
                        (responseBody?.contains("RESOURCE_EXHAUSTED", ignoreCase = true) == true)

                    if (isApiKeyError) {
                        listener.onError("Invalid API Key ($httpCode): $errorMsg", isFatal = true, errorCode = "API_KEY_INVALID")
                        listener.onConnectionStateChanged("ERROR • INVALID KEY")
                        listener.onClosed(httpCode.takeIf { it > 0 } ?: -1, diag, isFatal = true)
                        return
                    }

                    if (isQuotaError) {
                        listener.onError("Quota Exceeded ($httpCode): $errorMsg", isFatal = true, errorCode = "QUOTA_EXCEEDED")
                        listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                        listener.onClosed(httpCode.takeIf { it > 0 } ?: 429, diag, isFatal = true)
                        return
                    }

                    listener.onClosed(httpCode.takeIf { it > 0 } ?: -1, diag, isFatal = false)
                    if (autoReconnect && !isManuallyStopped.get()) {
                        listener.onError("Connection lost: $errorMsg. Retrying...", isFatal = false, errorCode = "CONNECTION_ERROR")
                        scheduleReconnect()
                    } else if (isManuallyStopped.get()) {
                        listener.onConnectionStateChanged("OFFLINE")
                    }
                }
            })
            webSocket = ws
        } catch (e: Exception) {
            Log.e(TAG, "Error initiating WebSocket connection: ${e.message}", e)
            lastDiagnosticError = e.message ?: e.javaClass.simpleName
            listener.onError("Connection failed: ${e.message}", isFatal = true, errorCode = "CONNECTION_FAILED")
            listener.onConnectionStateChanged("OFFLINE")
            listener.onClosed(-1, e.message ?: "Connection failed", isFatal = true)
        }
    }

    internal fun buildSetupPayload(minimalCompat: Boolean = false): JSONObject {
        val genConfig = JSONObject().apply {
            put("response_modalities", JSONArray().put("AUDIO"))
            put("speech_config", JSONObject().apply {
                put("voice_config", JSONObject().apply {
                    put("prebuilt_voice_config", JSONObject().apply {
                        put("voice_name", voiceName)
                    })
                })
            })
            if (!minimalCompat) {
                put("temperature", temperature.coerceIn(0.0, 2.0))
                put("top_p", DEFAULT_TOP_P)
                // Gemini 2.5 Flash native audio: disable thinking for instant conversational speech
                if (activeModel.contains("2.5")) {
                    put("thinking_config", JSONObject().put("thinking_budget", 0))
                } else if (isGemini31Live()) {
                    put("thinking_config", JSONObject().put("thinking_level", "minimal"))
                }
            }
        }

        val setupBody = JSONObject().apply {
            put("model", activeModel)
            put("system_instruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            })
            put("generation_config", genConfig)
            // Keep live transcriptions enabled for ANAS AI chat UI & persona voice switching
            put("input_audio_transcription", JSONObject())
            put("output_audio_transcription", JSONObject())
            if (!minimalCompat) {
                resumptionHandle?.takeIf { it.isNotBlank() }?.let { handle ->
                    put("session_resumption", JSONObject().put("handle", handle))
                } ?: put("session_resumption", JSONObject())
            }
            val toolsArr = buildToolsArray(tools, enableGoogleSearch && !minimalCompat)
            if (toolsArr.length() > 0) {
                put("tools", toolsArr)
            }
        }
        return JSONObject().put("setup", setupBody)
    }

    private fun sendSetupMessage(ws: WebSocket, minimalCompat: Boolean) {
        val json = buildSetupPayload(minimalCompat).toString()
        Log.d(TAG, "Sending BidiSetup payload (model=$activeModel, minimal=$minimalCompat, tools=${tools.length()}, search=${enableGoogleSearch && !minimalCompat})")
        val sent = ws.send(json)
        if (!sent) {
            lastDiagnosticError = "setup পেলোড পাঠানো যায়নি"
            listener.onError("Failed to send setup payload", isFatal = true, errorCode = "SETUP_SEND_FAILED")
            listener.onClosed(-3, "setup পেলোড পাঠানো যায়নি", isFatal = true)
        }
    }

    private fun handleIncomingMessage(jsonText: String) {
        try {
            val json = JSONObject(jsonText)

            if (json.has("error")) {
                val errObj = json.optJSONObject("error")
                val errMsg = errObj?.optString("message", "") ?: json.optString("error", "Unknown error")
                val errCode = errObj?.optInt("code", 0) ?: 0
                Log.e(TAG, "Server returned error: code=$errCode, message=$errMsg")
                lastDiagnosticError = "Error $errCode: $errMsg"
                val isApiKey = errMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                    errMsg.contains("API key not valid", ignoreCase = true) ||
                    errCode == 400 || errCode == 403
                val isQuota = errMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                    errMsg.contains("quota", ignoreCase = true) ||
                    errCode == 429
                if (isApiKey) {
                    listener.onError("Invalid API Key: $errMsg", isFatal = true, errorCode = "API_KEY_INVALID")
                    listener.onConnectionStateChanged("ERROR • INVALID KEY")
                } else if (isQuota) {
                    listener.onError("API Quota Exceeded: $errMsg", isFatal = true, errorCode = "QUOTA_EXCEEDED")
                    listener.onConnectionStateChanged("ERROR • QUOTA EXCEEDED")
                } else {
                    listener.onError("Gemini Error ($errCode): $errMsg", isFatal = false)
                }
                return
            }

            if (json.has("setupComplete")) {
                val setupMs = if (connectStartNs > 0L) (System.nanoTime() - connectStartNs) / 1_000_000L else -1L
                Log.i(TAG, "setupComplete received in ${setupMs}ms — Session is LIVE!")
                if (!isSetupComplete.getAndSet(true)) {
                    lastDiagnosticError = null
                    listener.onConnectionStateChanged("LIVE")
                    startSessionRenewal()
                }
                return
            }

            json.optJSONObject("sessionResumptionUpdate")?.let {
                if (it.optBoolean("resumable", false)) {
                    it.optString("newHandle").takeIf { h -> h.isNotEmpty() }?.let { h ->
                        resumptionHandle = h
                    }
                }
            }

            if (json.has("goAway")) {
                Log.i(TAG, "Server sent goAway — notifying listener for seamless renewal")
                listener.onGoAway()
                return
            }

            if (!isSetupComplete.get() && (json.has("serverContent") || json.has("toolCall"))) {
                isSetupComplete.set(true)
                listener.onConnectionStateChanged("LIVE")
                startSessionRenewal()
            }

            // 1. Top-level toolCall
            json.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { functionCalls ->
                dispatchFunctionCalls(functionCalls)
                return
            }

            // 2. serverContent
            val serverContent = json.optJSONObject("serverContent") ?: return
            serverContent.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { functionCalls ->
                dispatchFunctionCalls(functionCalls)
            }

            extractTranscriptionText(serverContent.optJSONObject("inputTranscription"))?.takeIf { it.isNotBlank() }?.let {
                listener.onUserTextReceived(it)
            }

            var hasOutputTranscriptionText = false
            extractTranscriptionText(serverContent.optJSONObject("outputTranscription"))?.takeIf { it.isNotEmpty() }?.let {
                hasOutputTranscriptionText = true
                VoiceLatencyTracker.onServerFirstChunkReceived()
                listener.onAssistantTextReceived(it)
            }

            if (serverContent.optBoolean("interrupted", false)) {
                Log.d(TAG, "Server signaled turn interrupted")
                listener.onInterrupted()
            }

            serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.optBoolean("thought", false)) continue

                    val text = part.optString("text", "")
                    val isThinkingLeak = text.startsWith("**") && (
                        text.contains("thinking", ignoreCase = true) ||
                            text.contains("crafting", ignoreCase = true) ||
                            text.contains("formulating", ignoreCase = true) ||
                            text.contains("acknowledge", ignoreCase = true) ||
                            text.contains("inquire", ignoreCase = true) ||
                            text.contains("greeting", ignoreCase = true)
                        )
                    if (text.isNotEmpty() && !isThinkingLeak && !hasOutputTranscriptionText) {
                        VoiceLatencyTracker.onServerFirstChunkReceived()
                        listener.onAssistantTextReceived(text)
                    }

                    part.optJSONObject("inlineData")?.let { inlineData ->
                        val base64Data = inlineData.optString("data", "")
                        if (base64Data.length > 8) {
                            val pcmBytes = Base64.decode(base64Data, Base64.DEFAULT)
                            if (pcmBytes.size >= 16) {
                                val validLen = pcmBytes.size and 1.inv()
                                val aligned = if (validLen == pcmBytes.size) pcmBytes else pcmBytes.copyOf(validLen)
                                VoiceLatencyTracker.onServerFirstAudioReceivedWs(aligned.size)
                                listener.onAudioDataReceived(aligned)
                            }
                        }
                    }
                }
            }

            val isTurnDone = serverContent.optBoolean("turnComplete", false) ||
                serverContent.optBoolean("generationComplete", false) ||
                serverContent.optBoolean("endOfTurn", false)
            if (isTurnDone) {
                VoiceLatencyTracker.onServerTurnComplete()
                listener.onTurnCompleted()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing incoming server JSON: ${e.message}", e)
        }
    }

    private fun extractTranscriptionText(obj: JSONObject?): String? {
        if (obj == null) return null
        val direct = obj.optString("text", "")
        if (direct.isNotEmpty()) return direct
        val parts = obj.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        for (p in 0 until parts.length()) {
            sb.append(parts.optJSONObject(p)?.optString("text", "") ?: "")
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    private fun dispatchFunctionCalls(functionCalls: JSONArray) {
        for (i in 0 until functionCalls.length()) {
            val call = functionCalls.getJSONObject(i)
            val name = call.optString("name", "")
            val id = call.optString("id", "")
            val args = call.optJSONObject("args") ?: JSONObject()
            if (name.isNotEmpty()) {
                Log.i(TAG, "Gemini invoked toolCall: $name (id=$id)")
                listener.onToolCall(id, name, args)
            }
        }
    }

    fun sendToolResponse(callId: String, functionName: String, result: JSONObject) {
        sendToolResponses(listOf(Triple(callId, functionName, result)))
    }

    fun sendToolResponses(responses: List<Triple<String, String, JSONObject>>) {
        if (responses.isEmpty()) return
        try {
            val arr = JSONArray()
            responses.forEach { (id, name, res) ->
                arr.put(JSONObject().apply {
                    put("id", id)
                    put("name", name)
                    put("response", res)
                })
            }
            val msg = JSONObject().put("tool_response", JSONObject().put("function_responses", arr))
            webSocket?.send(msg.toString())
        } catch (e: Exception) {
            Log.e(TAG, "sendToolResponses failed: ${e.message}", e)
        }
    }

    fun sendAudioChunk(pcm16k: ByteArray): Boolean {
        if (!isConnected.get() || !isSetupComplete.get() || pcm16k.isEmpty()) return false
        return try {
            val base64Audio = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
            val json = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$base64Audio\"}}}"
            webSocket?.send(json) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error sending audio chunk: ${e.message}")
            false
        }
    }

    /**
     * Streams real-time camera/screen frames to Gemini Live at up to 1 FPS.
     */
    fun sendMediaChunk(jpegBytes: ByteArray): Boolean {
        if (!isConnected.get() || !isSetupComplete.get() || jpegBytes.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        while (true) {
            val previous = lastVideoFrameSentAt.get()
            if (now - previous < 1000L) return false
            if (lastVideoFrameSentAt.compareAndSet(previous, now)) break
        }
        return try {
            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val sent = webSocket?.send(buildImageFrameJson(base64Image)) ?: false
            mediaChunksSent++
            if (mediaChunksSent % 10 == 1) {
                Log.i(TAG, "Sent video frame #$mediaChunksSent (sent=$sent, size=${jpegBytes.size / 1024} KB)")
            }
            sent
        } catch (e: Exception) {
            Log.e(TAG, "Error sending media chunk: ${e.message}")
            false
        }
    }

    fun sendImageFrame(jpegBytes: ByteArray): Boolean = sendMediaChunk(jpegBytes)

    fun sendUserImageTurn(jpegBytes: ByteArray, prompt: String? = null): Boolean {
        if (!isConnected.get() || !isSetupComplete.get() || jpegBytes.isEmpty()) return false
        val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        return try {
            if (isGemini31Live()) {
                val okImg = webSocket?.send(buildImageFrameJson(base64Image)) ?: false
                val cleanPrompt = prompt?.trim().orEmpty()
                if (cleanPrompt.isNotEmpty()) {
                    webSocket?.send(JSONObject().put("realtimeInput", JSONObject().put("text", cleanPrompt)).toString())
                }
                okImg
            } else {
                webSocket?.send(buildImageTurnJson(base64Image, prompt)) ?: false
            }
        } catch (e: Exception) {
            Log.e(TAG, "sendUserImageTurn failed: ${e.message}")
            false
        }
    }

    /**
     * In Gemini Live BidiGenerateContent, streaming audio via realtimeInput handles turn-taking
     * natively via server-side neural VAD. Sending empty client_content cancels active generation.
     */
    fun sendAudioStreamEnd() {
        // No-op: server-side VAD handles turn completion smoothly
    }

    fun sendClientContent(text: String) {
        if (!isConnected.get() || !isSetupComplete.get() || text.isBlank()) return
        try {
            if (isGemini31Live()) {
                val msg = JSONObject().put("realtimeInput", JSONObject().put("text", text))
                webSocket?.send(msg.toString())
            } else {
                val msg = JSONObject().apply {
                    put("client_content", JSONObject().apply {
                        put("turns", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().apply {
                                put("text", text)
                            }))
                        }))
                        put("turn_complete", true)
                    })
                }
                webSocket?.send(msg.toString())
            }
        } catch (e: Exception) {
            Log.e(TAG, "sendClientContent failed: ${e.message}", e)
        }
    }

    fun sendHiddenSystemEvent(eventText: String) = sendClientContent(eventText)

    fun sendUserText(text: String) = sendClientContent(text)

    fun sendHistoryContext(messages: List<ChatMessage>) {
        if (!isConnected.get() || !isSetupComplete.get() || messages.isEmpty()) return
        if (isGemini31Live()) {
            Log.d(TAG, "[3.1Live] Skipping client_content.turns history injection to avoid 1007")
            return
        }
        try {
            val turns = JSONArray()
            messages.forEach { msg ->
                if (msg.role == Role.SYSTEM || msg.text.isBlank()) return@forEach
                val apiRole = if (msg.role == Role.USER) "user" else "model"
                turns.put(
                    JSONObject()
                        .put("role", apiRole)
                        .put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                )
            }
            if (turns.length() == 0) return
            val payload = JSONObject().put(
                "client_content",
                JSONObject()
                    .put("turns", turns)
                    .put("turn_complete", false)
            )
            webSocket?.send(payload.toString())
        } catch (e: Exception) {
            Log.e(TAG, "sendHistoryContext failed: ${e.message}", e)
        }
    }

    private fun startSessionRenewal() {
        sessionRenewalJob?.cancel()
        sessionRenewalJob = coroutineScope?.launch(Dispatchers.IO) {
            delay(GeminiConstants.SESSION_RENEWAL_MS)
            if (isActive && !isManuallyStopped.get()) {
                Log.d(TAG, "9-minute session threshold reached. Seamlessly renewing session...")
                webSocket?.close(1000, "Session renewal")
            }
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = coroutineScope?.launch(Dispatchers.IO) {
            delay(RECONNECT_DELAY_MS)
            if (!isManuallyStopped.get()) {
                Log.d(TAG, "Attempting auto-reconnect...")
                initiateConnection(minimalCompat = false)
            }
        }
    }

    private fun stopTimers() {
        sessionRenewalJob?.cancel()
        sessionRenewalJob = null
    }

    fun disconnect() {
        isManuallyStopped.set(true)
        connectionSeq.incrementAndGet()
        stopTimers()
        reconnectJob?.cancel()
        reconnectJob = null
        isConnected.set(false)
        isSetupComplete.set(false)

        try {
            webSocket?.close(1000, "Client stopped session")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing webSocket: ${e.message}")
        } finally {
            webSocket = null
        }
        listener.onConnectionStateChanged("OFFLINE")
    }
}
