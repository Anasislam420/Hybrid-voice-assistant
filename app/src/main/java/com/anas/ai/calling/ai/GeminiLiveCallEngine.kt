package com.anas.ai.calling.ai

import android.util.Log
import com.anas.ai.calling.audio.SpeakerCallAudioListener
import com.anas.ai.calling.core.AssistantSessionCoordinator
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.voice.LiveEvent
import com.anas.ai.voice.VoiceEngineAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONArray

/**
 * Reuses ANAS AI's VoiceEngineAdapter (GeminiLiveWebSocket), SecureKeyStore, and OkHttpClient
 * to run a dedicated, single-owner AI Calling conversation over the speakerphone audio bridge.
 */
class GeminiLiveCallEngine(
    private val http: OkHttpClient,
    private val keyStore: SecureKeyStore,
    private val audioListener: SpeakerCallAudioListener,
    private val config: CallingConfiguration,
    private val sessionCoordinator: AssistantSessionCoordinator,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val client = VoiceEngineAdapter(http)
    val speechController = CallSpeechController(config)

    private val _geminiConnectionStatus = MutableStateFlow("Idle")
    val geminiConnectionStatus: StateFlow<String> = _geminiConnectionStatus.asStateFlow()

    private var eventJob: Job? = null
    private var active = false
    private var currentApp: SupportedCallingApp = SupportedCallingApp.WHATSAPP
    private var currentContactName: String? = null
    private var reconnectAttempts = 0

    interface CallEngineListener {
        fun onCallEngineState(state: CallState)
        fun onPolicySignal(signal: PolicySignal, transcript: String)
        fun onTranscriptTurn(isUser: Boolean, text: String)
        fun onEngineError(reason: String)
    }

    @Volatile
    private var listener: CallEngineListener? = null

    fun setListener(l: CallEngineListener?) {
        listener = l
    }

    fun startCallConversation(
        app: SupportedCallingApp,
        contactDisplayName: String?
    ): Boolean {
        val apiKey = keyStore.apiKey
        if (apiKey.isNullOrBlank()) {
            _geminiConnectionStatus.value = "API Key Missing"
            listener?.onEngineError("Gemini API key is not configured")
            return false
        }

        // Prevent duplicate Live sessions: yield ownership from regular assistant voice session
        sessionCoordinator.acquireCallingOwnership()

        active = true
        reconnectAttempts = 0
        currentApp = app
        currentContactName = contactDisplayName
        speechController.onSessionStarted()

        eventJob?.cancel()
        eventJob = scope.launch {
            client.events.collect { handleLiveEvent(it) }
        }

        val prompt = CallPromptBuilder.build(app, contactDisplayName, config)
        val model = keyStore.model
        val voice = keyStore.personality.voice
        _geminiConnectionStatus.value = "Connecting ($model)"
        client.connect(apiKey, model, prompt, JSONArray(), voice)
        return true
    }

    private fun handleLiveEvent(event: LiveEvent) {
        if (!active) return
        when (event) {
            LiveEvent.Connected -> {
                reconnectAttempts = 0
                _geminiConnectionStatus.value = "Connected"
                val micOk = audioListener.start(
                    scope = scope,
                    onForwardMicPcm16k = { pcm -> client.sendAudio(pcm) },
                    onBargeIn = { listener?.onCallEngineState(CallState.LISTENING) },
                    onAudioError = { err ->
                        Log.w(TAG, "Audio error during call: $err")
                        listener?.onEngineError(err)
                    }
                )
                if (!micOk) {
                    stop()
                    listener?.onCallEngineState(CallState.AUDIO_UNAVAILABLE)
                    return
                }
                if (config.remoteIdentityDisclosureEnabled && !speechController.identityDisclosed) {
                    listener?.onCallEngineState(CallState.DISCLOSING_IDENTITY)
                } else {
                    listener?.onCallEngineState(CallState.LISTENING)
                }
            }
            is LiveEvent.Audio -> {
                if (config.remoteIdentityDisclosureEnabled && !speechController.identityDisclosed) {
                    speechController.onAiDisclosureSpoken()
                    listener?.onCallEngineState(CallState.DISCLOSING_IDENTITY)
                } else {
                    listener?.onCallEngineState(CallState.AI_SPEAKING)
                }
                audioListener.playAiAudio(event.pcm)
            }
            LiveEvent.Interrupted -> {
                audioListener.flushPlayback()
                listener?.onCallEngineState(CallState.LISTENING)
            }
            LiveEvent.TurnComplete -> {
                scope.launch {
                    while (active && audioListener.pendingPlaybackMs() > 0) {
                        delay(50)
                    }
                    delay(200)
                    audioListener.notifyAiPlaybackFinished()
                    if (active) {
                        listener?.onCallEngineState(speechController.nextStateAfterAiSpeechFinished())
                    }
                }
            }
            is LiveEvent.InputText -> {
                listener?.onTranscriptTurn(isUser = true, text = event.text)
                val sig = speechController.onTranscriptReceived(event.text)
                if (sig != PolicySignal.NONE) {
                    listener?.onPolicySignal(sig, event.text)
                }
            }
            is LiveEvent.OutputText -> {
                listener?.onTranscriptTurn(isUser = false, text = event.text)
            }
            LiveEvent.GoAway -> {
                if (active) {
                    _geminiConnectionStatus.value = "Reconnecting"
                    client.close()
                    attemptReconnect()
                }
            }
            is LiveEvent.Closed -> {
                if (!active) return
                if (event.fatal) {
                    _geminiConnectionStatus.value = "Failed (${event.code})"
                    listener?.onEngineError("Gemini Live closed (${event.code}): ${event.reason}")
                } else {
                    _geminiConnectionStatus.value = "Disconnected — retrying"
                    attemptReconnect()
                }
            }
            is LiveEvent.ToolCall -> {
                // Calling agent intentionally uses an empty tool array for call safety
            }
        }
    }

    private fun attemptReconnect() {
        if (!active || reconnectAttempts >= MAX_RECONNECTS) {
            _geminiConnectionStatus.value = "Disconnected"
            listener?.onEngineError("Network connection lost during call")
            return
        }
        reconnectAttempts++
        scope.launch {
            delay(1000L * reconnectAttempts)
            if (!active) return@launch
            val apiKey = keyStore.apiKey ?: return@launch
            val prompt = CallPromptBuilder.build(currentApp, currentContactName, config)
            client.connect(apiKey, keyStore.model, prompt, JSONArray(), keyStore.personality.voice)
        }
    }

    fun stop() {
        active = false
        eventJob?.cancel()
        eventJob = null
        client.close()
        audioListener.stop()
        speechController.reset()
        sessionCoordinator.releaseCallingOwnership()
        _geminiConnectionStatus.value = "Idle"
    }

    companion object {
        private const val TAG = "GeminiLiveCallEngine"
        private const val MAX_RECONNECTS = 3
    }
}
