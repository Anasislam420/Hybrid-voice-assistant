package com.anas.ai.gemini

import android.util.Base64
import android.util.Log
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.VoiceLatencyTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
import java.util.concurrent.atomic.AtomicLong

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

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socketLock = Any()
    private val connectionSeq = AtomicLong(0L)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var socketOpen = false
    @Volatile private var ready = false
    private var senderJob: Job? = null

    private val preRollLock = Any()
    private val preRollQueue = ArrayDeque<ByteArray>()
    private var preRollStartedAtMs = 0L
    private var preRollExpired = false

    // ব্যাকপ্রেশার নিয়ন্ত্রণ: একটি সিঙ্গেল sender coroutine ফ্লাশ কিউ (ক্রমানুসারে) ও বাউন্ডেড drop-oldest লাইভ কিউ পাঠাবে
    private val audioQueueLock = Any()
    private val flushAudioQueue = ArrayDeque<ByteArray>()
    private val liveAudioQueue = ArrayDeque<ByteArray>()
    private val senderWakeSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var sentAudioFramesTotal = 0L
    @Volatile private var sentAudioFramesPeriod = 0L
    @Volatile private var droppedAudioFramesTotal = 0L
    @Volatile private var droppedAudioFramesPeriod = 0L
    @Volatile private var connectStartNs = 0L
    @Volatile private var wsOpenMs = -1L
    @Volatile private var lastSummaryLogNs = 0L
    @Volatile private var safeSetupFallbackTried = false
    @Volatile private var useMinimalSetupForNext = false
    @Volatile private var currentModel: String = ""
    @Volatile private var setupCompletedForCurrent = false
    @Volatile var lastDiagnosticError: String? = null
        private set

    /** সেশন পুনরুদ্ধারের হ্যান্ডেল (GoAway/নেটওয়ার্ক বিচ্ছিন্নতার পর কনটেক্সট ধরে রাখে)। */
    @Volatile var resumptionHandle: String? = null

    val isReady: Boolean get() = ready

    fun connect(
        apiKey: String,
        model: String,
        systemPrompt: String,
        tools: JSONArray,
        voiceName: String = "Kore",
        enableGoogleSearch: Boolean = true,
        temperature: Double = DEFAULT_TEMPERATURE,
        isFallbackRetry: Boolean = false
    ) {
        close()
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim().removePrefix("models/")
        currentModel = cleanModel
        if (!isFallbackRetry) {
            safeSetupFallbackTried = false
            useMinimalSetupForNext = false
            lastDiagnosticError = null
        }
        setupCompletedForCurrent = false
        val minimalMode = useMinimalSetupForNext
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val req = Request.Builder().url(url).header("x-goog-api-key", cleanKey).build()
        synchronized(socketLock) {
            val connId = connectionSeq.incrementAndGet()
            connectStartNs = System.nanoTime()
            wsOpenMs = -1L
            lastSummaryLogNs = connectStartNs
            sentAudioFramesPeriod = 0L
            droppedAudioFramesPeriod = 0L

            lateinit var ws: WebSocket
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val active = synchronized(socketLock) {
                        webSocket === socket && connId == connectionSeq.get()
                    }
                    if (!active) return
                    wsOpenMs = (System.nanoTime() - connectStartNs) / 1_000_000L
                    Log.i(
                        "GeminiLiveClient",
                        "[WebSocket] Opened in ${wsOpenMs}ms. Sending setup (model=$cleanModel, voice=$voiceName, temp=$temperature, minimal=$minimalMode, googleSearch=$enableGoogleSearch)..."
                    )
                    val setupPayload = buildSetup(
                        model = cleanModel,
                        systemPrompt = systemPrompt,
                        tools = tools,
                        voiceName = voiceName,
                        enableGoogleSearch = enableGoogleSearch,
                        temperature = temperature,
                        minimalCompat = minimalMode
                    ).toString()
                    val sent = webSocket.send(setupPayload)
                    socketOpen = sent
                    if (!sent) {
                        lastDiagnosticError = "setup পেলোড পাঠানো যায়নি"
                        _events.tryEmit(LiveEvent.Closed(-3, "setup পেলোড পাঠানো যায়নি", fatal = true))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (isActiveSocket(webSocket, connId)) parse(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (isActiveSocket(webSocket, connId)) parse(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (!isActiveSocket(webSocket, connId)) return
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    val shouldHandle = synchronized(socketLock) {
                        val match = webSocket === socket && connId == connectionSeq.get()
                        if (match) {
                            socket = null
                            socketOpen = false
                            ready = false
                            senderJob?.cancel()
                            senderJob = null
                        }
                        match
                    }
                    if (!shouldHandle) return
                    clearAudioQueuesInternal("onClosed")
                    val cleanReason = reason.trim().take(200)
                    lastDiagnosticError = "WS $code${if (cleanReason.isNotEmpty()) ": $cleanReason" else ""}"
                    Log.w("GeminiLiveClient", "[WebSocket] Closed: code=$code, reason=$cleanReason, minimal=$minimalMode, setupDone=$setupCompletedForCurrent")

                    // setupComplete-এর আগে 1007 (অসমর্থিত setup ফিল্ড) পেলে একবার নিরাপদ মিনিমাল কনফিগে অটো-রিট্রাই করি
                    if (!setupCompletedForCurrent && code == 1007 && !safeSetupFallbackTried) {
                        safeSetupFallbackTried = true
                        useMinimalSetupForNext = true
                        Log.i("GeminiLiveClient", "[WebSocket] Retrying once with minimal compatibility setup for model=$cleanModel")
                        ioScope.launch {
                            connect(
                                apiKey = cleanKey,
                                model = cleanModel,
                                systemPrompt = systemPrompt,
                                tools = tools,
                                voiceName = voiceName,
                                enableGoogleSearch = false,
                                temperature = temperature,
                                isFallbackRetry = true
                            )
                        }
                        return
                    }

                    val isQuotaError = cleanReason.contains("quota", ignoreCase = true) ||
                        cleanReason.contains("billing", ignoreCase = true) ||
                        cleanReason.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
                    val fatal = isQuotaError || code == 1008 || code == 1007 || code == 1003 || code in 4000..4999
                    _events.tryEmit(LiveEvent.Closed(code, cleanReason, fatal = fatal))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val shouldHandle = synchronized(socketLock) {
                        val match = webSocket === socket && connId == connectionSeq.get()
                        if (match) {
                            socket = null
                            socketOpen = false
                            ready = false
                            senderJob?.cancel()
                            senderJob = null
                        }
                        match
                    }
                    if (!shouldHandle) return
                    clearAudioQueuesInternal("onFailure")
                    val httpCode = response?.code
                    val errDetail = t.message?.take(140)?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    val diag = if (httpCode != null) "HTTP $httpCode ($errDetail)" else "${t.javaClass.simpleName}: $errDetail"
                    lastDiagnosticError = diag
                    Log.w("GeminiLiveClient", "[WebSocket] Failure: $diag (model=$cleanModel)")
                    val fatal = httpCode != null && httpCode in 400..499 && httpCode != 429
                    _events.tryEmit(LiveEvent.Closed(httpCode ?: -1, diag, fatal))
                }
            }
            ws = http.newWebSocket(req, listener)
            socket = ws
            senderJob?.cancel()
            senderJob = startSenderLoop(ws, connId)
        }
    }

    private fun isActiveSocket(webSocket: WebSocket, connId: Long): Boolean =
        webSocket === socket && connId == connectionSeq.get()

    private fun startSenderLoop(ws: WebSocket, connId: Long): Job = ioScope.launch {
        var stalledSinceNs = 0L
        while (isActive && connId == connectionSeq.get()) {
            if (!ready || ws !== socket) {
                stalledSinceNs = 0L
                senderWakeSignal.receive()
                continue
            }
            val hasNext = synchronized(audioQueueLock) {
                flushAudioQueue.isNotEmpty() || liveAudioQueue.isNotEmpty()
            }
            if (!hasNext) {
                stalledSinceNs = 0L
                maybeLogAudioSummary(ws.queueSize(), force = false)
                senderWakeSignal.receive()
                continue
            }

            val qSize = ws.queueSize()
            if (qSize >= MAX_WS_QUEUE_BYTES) {
                val nowNs = System.nanoTime()
                if (stalledSinceNs == 0L) {
                    stalledSinceNs = nowNs
                }
                val stalledMs = (nowNs - stalledSinceNs) / 1_000_000L
                if (stalledMs >= STALL_CANCEL_TIMEOUT_MS) {
                    Log.d(
                        "GeminiLiveClient",
                        "[AudioBackpressure] Stall timeout (${stalledMs}ms) with queueSize=$qSize bytes; cancelling socket for reconnect"
                    )
                    handleBackpressureStall(ws, connId)
                    return@launch
                }
                maybeLogAudioSummary(qSize, force = false)
                delay(SENDER_BACKPRESSURE_POLL_MS)
                continue
            }

            stalledSinceNs = 0L
            val nextFrame: ByteArray? = synchronized(audioQueueLock) {
                when {
                    flushAudioQueue.isNotEmpty() -> flushAudioQueue.removeFirst()
                    liveAudioQueue.isNotEmpty() -> liveAudioQueue.removeFirst()
                    else -> null
                }
            }
            if (nextFrame != null && ready && ws === socket && connId == connectionSeq.get()) {
                val sent = sendAudioFrameNow(ws, nextFrame)
                if (sent) {
                    sentAudioFramesTotal++
                    sentAudioFramesPeriod++
                }
                maybeLogAudioSummary(ws.queueSize(), force = false)
            }
        }
    }

    private fun handleBackpressureStall(ws: WebSocket, connId: Long) {
        val shouldCancel = synchronized(socketLock) {
            val match = ws === socket && connId == connectionSeq.get()
            if (match) {
                connectionSeq.incrementAndGet()
                socket = null
                socketOpen = false
                ready = false
                senderJob = null
            }
            match
        }
        if (!shouldCancel) return
        clearAudioQueuesInternal("backpressureStall", ws.queueSize())
        runCatching { ws.cancel() }
        _events.tryEmit(LiveEvent.Closed(-2, "Audio queue stalled (>3s)", fatal = false))
    }

    internal fun buildSetup(
        model: String,
        systemPrompt: String,
        tools: JSONArray,
        voiceName: String,
        enableGoogleSearch: Boolean = true,
        temperature: Double = DEFAULT_TEMPERATURE,
        minimalCompat: Boolean = false
    ): JSONObject {
        val genConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put(
                "speechConfig",
                JSONObject().put(
                    "voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)),
                ),
            )
        if (!minimalCompat) {
            genConfig
                .put("temperature", temperature.coerceIn(0.0, 2.0))
                .put("topP", DEFAULT_TOP_P)
                .put("maxOutputTokens", 8192)
            // Gemini 3.1 Live-এ `thinkingLevel: "minimal"` সমর্থিত; এটি দ্রুত ও স্বতঃস্ফূর্ত আবেগপূর্ণ কণ্ঠ দেয়।
            // (`gemini-3.8-live`-এ `thinkingLevel` অনুমোদিত নয়, তাই শুধুমাত্র 3.1 মডেলে পাঠানো হয়।)
            if (model.lowercase().contains("3.1")) {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            }
        }
        val setup = JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", genConfig)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())

        if (!minimalCompat) {
            setup
                .put(
                    "contextWindowCompression",
                    JSONObject()
                        .put("triggerTokens", CONTEXT_COMPRESSION_TRIGGER_TOKENS)
                        .put(
                            "slidingWindow",
                            JSONObject().put("targetTokens", CONTEXT_COMPRESSION_TARGET_TOKENS),
                        ),
                )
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
                                .put("prefixPaddingMs", VAD_PREFIX_PADDING_MS)
                                .put("silenceDurationMs", NATURAL_VAD_SILENCE_MS),
                        )
                        .put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                        .put("turnCoverage", "TURN_INCLUDES_ONLY_ACTIVITY"),
                )
        } else {
            setup.put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
        }

        val toolsArray = buildToolsArray(tools, enableGoogleSearch && !minimalCompat)
        if (toolsArray.length() > 0) {
            setup.put("tools", toolsArray)
        }
        return JSONObject().put("setup", setup)
    }

    private fun parse(text: String) {
        val msg = try { JSONObject(text) } catch (e: Exception) { return }

        if (msg.has("setupComplete")) {
            ready = true
            setupCompletedForCurrent = true
            lastDiagnosticError = null
            senderWakeSignal.trySend(Unit)
            val setupTotalMs = if (connectStartNs > 0L) (System.nanoTime() - connectStartNs) / 1_000_000L else -1L
            Log.i("GeminiLiveClient", "[WebSocket] setupComplete received. Ready for audio streaming.")
            Log.d(
                "GeminiLiveClient",
                "[ConnectTiming] wsOpenMs=$wsOpenMs setupCompleteMs=$setupTotalMs resumed=${resumptionHandle != null}"
            )
            _events.tryEmit(LiveEvent.Connected)
        }
        msg.optJSONObject("sessionResumptionUpdate")?.let {
            if (it.optBoolean("resumable", false)) {
                it.optString("newHandle").takeIf { h -> h.isNotEmpty() }?.let { h -> resumptionHandle = h }
            }
        }
        msg.optJSONObject("usageMetadata")?.let { u ->
            Log.d(
                "GeminiLiveClient",
                "[UsageMetadata] prompt=${u.optInt("promptTokenCount", -1)} " +
                    "cached=${u.optInt("cachedContentTokenCount", 0)} " +
                    "response=${u.optInt("responseTokenCount", -1)} " +
                    "tool=${u.optInt("toolUsePromptTokenCount", 0)} " +
                    "thoughts=${u.optInt("thoughtsTokenCount", 0)} " +
                    "total=${u.optInt("totalTokenCount", -1)}"
            )
        }
        if (msg.has("goAway")) _events.tryEmit(LiveEvent.GoAway)

        msg.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) {
                clearAudioQueuesInternal("serverInterrupted", socket?.queueSize() ?: 0L)
                _events.tryEmit(LiveEvent.Interrupted)
            }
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
                maybeLogAudioSummary(socket?.queueSize() ?: 0L, force = true)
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
        if (socket == null) return
        if (!ready) {
            val nowMs = monotonicMs()
            synchronized(preRollLock) {
                if (preRollExpired) return
                if (preRollStartedAtMs == 0L) {
                    preRollStartedAtMs = nowMs
                } else if (nowMs - preRollStartedAtMs > PRE_ROLL_TTL_MS) {
                    preRollQueue.clear()
                    preRollStartedAtMs = 0L
                    preRollExpired = true
                    return
                }
                // ৪ সেকেন্ডের মধ্যে চলমান বাক্যের মাঝখান থেকে অডিও কাটা না পড়তে MAX_PRE_ROLL_FRAMES (~4s) ধারণ করে
                if (preRollQueue.size < MAX_PRE_ROLL_FRAMES) {
                    preRollQueue.addLast(pcm16k)
                }
            }
            return
        }
        flushPreRoll()
        enqueueLiveAudioFrame(pcm16k)
    }

    /** ৪ সেকেন্ড পেরোলে পুরো pre-roll বাফার বাতিল করে (ফিরে পাওয়া boolean বলে দেয় বাতিল হলো কি না)। */
    fun discardPreRollIfExpired(nowMs: Long = monotonicMs()): Boolean = synchronized(preRollLock) {
        if (preRollExpired) return true
        val started = preRollStartedAtMs
        if (started > 0L && (nowMs - started) > PRE_ROLL_TTL_MS) {
            preRollQueue.clear()
            preRollStartedAtMs = 0L
            preRollExpired = true
            return true
        }
        false
    }

    fun clearPreRoll() {
        synchronized(preRollLock) {
            preRollQueue.clear()
            preRollStartedAtMs = 0L
            preRollExpired = false
        }
    }

    /** setupComplete হওয়ার পর প্রি-রোল কিউতে থাকা ফ্রেমগুলো drop-oldest কিউতে না কেটে ফ্লাশ করে। */
    fun flushPreRoll() {
        if (socket == null || !ready) return
        val frames: List<ByteArray> = synchronized(preRollLock) {
            if (preRollExpired || discardPreRollIfExpired()) {
                preRollQueue.clear()
                return
            }
            if (preRollQueue.isEmpty()) return
            val copy = preRollQueue.toList()
            preRollQueue.clear()
            preRollStartedAtMs = 0L
            copy
        }
        Log.i("GeminiLiveClient", "[PreRoll] Flushing ${frames.size} queued audio frames after setupComplete")
        sendFlushedAudioBatch(frames)
    }

    /**
     * হ্যান্ডঅফ বা প্রি-রোল ফ্লাশ করা অডিওগুলো ক্রম ঠিক রেখে ফ্লাশ-কিউতে দেয়,
     * যেন ২৫-ফ্রেমের drop-oldest লাইভ কিউতে এগুলো কাটা না পড়ে।
     */
    fun sendFlushedAudioBatch(frames: List<ByteArray>) {
        if (frames.isEmpty() || !ready || socket == null) return
        synchronized(audioQueueLock) {
            frames.forEach { f ->
                if (f.isNotEmpty()) flushAudioQueue.addLast(f)
            }
        }
        senderWakeSignal.trySend(Unit)
    }

    /** setupComplete হওয়ার পর লাইভ মাইক ফ্রেম bounded drop-oldest কিউতে পাঠায়। */
    fun sendAudioDirect(pcm16k: ByteArray) {
        if (pcm16k.isEmpty() || !ready || socket == null) return
        enqueueLiveAudioFrame(pcm16k)
    }

    private fun enqueueLiveAudioFrame(pcm16k: ByteArray) {
        synchronized(audioQueueLock) {
            if (liveAudioQueue.size >= MAX_AUDIO_QUEUE_FRAMES) {
                liveAudioQueue.removeFirst()
                droppedAudioFramesTotal++
                droppedAudioFramesPeriod++
            }
            liveAudioQueue.addLast(pcm16k)
        }
        senderWakeSignal.trySend(Unit)
    }

    /** reconnect, stop ও interrupt-এ জমে থাকা পুরনো অডিও কিউ খালি করে। */
    fun clearPendingAudio(reason: String = "manual") {
        clearAudioQueuesInternal(reason, socket?.queueSize() ?: 0L)
    }

    private fun clearAudioQueuesInternal(reason: String, wsQueueSize: Long = 0L) {
        val clearedCount: Int
        synchronized(audioQueueLock) {
            clearedCount = flushAudioQueue.size + liveAudioQueue.size
            flushAudioQueue.clear()
            liveAudioQueue.clear()
        }
        clearPreRoll()
        if (clearedCount > 0 || droppedAudioFramesPeriod > 0) {
            Log.d(
                "GeminiLiveClient",
                "[AudioStats] Cleared queues (reason=$reason, cleared=$clearedCount, wsQueueBytes=$wsQueueSize, droppedTotal=$droppedAudioFramesTotal)"
            )
        }
    }

    private fun maybeLogAudioSummary(wsQueueSize: Long, force: Boolean) {
        val nowNs = System.nanoTime()
        val elapsedMs = (nowNs - lastSummaryLogNs) / 1_000_000L
        if (!force && elapsedMs < AUDIO_SUMMARY_LOG_INTERVAL_MS) return
        if (!force && sentAudioFramesPeriod == 0L && droppedAudioFramesPeriod == 0L && wsQueueSize == 0L) return
        val localSizes = synchronized(audioQueueLock) { liveAudioQueue.size to flushAudioQueue.size }
        val sentPeriod = sentAudioFramesPeriod
        val droppedPeriod = droppedAudioFramesPeriod
        sentAudioFramesPeriod = 0L
        droppedAudioFramesPeriod = 0L
        lastSummaryLogNs = nowNs
        Log.d(
            "GeminiLiveClient",
            "[AudioStats] queueSize=$wsQueueSize liveQ=${localSizes.first}/$MAX_AUDIO_QUEUE_FRAMES " +
                "flushQ=${localSizes.second} sentPeriod=$sentPeriod droppedPeriod=$droppedPeriod droppedTotal=$droppedAudioFramesTotal"
        )
    }

    private fun sendAudioFrameNow(ws: WebSocket, pcm16k: ByteArray): Boolean {
        val b64 = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        // Streamlined JSON construction avoiding 3 nested JSONObject allocations per 40ms frame
        val json = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$b64\"}}}"
        return ws.send(json)
    }

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    /** সক্রিয় লাইভ সেশনে JPEG ইমেজ/ভিডিও ফ্রেম পাঠায় (Gemini Live `realtimeInput.video` ও `mediaChunks`-সমঞ্জস)। */
    fun sendImageFrame(jpegBytes: ByteArray): Boolean {
        if (jpegBytes.isEmpty() || !ready) return false
        val ws = socket ?: return false
        val b64 = java.util.Base64.getEncoder().encodeToString(jpegBytes)
        return ws.send(buildImageFrameJson(b64))
    }

    /** স্থির ছবি (ক্যামেরা/গ্যালারি/স্ক্রিনশট) ও ইউজার প্রম্পট পাঠায় (`3.1` মডেলে `realtimeInput`, অন্যথায় `clientContent`)। */
    fun sendUserImageTurn(jpegBytes: ByteArray, prompt: String? = null): Boolean {
        if (jpegBytes.isEmpty() || !ready) return false
        val ws = socket ?: return false
        val b64 = java.util.Base64.getEncoder().encodeToString(jpegBytes)
        if (isGemini31Live()) {
            val okImg = ws.send(buildImageFrameJson(b64))
            val cleanPrompt = prompt?.trim().orEmpty()
            if (cleanPrompt.isNotEmpty()) {
                ws.send(JSONObject().put("realtimeInput", JSONObject().put("text", cleanPrompt)).toString())
            }
            return okImg
        }
        return ws.send(buildImageTurnJson(b64, prompt))
    }

    /** শূন্য-অ্যালোকেশন নীরব ফ্রেম পাঠায় যাতে অচেনা কণ্ঠ বা মিউটের সময় সার্ভার-VAD টার্ন আটকে না থাকে। */
    fun sendSilenceChunk() {
        val ws = socket ?: return
        if (!ready) return
        ws.send(SILENCE_FRAME_JSON)
    }

    /** পুশ-টু-টক মাইক বন্ধ হলে Gemini Live সার্ভারকে জানায় যে অডিও স্ট্রিম শেষ হয়েছে। */
    fun sendAudioStreamEnd() {
        val ws = socket ?: return
        if (!ready) return
        ws.send("{\"realtimeInput\":{\"audioStreamEnd\":true}}")
    }

    private fun isGemini31Live(): Boolean = currentModel.lowercase().contains("3.1")

    /**
     * শুধুমাত্র সক্রিয় modeId-এর পূর্ববর্তী কথোপকথন (শেষ ১৫-২০টি বার্তা) সেশন কনটেক্সট হিসেবে পাঠায়।
     * `gemini-3.1-flash-live-preview`-এ `clientContent.turns` নিষিদ্ধ (1007), তাই `3.1` মডেলে স্কিপ করা হয়।
     */
    fun sendHistoryContext(messages: List<ChatMessage>) {
        if (!ready || messages.isEmpty()) return
        if (isGemini31Live()) {
            Log.d("GeminiLiveClient", "[3.1Live] Skipping clientContent.turns history injection to avoid 1007")
            return
        }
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
        if (isGemini31Live()) {
            val payload = JSONObject().put("realtimeInput", JSONObject().put("text", eventText))
            socket?.send(payload.toString())
            return
        }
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
        if (isGemini31Live()) {
            val payload = JSONObject().put("realtimeInput", JSONObject().put("text", text))
            socket?.send(payload.toString())
            return
        }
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
        val oldSocket: WebSocket?
        val oldQueueSize: Long
        synchronized(socketLock) {
            connectionSeq.incrementAndGet()
            socketOpen = false
            ready = false
            oldSocket = socket
            socket = null
            oldQueueSize = oldSocket?.queueSize() ?: 0L
            senderJob?.cancel()
            senderJob = null
        }
        clearAudioQueuesInternal("clientClose", oldQueueSize)
        oldSocket?.close(1000, "client closing")
    }

    companion object {
        const val OUTPUT_SAMPLE_RATE_HZ = 24_000
        const val DEFAULT_TEMPERATURE = 0.75
        const val DEFAULT_TOP_P = 0.95
        const val VAD_PREFIX_PADDING_MS = 200
        const val NATURAL_VAD_SILENCE_MS = 650
        private const val MAX_PRE_ROLL_FRAMES = 100 // ~4 seconds at 40ms per frame

        /** পারসোনা অনুযায়ী ন্যাচারাল ও স্থিতিশীল কণ্ঠের জন্য `temperature` টিউনিং (Gemini 3.1 Live অপ্টিমাইজড)। */
        fun temperatureForPersonality(personality: Personality): Double = when (personality) {
            Personality.GIRLFRIEND -> 0.80
            Personality.COMIC -> 0.85
            Personality.BERU -> 0.80
            Personality.ASSISTANT -> 0.75
            Personality.ROOT_PRO -> 0.70
        }
        private const val PRE_ROLL_TTL_MS = 4_000L
        const val MAX_AUDIO_QUEUE_FRAMES = 25 // ~1 second at 40ms per frame (drop-oldest)
        const val MAX_WS_QUEUE_BYTES = 64L * 1024L // 64 KB OkHttp backpressure threshold
        const val STALL_CANCEL_TIMEOUT_MS = 3_000L // টানা ৩ সেকেন্ড সীমার ওপরে থাকলে cancel()
        private const val SENDER_BACKPRESSURE_POLL_MS = 20L
        private const val AUDIO_SUMMARY_LOG_INTERVAL_MS = 2_000L

        // কনটেক্সট কম্প্রেশন বেসলাইন ও সমন্বিত মান:
        // SystemPromptBuilder (~4.5k-6.8k chars) + ToolDispatcher 37 টুলস (~13k chars) + Memory/20-turn history ≈ 6.5k-10.5k টোকেন।
        // তাই 16000/8000 এর বদলে 32000/16000 রাখা হয়েছে যেন বারবার কম্প্রেশন লেটেন্সি স্পাইক না হয়।
        const val INITIAL_COMPRESSION_TRIGGER_TOKENS = 16_000L
        const val INITIAL_COMPRESSION_TARGET_TOKENS = 8_000L
        const val CONTEXT_COMPRESSION_TRIGGER_TOKENS = 32_000L
        const val CONTEXT_COMPRESSION_TARGET_TOKENS = 16_000L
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
