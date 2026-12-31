package com.anas.ai.voice

import android.util.Log
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Personality
import com.anas.ai.voice.network.GeminiLiveWebSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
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

/**
 * নতুন `GeminiLiveWebSocket` ইঞ্জিনকে ANAS AI-এর `SharedFlow<LiveEvent>` কন্ট্রাক্টে যুক্ত করার
 * হালকা অ্যাডাপ্টার (পুরোনো `GeminiLiveClient` সম্পূর্ণ অপসারণ করা হয়েছে)।
 */
class VoiceEngineAdapter(
    private val http: OkHttpClient = GeminiLiveWebSocket.sharedClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<LiveEvent>(
        extraBufferCapacity = 2048,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<LiveEvent> = _events.asSharedFlow()

    private val preRollLock = Any()
    private val preRollQueue = ArrayDeque<ByteArray>()
    private var preRollStartedAtMs = 0L
    private var preRollExpired = false

    @Volatile
    private var ws: GeminiLiveWebSocket? = null

    @Volatile
    var resumptionHandle: String? = null

    @Volatile
    var lastDiagnosticError: String? = null
        private set

    val isReady: Boolean
        get() = ws?.isSessionReady() == true

    fun connect(
        apiKey: String,
        model: String,
        systemPrompt: String,
        tools: JSONArray,
        voiceName: String = "Kore",
        enableGoogleSearch: Boolean = true,
        temperature: Double = GeminiLiveWebSocket.DEFAULT_TEMPERATURE
    ) {
        close()
        lastDiagnosticError = null
        val socket = GeminiLiveWebSocket(
            apiKey = apiKey,
            model = model,
            voiceName = voiceName,
            systemPrompt = systemPrompt,
            tools = tools,
            enableGoogleSearch = enableGoogleSearch,
            temperature = temperature,
            httpClient = http,
            autoReconnect = false, // ANAS AI AssistantEngine/Ludo/Calling own reconnect policy & quota fallback
            initialResumptionHandle = resumptionHandle,
            listener = object : GeminiLiveWebSocket.Listener {
                override fun onConnectionStateChanged(status: String) {
                    if (status == "LIVE" && ws === currentSocketRef()) {
                        resumptionHandle = ws?.resumptionHandle
                        lastDiagnosticError = null
                        _events.tryEmit(LiveEvent.Connected)
                    }
                }

                override fun onAudioDataReceived(pcmData: ByteArray) {
                    _events.tryEmit(LiveEvent.Audio(pcmData))
                }

                override fun onAssistantTextReceived(textChunk: String) {
                    _events.tryEmit(LiveEvent.OutputText(textChunk))
                }

                override fun onUserTextReceived(textChunk: String) {
                    _events.tryEmit(LiveEvent.InputText(textChunk))
                }

                override fun onInterrupted() {
                    _events.tryEmit(LiveEvent.Interrupted)
                }

                override fun onTurnCompleted() {
                    resumptionHandle = ws?.resumptionHandle
                    _events.tryEmit(LiveEvent.TurnComplete)
                }

                override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
                    lastDiagnosticError = message
                    Log.w(TAG, "GeminiLiveWebSocket error (fatal=$isFatal, code=$errorCode): $message")
                }

                override fun onToolCall(callId: String, name: String, args: JSONObject) {
                    _events.tryEmit(LiveEvent.ToolCall(listOf(FunctionCall(callId, name, args))))
                }

                override fun onGoAway() {
                    resumptionHandle = ws?.resumptionHandle
                    _events.tryEmit(LiveEvent.GoAway)
                }

                override fun onClosed(code: Int, reason: String, isFatal: Boolean) {
                    resumptionHandle = ws?.resumptionHandle
                    lastDiagnosticError = reason.ifBlank { "WS $code" }
                    _events.tryEmit(LiveEvent.Closed(code, reason, isFatal))
                }
            }
        )
        ws = socket
        socket.connect(scope)
    }

    private fun currentSocketRef(): GeminiLiveWebSocket? = ws

    fun sendAudio(pcm16k: ByteArray) {
        if (pcm16k.isEmpty()) return
        val socket = ws ?: return
        if (!socket.isSessionReady()) {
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
                if (preRollQueue.size < MAX_PRE_ROLL_FRAMES) {
                    preRollQueue.addLast(pcm16k)
                }
            }
            return
        }
        flushPreRoll()
        socket.sendAudioChunk(pcm16k)
    }

    fun sendAudioDirect(pcm16k: ByteArray) {
        if (pcm16k.isEmpty()) return
        ws?.sendAudioChunk(pcm16k)
    }

    fun sendFlushedAudioBatch(frames: List<ByteArray>) {
        val socket = ws ?: return
        if (!socket.isSessionReady() || frames.isEmpty()) return
        for (frame in frames) {
            if (frame.isNotEmpty()) socket.sendAudioChunk(frame)
        }
    }

    fun flushPreRoll() {
        val socket = ws ?: return
        if (!socket.isSessionReady()) return
        val frames = synchronized(preRollLock) {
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
        sendFlushedAudioBatch(frames)
    }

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

    fun clearPendingAudio(@Suppress("UNUSED_PARAMETER") reason: String = "manual") {
        clearPreRoll()
    }

    /** সার্ভার-সাইড VAD ব্যবহার করায় এটি নিরাপদ no-op। */
    fun sendAudioStreamEnd() {
        ws?.sendAudioStreamEnd()
    }

    fun sendSilenceChunk() {
        ws?.sendAudioChunk(SILENCE_CHUNK_20MS)
    }

    fun sendImageFrame(jpegBytes: ByteArray): Boolean = ws?.sendImageFrame(jpegBytes) == true

    fun sendUserImageTurn(jpegBytes: ByteArray, prompt: String? = null): Boolean =
        ws?.sendUserImageTurn(jpegBytes, prompt) == true

    fun sendHistoryContext(messages: List<ChatMessage>) {
        ws?.sendHistoryContext(messages)
    }

    fun sendHiddenSystemEvent(eventText: String) {
        ws?.sendHiddenSystemEvent(eventText)
    }

    fun sendUserText(text: String) {
        ws?.sendUserText(text)
    }

    fun sendToolResponses(responses: List<FunctionResponse>) {
        ws?.sendToolResponses(responses.map { Triple(it.id, it.name, it.response) })
    }

    fun close() {
        val old = ws
        ws = null
        clearPreRoll()
        old?.disconnect()
    }

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    companion object {
        private const val TAG = "VoiceEngineAdapter"
        private const val PRE_ROLL_TTL_MS = 4_000L
        private const val MAX_PRE_ROLL_FRAMES = 200 // ~4s @ 20ms per chunk
        private val SILENCE_CHUNK_20MS = ByteArray(640) // 20ms @ 16kHz mono PCM16

        fun temperatureForPersonality(personality: Personality): Double =
            GeminiLiveWebSocket.temperatureForPersonality(personality)

        fun buildToolsArray(tools: JSONArray, enableGoogleSearch: Boolean): JSONArray =
            GeminiLiveWebSocket.buildToolsArray(tools, enableGoogleSearch)

        fun buildImageFrameJson(base64Jpeg: String): String =
            GeminiLiveWebSocket.buildImageFrameJson(base64Jpeg)

        fun buildImageTurnJson(base64Jpeg: String, prompt: String? = null): String =
            GeminiLiveWebSocket.buildImageTurnJson(base64Jpeg, prompt)
    }
}
