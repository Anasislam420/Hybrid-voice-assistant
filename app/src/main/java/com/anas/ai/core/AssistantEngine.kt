package com.anas.ai.core

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.anas.ai.R
import com.anas.ai.audio.AdaptiveMicNoiseGate
import com.anas.ai.audio.AudioFrame
import com.anas.ai.audio.AudioPlayer
import com.anas.ai.audio.AudioRecorder
import com.anas.ai.audio.BeruBgmController
import com.anas.ai.audio.BeruSfxController
import com.anas.ai.audio.DualEchoCanceller
import com.anas.ai.audio.MicNoiseGateLevel
import com.anas.ai.audio.SileroVadRunner
import com.anas.ai.audio.SmartTurnDetector
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.automation.AutomationCoordinator
import com.anas.ai.automation.ToolDispatcher
import com.anas.ai.gemini.FunctionResponse
import com.anas.ai.gemini.GeminiLiveClient
import com.anas.ai.gemini.LiveEvent
import com.anas.ai.girlfriend.GirlfriendVoiceHumanizer
import com.anas.ai.root.RootCapabilityChecker
import com.anas.ai.root.RootCommandExecutor
import com.anas.ai.wakeword.AdaptiveEnergyGate
import com.anas.ai.wakeword.WakeWordEngine
import com.anas.ai.wakeword.WakeWordHubController
import com.anas.ai.wakeword.WakeWordModelResolver
import com.anas.ai.wakeword.WakeWordSessionState
import com.anas.ai.wakeword.ZeroDropHandoffManager
import com.anas.ai.voiceid.LiveSpeakerGate
import com.anas.ai.voiceid.OwnerVoiceStore
import com.anas.ai.voiceid.SpeakerGateStatus
import com.anas.ai.voiceid.SpeakerGateUiState
import com.anas.ai.voiceid.SpeakerModelRunner
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * সেশনের কেন্দ্র: Gemini Live সংযোগ, মাইক/স্পিকার, অবস্থা (state), পুনঃসংযোগ, barge-in ও টুল কল।
 * Application-স্কোপে থাকে, তাই অ্যাপ ব্যাকগ্রাউন্ডে গেলেও (ফোরগ্রাউন্ড সার্ভিসসহ) সেশন চলতে পারে।
 */
class AssistantEngine(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        })
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    val store = SecureKeyStore(app)
    val globalMemory = GlobalUserMemory(app)
    val repo = ConversationRepository(app, initialModeId = store.personality.key)
    val rootChecker = RootCapabilityChecker()
    private val rootExecutor = RootCommandExecutor()
    val coordinator = AutomationCoordinator(app, rootChecker, rootExecutor, store, globalMemory, http) { requestConfirmation(it) }

    private val client = GeminiLiveClient(http)
    private val recorder = AudioRecorder()
    private val dualEchoCanceller = DualEchoCanceller()
    private val smartTurnDetector = SmartTurnDetector(SileroVadRunner(app))
    val micNoiseGate = AdaptiveMicNoiseGate(store.micNoiseGateLevel, hangoverMs = LIVE_NOISE_GATE_HANGOVER_MS)
    private val player = AudioPlayer(
        onLevel = { lvl -> if (_state.value == AssistantState.SPEAKING) _level.value = lvl },
        onRenderPcm24k = { pcm24k -> dualEchoCanceller.onPlaybackChunk24k(pcm24k, SystemClock.elapsedRealtime()) }
    )

    private val _state = MutableStateFlow(AssistantState.OFFLINE)
    val state: StateFlow<AssistantState> = _state.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _error.asStateFlow()
    private val _confirmation = MutableStateFlow<Confirmation?>(null)
    val confirmation: StateFlow<Confirmation?> = _confirmation.asStateFlow()
    private val _isMicMuted = MutableStateFlow(false)
    val isMicMuted: StateFlow<Boolean> = _isMicMuted.asStateFlow()
    private val _wakeWordState = MutableStateFlow(WakeWordSessionState.OFF)
    val wakeWordState: StateFlow<WakeWordSessionState> = _wakeWordState.asStateFlow()
    private val _wakeWordPausedForCall = MutableStateFlow(false)
    val wakeWordPausedForCall: StateFlow<Boolean> = _wakeWordPausedForCall.asStateFlow()
    private val _activePersonality = MutableStateFlow(store.personality)
    val activePersonality: StateFlow<Personality> = _activePersonality.asStateFlow()

    @Volatile private var pendingSwitchGreeting: Personality? = null
    @Volatile private var pendingSessionGreeting: Personality? = null
    @Volatile private var sessionGreetingSent = false
    @Volatile private var pendingVisionFrame: ByteArray? = null
    @Volatile private var pendingVisionPrompt: String? = null
    private val voiceUtteranceBuffer = StringBuilder()
    private val autoMemoryBuffer = StringBuilder()
    @Volatile private var lastVoiceSwitchMs = 0L
    private val beruBgm = BeruBgmController(app, scope)
    private val beruSfx = BeruSfxController(app)
    private val beruOutputTurnBuffer = StringBuilder()
    private val girlfriendOutputTurnBuffer = StringBuilder()
    private val _beruDramaticCue = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val beruDramaticCue: SharedFlow<Unit> = _beruDramaticCue.asSharedFlow()
    @Volatile private var beruIdleCountInSession = 0

    val ownerVoiceStore = OwnerVoiceStore(app)
    val speakerModelRunner = SpeakerModelRunner(app)
    val liveSpeakerGate = LiveSpeakerGate(ownerVoiceStore, speakerModelRunner, scope)
    val speakerGateStatus: StateFlow<SpeakerGateStatus> = liveSpeakerGate.status
    private val wakeVerifyPending = AtomicBoolean(false)

    private val handoffManager = ZeroDropHandoffManager(
        onStateChanged = { nextState ->
            _wakeWordState.value = nextState
            VoiceService.refreshNotification(app)
        }
    )
    private var wakeWordEngine: WakeWordEngine? = null
    private var wakeWordHub: WakeWordHubController? = null
    @Volatile private var wakeWordEnabled = false
    @Volatile private var suppressWakeUntilMs = 0L
    private var connectTimeoutJob: Job? = null
    private var handoffExpiryJob: Job? = null
    private var retryNoticeClearJob: Job? = null
    @Volatile private var handoffRetryBannerActive = false
    private var recordingCallbackRegistered = false

    private val audioRecordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            if (!wakeWordEnabled) return
            val mySessionId = recorder.activeAudioSessionId
            val externalActive = configs?.any { cfg ->
                cfg.clientAudioSessionId != mySessionId
            } ?: false
            val am = app.getSystemService(AudioManager::class.java)
            val inCallMode = am != null && (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION)

            if ((externalActive || inCallMode) && !sessionActive) {
                pauseWakeWordForCall()
            } else if (!externalActive && !inCallMode && _wakeWordPausedForCall.value) {
                resumeWakeWordAfterCall()
            }
        }
    }

    fun toggleMicMute(): Boolean {
        val next = !_isMicMuted.value
        _isMicMuted.value = next
        if (next) {
            _level.value = 0f
        }
        syncBeruBgmDucking()
        return next
    }

    fun setMicMuted(muted: Boolean) {
        _isMicMuted.value = muted
        if (muted) {
            _level.value = 0f
        }
        syncBeruBgmDucking()
    }

    @Volatile private var sessionActive = false
    @Volatile private var spoke = false
    @Volatile private var lastVoice = 0L
    @Volatile private var lastUserActivityMs = 0L
    @Volatile private var idleTriggeredForTurn = false
    @Volatile private var historyInjectedForSession = false
    @Volatile private var hasFreshUserTurnInSession = false
    private var bargeCount = 0
    @Volatile private var headset = false
    private var attempts = 0
    @Volatile private var quotaFallbackModelOverride: String? = null
    private val reconnectingGuard = AtomicBoolean(false)
    @Volatile private var pendingReconnectSignal: CompletableDeferred<Boolean>? = null
    private var reconnectJob: Job? = null
    private var idleTimerJob: Job? = null
    private var turnCompleteJob: Job? = null

    init {
        scope.launch { client.events.collect { handle(it) } }
        scope.launch {
            // স্মার্ট অন-ডিভাইস Turn Detection (~280–480ms অ্যাডাপ্টিভ বিরতি, 30ms দ্রুত পোলিং)
            while (true) {
                delay(30)
                if (sessionActive && _state.value == AssistantState.LISTENING && spoke) {
                    val decision = smartTurnDetector.evaluateTurnEnd(SystemClock.elapsedRealtime())
                    if (decision.shouldTriggerThink) {
                        VoiceLatencyTracker.onClientSilenceDetected(decision.silenceDurationMs)
                        _state.value = AssistantState.THINKING
                    }
                }
            }
        }
    }

    // ---------- সেশন নিয়ন্ত্রণ ----------

    fun startSession() {
        if (sessionActive) return
        val ac = (app as? com.anas.ai.AnasApp)?.accessController
        if (ac != null && ac.decision.value !is com.anas.ai.access.AccessDecision.Allow) {
            _error.value = "অ্যাক্সেস বা সাইন-ইন যাচাই সম্পন্ন না হওয়া পর্যন্ত ভয়েস সেশন বন্ধ রয়েছে।"
            return
        }
        ac?.analytics?.logVoiceSession("manual_start", store.personality.key)
        if (store.apiKey == null) { _error.value = app.getString(R.string.err_no_key); return }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _error.value = app.getString(R.string.err_no_mic); return
        }
        _error.value = null
        handoffRetryBannerActive = false
        retryNoticeClearJob?.cancel()
        reconnectJob?.cancel()
        reconnectingGuard.set(false)
        pendingReconnectSignal?.cancel()
        pendingReconnectSignal = null
        sessionActive = true
        attempts = 0
        historyInjectedForSession = false
        hasFreshUserTurnInSession = false
        sessionGreetingSent = false
        if (pendingSwitchGreeting == null &&
            (store.personality == Personality.ASSISTANT ||
                store.personality == Personality.ROOT_PRO ||
                store.personality == Personality.COMIC)
        ) {
            pendingSessionGreeting = store.personality
        }
        idleTriggeredForTurn = false
        lastUserActivityMs = SystemClock.elapsedRealtime()
        voiceUtteranceBuffer.setLength(0)
        autoMemoryBuffer.setLength(0)
        client.resumptionHandle = null
        smartTurnDetector.reset()
        micNoiseGate.resetTurn()
        dualEchoCanceller.onPlaybackFlushed()
        val tapPreRoll = if (wakeWordEnabled) recorder.ringBuffer.readLastBytes(MANUAL_PREROLL_BYTES) else ByteArray(0)
        handoffManager.startManualConnecting(tapPreRoll)
        VoiceService.start(app)
        VoiceService.cancelDeadMicNotification(app)
        routeToSpeaker()
        liveSpeakerGate.resetForNewSession()
        liveSpeakerGate.warmUpIfEnabled()
        player.setBeruVoiceEffectEnabled(store.personality == Personality.BERU)
        configureGirlfriendVoiceHumanization(store.personality == Personality.GIRLFRIEND)
        if (store.personality == Personality.BERU) {
            beruSfx.prepareIfAvailable()
        } else {
            beruSfx.release()
        }
        player.start(scope, speakerDevice)
        // Zero-drop handoff: WebSocket কানেক্ট হওয়ার আগেই Shared Mic Hub চালু করে বাফারিং শুরু করা
        if (!startMicHub()) {
            stopSession(app.getString(R.string.err_mic_init))
            return
        }
        startConnectTimeoutWatchdog()
        scope.launch { connect() }
    }

    /**
     * ধাপ ৩: ওয়েক-ওয়ার্ড লিসেনিং চালু করা (OFF -> LISTENING)।
     * ওয়েকের আগে কোনো অডিও নেটওয়ার্কে পাঠানো বা ডিস্কে সেভ করা হয় না।
     */
    fun enableWakeWordListening(customEngine: WakeWordEngine? = null, persist: Boolean = true): Boolean {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _error.value = app.getString(R.string.err_no_mic)
            return false
        }
        val ac = (app as? com.anas.ai.AnasApp)?.accessController
        if (ac != null && ac.decision.value !is com.anas.ai.access.AccessDecision.Allow) {
            return false
        }
        val cfg = com.anas.ai.wakeword.WakeWordConfig(
            threshold = store.wakeWordThreshold,
            consecutiveFrames = 1
        )
        val eng = customEngine ?: wakeWordEngine ?: WakeWordModelResolver.createEngineIfAvailable(app, cfg)
        if (eng == null || !eng.isReady) {
            _error.value = "Wake-word model not found (hey_anas.tflite)"
            return false
        }
        wakeWordEngine = eng
        wakeWordEnabled = true
        _wakeWordPausedForCall.value = false
        if (persist) store.wakeWordEnabled = true

        val gate = AdaptiveEnergyGate(baseThresholdRms = store.wakeWordGateThreshold)
        val hub = WakeWordHubController(recorder, eng, gate, enableBeepOnDetect = false)
        wakeWordHub = hub

        eng.start(
            onDetected = { det -> onWakeWordDetected(det.modelName, det.score) }
        )

        registerAudioRecordingCallbackIfNeeded()

        if (!sessionActive) {
            handoffManager.startListening()
        }
        if (!startMicHub(MediaRecorder.AudioSource.VOICE_COMMUNICATION)) {
            wakeWordEnabled = false
            handoffManager.stopAll()
            _error.value = app.getString(R.string.err_mic_init)
            return false
        }
        VoiceService.start(app)
        VoiceService.refreshNotification(app)
        return true
    }

    fun disableWakeWordListening(persist: Boolean = true) {
        wakeWordEnabled = false
        _wakeWordPausedForCall.value = false
        if (persist) store.wakeWordEnabled = false
        unregisterAudioRecordingCallback()
        wakeWordEngine?.stop()
        wakeWordHub = null
        if (!sessionActive) {
            recorder.stop()
            handoffManager.stopAll()
            VoiceService.stop(app)
        } else {
            VoiceService.refreshNotification(app)
        }
    }

    fun updateWakeWordThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(0.10f, 0.90f)
        store.wakeWordThreshold = clamped
        (wakeWordEngine as? com.anas.ai.wakeword.OpenWakeWordEngine)?.setThreshold(clamped)
    }

    fun updateMicNoiseGateLevel(level: MicNoiseGateLevel) {
        store.micNoiseGateLevel = level
        micNoiseGate.level = level
    }

    fun reloadWakeWordModel(): Boolean {
        val wasEnabled = wakeWordEnabled || store.wakeWordEnabled
        wakeWordEngine?.close()
        wakeWordEngine = null
        wakeWordHub = null
        return if (wasEnabled) enableWakeWordListening(persist = false) else WakeWordModelResolver.resolveClassifier(app) != null
    }

    /**
     * ফোন কল বা অন্য কোনো অ্যাপ (যেমন CallAudioRecorder) মাইক নিলে ওয়েক-ওয়ার্ড পজ করে।
     */
    fun pauseWakeWordForCall() {
        if (!wakeWordEnabled || _wakeWordPausedForCall.value) return
        Log.i("AssistantEngine", "Pausing wake-word: external mic / call active")
        _wakeWordPausedForCall.value = true
        wakeWordEngine?.stop()
        if (!sessionActive) {
            recorder.stop()
        }
        VoiceService.refreshNotification(app)
    }

    /**
     * কল বা অন্য অ্যাপের মাইক ব্যবহার শেষ হলে ওয়েক-ওয়ার্ড পুনরায় চালু করে।
     */
    fun resumeWakeWordAfterCall() {
        if (!wakeWordEnabled || !_wakeWordPausedForCall.value) return
        Log.i("AssistantEngine", "Resuming wake-word after call / external mic release")
        _wakeWordPausedForCall.value = false
        if (!sessionActive) {
            enableWakeWordListening(persist = false)
        }
    }

    private fun registerAudioRecordingCallbackIfNeeded() {
        if (recordingCallbackRegistered) return
        try {
            val am = app.getSystemService(AudioManager::class.java) ?: return
            am.registerAudioRecordingCallback(audioRecordingCallback, Handler(Looper.getMainLooper()))
            recordingCallbackRegistered = true
        } catch (_: Throwable) {}
    }

    private fun unregisterAudioRecordingCallback() {
        if (!recordingCallbackRegistered) return
        try {
            app.getSystemService(AudioManager::class.java)?.unregisterAudioRecordingCallback(audioRecordingCallback)
        } catch (_: Throwable) {}
        recordingCallbackRegistered = false
    }

    private fun onWakeWordDetected(modelName: String, score: Float) {
        if (!wakeWordEnabled || sessionActive || _wakeWordPausedForCall.value) return
        if (SystemClock.elapsedRealtime() < suppressWakeUntilMs) return
        if (store.apiKey == null) {
            _error.value = app.getString(R.string.err_no_key)
            return
        }
        val preRoll = recorder.ringBuffer.readLastBytes(ZeroDropHandoffManager.WAKE_PREROLL_BYTES)
        if (liveSpeakerGate.isLockActive()) {
            if (!wakeVerifyPending.compareAndSet(false, true)) return
            val verifyAudio = recorder.ringBuffer.readLastBytes(SpeakerModelRunner.INPUT_BYTES)
            scope.launch(Dispatchers.Default) {
                try {
                    val isOwner = liveSpeakerGate.verifyPreRollForWakeWord(verifyAudio)
                    if (isOwner && wakeWordEnabled && !sessionActive && !_wakeWordPausedForCall.value) {
                        val latestPreRoll = recorder.ringBuffer.readLastBytes(ZeroDropHandoffManager.WAKE_PREROLL_BYTES)
                        startWakeHandoffSession(modelName, score, latestPreRoll)
                    } else if (!isOwner) {
                        wakeWordEngine?.reset()
                    }
                } finally {
                    wakeVerifyPending.set(false)
                }
            }
            return
        }
        startWakeHandoffSession(modelName, score, preRoll)
    }

    private fun startWakeHandoffSession(modelName: String, score: Float, preRoll: ByteArray) {
        // DETECTED: মাইক বন্ধ বা রিস্টার্ট না করেই রিং বাফারের ~1.5s অডিওসহ হ্যান্ডঅফ বাফারিং শুরু
        if (!handoffManager.onWakeWordDetected(preRoll)) return

        _error.value = null
        handoffRetryBannerActive = false
        retryNoticeClearJob?.cancel()
        reconnectJob?.cancel()
        reconnectingGuard.set(false)
        pendingReconnectSignal?.cancel()
        pendingReconnectSignal = null
        sessionActive = true
        attempts = 0
        historyInjectedForSession = false
        hasFreshUserTurnInSession = false
        pendingSessionGreeting = null
        sessionGreetingSent = true
        idleTriggeredForTurn = false
        lastUserActivityMs = SystemClock.elapsedRealtime()
        voiceUtteranceBuffer.setLength(0)
        autoMemoryBuffer.setLength(0)
        client.resumptionHandle = null
        repo.addSystem("🎙 ওয়েক-ওয়ার্ড ($modelName: ${"%.2f".format(score)})")

        routeToSpeaker()
        smartTurnDetector.reset()
        micNoiseGate.resetTurn()
        micNoiseGate.seedFromWakePreRollRms(AudioRecorder.rawRms(preRoll), SystemClock.elapsedRealtime())
        dualEchoCanceller.onPlaybackFlushed()
        liveSpeakerGate.warmUpIfEnabled()
        player.setBeruVoiceEffectEnabled(store.personality == Personality.BERU)
        configureGirlfriendVoiceHumanization(store.personality == Personality.GIRLFRIEND)
        if (store.personality == Personality.BERU) {
            beruSfx.prepareIfAvailable()
        } else {
            beruSfx.release()
        }
        player.start(scope, speakerDevice)
        startConnectTimeoutWatchdog()
        scope.launch { connect() }
    }

    private fun startConnectTimeoutWatchdog() {
        connectTimeoutJob?.cancel()
        handoffExpiryJob?.cancel()
        handoffExpiryJob = scope.launch {
            delay(ZeroDropHandoffManager.MAX_BUFFER_DURATION_MS)
            if (sessionActive && handoffManager.state == WakeWordSessionState.CONNECTING) {
                handoffManager.forceDiscardBuffer()
                client.clearPreRoll()
                notifyHandoffExpiredToUser()
            }
        }
        connectTimeoutJob = scope.launch {
            delay(ZeroDropHandoffManager.CONNECT_TIMEOUT_MS)
            if (sessionActive && handoffManager.state == WakeWordSessionState.CONNECTING) {
                val diag = client.lastDiagnosticError
                val timeoutSec = ZeroDropHandoffManager.CONNECT_TIMEOUT_MS / 1000
                val msg = if (!diag.isNullOrBlank()) {
                    "সংযোগ টাইমআউট (${timeoutSec}s) — $diag"
                } else {
                    "সংযোগ টাইমআউট (${timeoutSec}s) — নেটওয়ার্ক বা সার্ভার থেকে সাড়া আসেনি"
                }
                handleHandoffFailureOrTimeout(msg)
            }
        }
    }

    private fun notifyHandoffExpiredToUser() {
        handoffRetryBannerActive = true
        _error.value = RETRY_SPEAK_PROMPT_BN
        playShortRetryTone()
        retryNoticeClearJob?.cancel()
        retryNoticeClearJob = scope.launch {
            delay(4_500L)
            if (handoffRetryBannerActive && _error.value == RETRY_SPEAK_PROMPT_BN) {
                handoffRetryBannerActive = false
                _error.value = null
            }
        }
    }

    private fun playShortRetryTone() {
        scope.launch(Dispatchers.Default) {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
                delay(220L)
                tg.release()
            }
        }
    }

    private fun handleHandoffFailureOrTimeout(reason: String) {
        connectTimeoutJob?.cancel()
        handoffExpiryJob?.cancel()
        retryNoticeClearJob?.cancel()
        handoffRetryBannerActive = false
        reconnectJob?.cancel()
        reconnectingGuard.set(false)
        pendingReconnectSignal?.cancel()
        pendingReconnectSignal = null
        idleTimerJob?.cancel()
        sessionActive = false
        repo.flush(sealTurn = true, awaitDisk = false)
        client.close()
        player.stop()
        releaseSpeaker()
        spoke = false
        _level.value = 0f
        _state.value = AssistantState.OFFLINE
        _error.value = reason
        handoffManager.onConnectionFailedOrTimeout(reason, resumeListening = wakeWordEnabled)
        if (wakeWordEnabled) {
            wakeWordHub?.gate?.reset()
            wakeWordEngine?.reset()
        } else {
            recorder.stop()
            VoiceService.stop(app)
        }
    }

    /**
     * Dead Mic ডিটেকশন বা ইউজার ট্যাপের পর ফোরগ্রাউন্ড থেকে মাইক্রোফোন রিস্টার্ট (re-arm) করে।
     */
    fun rearmMic() {
        VoiceService.cancelDeadMicNotification(app)
        if (!sessionActive && !wakeWordEnabled) {
            startSession()
            return
        }
        recorder.stop()
        if (!startMicHub(MediaRecorder.AudioSource.VOICE_COMMUNICATION)) {
            stopSession(app.getString(R.string.err_mic_init))
        }
    }

    private fun startMicHub(
        audioSource: Int = MediaRecorder.AudioSource.VOICE_COMMUNICATION
    ): Boolean = recorder.startHub(
        scope = scope,
        audioSource = audioSource,
        onDeadMic = { VoiceService.notifyDeadMic(app) },
        onFrame = ::onMicFrame
    )

    /**
     * মোড পরিবর্তন ও সম্পূর্ণ কনটেক্সট আইসোলেশন:
     * ১. সক্রিয় WebSocket সেশন ও resumptionHandle রিসেট করে যাতে আগের মোডের কনটেক্সট না ছড়ায়।
     * ২. UI তালিকা তৎক্ষণাৎ খালি করে শুধুমাত্র নতুন modeId-এর চ্যাট ইতিহাস লোড করে।
     * ৩. আগে সেশন চালু থাকলে নতুন মোডের systemInstruction ও ইতিহাস নিয়ে পুনরায় শুরু করে।
     */
    fun switchMode(newPersonality: Personality, greetAfterSwitch: Boolean = false) {
        val prevPersonality = store.personality
        val wasActive = sessionActive
        store.personality = newPersonality
        _activePersonality.value = newPersonality
        voiceUtteranceBuffer.setLength(0)
        beruOutputTurnBuffer.setLength(0)
        girlfriendOutputTurnBuffer.setLength(0)
        beruIdleCountInSession = 0
        idleTimerJob?.cancel()
        if (wasActive) {
            stopSession()
        }
        client.resumptionHandle = null
        repo.switchMode(newPersonality.key)
        val isBeru = newPersonality == Personality.BERU
        player.setBeruVoiceEffectEnabled(isBeru)
        configureGirlfriendVoiceHumanization(newPersonality == Personality.GIRLFRIEND)
        if (isBeru) {
            beruSfx.prepareIfAvailable()
            beruBgm.startIfAvailable(initiallyDucked = (wasActive || greetAfterSwitch) && !_isMicMuted.value)
        } else {
            beruSfx.release()
            if (prevPersonality == Personality.BERU) {
                beruBgm.fadeOutAndStop()
            }
        }
        if (wasActive || greetAfterSwitch) {
            pendingSwitchGreeting = if (greetAfterSwitch) newPersonality else null
            scope.launch {
                if (wasActive) delay(350)
                startSession()
            }
        }
    }

    /** বিরু এন্ট্রি ভিডিও সাউন্ডসহ চলার সময় BGM সাপ্রেস করে এবং শেষে/অনুপস্থিত থাকলে BGM চালু করে। */
    fun setBeruEntryVideoPlaying(playing: Boolean) {
        beruBgm.setSuppressed(playing)
        if (!playing && store.personality == Personality.BERU) {
            val duck = sessionActive && (!_isMicMuted.value || _state.value == AssistantState.SPEAKING)
            beruBgm.startIfAvailable(initiallyDucked = duck)
        }
    }

    fun pauseBeruBgmForLifecycle() {
        beruBgm.pauseForLifecycle()
    }

    fun resumeBeruBgmIfActive() {
        if (store.personality == Personality.BERU) {
            val duck = sessionActive && (!_isMicMuted.value || _state.value == AssistantState.SPEAKING)
            beruBgm.resumeForLifecycle(ducked = duck)
        }
    }

    /** মোড বদলালে নতুন প্রম্পট ও কণ্ঠ নিয়ে সেশন আবার শুরু করে। */
    fun restartSession() {
        if (!sessionActive) return
        stopSession()
        scope.launch {
            delay(400)
            startSession()
        }
    }

    fun stopSession(message: String? = null) {
        sessionActive = false
        quotaFallbackModelOverride = null
        coordinator.stopContinuousScroll("session_stopped")
        connectTimeoutJob?.cancel()
        handoffExpiryJob?.cancel()
        retryNoticeClearJob?.cancel()
        handoffRetryBannerActive = false
        reconnectJob?.cancel()
        reconnectingGuard.set(false)
        pendingReconnectSignal?.cancel()
        pendingReconnectSignal = null
        idleTimerJob?.cancel()
        turnCompleteJob?.cancel()
        pendingSessionGreeting = null
        sessionGreetingSent = false
        hasFreshUserTurnInSession = false
        repo.flush(sealTurn = true, awaitDisk = false)
        client.close()
        player.stop()
        releaseSpeaker()
        spoke = false
        _level.value = 0f
        _state.value = AssistantState.OFFLINE
        _confirmation.value?.result?.complete(false)
        repo.endTurn()
        voiceUtteranceBuffer.setLength(0)
        autoMemoryBuffer.setLength(0)
        beruOutputTurnBuffer.setLength(0)
        girlfriendOutputTurnBuffer.setLength(0)
        beruIdleCountInSession = 0
        pendingVisionFrame = null
        pendingVisionPrompt = null
        smartTurnDetector.reset()
        micNoiseGate.resetTurn()
        dualEchoCanceller.reset()
        liveSpeakerGate.resetForNewSession()
        syncBeruBgmDucking()
        if (wakeWordEnabled && !_wakeWordPausedForCall.value) {
            // সেশন শেষ হলেও ওয়েক-ওয়ার্ড লিসেনিংয়ের জন্য মাইক রিস্টার্ট না করে LISTENING-এ ফিরে যাওয়া
            suppressWakeUntilMs = SystemClock.elapsedRealtime() + POST_SPEECH_ECHO_SUPPRESS_MS
            handoffManager.onSessionEnded(resumeListening = true)
            wakeWordHub?.gate?.reset()
            wakeWordEngine?.reset()
        } else {
            recorder.stop()
            handoffManager.stopAll()
            if (!wakeWordEnabled) VoiceService.stop(app)
        }
        if (message != null) _error.value = message
    }

    fun closeAudioProcessors() {
        smartTurnDetector.close()
        dualEchoCanceller.close()
    }

    /** সার্ভিস বা অ্যাপ বন্ধের সময় চ্যাট মেমরি বাফার সাথে সাথে DB-তে ফ্লাশ করে। */
    fun flushChatOnServiceStop() {
        repo.flush(sealTurn = true, awaitDisk = true)
    }

    /** টেক্সট বার্তা পাঠানো ও সক্রিয় থাকলে লাইভ সেশনে ফরওয়ার্ড করা। */
    fun sendTextMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (coordinator.isContinuousScrollActive && com.anas.ai.automation.AutomationCoordinator.isStopScrollCommand(clean)) {
            coordinator.stopContinuousScroll("user_stop")
        }
        lastUserActivityMs = SystemClock.elapsedRealtime()
        idleTriggeredForTurn = false
        beruIdleCountInSession = 0

        val targetMode = VoiceModeSwitcher.detectTargetMode(clean)
        if (targetMode != null && targetMode != store.personality) {
            repo.stream(Role.USER, clean)
            repo.endTurn()
            switchMode(targetMode, greetAfterSwitch = true)
            return
        }

        repo.stream(Role.USER, clean)
        repo.endTurn()
        extractAutoMemoriesAsync(clean)
        if (sessionActive && client.isReady) {
            hasFreshUserTurnInSession = true
            client.sendUserText(clean)
        }
    }

    /** লাইভ ভয়েস সেশন সক্রিয় ও ঘোষণা পাঠানোর জন্য প্রস্তুত কি না। */
    fun isLiveAnnouncementReady(): Boolean = sessionActive && client.isReady

    /**
     * Creative Studio-এর মতো মডিউল থেকে বর্তমান সক্রিয় পারসোনা ভয়েসে সংক্ষিপ্ত অগ্রগতি ঘোষণা পাঠায়।
     * সক্রিয় বক্তৃতা (`SPEAKING`) চলাকালীন কখনোই বাধা দেয় না।
     */
    fun announceHiddenEvent(instruction: String): Boolean {
        if (!sessionActive || !client.isReady || instruction.isBlank()) return false
        if (_state.value == AssistantState.SPEAKING) return false
        client.sendHiddenSystemEvent(instruction)
        return true
    }

    /**
     * রিয়েল-টাইম ভিশন (~1 FPS ক্যামেরা বা স্ক্রিন ফ্রেম) নিরাপদভাবে লাইভ সেশনে পাঠায়।
     * সেশন কানেক্ট হতে থাকলে সর্বশেষ ফ্রেমটি বাফারে রেখে `setupComplete`-এর পর পাঠাবে।
     */
    fun sendVisionFrame(jpegBytes: ByteArray): Boolean {
        if (jpegBytes.isEmpty() || jpegBytes.size > MAX_VISION_FRAME_BYTES) return false
        lastUserActivityMs = SystemClock.elapsedRealtime()
        idleTriggeredForTurn = false
        return if (sessionActive && client.isReady) {
            client.sendImageFrame(jpegBytes)
        } else {
            pendingVisionFrame = jpegBytes
            false
        }
    }

    /**
     * স্থির ছবি (ক্যামেরা/গ্যালারি/স্ক্রিনশট) ও প্রশ্ন একসাথে পাঠায়।
     * সেশন অফলাইন থাকলে (এবং API কী থাকলে) স্বয়ংক্রিয়ভাবে ভয়েস সেশন চালু করে ফ্রেমটি পাঠাবে।
     */
    fun sendVisionSnapshotWithPrompt(
        jpegBytes: ByteArray,
        prompt: String,
        autoStartIfOffline: Boolean = true
    ): Boolean {
        val clean = prompt.trim()
        if (jpegBytes.isEmpty() || jpegBytes.size > MAX_VISION_FRAME_BYTES || clean.isEmpty()) return false
        lastUserActivityMs = SystemClock.elapsedRealtime()
        idleTriggeredForTurn = false
        beruIdleCountInSession = 0
        repo.stream(Role.USER, clean)
        repo.endTurn()
        extractAutoMemoriesAsync(clean)
        if (sessionActive && client.isReady) {
            pendingVisionFrame = null
            pendingVisionPrompt = null
            return client.sendUserImageTurn(jpegBytes, clean)
        }
        pendingVisionFrame = jpegBytes
        pendingVisionPrompt = clean
        if (autoStartIfOffline && !sessionActive && store.apiKey != null) {
            startSession()
        }
        return false
    }

    /** চ্যাট স্ক্রিন খুললে দীর্ঘ বিরতির পর প্রোঅ্যাক্টিভ গ্রিটিং ট্রিগার করে। */
    fun onChatScreenOpened() {
        if (!sessionActive || !client.isReady || _state.value != AssistantState.LISTENING || idleTriggeredForTurn) return
        val lastTs = repo.getLastInteractionTimestamp(store.personality.key) ?: return
        val gapMs = System.currentTimeMillis() - lastTs
        if (gapMs >= LONG_GAP_MS) {
            idleTriggeredForTurn = true
            val currentTime = SystemPromptBuilder.formatCurrentTime()
            val lastSeen = SystemPromptBuilder.formatLastSeenDuration(lastTs)
            val hour24 = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val dayPeriod = DeviceStatusProvider.resolveDayPeriodBn(hour24)
            val lastUser = repo.messages.value.lastOrNull { it.role == Role.USER }?.text
            val gfContext = if (store.personality == Personality.GIRLFRIEND) {
                " Day period: $dayPeriod | User name: ${globalMemory.userName} | Mood: ${GirlfriendVoiceHumanizer.resolveMoodContextBn(lastUser, hour24)}."
            } else ""
            client.sendHiddenSystemEvent(
                "[SYSTEM_EVENT: User just opened the chat after $lastSeen. Current time is $currentTime.$gfContext " +
                    "Proactively initiate a natural, caring, or playful conversation based on the time of day, gap duration, and user preferences.]"
            )
        }
    }

    private suspend fun connect() {
        try {
            val key = store.apiKey ?: return stopSession(app.getString(R.string.err_no_key))
            _state.value = AssistantState.CONNECTING
            val a11y = AutomationCapabilityChecker.isAccessibilityConnected() ||
                AutomationCapabilityChecker.isAccessibilityEnabled(app)
            val rootOn = store.rootEnabled && rootChecker.status == RootStatus.GRANTED
            val currentMode = store.personality
            val lastTs = repo.getLastInteractionTimestamp(currentMode.key)
            val lastSeenDuration = SystemPromptBuilder.formatLastSeenDuration(lastTs)
            val userName = globalMemory.userName
            val userPreferences = globalMemory.formatForPrompt()
            val memorySummary = if (currentMode == Personality.GIRLFRIEND) {
                val pm = (app as? com.anas.ai.AnasApp)?.proactiveManager
                val gfEngine = pm?.getOrCreateGirlfriendEngine()
                // গার্লফ্রেন্ড মোডের আচরণ ও প্রোঅ্যাক্টিভ লেভেল ইনবিল্ট কোডে অপ্টিমাইজড থাকে (সেটিংস থেকে কমানো/বাড়ানোর ঝামেলা ছাড়াই)
                gfEngine?.prefs?.let { gp ->
                    gp.proactiveConversationEnabled = true
                    gp.initiativeLevel = com.anas.ai.girlfriend.InitiativeLevel.HIGH
                    gp.quietTimeBehavior = com.anas.ai.girlfriend.QuietTimeBehavior.GENTLE_FOLLOWUP
                }
                val gfStore = gfEngine?.memory ?: com.anas.ai.girlfriend.GirlfriendMemoryStore(app)
                gfStore.getContextSummary(8)
            } else null
            val deviceSnapshot = DeviceStatusProvider.capture(app)
            val hour24 = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val lastUserText = repo.messages.value.lastOrNull { it.role == Role.USER }?.text
            val moodContext = if (currentMode == Personality.GIRLFRIEND) {
                GirlfriendVoiceHumanizer.resolveMoodContextBn(lastUserText, hour24)
            } else null
            val activeModel = quotaFallbackModelOverride ?: store.model
            client.connect(
                key, activeModel,
                SystemPromptBuilder.build(
                    personality = currentMode,
                    accessibilityOn = a11y,
                    rootOn = rootOn,
                    memorySummary = memorySummary,
                    userName = userName,
                    currentTime = deviceSnapshot.timeFormatted,
                    lastSeenDuration = lastSeenDuration,
                    userPreferences = userPreferences,
                    batteryPercent = deviceSnapshot.batteryPercent,
                    deviceStatusContext = deviceSnapshot.toPromptContextLine(),
                    dayPeriodBn = deviceSnapshot.dayPeriodBn,
                    userMoodContext = moodContext
                ),
                ToolDispatcher.declarations(rootOn),
                if (currentMode == Personality.GIRLFRIEND) store.girlfriendVoice else currentMode.voice,
                enableGoogleSearch = store.enableGoogleSearchGrounding,
                temperature = GeminiLiveClient.temperatureForPersonality(currentMode),
            )
        } catch (t: Throwable) {
            val reason = "সংযোগ শুরু করতে ত্রুটি: ${t.javaClass.simpleName}${t.message?.let { ": $it" }.orEmpty()}"
            if (handoffManager.state == WakeWordSessionState.CONNECTING) {
                handleHandoffFailureOrTimeout(reason)
            } else {
                stopSession(reason)
            }
        }
    }

    private fun syncBeruBgmDucking() {
        if (store.personality != Personality.BERU) return
        val activeMicOrVoice = sessionActive && (!_isMicMuted.value || _state.value == AssistantState.SPEAKING)
        beruBgm.updateDucking(activeMicOrVoice)
    }

    private fun startIdleTimer() {
        idleTimerJob?.cancel()
        idleTimerJob = scope.launch {
            while (sessionActive) {
                delay(1_000)
                val isBeru = store.personality == Personality.BERU
                if (isBeru) {
                    if (sessionActive && client.isReady && _state.value == AssistantState.LISTENING &&
                        !spoke && beruIdleCountInSession < MAX_BERU_IDLE_STREAK
                    ) {
                        val waitMs = beruIdleDelayMsForStreak(beruIdleCountInSession)
                        if (SystemClock.elapsedRealtime() - lastUserActivityMs >= waitMs) {
                            beruIdleCountInSession++
                            lastUserActivityMs = SystemClock.elapsedRealtime()
                            val status = DeviceStatusProvider.capture(app)
                            client.sendHiddenSystemEvent(
                                "[SYSTEM_EVENT: ব্যবহারকারী (তোমার রাজা/বস) কিছুক্ষণ ধরে নীরব আছেন। এখন তুমি বিরুর চরিত্রে সম্পূর্ণভাবে অভিনয় করে নিজে থেকেই কোনো একটি কাল্পনিক অ্যানিমে/শ্যাডো ওয়ার্ল্ডের ঘটনা " +
                                    "(যেমন: কোনো নতুন ডানজন গেট/রেইড খুলে গেছে, কোনো শত্রু সেনা সীমানায় ঢুকেছে, কোনো শক্তিশালী বস মন্সটারের আভাস পাওয়া গেছে, ইত্যাদি) " +
                                    "অথবা ফোনের অবস্থা/বসের উপস্থিতি নিয়ে ভয়ঙ্কর, নাটকীয় ও নতুন একটি প্রশ্ন করে নিজে থেকেই কথা শুরু করো। ${status.toIdleCheckInNote()}]"
                            )
                        }
                    }
                } else if (sessionActive && client.isReady && _state.value == AssistantState.LISTENING &&
                    !spoke && !idleTriggeredForTurn &&
                    SystemClock.elapsedRealtime() - lastUserActivityMs >= IDLE_TIMEOUT_MS
                ) {
                    idleTriggeredForTurn = true
                    val currentTime = SystemPromptBuilder.formatCurrentTime()
                    val hour24 = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                    val dayPeriod = DeviceStatusProvider.resolveDayPeriodBn(hour24)
                    val lastUser = repo.messages.value.lastOrNull { it.role == Role.USER }?.text
                    val gfContext = if (store.personality == Personality.GIRLFRIEND) {
                        " Day period: $dayPeriod | User name: ${globalMemory.userName} | Mood: ${GirlfriendVoiceHumanizer.resolveMoodContextBn(lastUser, hour24)}."
                    } else ""
                    client.sendHiddenSystemEvent(
                        "[SYSTEM_EVENT: User has been silent for a while. Current time is $currentTime.$gfContext " +
                            "Proactively initiate a natural, caring, or playful conversation based on the current time of day and user preferences.]"
                    )
                }
            }
        }
    }

    private fun scheduleReconnect() {
        if (!sessionActive) return
        if (!reconnectingGuard.compareAndSet(false, true)) return
        if (reconnectJob?.isActive == true) {
            reconnectingGuard.set(false)
            return
        }
        handoffExpiryJob?.cancel()
        repo.flush(sealTurn = false, awaitDisk = false)
        client.clearPendingAudio("scheduleReconnect")
        reconnectJob = scope.launch {
            try {
                while (sessionActive && attempts < MAX_ATTEMPTS) {
                    attempts++
                    _state.value = AssistantState.CONNECTING
                    delay(minOf(1000L shl (attempts - 1), 15_000L))
                    if (!sessionActive) return@launch
                    client.clearPendingAudio("reconnectAttempt_$attempts")
                    val signal = CompletableDeferred<Boolean>()
                    pendingReconnectSignal = signal
                    connect()
                    val connected = withTimeoutOrNull(ZeroDropHandoffManager.CONNECT_TIMEOUT_MS) { signal.await() } == true
                    if (pendingReconnectSignal === signal) {
                        pendingReconnectSignal = null
                    }
                    if (connected) return@launch
                }
                if (sessionActive) stopSession(app.getString(R.string.err_reconnect))
            } finally {
                pendingReconnectSignal = null
                reconnectingGuard.set(false)
            }
        }
    }

    // ---------- ইভেন্ট ----------

    private fun handle(e: LiveEvent) {
        when (e) {
            LiveEvent.Connected -> {
                connectTimeoutJob?.cancel()
                handoffExpiryJob?.cancel()
                attempts = 0
                pendingReconnectSignal?.complete(true)
                pendingReconnectSignal = null
                val bufferExpired = handoffManager.isBufferExpired ||
                    handoffManager.discardIfExpired() ||
                    client.discardPreRollIfExpired()
                if (bufferExpired) {
                    handoffManager.forceDiscardBuffer()
                    client.clearPreRoll()
                    if (!handoffRetryBannerActive) {
                        notifyHandoffExpiredToUser()
                    }
                } else {
                    handoffRetryBannerActive = false
                    retryNoticeClearJob?.cancel()
                    _error.value = null
                }
                if (!historyInjectedForSession) {
                    historyInjectedForSession = true
                    hasFreshUserTurnInSession = false
                    val recent = repo.getRecentHistory(store.personality.key, CONTEXT_HISTORY_LIMIT)
                    val filtered = VoiceModeSwitcher.filterHistoryForContext(recent, store.personality)
                    if (filtered.isNotEmpty()) {
                        client.sendHistoryContext(filtered)
                    }
                }
                val greetMode = pendingSwitchGreeting ?: pendingSessionGreeting
                var greetedNow = false
                if (!sessionGreetingSent && greetMode == store.personality) {
                    sessionGreetingSent = true
                    pendingSwitchGreeting = null
                    pendingSessionGreeting = null
                    greetedNow = true
                    client.sendHiddenSystemEvent(
                        VoiceModeSwitcher.switchGreetingPrompt(greetMode, globalMemory.userName)
                    )
                }
                // setupComplete-এর পর বাফারে জমা সমস্ত প্রি-রোল ও হ্যান্ডঅফ অডিও drop-oldest কিউতে না কেটে ক্রমানুসারে ফ্লাশ করা
                handoffManager.onSetupCompleteBatch { batch ->
                    if (!bufferExpired) {
                        client.sendFlushedAudioBatch(batch)
                    }
                }
                if (!bufferExpired) {
                    client.flushPreRoll()
                }
                val queuedVision = pendingVisionFrame
                val queuedVisionPrompt = pendingVisionPrompt
                if (queuedVision != null) {
                    pendingVisionFrame = null
                    pendingVisionPrompt = null
                    if (!queuedVisionPrompt.isNullOrBlank()) {
                        client.sendUserImageTurn(queuedVision, queuedVisionPrompt)
                    } else {
                        client.sendImageFrame(queuedVision)
                    }
                }
                lastUserActivityMs = SystemClock.elapsedRealtime()
                idleTriggeredForTurn = greetedNow
                beruIdleCountInSession = 0
                startIdleTimer()
                if (!startMicHub()) { stopSession(app.getString(R.string.err_mic_init)); return }
                _state.value = AssistantState.LISTENING
                if (store.personality == Personality.BERU) {
                    beruBgm.startIfAvailable(initiallyDucked = !_isMicMuted.value)
                }
            }
            is LiveEvent.Audio -> {
                turnCompleteJob?.cancel()
                if (_state.value != AssistantState.SPEAKING) {
                    headset = headsetConnected()
                    bargeCount = 0
                    _state.value = AssistantState.SPEAKING
                    syncBeruBgmDucking()
                }
                spoke = false
                suppressWakeUntilMs = SystemClock.elapsedRealtime() + POST_SPEECH_ECHO_SUPPRESS_MS
                player.enqueue(e.pcm)
            }
            LiveEvent.Interrupted -> {
                turnCompleteJob?.cancel()
                VoiceLatencyTracker.onTurnInterrupted()
                client.clearPendingAudio("interrupted")
                player.flush()
                dualEchoCanceller.onPlaybackFlushed()
                smartTurnDetector.onNewTurnListening()
                micNoiseGate.resetTurn()
                suppressWakeUntilMs = SystemClock.elapsedRealtime() + POST_SPEECH_ECHO_SUPPRESS_MS
                voiceUtteranceBuffer.setLength(0)
                autoMemoryBuffer.setLength(0)
                beruOutputTurnBuffer.setLength(0)
                girlfriendOutputTurnBuffer.setLength(0)
                repo.endTurn()
                if (sessionActive) _state.value = AssistantState.LISTENING
            }
            LiveEvent.TurnComplete -> {
                repo.endTurn()
                val spokenUserText = autoMemoryBuffer.toString().trim()
                autoMemoryBuffer.setLength(0)
                if (spokenUserText.isNotBlank()) {
                    extractAutoMemoriesAsync(spokenUserText)
                }
                turnCompleteJob?.cancel()
                turnCompleteJob = scope.launch {
                    player.awaitDrain(maxWaitMs = 280L)
                    delay(40)
                    dualEchoCanceller.onPlaybackFlushed()
                    smartTurnDetector.onNewTurnListening()
                    micNoiseGate.resetTurn()
                    suppressWakeUntilMs = SystemClock.elapsedRealtime() + POST_SPEECH_ECHO_SUPPRESS_MS
                    VoiceLatencyTracker.onPlaybackComplete()
                    voiceUtteranceBuffer.setLength(0)
                    beruOutputTurnBuffer.setLength(0)
                    girlfriendOutputTurnBuffer.setLength(0)
                    lastUserActivityMs = SystemClock.elapsedRealtime()
                    if (store.personality == Personality.GIRLFRIEND) {
                        val lastUser = repo.messages.value.findLast { it.role == Role.USER }?.text
                        val lastAi = repo.messages.value.findLast { it.role == Role.AI }?.text
                        if (!lastUser.isNullOrBlank()) {
                            val pm = (app as? com.anas.ai.AnasApp)?.proactiveManager
                            pm?.setGirlfriendUserMessage(lastUser, lastAi)
                        }
                    }
                    if (sessionActive && _state.value == AssistantState.SPEAKING) _state.value = AssistantState.LISTENING
                    syncBeruBgmDucking()
                }
            }
            is LiveEvent.InputText -> {
                if (handoffRetryBannerActive && _error.value == RETRY_SPEAK_PROMPT_BN) {
                    handoffRetryBannerActive = false
                    retryNoticeClearJob?.cancel()
                    _error.value = null
                }
                val nowMs = SystemClock.elapsedRealtime()
                val allowSoftLive = store.micNoiseGateLevel == MicNoiseGateLevel.LOW ||
                    spoke || (nowMs - lastVoice <= 2_500L)
                if (!allowSoftLive && !micNoiseGate.shouldAcceptUtterance("input_transcript")) return
                hasFreshUserTurnInSession = true
                beruIdleCountInSession = 0
                lastUserActivityMs = nowMs
                repo.stream(Role.USER, e.text)
                voiceUtteranceBuffer.append(e.text)
                autoMemoryBuffer.append(' ').append(e.text)
                if (coordinator.isContinuousScrollActive &&
                    (com.anas.ai.automation.AutomationCoordinator.isStopScrollCommand(e.text) ||
                        com.anas.ai.automation.AutomationCoordinator.isStopScrollCommand(voiceUtteranceBuffer.toString()))
                ) {
                    coordinator.stopContinuousScroll("user_stop")
                }
                if (nowMs - lastVoiceSwitchMs >= 2_000L) {
                    val targetMode = VoiceModeSwitcher.detectTargetMode(voiceUtteranceBuffer.toString())
                    if (targetMode != null && targetMode != store.personality) {
                        lastVoiceSwitchMs = nowMs
                        voiceUtteranceBuffer.setLength(0)
                        repo.endTurn()
                        switchMode(targetMode, greetAfterSwitch = true)
                    }
                }
            }
            is LiveEvent.OutputText -> {
                if (store.personality == Personality.GIRLFRIEND) {
                    girlfriendOutputTurnBuffer.append(e.text)
                    val cleanChunk = GirlfriendVoiceHumanizer.sanitizeForVoice(e.text)
                    if (cleanChunk.isNotEmpty()) repo.stream(Role.AI, cleanChunk)
                } else {
                    repo.stream(Role.AI, e.text)
                }
                if (store.personality == Personality.BERU) {
                    beruOutputTurnBuffer.append(e.text)
                    if (beruSfx.onBeruSpeechText(beruOutputTurnBuffer.toString())) {
                        _beruDramaticCue.tryEmit(Unit)
                    }
                }
            }
            is LiveEvent.ToolCall -> handleTools(e)
            LiveEvent.GoAway -> if (sessionActive) {
                // সেশন নবায়ন: resumption handle দিয়ে নতুন সংযোগ।
                repo.flush(sealTurn = false, awaitDisk = false)
                client.close()
                scheduleReconnect()
            }
            is LiveEvent.Closed -> if (sessionActive) {
                pendingReconnectSignal?.complete(false)
                client.clearPendingAudio("closed_${e.code}")
                val isQuotaError = e.reason.contains("quota", ignoreCase = true) ||
                    e.reason.contains("billing", ignoreCase = true) ||
                    e.reason.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
                val activeModel = quotaFallbackModelOverride ?: store.model
                if (isQuotaError && activeModel.lowercase().contains("3.1")) {
                    quotaFallbackModelOverride = "gemini-2.5-flash-native-audio-preview-12-2025"
                    attempts = 0
                    _error.value = "৩.১ মডেলের কোটা শেষ — ২.৫ লাইভ মডেলে সংযোগ হচ্ছে…"
                    scheduleReconnect()
                } else if (isQuotaError) {
                    val msg = "API কী-র দৈনিক কোটা শেষ হয়ে গেছে। AI Studio-তে নতুন প্রজেক্টে নতুন API Key তৈরি করুন অথবা আগামীকাল চেষ্টা করুন।"
                    if (handoffManager.state == WakeWordSessionState.CONNECTING) {
                        handleHandoffFailureOrTimeout(msg)
                    } else {
                        stopSession(msg)
                    }
                } else if (e.fatal) {
                    val msg = if (e.code in 400..499) app.getString(R.string.err_auth, e.code)
                    else app.getString(R.string.err_server_closed, e.code, e.reason)
                    if (handoffManager.state == WakeWordSessionState.CONNECTING) {
                        handleHandoffFailureOrTimeout(msg)
                    } else {
                        stopSession(msg)
                    }
                } else {
                    if (e.reason.isNotBlank() && handoffManager.state == WakeWordSessionState.CONNECTING) {
                        _error.value = "পুনঃসংযোগ করছি… (${e.reason})"
                    }
                    scheduleReconnect()
                }
            }
        }
    }

    private fun onMicFrame(frame: AudioFrame) {
        if (_isMicMuted.value) {
            _level.value = 0f
            return
        }
        val st = _state.value
        val now = SystemClock.elapsedRealtime()

        // Wake-word LISTENING অবস্থায় স্থানীয়ভাবে ডিটেকশন চলে; নেটওয়ার্কে কিছুই যায় না।
        // অ্যাসিস্ট্যান্ট কথা বলার সময় (বা বলার পর ৮০০ms পর্যন্ত) নিজের কণ্ঠে সেলফ-ট্রিগার রোধ করা হয়।
        if (!sessionActive && wakeWordEnabled && !_wakeWordPausedForCall.value &&
            handoffManager.state == WakeWordSessionState.LISTENING
        ) {
            if (st != AssistantState.SPEAKING) _level.value = frame.visualLevel
            if (st == AssistantState.SPEAKING || player.pendingMs() > 0 || now < suppressWakeUntilMs) {
                return
            }
            wakeWordHub?.handleAudioFrame(frame, now)
            return
        }

        // ডুয়াল ইকো-ক্যান্সেলেশন (Hardware AEC + Software NLMS + Double-Talk)
        val isPlaybackActive = st == AssistantState.SPEAKING || player.pendingMs() > 0
        val aecRes = dualEchoCanceller.processMicFrame(
            micPcm16k = frame.data,
            nowMs = now,
            isSpeakerOutputActive = isPlaybackActive,
            headsetConnected = headset
        )
        val vad = smartTurnDetector.processFrame(aecRes.cleanedPcm, now)
        val cleanedVisual = kotlin.math.min(1f, aecRes.cleanRms * 5.0f)
        if (st != AssistantState.SPEAKING) {
            _level.value = cleanedVisual
        }

        if (st == AssistantState.SPEAKING) {
            val strangerBlocked = liveSpeakerGate.isLockActive() &&
                liveSpeakerGate.status.value.uiState == SpeakerGateUiState.STRANGER_BLOCKED
            val userInterrupting = if (headset) {
                !strangerBlocked && (aecRes.cleanRms >= 0.045f || vad.isSpeech)
            } else {
                // হেডফোন ছাড়াও ডাবল-টক ডিটেক্টর আসল মানুষের কণ্ঠ ধরলে ~80ms-এ তাৎক্ষণিক Barge-in
                !strangerBlocked && aecRes.isNearEndDoubleTalk
            }

            val requiredFrames = if (headset) HEADSET_BARGE_IN_FRAMES else BARGE_IN_FRAMES
            if (userInterrupting) {
                if (++bargeCount >= requiredFrames) {
                    bargeCount = 0
                    player.flush()
                    dualEchoCanceller.onPlaybackFlushed()
                    smartTurnDetector.onNewTurnListening()
                    micNoiseGate.seedFromWakePreRollRms(aecRes.cleanRms, now)
                    _state.value = AssistantState.LISTENING
                    spoke = true
                    lastVoice = now
                    VoiceLatencyTracker.onUserSpeechStart()
                    // বাফার করা শেষ ~200ms ইন্টারাপ্টিং কণ্ঠ আগে পুরনো কিউ খালি করে ক্রমানুসারে পাঠানো যেন প্রথম শব্দ না কাটে
                    val interruptPreRoll = recorder.ringBuffer.readLastBytes(BARGE_IN_PREROLL_BYTES)
                    if (interruptPreRoll.size > frame.data.size && handoffManager.state == WakeWordSessionState.SESSION) {
                        client.clearPendingAudio("barge_in")
                        val batch = ArrayList<ByteArray>()
                        var off = 0
                        val limit = interruptPreRoll.size - frame.data.size
                        while (off < limit) {
                            val end = minOf(off + AudioRecorder.MIN_BUFFER_BYTES / 10, limit)
                            batch.add(interruptPreRoll.copyOfRange(off, end))
                            off = end
                        }
                        if (batch.isNotEmpty()) {
                            client.sendFlushedAudioBatch(batch)
                        }
                    }
                    // ব্রেক না করে বর্তমান ফ্রেমটিও নিচের লাইনে সরাসরি স্ট্রিম করা
                } else {
                    if (!headset) return
                }
            } else {
                bargeCount = 0
                if (!headset) return
            }
        }

        // মাইক নয়েজ গেট: LOW-তে নিরবচ্ছিন্ন ১৬ kHz অডিও চাঙ্ক Gemini Live-এ স্ট্রিম হবে যেন কথা বলা মাত্রই লাইভ রেসপন্স আসে
        val noiseDecision = micNoiseGate.evaluatePcmFrame(aecRes.cleanRms, now)
        val shouldStreamLive = when (store.micNoiseGateLevel) {
            MicNoiseGateLevel.LOW -> true
            MicNoiseGateLevel.MEDIUM -> noiseDecision.gateOpen || vad.isSpeech || aecRes.cleanRms >= 0.012f
            MicNoiseGateLevel.HIGH -> noiseDecision.gateOpen
        }
        if (!shouldStreamLive && handoffManager.state != WakeWordSessionState.CONNECTING) {
            if (noiseDecision.justClosed && spoke) {
                client.sendSilenceChunk()
                spoke = false
            }
            return
        }
        // LOW মোডে প্রতিটি ফ্রেম আগেই লাইভ স্ট্রিম হয়েছে; তাই শুধু MEDIUM/HIGH গেট খুললে প্রি-রোল পাঠানো হবে (ডুপ্লিকেট রোধ)
        if (noiseDecision.justOpened && !spoke && !liveSpeakerGate.isLockActive() &&
            store.micNoiseGateLevel != MicNoiseGateLevel.LOW &&
            handoffManager.state == WakeWordSessionState.SESSION
        ) {
            val speechPreRoll = recorder.ringBuffer.readLastBytes(CLOSE_SPEECH_PREROLL_BYTES)
            if (speechPreRoll.size > frame.data.size) {
                val batch = ArrayList<ByteArray>()
                var off = 0
                val limit = speechPreRoll.size - frame.data.size
                while (off < limit) {
                    val end = minOf(off + AudioRecorder.MIN_BUFFER_BYTES / 10, limit)
                    batch.add(speechPreRoll.copyOfRange(off, end))
                    off = end
                }
                if (batch.isNotEmpty()) {
                    client.sendFlushedAudioBatch(batch)
                }
            }
        }

        val effectiveFrame = if (aecRes.cleanedPcm === frame.data && vad.isSpeech == frame.isAboveEnergyGate) {
            frame
        } else {
            AudioFrame(
                data = aecRes.cleanedPcm,
                visualLevel = cleanedVisual,
                rawRms = aecRes.cleanRms,
                isAboveEnergyGate = vad.isSpeech || aecRes.cleanRms >= AudioRecorder.ENERGY_GATE_RMS
            )
        }

        val approved = liveSpeakerGate.processLiveFrame(
            frame = effectiveFrame,
            ringBuffer = recorder.ringBuffer,
            nowMs = now,
            onStrangerBlocked = {
                if (spoke) {
                    client.sendSilenceChunk()
                }
                spoke = false
            },
            onApprovedChunk = { chunk ->
                handoffManager.onAudioChunk(chunk) { sendChunk -> client.sendAudioDirect(sendChunk) }
            }
        )

        if (effectiveFrame.isAboveEnergyGate && (!liveSpeakerGate.isLockActive() || approved)) {
            lastVoice = now
            lastUserActivityMs = now
            idleTriggeredForTurn = false
            beruIdleCountInSession = 0
            if (_state.value == AssistantState.LISTENING) {
                if (!spoke) {
                    VoiceLatencyTracker.onUserSpeechStart()
                } else {
                    VoiceLatencyTracker.onUserVoiceFrame()
                }
                spoke = true
            }
        }
    }

    private var speakerDevice: AudioDeviceInfo? = null
    private var speakerForced = false

    /** হেডফোন না থাকলে AI-এর কণ্ঠ ইয়ারপিস নয়, ফোনের মূল স্পিকারে চালায়। */
    @Suppress("DEPRECATION")
    private fun routeToSpeaker() {
        headset = headsetConnected()
        speakerDevice = null
        if (headset) return
        try {
            val am = app.getSystemService(AudioManager::class.java)
            speakerDevice = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            am.isSpeakerphoneOn = true
            speakerForced = true
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun releaseSpeaker() {
        if (!speakerForced) return
        speakerForced = false
        try { app.getSystemService(AudioManager::class.java).isSpeakerphoneOn = false } catch (_: Exception) {}
    }

    private fun headsetConnected(): Boolean = try {
        val am = app.getSystemService(AudioManager::class.java)
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    } catch (e: Exception) {
        false
    }

    private fun extractAutoMemoriesAsync(userText: String) {
        if (userText.isBlank()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                globalMemory.extractAndStoreFromUtterance(userText)
                globalMemory.recordSemanticUtterance(userText)
                if (store.personality == Personality.GIRLFRIEND) {
                    val pm = (app as? com.anas.ai.AnasApp)?.proactiveManager
                    val gfStore = pm?.getOrCreateGirlfriendEngine()?.memory ?: com.anas.ai.girlfriend.GirlfriendMemoryStore(app)
                    gfStore.extractAndStoreMemories(userText)
                }
            }
        }
    }

    private fun configureGirlfriendVoiceHumanization(enabled: Boolean) {
        // gemini-3.1-flash-live-preview-এর নেটিভ অডিও বিকৃতি ছাড়া প্লে করতে PlaybackParams বাইপাস রাখা হয়েছে
        player.nativeAudioPassthrough = true
        player.setGirlfriendVoiceHumanization(false)
        if (enabled) {
            player.updateGirlfriendProsody(1.0f, 1.0f)
        }
    }

    private fun handleTools(e: LiveEvent.ToolCall) {
        _state.value = AssistantState.THINKING
        scope.launch(Dispatchers.IO) {
            var pendingPersonaSwitch: Personality? = null
            val responses = e.calls.map { c ->
                val r = try {
                    if (c.name == "switch_persona") {
                        if (!hasFreshUserTurnInSession) {
                            Log.d(
                                "AssistantEngine",
                                "[PersonaSwitch] Ignored stale switch_persona before fresh user input (mode=${store.personality.key})"
                            )
                            JSONObject().put("ok", false)
                                .put("ignored", true)
                                .put("reason", "No fresh user command in current session; ignore previous history.")
                        } else {
                            val rawTarget = c.args.optString("persona")
                            val target = VoiceModeSwitcher.resolvePersonality(rawTarget)
                            if (target == null) {
                                JSONObject().put("ok", false).put(
                                    "error",
                                    "অজানা পারসোনা '$rawTarget'। assistant, girlfriend, root_pro, comic অথবা beru ব্যবহার করুন।"
                                )
                            } else if (target == store.personality) {
                                JSONObject().put("ok", true).put("already_active", true).put("persona", target.key)
                            } else {
                                pendingPersonaSwitch = target
                                JSONObject().put("ok", true)
                                    .put("switching_to", target.key)
                                    .put("label", target.labelBn)
                            }
                        }
                    } else {
                        coordinator.execute(c.name, c.args)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (ex: Exception) {
                    JSONObject().put("ok", false).put("error", ex.javaClass.simpleName)
                }
                if (!r.optBoolean("ignored", false)) {
                    repo.addSystem("⚙ ${c.name}: " + if (r.optBoolean("ok")) "সফল" else "ব্যর্থ — " + r.optString("error"))
                }
                FunctionResponse(c.id, c.name, r)
            }
            client.sendToolResponses(responses)
            val nextMode = pendingPersonaSwitch
            if (nextMode != null && nextMode != store.personality) {
                repo.addSystem("🔄 ভয়েস কমান্ডে মোড পরিবর্তন: ${nextMode.labelBn}")
                delay(120)
                switchMode(nextMode, greetAfterSwitch = true)
            }
        }
    }

    // ---------- নিশ্চিতকরণ ----------

    private suspend fun requestConfirmation(message: String): Boolean {
        val c = Confirmation(message)
        _confirmation.value = c
        VoiceService.notifyConfirmation(app)
        val granted = withTimeoutOrNull(60_000) { c.result.await() } ?: false
        _confirmation.value = null
        return granted
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        const val CONTEXT_HISTORY_LIMIT = 20
        const val IDLE_TIMEOUT_MS = 18_000L
        val BERU_IDLE_SCHEDULE_MS = longArrayOf(5_000L, 12_000L, 25_000L, 40_000L)
        const val MAX_BERU_IDLE_STREAK = 4
        const val LONG_GAP_MS = 30 * 60_000L
        const val POST_SPEECH_ECHO_SUPPRESS_MS = 800L
        const val LIVE_NOISE_GATE_HANGOVER_MS = 480L
        const val MANUAL_PREROLL_BYTES = 12_800 // ~400ms lookback when mic already warm
        const val CLOSE_SPEECH_PREROLL_BYTES = 10_240 // ~320ms pre-roll when noise gate opens
        const val HEADSET_BARGE_IN_FRAMES = 3 // 120ms clean barge-in with headset
        const val BARGE_IN_FRAMES = 4 // 160ms sustained double-talk on speaker (avoids self-cutoffs)
        const val BARGE_IN_PREROLL_BYTES = 6_400 // ~200ms replay on barge-in
        const val MAX_VISION_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB JPEG safety cap
        const val RETRY_SPEAK_PROMPT_BN = "নেটওয়ার্ক ধীর — আগের অডিও বাদ দেওয়া হয়েছে, অনুগ্রহ করে আবার বলুন।"

        fun beruIdleDelayMsForStreak(streak: Int): Long =
            BERU_IDLE_SCHEDULE_MS[streak.coerceIn(0, BERU_IDLE_SCHEDULE_MS.lastIndex)]
    }
}
