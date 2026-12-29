package com.anas.ai.gaming.ludo

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.SystemClock
import android.util.Log
import com.anas.ai.audio.AudioPlayer
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.core.VoiceModeSwitcher
import com.anas.ai.gemini.GeminiLiveClient
import com.anas.ai.gemini.LiveEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * লুডোর একক-কিউ ডাইনামিক Gemini Live ভয়েস ইঞ্জিন।
 *
 * মূল সমাধান:
 * - একটাই কিউ, একসাথে দুই কণ্ঠ নয়; চলমান অডিও মাঝপথে কখনো কাটা বা সেশন ক্লোজ করা হয় না।
 * - টার্ন শেষ ধরা হয় শুধু `AudioPlayer.awaitDrain()` শেষ হলে (সার্ভারের `turnComplete` যথেষ্ট নয়)।
 * - ৫ সেকেন্ডে অডিও না এলে বা সর্বোচ্চ ১৫ সেকেন্ডে খেলা এগোবে।
 * - পরের বক্তার জন্য আলাদা `standbyClient` প্রি-ওয়ার্ম করা হয়, যাতে দুই বক্তার মাঝে ফাঁক কমে।
 * - ব্যবহারকারী নাম ধরে ডাকলে শুধু সেই AI উত্তর দেবে; তার উত্তর অপেক্ষমাণ অন্য আড্ডার আগে যাবে।
 */
class LudoLiveVoiceEngine(
    private val http: OkHttpClient,
    private val apiKeyProvider: () -> String?,
    private val modelProvider: () -> String,
    private val voiceEnabledProvider: () -> Boolean,
    private val banterLevelProvider: () -> BanterLevel,
    private val humanNameProvider: () -> String,
    private val onStatusChanged: (label: String, isConnected: Boolean) -> Unit,
    private val onBubbleAdded: (speakerName: String, text: String, accentColor: Int, isUser: Boolean, replaceLast: Boolean) -> Unit,
    private val onMicStateChanged: (listening: Boolean) -> Unit,
    private val onNotice: (String) -> Unit,
    private val onHistoryUpdated: ((List<LudoChatBubble>) -> Unit)? = null,
    private val onAiSpeakingChanged: ((Boolean) -> Unit)? = null,
    private val onActiveSpeakerChanged: ((speakerName: String?) -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // সক্রিয় ও প্রি-ওয়ার্মড (standby) দুটি আলাদা GeminiLiveClient — কোনো ব্যক্তিগত টুল বা চ্যাট নেই
    private var activeClient = GeminiLiveClient(http)
    private var standbyClient: GeminiLiveClient? = null
    private var activeCollectorJob: Job? = null
    private var standbyCollectorJob: Job? = null
    private var standbyPersonaKey: String? = null
    private var standbyReady = false
    private var standbyConnectDeferred: CompletableDeferred<Boolean>? = null

    private val player = AudioPlayer(onLevel = { })

    private val queueLock = Any()
    private val pendingTasks = ArrayDeque<SpeakerTask>()
    private var workerJob: Job? = null
    private var micJob: Job? = null

    private val epochSeq = AtomicLong(0L)
    private val micSessionSeq = AtomicLong(0L)
    private val isMicOpen = AtomicBoolean(false)
    private val isMicConnecting = AtomicBoolean(false)
    private val _busy = MutableStateFlow(false)
    val isBusyFlow: StateFlow<Boolean> = _busy.asStateFlow()

    @Volatile private var activeSeat: LudoSeat? = null
    @Volatile private var activePersonaKey: String? = null
    @Volatile private var activeBanterLevel: BanterLevel = BanterLevel.LIGHT
    @Volatile private var activeConnectDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var activeTurnDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var activeFirstAudioDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var turnAwaitingFirstAudio = false
    @Volatile private var turnTriggerMs = 0L
    @Volatile private var awaitingUserReplyUntilMs = 0L

    // নাম-ভিত্তিক ও কনটেক্সট-ভিত্তিক রাউটিংয়ের জন্য শেষ বক্তা ও শেষ চালের AI ট্র্যাকিং
    @Volatile private var lastSpeakerSeat: LudoSeat? = null
    @Volatile private var lastActionSeat: LudoSeat? = null
    @Volatile private var lastSpokenLineText: String = ""
    @Volatile private var currentGameState: LudoGameState? = null
    @Volatile private var micRerouteConsumed = false
    @Volatile private var micInitialTargetSeat: LudoSeat? = null

    private val userTranscriptBuf = StringBuilder()
    private val aiTranscriptBuf = StringBuilder()
    private var userBubbleOpen = false
    private var aiBubbleOpen = false
    @Volatile private var aiAudioActive = false

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var aec: AcousticEchoCanceler? = null

    // আলাদা গেম চ্যাট হিস্ট্রি (শুধুই লুডোর জন্য)
    private val gameChatLock = Any()
    private val gameChatHistory = mutableListOf<LudoChatBubble>()
    private var nextBubbleId = 1L

    private enum class TaskPriority { USER_REPLY, CAPTURE, NORMAL }

    private data class SpeakerTask(
        val seat: LudoSeat,
        val state: LudoGameState,
        val promptText: String,
        val epoch: Long,
        val priority: TaskPriority,
        val createdAtMs: Long,
        val isDirectUserText: Boolean = false
    )

    init {
        player.start(scope)
        attachActiveCollector()
    }

    private fun attachActiveCollector() {
        activeCollectorJob?.cancel()
        val clientRef = activeClient
        activeCollectorJob = scope.launch {
            clientRef.events.collect { evt ->
                if (clientRef === activeClient) handleLiveEvent(evt)
            }
        }
    }

    private fun updateBusyState() {
        val hasQueue = synchronized(queueLock) { pendingTasks.isNotEmpty() }
        val waitingReply = SystemClock.elapsedRealtime() < awaitingUserReplyUntilMs
        _busy.value = isMicActive() || aiAudioActive || (workerJob?.isActive == true) || hasQueue || waitingReply
    }

    private fun setAiSpeaking(active: Boolean, speakerName: String? = activeSeat?.displayName) {
        if (aiAudioActive != active) {
            aiAudioActive = active
            onAiSpeakingChanged?.invoke(active)
        }
        onActiveSpeakerChanged?.invoke(if (active) speakerName else null)
        updateBusyState()
    }

    fun isMicActive(): Boolean = isMicOpen.get() || isMicConnecting.get()

    fun isBusyWithSpeechOrMic(): Boolean =
        isMicActive() || aiAudioActive || (workerJob?.isActive == true) || player.pendingMs() > 0L ||
            SystemClock.elapsedRealtime() < awaitingUserReplyUntilMs

    fun currentSeat(): LudoSeat? = activeSeat

    fun isConnectedTo(personaKey: String?): Boolean =
        personaKey != null && activePersonaKey == personaKey && activeClient.isReady

    fun noteAiTurnActor(seat: LudoSeat) {
        if (seat.type == SeatType.AI && seat.personalityKey != null) {
            lastActionSeat = seat
        }
    }

    fun loadHistory(bubbles: List<LudoChatBubble>) {
        synchronized(gameChatLock) {
            gameChatHistory.clear()
            gameChatHistory.addAll(bubbles.takeLast(MAX_HISTORY_KEEP))
            nextBubbleId = (gameChatHistory.maxOfOrNull { it.id } ?: 0L) + 1L
        }
    }

    fun snapshotHistory(): List<LudoChatBubble> = synchronized(gameChatLock) {
        gameChatHistory.toList()
    }

    fun clearHistory() {
        synchronized(gameChatLock) {
            gameChatHistory.clear()
            nextBubbleId = 1L
        }
    }

    /** "কথা স্কিপ" বোতাম: বর্তমান অডিও ও অপেক্ষমাণ আড্ডা পরিষ্কার করে খেলা তাৎক্ষণিক এগিয়ে নেয়। */
    fun skipCurrentSpeech() {
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        awaitingUserReplyUntilMs = 0L
        activeFirstAudioDeferred?.complete(false)
        activeTurnDeferred?.complete(Unit)
        player.flush()
        commitAiBubbleIfPending()
        setAiSpeaking(false, null)
        updateBusyState()
    }

    /** নতুন ম্যাচ শুরু হলে পুরনো সেশন, প্রি-ওয়ার্ম, বাফার ও গেম চ্যাট পুরোপুরি পরিষ্কার করে। */
    fun resetSessionForNewGame() {
        stopMic(sendEndSignal = false)
        skipCurrentSpeech()
        userTranscriptBuf.clear()
        aiTranscriptBuf.clear()
        userBubbleOpen = false
        aiBubbleOpen = false
        lastSpeakerSeat = null
        lastActionSeat = null
        lastSpokenLineText = ""
        clearHistory()
        closeAllSocketsInternal()
        updateBusyState()
    }

    /** খেলা বা টার্ন এগোনোর আগে বর্তমান অডিও ও কিউ শেষ হওয়া পর্যন্ত অপেক্ষা করে। */
    suspend fun awaitIdle(maxWaitMs: Long = LudoTimingConfig.MAX_SPEECH_DURATION_MS + 3_000L) {
        val deadline = SystemClock.elapsedRealtime() + maxWaitMs
        while (isBusyWithSpeechOrMic() && SystemClock.elapsedRealtime() < deadline) {
            delay(50L)
        }
    }

    /**
     * গেমের গুরুত্বপূর্ণ ঘটনা একক কিউতে যুক্ত করে।
     * চলমান অডিও মাঝপথে কখনো কাটে না বা সেশন ক্লোজ করে না!
     * পুরনো হয়ে যাওয়া অপেক্ষমাণ লাইন স্বয়ংক্রিয়ভাবে বাদ পড়ে।
     */
    fun enqueueGameEvent(event: LudoEvent, state: LudoGameState) {
        currentGameState = state
        if (!voiceEnabledProvider()) return
        val level = banterLevelProvider()
        if (level == BanterLevel.OFF || !event.isMajor) return
        if (isMicActive()) return

        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            onStatusChanged("API কী সেট নেই", false)
            return
        }

        val now = SystemClock.elapsedRealtime()
        val tasks = buildSpeakerTasks(event, state, epochSeq.get(), now, level)
        if (tasks.isEmpty()) return

        synchronized(queueLock) {
            // পুরনো হয়ে যাওয়া কিউ লাইন বাদ দাও
            val it = pendingTasks.iterator()
            while (it.hasNext()) {
                val t = it.next()
                if (t.priority != TaskPriority.USER_REPLY && now - t.createdAtMs > LudoTimingConfig.MAX_STALE_EVENT_AGE_MS) {
                    it.remove()
                }
            }
            // চলমান বক্তাকে কাটা যাবে না; শুধু কিউতে অতিরিক্ত জমে থাকা সাধারণ ইভেন্ট ছাঁটাই করো
            val nonUserQueued = pendingTasks.count { it.priority != TaskPriority.USER_REPLY }
            if (event is LudoEvent.TokenCaptured) {
                pendingTasks.removeAll { it.priority == TaskPriority.NORMAL }
            } else if (nonUserQueued >= LudoTimingConfig.MAX_LINES_PER_EVENT) {
                return
            }
            tasks.take(LudoTimingConfig.MAX_LINES_PER_EVENT).forEach { pendingTasks.addLast(it) }
        }
        updateBusyState()
        ensureWorkerRunning()
    }

    /** ব্যবহারকারী ম্যানুয়ালি কোনো AI আসনে সুইচ করতে চাইলে। */
    fun switchSpeakerManual(seat: LudoSeat, state: LudoGameState) {
        if (seat.type != SeatType.AI || seat.personalityKey == null) return
        currentGameState = state
        if (isBusyWithSpeechOrMic()) {
            onNotice("চলমান কথা শেষ হলে চরিত্র পরিবর্তন করুন (বা 'কথা স্কিপ' চাপুন)।")
            return
        }
        scope.launch {
            val ok = ensureConnectedTo(seat, state, banterLevelProvider())
            if (ok) {
                lastSpeakerSeat = seat
                onStatusChanged("লাইভ: ${seat.displayName}", true)
            }
        }
    }

    /**
     * নাম না বললে: শেষ চাল দেওয়া AI → শেষ কথা বলা AI → বর্তমান সক্রিয় AI → প্রথম AI।
     */
    fun pickDefaultUserReplySeat(state: LudoGameState): LudoSeat? {
        val aiSeats = state.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty()) return null
        lastActionSeat?.let { a -> aiSeats.firstOrNull { it.color == a.color }?.let { return it } }
        lastSpeakerSeat?.let { s -> aiSeats.firstOrNull { it.color == s.color }?.let { return it } }
        activeSeat?.let { c -> aiSeats.firstOrNull { it.color == c.color }?.let { return it } }
        return aiSeats.first()
    }

    /** নাম ধরে ডাকলে শুধু সেই AI-কে শনাক্ত করে। */
    fun detectNamedAiSeat(utterance: String, state: LudoGameState): LudoSeat? {
        val aiSeats = state.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty() || utterance.isBlank()) return null
        val targetPersona = VoiceModeSwitcher.detectTargetMode(utterance)
        if (targetPersona != null) {
            aiSeats.firstOrNull { it.personalityKey == targetPersona.key }?.let { return it }
        }
        val lower = utterance.lowercase()
        return aiSeats.firstOrNull { lower.contains(it.displayName.lowercase()) }
    }

    /**
     * পুশ-টু-টক মাইক শুরু (ডিফল্টে বন্ধ, শুধু ইউজার চাপলেই খুলবে)।
     * সাথে সাথে চলমান AI থামে, খেলা অপেক্ষা করে, এবং ১৬ kHz PCM সরাসরি Live সেশনে যায়।
     */
    fun startMic(targetSeat: LudoSeat, state: LudoGameState) {
        currentGameState = state
        if (targetSeat.type != SeatType.AI || targetSeat.personalityKey == null) {
            onNotice("কথা বলার জন্য অন্তত ১টি AI খেলোয়াড় থাকতে হবে।")
            return
        }
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            onNotice("Gemini API কী সেট করা নেই।")
            return
        }

        // ইউজার মাইক চাপলে চলমান AI থামাবে ও পুরনো আড্ডার কিউ পরিষ্কার রাখবে
        skipCurrentSpeech()
        micRerouteConsumed = false
        micInitialTargetSeat = targetSeat

        val myMicSeq = micSessionSeq.incrementAndGet()
        micJob?.cancel()
        stopAudioRecordOnly()
        isMicConnecting.set(true)
        isMicOpen.set(false)
        updateBusyState()
        onStatusChanged("সংযোগ হচ্ছে: ${targetSeat.displayName}…", false)

        micJob = scope.launch {
            try {
                val connected = ensureConnectedTo(targetSeat, state, banterLevelProvider())
                if (myMicSeq != micSessionSeq.get()) return@launch
                isMicConnecting.set(false)
                if (!connected) {
                    onMicStateChanged(false)
                    updateBusyState()
                    onStatusChanged("সংযোগ ব্যর্থ", false)
                    onNotice("লাইভ ভয়েসে সংযোগ করা যায়নি — ইন্টারনেট চেক করুন।")
                    return@launch
                }
                delay(120L)
                if (myMicSeq != micSessionSeq.get()) return@launch
                recordOneShotPcmLoop(myMicSeq, targetSeat)
            } catch (_: CancellationException) {
                isMicConnecting.set(false)
                isMicOpen.set(false)
                onMicStateChanged(false)
                updateBusyState()
            }
        }
    }

    /** ম্যানুয়াল স্টপ / onPause / ব্যাকগ্রাউন্ডে গেলে সাথে সাথে মাইক পুরোপুরি বন্ধ। */
    fun stopMic(sendEndSignal: Boolean = true) {
        val wasOpen = isMicOpen.get()
        micSessionSeq.incrementAndGet()
        micJob?.cancel()
        micJob = null
        isMicConnecting.set(false)
        isMicOpen.set(false)
        stopAudioRecordOnly()
        if (sendEndSignal && wasOpen && activeClient.isReady) {
            activeClient.sendAudioStreamEnd()
        }
        onMicStateChanged(false)
        updateBusyState()
    }

    fun onVoiceMuted() {
        stopMic(sendEndSignal = false)
        skipCurrentSpeech()
        closeAllSocketsInternal()
        onStatusChanged("ভয়েস বন্ধ (শুধু খেলা)", false)
        updateBusyState()
    }

    fun release() {
        stopMic(sendEndSignal = false)
        skipCurrentSpeech()
        workerJob?.cancel()
        workerJob = null
        activeCollectorJob?.cancel()
        activeCollectorJob = null
        standbyCollectorJob?.cancel()
        standbyCollectorJob = null
        closeAllSocketsInternal()
        player.flush()
        player.stop()
        scope.cancel()
    }

    private fun closeAllSocketsInternal() {
        activeClient.resumptionHandle = null
        activeClient.close()
        activePersonaKey = null
        activeSeat = null
        activeConnectDeferred?.complete(false)
        activeConnectDeferred = null
        closeStandbyInternal()
    }

    private fun closeStandbyInternal() {
        standbyCollectorJob?.cancel()
        standbyCollectorJob = null
        standbyClient?.resumptionHandle = null
        standbyClient?.close()
        standbyClient = null
        standbyPersonaKey = null
        standbyReady = false
        standbyConnectDeferred?.complete(false)
        standbyConnectDeferred = null
    }

    private fun ensureWorkerRunning() {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch {
            while (isActive) {
                val task = synchronized(queueLock) {
                    val now = SystemClock.elapsedRealtime()
                    // পুরনো হয়ে যাওয়া লাইন বাদ দাও
                    while (pendingTasks.isNotEmpty()) {
                        val peek = pendingTasks.peekFirst() ?: break
                        if (peek.priority != TaskPriority.USER_REPLY && now - peek.createdAtMs > LudoTimingConfig.MAX_STALE_EVENT_AGE_MS) {
                            pendingTasks.removeFirst()
                        } else {
                            break
                        }
                    }
                    if (pendingTasks.isEmpty()) null else pendingTasks.removeFirst()
                } ?: break

                if (task.epoch != epochSeq.get() || !voiceEnabledProvider() || isMicActive()) continue

                // পরের বক্তার সেশন আগে থেকেই প্রি-ওয়ার্ম শুরু করো (যাতে ফাঁক কমে!)
                val nextTask = synchronized(queueLock) { pendingTasks.peekFirst() }
                if (nextTask != null && nextTask.seat.personalityKey != task.seat.personalityKey) {
                    prewarmStandby(nextTask.seat, nextTask.state, banterLevelProvider())
                }

                runSpeakerTask(task)

                // দুই বক্তার মাঝে স্বাভাবিক ০.৩–০.৬ সেকেন্ড বিরতি
                val hasMore = synchronized(queueLock) { pendingTasks.isNotEmpty() }
                if (hasMore && task.epoch == epochSeq.get() && !isMicActive()) {
                    delay(LudoTimingConfig.randomBetweenSpeakersMs())
                }
            }
            workerJob = null
            updateBusyState()
        }
    }

    private fun prewarmStandby(seat: LudoSeat, state: LudoGameState, level: BanterLevel) {
        val targetKey = seat.personalityKey ?: return
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) return
        if (targetKey == activePersonaKey) return
        if (targetKey == standbyPersonaKey && standbyClient != null) return

        closeStandbyInternal()
        val sClient = GeminiLiveClient(http)
        standbyClient = sClient
        standbyPersonaKey = targetKey
        standbyReady = false
        val readyDef = CompletableDeferred<Boolean>()
        standbyConnectDeferred = readyDef

        standbyCollectorJob = scope.launch {
            sClient.events.collect { evt ->
                if (sClient !== standbyClient) return@collect
                when (evt) {
                    is LiveEvent.Connected -> {
                        standbyReady = true
                        readyDef.complete(true)
                    }
                    is LiveEvent.Closed, is LiveEvent.GoAway -> {
                        standbyReady = false
                        readyDef.complete(false)
                    }
                    else -> Unit
                }
            }
        }

        val p = Personality.fromKey(targetKey)
        val voiceName = seat.voiceName ?: p.voice
        val model = modelProvider().ifBlank { SecureKeyStore.DEFAULT_MODEL }
        sClient.resumptionHandle = null
        sClient.connect(
            apiKey = apiKey,
            model = model,
            systemPrompt = buildPersonaSystemPrompt(seat, p, state, level),
            tools = JSONArray(),
            voiceName = voiceName,
            enableGoogleSearch = false
        )
    }

    private suspend fun runSpeakerTask(task: SpeakerTask) {
        val ok = ensureConnectedTo(task.seat, task.state, banterLevelProvider())
        if (!ok || task.epoch != epochSeq.get() || isMicActive()) return

        commitAiBubbleIfPending()
        val turnDone = CompletableDeferred<Unit>()
        val firstAudio = CompletableDeferred<Boolean>()
        activeTurnDeferred = turnDone
        activeFirstAudioDeferred = firstAudio
        turnAwaitingFirstAudio = true
        turnTriggerMs = SystemClock.elapsedRealtime()
        onActiveSpeakerChanged?.invoke("${task.seat.displayName} বলছে…")

        val boardLine = formatBoardSummary(task.state)
        val prevCtx = if (lastSpokenLineText.isNotBlank() && lastSpeakerSeat?.color != task.seat.color) {
            "\nআগের বক্তা (${lastSpeakerSeat?.displayName ?: "অন্যজন"}) বলেছে: \"$lastSpokenLineText\" — সংক্ষেপে তার কথার জবাবও দাও।"
        } else ""

        val prompt = if (task.isDirectUserText) {
            "[ব্যবহারকারীর সরাসরি কথা]\n$boardLine\nব্যবহারকারী তোমাকে বলেছেন: \"${task.promptText}\"\n(১–২ ছোট, প্রাণবন্ত চলিত বাংলা বাক্যে শুধু তুমিই উত্তর দাও।)"
        } else {
            "[গেম আপডেট]\n$boardLine$prevCtx\n\nঘটনা: ${task.promptText}\n(১–২ ছোট, আবেগপূর্ণ ও মজার চলিত বাংলা বাক্যে সরাসরি বলো।)"
        }
        Log.d(LATENCY_TAG, "[LiveEventSend] speaker=${task.seat.displayName} key=${task.seat.personalityKey}")
        activeClient.sendHiddenSystemEvent(prompt)

        // ১) ৫ সেকেন্ডে প্রথম অডিও না এলে খেলা আটকে না রেখে এগিয়ে যাও
        val gotFirstAudio = withTimeoutOrNull(LudoTimingConfig.FIRST_AUDIO_TIMEOUT_MS) {
            firstAudio.await()
        } ?: false

        if (gotFirstAudio && task.epoch == epochSeq.get()) {
            // ২) অডিও চলতে থাকলে কাটবে না; তবে সর্বোচ্চ ১৫ সেকেন্ডের মধ্যে শেষ হবে
            val elapsedSinceStart = SystemClock.elapsedRealtime() - turnTriggerMs
            val remainTotal = (LudoTimingConfig.MAX_SPEECH_DURATION_MS - elapsedSinceStart).coerceAtLeast(1_000L)
            withTimeoutOrNull(remainTotal) {
                turnDone.await()
                // আসল AudioTrack বাফার খালি হওয়া পর্যন্ত অপেক্ষা (শুধু turnComplete যথেষ্ট নয়!)
                val drainLeft = (LudoTimingConfig.MAX_SPEECH_DURATION_MS - (SystemClock.elapsedRealtime() - turnTriggerMs))
                    .coerceAtLeast(500L)
                player.awaitDrain(maxWaitMs = drainLeft)
            }
        } else if (!gotFirstAudio) {
            Log.d(LATENCY_TAG, "[LiveNoAudioTimeout] speaker=${task.seat.displayName} after=${LudoTimingConfig.FIRST_AUDIO_TIMEOUT_MS}ms")
        }

        if (activeTurnDeferred === turnDone) activeTurnDeferred = null
        if (activeFirstAudioDeferred === firstAudio) activeFirstAudioDeferred = null
        turnAwaitingFirstAudio = false
        commitAiBubbleIfPending()
        if (task.epoch == epochSeq.get()) {
            lastSpeakerSeat = task.seat
        }
        setAiSpeaking(false, null)
    }

    private suspend fun ensureConnectedTo(seat: LudoSeat, state: LudoGameState, level: BanterLevel): Boolean {
        val targetKey = seat.personalityKey ?: return false
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) return false

        // একই AI চরিত্র ও একই খোঁচা লেভেল হলে রিকানেক্ট নয়!
        if (activeClient.isReady && activePersonaKey == targetKey && activeBanterLevel == level) {
            activeSeat = seat
            onStatusChanged("লাইভ: ${seat.displayName}", true)
            return true
        }

        // প্রি-ওয়ার্মড standby সেশন প্রস্তুত থাকলে সাথে সাথে সুইপ করো (শূন্য ফাঁক!)
        if (standbyPersonaKey == targetKey && standbyClient != null) {
            val sReady = if (standbyReady) true else {
                withTimeoutOrNull(3_000L) { standbyConnectDeferred?.await() } ?: false
            }
            if (sReady && standbyClient?.isReady == true) {
                val oldActive = activeClient
                activeClient = standbyClient!!
                standbyClient = null
                standbyPersonaKey = null
                standbyReady = false
                standbyCollectorJob?.cancel()
                standbyCollectorJob = null
                standbyConnectDeferred = null
                oldActive.resumptionHandle = null
                oldActive.close()
                attachActiveCollector()
                activePersonaKey = targetKey
                activeSeat = seat
                activeBanterLevel = level
                sendSpeakerAttributedHistoryContext()
                onStatusChanged("লাইভ: ${seat.displayName}", true)
                Log.d(LATENCY_TAG, "[LiveStandbySwap] speaker=${seat.displayName} (instant)")
                return true
            }
            closeStandbyInternal()
        }

        // অন্য চরিত্রে সুইচ করার আগে resumptionHandle মুছে পরিষ্কার সেশন শুরু করো
        val connectStartNs = System.nanoTime()
        activeConnectDeferred?.complete(false)
        val readyDeferred = CompletableDeferred<Boolean>()
        activeConnectDeferred = readyDeferred

        activeClient.resumptionHandle = null
        activeClient.close()
        activePersonaKey = targetKey
        activeSeat = seat
        activeBanterLevel = level
        onStatusChanged("সংযোগ হচ্ছে: ${seat.displayName}…", false)

        val personality = Personality.fromKey(targetKey)
        val voiceName = seat.voiceName ?: personality.voice
        val model = modelProvider().ifBlank { SecureKeyStore.DEFAULT_MODEL }
        val systemPrompt = buildPersonaSystemPrompt(seat, personality, state, level)

        activeClient.connect(
            apiKey = apiKey,
            model = model,
            systemPrompt = systemPrompt,
            tools = JSONArray(),
            voiceName = voiceName,
            enableGoogleSearch = false
        )

        val ok = withTimeoutOrNull(LudoTimingConfig.CONNECT_TIMEOUT_MS) { readyDeferred.await() } ?: false
        val connectMs = (System.nanoTime() - connectStartNs) / 1_000_000L
        Log.d(LATENCY_TAG, "[LiveConnect] speaker=${seat.displayName} voice=$voiceName ok=$ok ms=$connectMs")

        if (ok && activePersonaKey == targetKey) {
            sendSpeakerAttributedHistoryContext()
            onStatusChanged("লাইভ: ${seat.displayName}", true)
        } else if (!ok) {
            onStatusChanged("অফলাইন (পুনরায় চেষ্টা হবে)", false)
        }
        return ok
    }

    private fun sendSpeakerAttributedHistoryContext() {
        val recent = synchronized(gameChatLock) { gameChatHistory.takeLast(MAX_CONTEXT_LINES) }
        if (recent.isEmpty()) return
        val script = recent.joinToString("\n") { "${it.speakerName}: ${it.text}" }
        val contextText = "[সাম্প্রতিক লুডো গেম আড্ডার রেকর্ড — শুধু মনে রাখবে কে কী বলেছে, অন্য কারও কথা নিজের বলে ভাববে না]:\n$script"
        activeClient.sendHistoryContext(listOf(ChatMessage(0L, "ludo_game", Role.USER, contextText, System.currentTimeMillis())))
    }

    private fun handleLiveEvent(evt: LiveEvent) {
        when (evt) {
            is LiveEvent.Connected -> {
                activeConnectDeferred?.complete(true)
            }
            is LiveEvent.Audio -> {
                if (!voiceEnabledProvider() || isMicOpen.get()) return
                awaitingUserReplyUntilMs = 0L
                if (turnAwaitingFirstAudio) {
                    turnAwaitingFirstAudio = false
                    activeFirstAudioDeferred?.complete(true)
                    val ms = if (turnTriggerMs > 0L) SystemClock.elapsedRealtime() - turnTriggerMs else -1L
                    Log.d(LATENCY_TAG, "[LiveFirstAudio] speaker=${activeSeat?.displayName} ms=$ms bytes=${evt.pcm.size}")
                }
                setAiSpeaking(true, activeSeat?.displayName)
                player.enqueue(evt.pcm)
            }
            is LiveEvent.InputText -> {
                val chunk = evt.text
                if (chunk.isNotBlank()) {
                    userTranscriptBuf.append(chunk)
                    val text = userTranscriptBuf.toString().trim()
                    if (text.isNotEmpty()) {
                        val name = humanNameProvider().ifBlank { "খেলোয়াড়" }
                        onBubbleAdded(name, text, USER_ACCENT, true, userBubbleOpen)
                        userBubbleOpen = true
                    }
                }
            }
            is LiveEvent.OutputText -> {
                // ব্যবহারকারী অন্য কোনো AI-এর নাম ধরে ডাকলে শুধু সেই AI-কে উচ্চ-অগ্রাধিকারে পাঠাও!
                val heard = userTranscriptBuf.toString().trim()
                val st = currentGameState
                if (!micRerouteConsumed && heard.isNotBlank() && st != null) {
                    val named = detectNamedAiSeat(heard, st)
                    if (named != null && named.personalityKey != activePersonaKey) {
                        micRerouteConsumed = true
                        commitUserBubbleIfPending()
                        skipCurrentSpeech()
                        val rerouteTask = SpeakerTask(
                            seat = named,
                            state = st,
                            promptText = heard,
                            epoch = epochSeq.get(),
                            priority = TaskPriority.USER_REPLY,
                            createdAtMs = SystemClock.elapsedRealtime(),
                            isDirectUserText = true
                        )
                        synchronized(queueLock) { pendingTasks.addFirst(rerouteTask) }
                        updateBusyState()
                        ensureWorkerRunning()
                        return
                    }
                }
                commitUserBubbleIfPending()
                val chunk = evt.text
                if (chunk.isNotBlank()) {
                    aiTranscriptBuf.append(chunk)
                    val seat = activeSeat
                    val text = aiTranscriptBuf.toString().trim()
                    if (text.isNotEmpty() && seat != null) {
                        onBubbleAdded(seat.displayName, text, seat.color.primaryHex, false, aiBubbleOpen)
                        aiBubbleOpen = true
                    }
                }
            }
            is LiveEvent.TurnComplete -> {
                awaitingUserReplyUntilMs = 0L
                commitUserBubbleIfPending()
                commitAiBubbleIfPending()
                activeFirstAudioDeferred?.complete(false)
                activeTurnDeferred?.complete(Unit)
                // নোট: এখানে setAiSpeaking(false) নয়! AudioPlayer.awaitDrain() শেষ হলে runSpeakerTask বন্ধ করবে।
                if (workerJob?.isActive != true && player.pendingMs() == 0L) {
                    setAiSpeaking(false, null)
                }
            }
            is LiveEvent.Interrupted -> {
                awaitingUserReplyUntilMs = 0L
                player.flush()
                commitAiBubbleIfPending()
                activeFirstAudioDeferred?.complete(false)
                activeTurnDeferred?.complete(Unit)
                setAiSpeaking(false, null)
            }
            is LiveEvent.GoAway -> {
                awaitingUserReplyUntilMs = 0L
                activeClient.resumptionHandle = null
                activePersonaKey = null
                activeConnectDeferred?.complete(false)
                activeFirstAudioDeferred?.complete(false)
                activeTurnDeferred?.complete(Unit)
                setAiSpeaking(false, null)
                onStatusChanged("পুনরায় সংযোগ প্রয়োজন", false)
            }
            is LiveEvent.Closed -> {
                awaitingUserReplyUntilMs = 0L
                activePersonaKey = null
                activeConnectDeferred?.complete(false)
                activeFirstAudioDeferred?.complete(false)
                activeTurnDeferred?.complete(Unit)
                if (isMicActive()) stopMic(sendEndSignal = false)
                setAiSpeaking(false, null)
                onStatusChanged(if (evt.fatal) "API ত্রুটি (${evt.code})" else "সংযোগ বিচ্ছিন্ন", false)
            }
            is LiveEvent.ToolCall -> Unit
        }
    }

    private fun commitUserBubbleIfPending() {
        if (!userBubbleOpen) return
        val text = userTranscriptBuf.toString().trim()
        userTranscriptBuf.clear()
        userBubbleOpen = false
        if (text.isNotEmpty()) {
            recordHistoryBubble(humanNameProvider().ifBlank { "খেলোয়াড়" }, text, USER_ACCENT, isUser = true)
        }
    }

    private fun commitAiBubbleIfPending() {
        if (!aiBubbleOpen) return
        val text = aiTranscriptBuf.toString().trim()
        val seat = activeSeat
        aiTranscriptBuf.clear()
        aiBubbleOpen = false
        if (text.isNotEmpty() && seat != null) {
            lastSpokenLineText = text
            lastSpeakerSeat = seat
            recordHistoryBubble(seat.displayName, text, seat.color.primaryHex, isUser = false)
        }
    }

    private fun recordHistoryBubble(speakerName: String, text: String, accentColor: Int, isUser: Boolean) {
        val snapshot = synchronized(gameChatLock) {
            gameChatHistory.add(LudoChatBubble(nextBubbleId++, speakerName, text, accentColor, isUser))
            while (gameChatHistory.size > MAX_HISTORY_KEEP) {
                gameChatHistory.removeAt(0)
            }
            gameChatHistory.toList()
        }
        onHistoryUpdated?.invoke(snapshot)
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordOneShotPcmLoop(myMicSeq: Long, seat: LudoSeat) {
        val sampleRate = 16_000
        val chunkBytes = 1280
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(chunkBytes * 4)

        val ar = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                ?: AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
        } catch (_: Throwable) {
            onMicStateChanged(false)
            updateBusyState()
            onNotice("মাইক চালু করা যায়নি।")
            return
        }

        if (ar.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { ar.release() }
            onMicStateChanged(false)
            updateBusyState()
            onNotice("মাইক প্রস্তুত হয়নি।")
            return
        }

        audioRecord = ar
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching {
                AcousticEchoCanceler.create(ar.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }

        val startedMs = SystemClock.elapsedRealtime()
        var speechDetected = false
        var silenceMs = 0L
        var closeReason = "manual_or_cancel"
        val buf = ByteArray(chunkBytes)

        try {
            ar.startRecording()
            isMicOpen.set(true)
            userTranscriptBuf.clear()
            userBubbleOpen = false
            turnAwaitingFirstAudio = true
            onMicStateChanged(true)
            updateBusyState()
            onStatusChanged("লাইভ শুনছে: ${seat.displayName}", true)

            withContext(Dispatchers.IO) {
                while (myMicSeq == micSessionSeq.get() && activeClient.isReady) {
                    val read = ar.read(buf, 0, buf.size)
                    if (read <= 0) break
                    val frame = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                    activeClient.sendAudioDirect(frame)

                    val rms = computeRms16Bit(frame)
                    val frameMs = (read * 1000L) / (sampleRate * 2L)
                    if (rms >= LudoTimingConfig.MIC_SPEECH_START_RMS) {
                        speechDetected = true
                        silenceMs = 0L
                    } else if (speechDetected) {
                        silenceMs += frameMs
                    }

                    val elapsed = SystemClock.elapsedRealtime() - startedMs
                    if (speechDetected && silenceMs >= LudoTimingConfig.MIC_END_SILENCE_MS) {
                        closeReason = "end_of_speech"
                        break
                    }
                    if (!speechDetected && elapsed >= LudoTimingConfig.MIC_NO_SPEECH_TIMEOUT_MS) {
                        closeReason = "no_speech_timeout"
                        break
                    }
                    if (elapsed >= LudoTimingConfig.MIC_MAX_DURATION_MS) {
                        closeReason = "max_duration"
                        break
                    }
                }
            }
        } catch (_: Throwable) {
            closeReason = "error"
        } finally {
            val durMs = SystemClock.elapsedRealtime() - startedMs
            Log.d(LATENCY_TAG, "[MicStop] reason=$closeReason durMs=$durMs speechDetected=$speechDetected")
            stopAudioRecordOnly()
            if (myMicSeq == micSessionSeq.get()) {
                isMicOpen.set(false)
                isMicConnecting.set(false)
                if (speechDetected && activeClient.isReady) {
                    turnTriggerMs = SystemClock.elapsedRealtime()
                    awaitingUserReplyUntilMs = turnTriggerMs + LudoTimingConfig.FIRST_AUDIO_TIMEOUT_MS
                    activeClient.sendAudioStreamEnd()
                    // ইউজার কথা শেষ করলে AI-এর উত্তর সম্পূর্ণ বাজা পর্যন্ত অপেক্ষা রাখো
                    onActiveSpeakerChanged?.invoke("${seat.displayName} উত্তর দিচ্ছে…")
                }
                onMicStateChanged(false)
                updateBusyState()
                onStatusChanged(if (activeClient.isReady) "লাইভ: ${seat.displayName}" else "অফলাইন", activeClient.isReady)
            }
        }
    }

    private fun stopAudioRecordOnly() {
        runCatching { aec?.release() }
        aec = null
        val ar = audioRecord ?: return
        audioRecord = null
        runCatching { ar.stop() }
        runCatching { ar.release() }
    }

    private fun computeRms16Bit(pcm: ByteArray): Float {
        val samples = pcm.size / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val s = ((hi shl 8) or lo).toShort() / 32768.0
            sumSq += s * s
            i += 2
        }
        return sqrt(sumSq / samples).toFloat()
    }

    private fun buildSpeakerTasks(
        event: LudoEvent,
        state: LudoGameState,
        epoch: Long,
        nowMs: Long,
        level: BanterLevel
    ): List<SpeakerTask> {
        val aiSeats = state.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty()) return emptyList()

        fun seatAt(idx: Int): LudoSeat? = state.seats.getOrNull(idx)?.takeIf { it.isActive && it.type == SeatType.AI && it.personalityKey != null }
        val fallbackAi = lastSpeakerSeat?.takeIf { cur -> aiSeats.any { it.color == cur.color } } ?: aiSeats.first()

        return when (event) {
            is LudoEvent.TokenCaptured -> {
                val list = mutableListOf<SpeakerTask>()
                val attackerAi = seatAt(event.attackerSeat)
                val victimAi = seatAt(event.victimSeat)
                if (attackerAi != null) {
                    list.add(
                        SpeakerTask(
                            attackerAi, state,
                            "তুমি এইমাত্র ${event.victimName}-এর গুটি কেটে দিয়েছ! নিজের স্টাইলে আনন্দ/মজার খোঁচা দিয়ে ছোট করে বলো।",
                            epoch, TaskPriority.CAPTURE, nowMs
                        )
                    )
                }
                if (victimAi != null && victimAi.color != attackerAi?.color) {
                    list.add(
                        SpeakerTask(
                            victimAi, state,
                            "${event.attackerName} এইমাত্র তোমার গুটি কেটে দিয়েছে! নিজের স্টাইলে আফসোস বা মজার প্রতিশোধের খোঁচা দাও।",
                            epoch, TaskPriority.CAPTURE, nowMs
                        )
                    )
                }
                // ৩য় AI দর্শক থাকলে ঝাল মোডে বা ৪৫% ক্ষেত্রে ১টা ছোট মন্তব্য (মোট সর্বোচ্চ ৩ লাইন)
                val thirdAi = aiSeats.firstOrNull { it.color != attackerAi?.color && it.color != victimAi?.color }
                if (thirdAi != null && list.size < LudoTimingConfig.MAX_LINES_PER_EVENT &&
                    (level == BanterLevel.SPICY || Random.nextFloat() < 0.45f)
                ) {
                    list.add(
                        SpeakerTask(
                            thirdAi, state,
                            "${event.attackerName} মাত্র ${event.victimName}-এর গুটি কাটল! আগের কথার রেশ ধরে মজার ১ লাইনের মন্তব্য করো।",
                            epoch, TaskPriority.CAPTURE, nowMs
                        )
                    )
                }
                if (list.isEmpty()) list.add(SpeakerTask(fallbackAi, state, event.summaryBn, epoch, TaskPriority.CAPTURE, nowMs))
                list
            }
            is LudoEvent.GameStarted -> listOf(
                SpeakerTask(fallbackAi, state, "নতুন লুডো ম্যাচ এইমাত্র শুরু হয়েছে! সবাইকে মজার শুভেচ্ছা জানিয়ে খেলা শুরু করো।", epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.DiceRolled -> {
                val roller = seatAt(event.seat) ?: fallbackAi
                val msg = if (roller.color.seatIndex == event.seat) {
                    "তুমি ছক্কায় ৬ পেয়েছ এবং বাড়তি চাল পাচ্ছো! উত্তেজিত হয়ে ছোট মজার কথা বলো।"
                } else {
                    "${event.name} ছক্কায় ৬ পেয়েছে! ছোট মজার প্রতিক্রিয়া দাও।"
                }
                listOf(SpeakerTask(roller, state, msg, epoch, TaskPriority.NORMAL, nowMs))
            }
            is LudoEvent.TripleSixCancelled -> listOf(
                SpeakerTask(seatAt(event.seat) ?: fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.TokenReachedHome -> listOf(
                SpeakerTask(seatAt(event.seat) ?: fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.PlayerFinished -> listOf(
                SpeakerTask(seatAt(event.seat) ?: fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.NarrowEscape -> listOf(
                SpeakerTask(seatAt(event.seat) ?: fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.FarBehind -> listOf(
                SpeakerTask(seatAt(event.seat) ?: fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.CloseChaseAlert -> listOf(
                SpeakerTask(fallbackAi, state, event.summaryBn, epoch, TaskPriority.NORMAL, nowMs)
            )
            is LudoEvent.TokenEntered, is LudoEvent.NoValidMoves, is LudoEvent.UserSpoke -> emptyList()
        }
    }

    private fun formatBoardSummary(state: LudoGameState): String =
        state.activeSeats.joinToString(" | ") { s ->
            "${s.displayName}(${s.color.labelBn}): ঘরে ${s.finishedCount}/4, বাইরে ${4 - s.finishedCount - s.yardCount}, কাটা ${s.capturesMade}"
        }

    private fun buildPersonaSystemPrompt(
        seat: LudoSeat,
        personality: Personality,
        state: LudoGameState,
        level: BanterLevel
    ): String {
        val roleGuide = when (personality) {
            Personality.GIRLFRIEND -> "তুমি মারি — মিষ্টি, অভিমানী-দুষ্টু, খুনসুটি আর হাসিখুশি চলিত বাংলায় কথা বলো।"
            Personality.BERU -> "তুমি বিরু — নাটকীয়, গম্ভীর ও আত্মবিশ্বাসী শ্যাডো মার্শাল ভঙ্গিতে যুদ্ধের মতো মজার খোঁচা দিয়ে কথা বলো।"
            Personality.ROOT_PRO -> "তুমি জার্ভিস — শান্ত, বুদ্ধিদীপ্ত ও সূক্ষ্ম ব্রিটিশ রসিকতা (dry wit) নিয়ে কথা বলো।"
            Personality.COMIC -> "তুমি লিয়া — চঞ্চল, হাসিখুশি, প্রাণবন্ত ও কৌতুকপূর্ণ ভঙ্গিতে মজার খোঁচা দাও।"
            Personality.ASSISTANT -> "তুমি আলিয়া — স্মার্ট, আন্তরিক ও বন্ধুত্বপূর্ণ কৌশলগত মজা নিয়ে কথা বলো।"
        }
        val spice = when (level) {
            BanterLevel.SPICY -> "খোঁচা একটু ঝাল ও মজার রেষারেষিপূর্ণ রাখো, তবে গালি বা ব্যক্তিগত অপমান কখনো নয়!"
            else -> "খোঁচা হালকা, বন্ধুত্বপূর্ণ ও হাসিখুশি রাখো।"
        }
        val roster = state.activeSeats.joinToString(", ") {
            "${it.displayName} (${it.color.labelBn}${if (it.type == SeatType.HUMAN) ", মানুষ" else ", AI"})"
        }
        return """
$roleGuide
তুমি এখন বন্ধুত্বপূর্ণ লুডো ম্যাচ খেলছো। তোমার রঙ: ${seat.color.labelBn}।
খেলোয়াড়রা: $roster।

কঠোর নিয়ম:
- এটি একটি সম্পূর্ণ আলাদা লুডো গেম সেশন। কোনো ব্যক্তিগত চ্যাট, পুরনো মেমোরি বা ফোন কমান্ড উল্লেখ করবে না।
- শুধুমাত্র স্বাভাবিক চলিত বাংলায় ১–২টি ছোট, প্রাণবন্ত ও আবেগপূর্ণ বাক্যে উত্তর দেবে।
- ব্যবহারকারী যদি অন্য কোনো চরিত্রের নাম ধরে ডাকেন, তবে তুমি চুপ থাকবে।
- [গেম আড্ডার রেকর্ড]-এ লেখা অন্য কারও কথা কখনো নিজের কথা মনে করবে না।
- $spice
- গালি, অপমান বা বিদ্বেষ সম্পূর্ণ নিষিদ্ধ।
        """.trimIndent()
    }

    companion object {
        private const val LATENCY_TAG = "LudoLatency"
        private const val USER_ACCENT = 0xFF3656C9.toInt()
        private const val MAX_HISTORY_KEEP = 20
        private const val MAX_CONTEXT_LINES = 10
    }
}
