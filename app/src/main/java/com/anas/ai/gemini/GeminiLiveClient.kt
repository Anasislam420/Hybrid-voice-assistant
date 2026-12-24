package com.anas.ai.gemini

import android.util.Base64
import android.util.Log
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Role
import com.anas.ai.core.VoiceLatencyTracker
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

data class FunctionCall(val id: String, val name: String, val args: JSONObject)
data class FunctionResponse(val id: String, val name: String, val response: JSONObject)

sealed interface LiveEvent {
    data object Connected : LiveEvent
    data class Audio(val pcm: ByteArray) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class InputText(val text: String) : LiveEvent
    data class OutputText(val text: String) : LiveEvent
    data class ToolCall(val calls: List<FunctionCall>) : LiveEvent
    data object GoAway : LiveEvent
    data class Closed(val code: Int, val reason: String, val fatal: Boolean) : LiveEvent
}

/** Gemini Live (BidiGenerateContent) WebSocket ক্লায়েন্ট। ইনপুট 16 kHz PCM, আউটপুট 24 kHz PCM। */
class GeminiLiveClient(private val http: OkHttpClient) {

    private val _events = MutableSharedFlow<LiveEvent>(extraBufferCapacity = 2048, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<LiveEvent> = _events.asSharedFlow()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var socketOpen = false
    @Volatile private var ready = false
    private val preRollLock = Any()
    private val preRollQueue = ArrayDeque<ByteArray>()

    /** সেশন পুনরুদ্ধারের হ্যান্ডেল (GoAway/নেটওয়ার্ক বিচ্ছিন্নতার পর কনটেক্সট ধরে রাখে)। */
    @Volatile var resumptionHandle: String? = null

    val isReady: Boolean get() = ready

    fun connect(
        apiKey: String,
        model: String,
        systemPrompt: String,
        tools: JSONArray,
        voiceName: String = "Kore",
        enableGoogleSearch: Boolean = true
    ) {
        close()
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val req = Request.Builder().url(url).header("x-goog-api-key", apiKey).build()
        lateinit var ws: WebSocket
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== socket) return
                Log.i("GeminiLiveClient", "[WebSocket] Opened. Sending setup frame (googleSearch=$enableGoogleSearch)...")
                webSocket.send(buildSetup(model, systemPrompt, tools, voiceName, enableGoogleSearch).toString())
                socketOpen = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket === socket) parse(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (webSocket === socket) parse(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== socket) return
                socketOpen = false
                ready = false
                Log.i("GeminiLiveClient", "[WebSocket] Closed: code=$code, reason=$reason")
                // 1008 = policy violation (সাধারণত অবৈধ কী/মডেল)
                _events.tryEmit(LiveEvent.Closed(code, reason, fatal = code == 1008 || code in 4000..4999))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== socket) return
                socketOpen = false
                ready = false
                val http = response?.code
                Log.w("GeminiLiveClient", "[WebSocket] Failure: http=$http, err=${t.message}")
                val fatal = http != null && http in 400..499 && http != 429
                _events.tryEmit(LiveEvent.Closed(http ?: -1, if (http != null) "HTTP $http" else t.javaClass.simpleName, fatal))
            }
        }
        ws = http.newWebSocket(req, listener)
        socket = ws
    }

    internal fun buildSetup(
        model: String,
        systemPrompt: String,
        tools: JSONArray,
        voiceName: String,
        enableGoogleSearch: Boolean = true
    ): JSONObject {
        val setup = JSONObject()
            .put("model", "models/$model")
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("maxOutputTokens", 8192)
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)),
                        ),
                    ),
            )
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            .put(
                "sessionResumption",
                JSONObject().apply { resumptionHandle?.let { put("handle", it) } },
            )
            .put(
                "realtimeInputConfig",
                JSONObject()
                    .put(
                        "automaticActivityDetection",
                        JSONObject()
                            .put("disabled", false)
                            .put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                            .put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                            .put("prefixPaddingMs", 150)
                            .put("silenceDurationMs", 250),
                    )
                    .put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                    .put("turnCoverage", "TURN_INCLUDES_ONLY_ACTIVITY"),
            )
        val toolsArray = buildToolsArray(tools, enableGoogleSearch)
        if (toolsArray.length() > 0) {
            setup.put("tools", toolsArray)
        }
        return JSONObject().put("setup", setup)
    }

    private fun parse(text: String) {
        val msg = try { JSONObject(text) } catch (e: Exception) { return }

        if (msg.has("setupComplete")) {
            ready = true
            Log.i("GeminiLiveClient", "[WebSocket] setupComplete received. Ready for audio streaming.")
            _events.tryEmit(LiveEvent.Connected)
        }
        msg.optJSONObject("sessionResumptionUpdate")?.let {
            if (it.optBoolean("resumable", false)) {
                it.optString("newHandle").takeIf { h -> h.isNotEmpty() }?.let { h -> resumptionHandle = h }
            }
        }
        if (msg.has("goAway")) _events.tryEmit(LiveEvent.GoAway)

        msg.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) _events.tryEmit(LiveEvent.Interrupted)
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    if (inline.optString("mimeType").startsWith("audio/")) {
                        val pcm = Base64.decode(inline.getString("data"), Base64.DEFAULT)
                        VoiceLatencyTracker.onServerFirstAudioReceivedWs(pcm.size)
                        _events.tryEmit(LiveEvent.Audio(pcm))
                    }
                }
            }
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { _events.tryEmit(LiveEvent.InputText(it)) }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let {
                    VoiceLatencyTracker.onServerFirstChunkReceived()
                    _events.tryEmit(LiveEvent.OutputText(it))
                }
            sc.optJSONObject("groundingMetadata")?.optJSONArray("webSearchQueries")?.let { q ->
                if (q.length() > 0) {
                    Log.d("GeminiLiveClient", "[SearchGrounding] queries=$q")
                }
            }
            if (sc.optBoolean("turnComplete", false)) {
                VoiceLatencyTracker.onServerTurnComplete()
                _events.tryEmit(LiveEvent.TurnComplete)
            }
        }

        msg.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { arr ->
            val calls = (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                FunctionCall(o.optString("id"), o.getString("name"), o.optJSONObject("args") ?: JSONObject())
            }
            if (calls.isNotEmpty()) _events.tryEmit(LiveEvent.ToolCall(calls))
        }
    }

    fun sendAudio(pcm16k: ByteArray) {
        if (pcm16k.isEmpty()) return
        val ws = socket ?: return
        if (!ready) {
            synchronized(preRollLock) {
                if (preRollQueue.size >= MAX_PRE_ROLL_FRAMES) {
                    preRollQueue.removeFirst()
                }
                preRollQueue.addLast(pcm16k)
            }
            return
        }
        flushPreRoll(ws)
        sendAudioFrame(ws, pcm16k)
    }

    /** setupComplete হওয়ার পর প্রি-রোল কিউতে থাকা ফ্রেমগুলো ক্রমানুসারে ফ্লাশ করে। */
    fun flushPreRoll() {
        val ws = socket ?: return
        if (!ready) return
        flushPreRoll(ws)
    }

    /** setupComplete হওয়ার পর সরাসরি WebSocket-এ একটি PCM16 ফ্রেম পাঠায়। */
    fun sendAudioDirect(pcm16k: ByteArray) {
        if (pcm16k.isEmpty() || !ready) return
        val ws = socket ?: return
        sendAudioFrame(ws, pcm16k)
    }

    private fun flushPreRoll(ws: WebSocket) {
        val frames: List<ByteArray> = synchronized(preRollLock) {
            if (preRollQueue.isEmpty()) return
            val copy = preRollQueue.toList()
            preRollQueue.clear()
            copy
        }
        Log.i("GeminiLiveClient", "[PreRoll] Flushing ${frames.size} queued audio frames after setupComplete")
        frames.forEach { sendAudioFrame(ws, it) }
    }

    private fun sendAudioFrame(ws: WebSocket, pcm16k: ByteArray) {
        val b64 = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        // Streamlined JSON construction avoiding 3 nested JSONObject allocations per 40ms frame
        val json = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$b64\"}}}"
        ws.send(json)
    }

    /** সক্রিয় লাইভ সেশনে JPEG ইমেজ/ভিডিও ফ্রেম পাঠায় (Gemini Live `realtimeInput.video` ও `mediaChunks`-সমঞ্জস)। */
    fun sendImageFrame(jpegBytes: ByteArray): Boolean {
        if (jpegBytes.isEmpty() || !ready) return false
        val ws = socket ?: return false
        val b64 = java.util.Base64.getEncoder().encodeToString(jpegBytes)
        return ws.send(buildImageFrameJson(b64))
    }

    /** স্থির ছবি (ক্যামেরা/গ্যালারি/স্ক্রিনশট) ও ইউজার প্রম্পট একসাথে `clientContent` টার্নে পাঠায়। */
    fun sendUserImageTurn(jpegBytes: ByteArray, prompt: String? = null): Boolean {
        if (jpegBytes.isEmpty() || !ready) return false
        val ws = socket ?: return false
        val b64 = java.util.Base64.getEncoder().encodeToString(jpegBytes)
        return ws.send(buildImageTurnJson(b64, prompt))
    }

    /** শূন্য-অ্যালোকেশন নীরব ফ্রেম পাঠায় যাতে অচেনা কণ্ঠ বা মিউটের সময় সার্ভার-VAD টার্ন আটকে না থাকে। */
    fun sendSilenceChunk() {
        val ws = socket ?: return
        if (!ready) return
        ws.send(SILENCE_FRAME_JSON)
    }

    /**
     * শুধুমাত্র সক্রিয় modeId-এর পূর্ববর্তী কথোপকথন (শেষ ১৫-২০টি বার্তা) সেশন কনটেক্সট হিসেবে পাঠায়।
     */
    fun sendHistoryContext(messages: List<ChatMessage>) {
        if (!ready || messages.isEmpty()) return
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
            "clientContent",
            JSONObject()
                .put("turns", turns)
                .put("turnComplete", false)
        )
        socket?.send(payload.toString())
    }

    /**
     * UI-তে কোনো ইউজার বাবল না দেখিয়েই মডেলে লুকানো [SYSTEM_EVENT: ...] প্রম্পট পাঠায়।
     */
    fun sendHiddenSystemEvent(eventText: String) {
        if (!ready || eventText.isBlank()) return
        val payload = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", eventText)))
                    )
                )
                .put("turnComplete", true)
        )
        socket?.send(payload.toString())
    }

    /** সক্রিয় লাইভ সেশনে ব্যবহারকারীর টেক্সট বার্তা পাঠায়। */
    fun sendUserText(text: String) {
        if (!ready || text.isBlank()) return
        val payload = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                .put("turnComplete", true)
        )
        socket?.send(payload.toString())
    }

    fun sendToolResponses(responses: List<FunctionResponse>) {
        val arr = JSONArray()
        responses.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("response", it.response))
        }
        socket?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", arr)).toString())
    }

    fun close() {
        socketOpen = false
        ready = false
        synchronized(preRollLock) { preRollQueue.clear() }
        val s = socket
        socket = null
        s?.close(1000, "client closing")
    }

    companion object {
        private const val MAX_PRE_ROLL_FRAMES = 100 // ~4 seconds at 40ms per frame
        private val SILENCE_FRAME_JSON: String by lazy {
            val zeros = Base64.encodeToString(ByteArray(1280), Base64.NO_WRAP)
            "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$zeros\"}}}"
        }

        /**
         * Gemini Live setup-এর `tools` অ্যারে তৈরি করে।
         * `googleSearch` এবং কাস্টম `functionDeclarations` আলাদা অবজেক্ট হিসেবে যুক্ত হওয়ায় কোনো কনফ্লিক্ট ছাড়াই একসাথে কাজ করে।
         */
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

        /** লাইভ ~1 FPS ক্যামেরা/স্ক্রিন ফ্রেমের জন্য `realtimeInput` JSON তৈরি করে। */
        fun buildImageFrameJson(base64Jpeg: String): String =
            "{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"$base64Jpeg\"}}}"

        /** স্থির ছবি ও প্রশ্ন একসাথে `clientContent` টার্ন হিসেবে পাঠানোর JSON তৈরি করে। */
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
}
