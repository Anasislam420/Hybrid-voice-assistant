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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * লুডোর জন্য ডাইনামিক Gemini Live ভয়েস ইঞ্জিন (কোনো আলাদা STT বা TTS নয়)।
 *
 * মূল বৈশিষ্ট্য:
 * - সম্পূর্ণ আলাদা `GeminiLiveClient` ইনস্ট্যান্স, খালি `tools`, এবং আলাদা গেম চ্যাট হিস্ট্রি
 *   (মূল ভয়েস মোড, ব্যক্তিগত চ্যাট বা GlobalUserMemory-তে কখনো কিছু যায় না)।
 * - ১টি AI চরিত্রের সাথে খেললে একই Live সেশন চালু থাকে (কোনো রিকানেক্ট দেরি নেই, প্রাণবন্ত আড্ডা)।
 * - একাধিক AI থাকলে চরিত্র বদলানোর আগে `resumptionHandle = null` করে নতুন কণ্ঠে সুইচ করে,
 *   এবং স্পিকারের নামসহ গেম রেকর্ড (`[গেম আড্ডা]`) পাঠায় যাতে কেউ পরিচয় গুলিয়ে না ফেলে।
 * - প্রতি ঘটনায় সর্বোচ্চ ২টি প্রতিক্রিয়া (যেমন গুটি কাটায়: অ্যাটাকার → ভিকটিম); অনন্ত লুপ নয়।
 * - মাইক ডিফল্টে বন্ধ; চাপলেই ১৬ kHz PCM সরাসরি Live সেশনে যায়, কথা শেষ হলে নিজে বন্ধ হয়।
 */
class LudoLiveVoiceEngine(
    http: OkHttpClient,
    private val apiKeyProvider: () -> String?,
    private val modelProvider: () -> String,
    private val voiceEnabledProvider: () -> Boolean,
    private val banterLevelProvider: () -> BanterLevel,
    private val humanNameProvider: () -> String,
    private val onStatusChanged: (label: String, isConnected: Boolean) -> Unit,
    private val onBubbleAdded: (speakerName: String, text: String, accentColor: Int, isUser: Boolean, replaceLast: Boolean) -> Unit,
    private val onMicStateChanged: (listening: Boolean) -> Unit,
    private val onNotice: (String) -> Unit,
    private val onHistoryUpdated: ((List<LudoChatBubble>) -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = GeminiLiveClient(http)
    private val player = AudioPlayer(onLevel = { })

    private val queueLock = Any()
    private val pendingTasks = ArrayDeque<SpeakerTask>()
    private var workerJob: Job? = null
    private var eventCollectorJob: Job? = null
    private var micJob: Job? = null

    private val epochSeq = AtomicLong(0L)
    private val micSessionSeq = AtomicLong(0L)
    private val isMicOpen = AtomicBoolean(false)
    private val isMicConnecting = AtomicBoolean(false)

    @Volatile private var activeSeat: LudoSeat? = null
    @Volatile private var activePersonaKey: String? = null
    @Volatile private var activeBanterLevel: BanterLevel = BanterLevel.LIGHT
    @Volatile private var activeConnectDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var activeTurnDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var turnAwaitingFirstAudio = false
    @Volatile private var turnTriggerMs = 0L

    private val userTranscriptBuf = StringBuilder()
    private val aiTranscriptBuf = StringBuilder()
    private var userBubbleOpen = false
    private var aiBubbleOpen = false

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var aec: AcousticEchoCanceler? = null

    // আলাদা গেম চ্যাট হিস্ট্রি (শুধুই লুডোর জন্য)
    private val gameChatLock = Any()
    private val gameChatHistory = mutableListOf<LudoChatBubble>()
    private var nextBubbleId = 1L

    private data class SpeakerTask(
        val seat: LudoSeat,
        val state: LudoGameState,
        val promptText: String,
        val epoch: Long
    )

    init {
        player.start(scope)
        eventCollectorJob = scope.launch {
            client.events.collect { evt -> handleLiveEvent(evt) }
        }
    }

    fun isMicActive(): Boolean = isMicOpen.get() || isMicConnecting.get()

    fun currentSeat(): LudoSeat? = activeSeat

    fun isConnectedTo(personaKey: String?): Boolean =
        personaKey != null && activePersonaKey == personaKey && client.isReady

    /** সেভ করা লুডো গেম চ্যাট হিস্ট্রি লোড করে (মূল চ্যাট থেকে সম্পূর্ণ আলাদা)। */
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

    /** নতুন ম্যাচ শুরু হলে পুরনো সেশন, বাফার ও গেম চ্যাট পুরোপুরি পরিষ্কার করে। */
    fun resetSessionForNewGame() {
        stopMic(sendEndSignal = false)
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        activeTurnDeferred?.complete(Unit)
        player.flush()
        userTranscriptBuf.clear()
        aiTranscriptBuf.clear()
        userBubbleOpen = false
        aiBubbleOpen = false
        clearHistory()
        closeSocketInternal()
    }

    /**
     * গেমের গুরুত্বপূর্ণ ঘটনায় (গুটি কাটা, ঘরে পৌঁছানো, জয়, ৬ ইত্যাদি) সংশ্লিষ্ট AI চরিত্রে
     * ডাইনামিক সুইচ করে লাইভ ভয়েস প্রতিক্রিয়া ট্রিগার করে (নন-ব্লকিং)।
     * প্রতি ঘটনায় সর্বোচ্চ ২ জন স্পিকার (যেমন অ্যাটাকার → ভিকটিম)।
     */
    fun enqueueGameEvent(event: LudoEvent, state: LudoGameState) {
        if (!voiceEnabledProvider()) return
        val level = banterLevelProvider()
        if (level == BanterLevel.OFF || !event.isMajor) return
        if (isMicActive()) return // মাইক খোলা থাকলে AI নিজে কথা বলবে না

        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            onStatusChanged("API কী সেট নেই", false)
            return
        }

        val tasks = buildSpeakerTasks(event, state, epochSeq.incrementAndGet())
        if (tasks.isEmpty()) return

        synchronized(queueLock) {
            // পুরনো জমে থাকা অপেক্ষমাণ ইভেন্ট বাদ দিয়ে নতুন ঘটনাকে অগ্রাধিকার দাও (ডাবল ল্যাগ রোধ)
            pendingTasks.clear()
            tasks.take(MAX_REACTIONS_PER_EVENT).forEach { pendingTasks.addLast(it) }
        }
        // চলমান পুরনো অডিও থামিয়ে নতুন ঘটনা তাৎক্ষণিক শুরু করো
        player.flush()
        activeTurnDeferred?.complete(Unit)
        ensureWorkerRunning()
    }

    /** ব্যবহারকারী ম্যানুয়ালি কোনো AI আসনে সুইচ করতে চাইলে। */
    fun switchSpeakerManual(seat: LudoSeat, state: LudoGameState) {
        if (seat.type != SeatType.AI || seat.personalityKey == null) return
        stopMic(sendEndSignal = false)
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        player.flush()
        activeTurnDeferred?.complete(Unit)
        scope.launch {
            val ok = ensureConnectedTo(seat, state, banterLevelProvider())
            if (ok) {
                onStatusChanged("লাইভ: ${seat.displayName}", true)
            }
        }
    }

    /**
     * পুশ-টু-টক মাইক শুরু (ডিফল্টে বন্ধ, শুধু ইউজার চাপলেই খুলবে)।
     * সক্রিয় AI-তে সরাসরি ১৬ kHz PCM অডিও স্ট্রিম পাঠায়; কথা শেষ হলে নিজে বন্ধ হয়।
     */
    fun startMic(targetSeat: LudoSeat, state: LudoGameState) {
        if (targetSeat.type != SeatType.AI || targetSeat.personalityKey == null) {
            onNotice("কথা বলার জন্য অন্তত ১টি AI খেলোয়াড় থাকতে হবে।")
            return
        }
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            onNotice("Gemini API কী সেট করা নেই।")
            return
        }

        // অবশ্যই আগে চলমান AI অডিও ও কিউ থামাও (ইকো ফিডব্যাক রোধ)
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        activeTurnDeferred?.complete(Unit)
        player.flush()
        commitAiBubbleIfPending()

        val myMicSeq = micSessionSeq.incrementAndGet()
        micJob?.cancel()
        stopAudioRecordOnly()
        isMicConnecting.set(true)
        isMicOpen.set(false)
        onStatusChanged("সংযোগ হচ্ছে: ${targetSeat.displayName}…", false)

        micJob = scope.launch {
            try {
                val connected = ensureConnectedTo(targetSeat, state, banterLevelProvider())
                if (myMicSeq != micSessionSeq.get()) return@launch
                isMicConnecting.set(false)
                if (!connected) {
                    onMicStateChanged(false)
                    onStatusChanged("সংযোগ ব্যর্থ", false)
                    onNotice("লাইভ ভয়েসে সংযোগ করা যায়নি — ইন্টারনেট চেক করুন।")
                    return@launch
                }
                delay(120L) // স্পিকার ইকো ড্রেইন
                if (myMicSeq != micSessionSeq.get()) return@launch
                recordOneShotPcmLoop(myMicSeq, targetSeat)
            } catch (_: CancellationException) {
                isMicConnecting.set(false)
                isMicOpen.set(false)
                onMicStateChanged(false)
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
        if (sendEndSignal && wasOpen && client.isReady) {
            client.sendAudioStreamEnd()
        }
        onMicStateChanged(false)
    }

    /** ভয়েস মিউট করলে অডিও থামিয়ে ও সেশন বন্ধ করে কোটা বাঁচায়। */
    fun onVoiceMuted() {
        stopMic(sendEndSignal = false)
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        activeTurnDeferred?.complete(Unit)
        player.flush()
        closeSocketInternal()
        onStatusChanged("ভয়েস বন্ধ (শুধু খেলা)", false)
    }

    fun release() {
        stopMic(sendEndSignal = false)
        epochSeq.incrementAndGet()
        synchronized(queueLock) { pendingTasks.clear() }
        workerJob?.cancel()
        workerJob = null
        eventCollectorJob?.cancel()
        eventCollectorJob = null
        closeSocketInternal()
        player.flush()
        player.stop()
        scope.cancel()
    }

    private fun closeSocketInternal() {
        client.resumptionHandle = null
        client.close()
        activePersonaKey = null
        activeSeat = null
        activeConnectDeferred?.complete(false)
        activeConnectDeferred = null
    }

    private fun ensureWorkerRunning() {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch {
            while (isActive) {
                val task = synchronized(queueLock) {
                    if (pendingTasks.isEmpty()) null else pendingTasks.removeFirst()
                } ?: break

                if (task.epoch != epochSeq.get() || !voiceEnabledProvider() || isMicActive()) continue
                runSpeakerTask(task)
            }
            workerJob = null
        }
    }

    private suspend fun runSpeakerTask(task: SpeakerTask) {
        val ok = ensureConnectedTo(task.seat, task.state, banterLevelProvider())
        if (!ok || task.epoch != epochSeq.get() || isMicActive()) return

        commitAiBubbleIfPending()
        val turnDone = CompletableDeferred<Unit>()
        activeTurnDeferred = turnDone
        turnAwaitingFirstAudio = true
        turnTriggerMs = SystemClock.elapsedRealtime()

        val boardLine = formatBoardSummary(task.state)
        val prompt = "[গেম আপডেট]\n$boardLine\n\nঘটনা: ${task.promptText}\n(১–২ ছোট, আবেগপূর্ণ ও মজার চলিত বাংলা বাক্যে সরাসরি বলো।)"
        Log.d(LATENCY_TAG, "[LiveEventSend] speaker=${task.seat.displayName} key=${task.seat.personalityKey}")
        client.sendHiddenSystemEvent(prompt)

        // টার্ন শেষ হওয়া ও AudioTrack বাফার খালি হওয়া পর্যন্ত অপেক্ষা (পরের স্পিকারের সাথে ওভারল্যাপ রোধ)
        withTimeoutOrNull(MAX_TURN_WAIT_MS) {
            turnDone.await()
        }
        if (task.epoch == epochSeq.get()) {
            player.awaitDrain(maxWaitMs = 6_000L)
        }
        if (activeTurnDeferred === turnDone) activeTurnDeferred = null
        commitAiBubbleIfPending()
    }

    private suspend fun ensureConnectedTo(seat: LudoSeat, state: LudoGameState, level: BanterLevel): Boolean {
        val targetKey = seat.personalityKey ?: return false
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) return false

        // একই AI চরিত্র ও একই খোঁচা লেভেল হলে রিকানেক্ট না করে চালু সেশনই ব্যবহার করো!
        if (client.isReady && activePersonaKey == targetKey && activeBanterLevel == level) {
            activeSeat = seat
            onStatusChanged("লাইভ: ${seat.displayName}", true)
            return true
        }

        // অন্য চরিত্রে সুইচ করার আগে অবশ্যই resumptionHandle মুছে দাও (ভুল কণ্ঠ/সেশন কনফ্লিক্ট রোধ)
        val connectStartNs = System.nanoTime()
        activeConnectDeferred?.complete(false)
        val readyDeferred = CompletableDeferred<Boolean>()
        activeConnectDeferred = readyDeferred

        client.resumptionHandle = null
        client.close()
        activePersonaKey = targetKey
        activeSeat = seat
        activeBanterLevel = level
        onStatusChanged("সংযোগ হচ্ছে: ${seat.displayName}…", false)

        val personality = Personality.fromKey(targetKey)
        val voiceName = seat.voiceName ?: personality.voice
        val model = modelProvider().ifBlank { SecureKeyStore.DEFAULT_MODEL }
        val systemPrompt = buildPersonaSystemPrompt(seat, personality, state, level)

        client.connect(
            apiKey = apiKey,
            model = model,
            systemPrompt = systemPrompt,
            tools = JSONArray(), // লুডোতে কোনো ফোন টুল কলিং নয়
            voiceName = voiceName,
            enableGoogleSearch = false
        )

        val ok = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { readyDeferred.await() } ?: false
        val connectMs = (System.nanoTime() - connectStartNs) / 1_000_000L
        Log.d(LATENCY_TAG, "[LiveConnect] speaker=${seat.displayName} voice=$voiceName ok=$ok ms=$connectMs")

        if (ok && activePersonaKey == targetKey) {
            // আলাদা গেম চ্যাট হিস্ট্রি নামসহ সিঙ্গেল "user" রেকর্ডে পাঠাও (পরিচয় গুলিয়ে ফেলা রোধ!)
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
        client.sendHistoryContext(listOf(ChatMessage(0L, "ludo_game", Role.USER, contextText, System.currentTimeMillis())))
    }

    private fun handleLiveEvent(evt: LiveEvent) {
        when (evt) {
            is LiveEvent.Connected -> {
                activeConnectDeferred?.complete(true)
            }
            is LiveEvent.Audio -> {
                if (!voiceEnabledProvider() || isMicOpen.get()) return
                if (turnAwaitingFirstAudio) {
                    turnAwaitingFirstAudio = false
                    val ms = if (turnTriggerMs > 0L) SystemClock.elapsedRealtime() - turnTriggerMs else -1L
                    Log.d(LATENCY_TAG, "[LiveFirstAudio] speaker=${activeSeat?.displayName} ms=$ms bytes=${evt.pcm.size}")
                }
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
                // AI কথা বলা শুরু করলে আগের ইউজার বাবলটি হিস্ট্রিতে সেভ করে নাও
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
                commitUserBubbleIfPending()
                commitAiBubbleIfPending()
                activeTurnDeferred?.complete(Unit)
            }
            is LiveEvent.Interrupted -> {
                player.flush()
                commitAiBubbleIfPending()
                activeTurnDeferred?.complete(Unit)
            }
            is LiveEvent.GoAway -> {
                client.resumptionHandle = null
                activePersonaKey = null
                activeConnectDeferred?.complete(false)
                onStatusChanged("পুনরায় সংযোগ প্রয়োজন", false)
            }
            is LiveEvent.Closed -> {
                activePersonaKey = null
                activeConnectDeferred?.complete(false)
                activeTurnDeferred?.complete(Unit)
                if (isMicActive()) {
                    stopMic(sendEndSignal = false)
                }
                onStatusChanged(if (evt.fatal) "API ত্রুটি (${evt.code})" else "সংযোগ বিচ্ছিন্ন", false)
            }
            is LiveEvent.ToolCall -> Unit // লুডোতে টুল কল নিষিদ্ধ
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
        val chunkBytes = 1280 // 40ms @ 16kHz PCM16 mono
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
        } catch (t: Throwable) {
            onMicStateChanged(false)
            onNotice("মাইক চালু করা যায়নি।")
            return
        }

        if (ar.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { ar.release() }
            onMicStateChanged(false)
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
            onStatusChanged("লাইভ শুনছে: ${seat.displayName}", true)

            kotlinx.coroutines.withContext(Dispatchers.IO) {
                while (myMicSeq == micSessionSeq.get() && client.isReady) {
                    val read = ar.read(buf, 0, buf.size)
                    if (read <= 0) break
                    val frame = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                    client.sendAudioDirect(frame)

                    val rms = computeRms16Bit(frame)
                    val frameMs = (read * 1000L) / (sampleRate * 2L)
                    if (rms >= SPEECH_START_RMS) {
                        speechDetected = true
                        silenceMs = 0L
                    } else if (speechDetected) {
                        silenceMs += frameMs
                    }

                    val elapsed = SystemClock.elapsedRealtime() - startedMs
                    if (speechDetected && silenceMs >= END_OF_SPEECH_SILENCE_MS) {
                        closeReason = "end_of_speech"
                        break
                    }
                    if (!speechDetected && elapsed >= NO_SPEECH_TIMEOUT_MS) {
                        closeReason = "no_speech_timeout"
                        break
                    }
                    if (elapsed >= MAX_MIC_DURATION_MS) {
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
                if (speechDetected && client.isReady) {
                    turnTriggerMs = SystemClock.elapsedRealtime()
                    client.sendAudioStreamEnd()
                }
                onMicStateChanged(false)
                onStatusChanged(if (client.isReady) "লাইভ: ${seat.displayName}" else "অফলাইন", client.isReady)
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

    private fun buildSpeakerTasks(event: LudoEvent, state: LudoGameState, epoch: Long): List<SpeakerTask> {
        val aiSeats = state.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty()) return emptyList()

        fun seatAt(idx: Int): LudoSeat? = state.seats.getOrNull(idx)?.takeIf { it.isActive && it.type == SeatType.AI && it.personalityKey != null }
        val fallbackAi = activeSeat?.takeIf { cur -> aiSeats.any { it.color == cur.color } } ?: aiSeats.first()

        return when (event) {
            is LudoEvent.TokenCaptured -> {
                val list = mutableListOf<SpeakerTask>()
                val attackerAi = seatAt(event.attackerSeat)
                val victimAi = seatAt(event.victimSeat)
                if (attackerAi != null) {
                    list.add(
                        SpeakerTask(
                            attackerAi,
                            state,
                            "তুমি এইমাত্র ${event.victimName}-এর গুটি কেটে দিয়েছ! নিজের স্টাইলে আনন্দ/মজার খোঁচা দিয়ে বলো।",
                            epoch
                        )
                    )
                }
                if (victimAi != null && victimAi.color != attackerAi?.color) {
                    list.add(
                        SpeakerTask(
                            victimAi,
                            state,
                            "${event.attackerName} এইমাত্র তোমার গুটি কেটে দিয়েছে! নিজের স্টাইলে আফসোস বা মজার প্রতিশোধের খোঁচা দাও।",
                            epoch
                        )
                    )
                }
                if (list.isEmpty()) list.add(SpeakerTask(fallbackAi, state, event.summaryBn, epoch))
                list
            }
            is LudoEvent.GameStarted -> listOf(
                SpeakerTask(fallbackAi, state, "নতুন লুডো ম্যাচ এইমাত্র শুরু হয়েছে! সবাইকে মজার শুভেচ্ছা জানিয়ে খেলা শুরু করো।", epoch)
            )
            is LudoEvent.DiceRolled -> {
                val roller = seatAt(event.seat) ?: fallbackAi
                val msg = if (roller.color.seatIndex == event.seat) {
                    "তুমি ছক্কায় ৬ পেয়েছ এবং বাড়তি চাল পাচ্ছো! উত্তেজিত হয়ে মজার কথা বলো।"
                } else {
                    "${event.name} ছক্কায় ৬ পেয়েছে! মজার প্রতিক্রিয়া দাও।"
                }
                listOf(SpeakerTask(roller, state, msg, epoch))
            }
            is LudoEvent.TripleSixCancelled -> {
                val roller = seatAt(event.seat) ?: fallbackAi
                listOf(SpeakerTask(roller, state, event.summaryBn, epoch))
            }
            is LudoEvent.TokenReachedHome -> {
                val seat = seatAt(event.seat) ?: fallbackAi
                listOf(SpeakerTask(seat, state, event.summaryBn, epoch))
            }
            is LudoEvent.PlayerFinished -> {
                val seat = seatAt(event.seat) ?: fallbackAi
                listOf(SpeakerTask(seat, state, event.summaryBn, epoch))
            }
            is LudoEvent.NarrowEscape -> {
                val seat = seatAt(event.seat) ?: fallbackAi
                listOf(SpeakerTask(seat, state, event.summaryBn, epoch))
            }
            is LudoEvent.FarBehind -> {
                val seat = seatAt(event.seat) ?: fallbackAi
                listOf(SpeakerTask(seat, state, event.summaryBn, epoch))
            }
            is LudoEvent.CloseChaseAlert -> listOf(SpeakerTask(fallbackAi, state, event.summaryBn, epoch))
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
- শুধুমাত্র স্বাভাবিক চলিত বাংলায় ১–২টি ছোট, প্রাণবন্ত ও আবেগপূর্ণ বাক্যে উত্তর দেবে (হাসি, উত্তেজনা বা আফসোস থাকবে)।
- [গেম আড্ডার রেকর্ড]-এ লেখা অন্য কারও কথা কখনো নিজের কথা মনে করবে না।
- $spice
- গালি, অপমান বা বিদ্বেষ সম্পূর্ণ নিষিদ্ধ।
        """.trimIndent()
    }

    companion object {
        private const val LATENCY_TAG = "LudoLatency"
        private const val USER_ACCENT = 0xFF3656C9.toInt()
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val MAX_TURN_WAIT_MS = 18_000L
        private const val MAX_REACTIONS_PER_EVENT = 2
        private const val MAX_HISTORY_KEEP = 20
        private const val MAX_CONTEXT_LINES = 10

        private const val SPEECH_START_RMS = 0.018f
        private const val END_OF_SPEECH_SILENCE_MS = 1_000L
        private const val NO_SPEECH_TIMEOUT_MS = 5_000L
        private const val MAX_MIC_DURATION_MS = 15_000L
    }
}
