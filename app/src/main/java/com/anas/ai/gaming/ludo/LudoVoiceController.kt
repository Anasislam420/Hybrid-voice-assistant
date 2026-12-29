package com.anas.ai.gaming.ludo

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * লুডোর পালাক্রমে TTS প্লেব্যাক (`gemini-3.8-flash-lite-tts`, 24 kHz PCM) ও Push-to-Talk মাইক কন্ট্রোলার।
 *
 * - প্রতি স্পিকারের নিজস্ব কণ্ঠ (Personality.voice) আলাদাভাবে সিন্থেসাইজ করে (২+ AI চরিত্র সাপোর্ট)।
 * - মাইক চালু করার আগে অবশ্যই TTS প্লেব্যাক থামায়, যেন AI-এর আওয়াজ ইনপুট হিসেবে ফিরে না আসে।
 * - ভয়েস অফ থাকলে কোনো TTS API কল হয় না (শুধু স্পিচ বাবল দেখায়)।
 * - কোনো API key লগে রাখা হয় না।
 */
class LudoVoiceController(
    private val context: Context,
    private val http: OkHttpClient,
    private val apiKeyProvider: () -> String?,
    private val onSpeakingBubble: (LudoBanterLine) -> Unit,
    private val onMicStateChanged: (listening: Boolean) -> Unit,
    private val onUserSpeechRecognized: (String) -> Unit,
    private val onNotice: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playbackSeq = AtomicLong(0L)
    private val micSessionSeq = AtomicLong(0L)
    private val isSpeaking = AtomicBoolean(false)
    private var playJob: Job? = null
    private var pendingMicJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var micListening = false

    fun isMicActive(): Boolean = micListening || pendingMicJob?.isActive == true

    // আলাদা আলাদা লেটেন্সি পরিমাপ (STT -> Director -> TTS -> First Audio) — ইউজারের কথা লগ হয় না
    @Volatile private var tMicReadyMs: Long = 0L
    @Volatile private var tSpeechEndMs: Long = 0L
    @Volatile private var tSttResultMs: Long = 0L
    @Volatile private var lastSttMs: Long = -1L

    fun enqueueLines(lines: List<LudoBanterLine>, voiceEnabled: Boolean, directorMs: Long = -1L, fromUserSpeech: Boolean = false) {
        if (lines.isEmpty()) return
        // মাইক শোনার সময় AI কথা বলবে না (ফিডব্যাক রোধ)
        if (micListening) return

        val seq = playbackSeq.incrementAndGet()
        playJob?.cancel()
        stopAudioTrackOnly()

        playJob = scope.launch {
            try {
                for ((idx, line) in lines.withIndex()) {
                    if (seq != playbackSeq.get() || micListening) return@launch
                    onSpeakingBubble(line)

                    if (!voiceEnabled) {
                        delay(1_100L)
                        continue
                    }

                    val ttsStartNs = System.nanoTime()
                    val pcm = synthesizePcm24k(line)
                    val ttsMs = (System.nanoTime() - ttsStartNs) / 1_000_000L
                    if (seq != playbackSeq.get() || micListening) return@launch
                    if (idx == 0) {
                        Log.d("LudoLatency", "[TTS] voice=${line.voiceName} ms=$ttsMs bytes=${pcm?.size ?: 0}")
                    }
                    if (pcm != null && pcm.isNotEmpty()) {
                        playPcm24kBlocking(
                            pcm = pcm,
                            seq = seq,
                            logFirstAudio = (idx == 0),
                            directorMs = directorMs,
                            ttsMs = ttsMs,
                            fromUserSpeech = fromUserSpeech
                        )
                    } else {
                        delay(900L)
                    }
                    delay(180L)
                }
            } catch (_: CancellationException) {
                // নতুন ইভেন্ট বা মাইক চালু হওয়ার কারণে পরিচ্ছন্নভাবে বাতিল
            } finally {
                isSpeaking.set(false)
            }
        }
    }

    /** নতুন মাইক কমান্ড বা গেম শেষের সময় সব চলমান TTS সাথে সাথে থামায়। */
    fun stopSpeaking() {
        playbackSeq.incrementAndGet()
        playJob?.cancel()
        playJob = null
        stopAudioTrackOnly()
        isSpeaking.set(false)
    }

    fun startPushToTalk(micEnabled: Boolean = true) {
        if (!micEnabled) {
            onNotice("মাইক বন্ধ করা আছে।")
            return
        }
        // অবশ্যই আগে TTS বন্ধ করো, যাতে AI-এর আওয়াজ মাইকে ফিরে না আসে
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onNotice("এই ডিভাইসে ভয়েস রিকগনিশন উপলব্ধ নয়।")
            return
        }
        // পুরনো কোনো পেন্ডিং মাইক স্টার্ট বা সেশন থাকলে পরিষ্কারভাবে বাতিল করো
        val myMicSeq = micSessionSeq.incrementAndGet()
        pendingMicJob?.cancel()
        destroyRecognizerOnly()
        micListening = false
        pendingMicJob = scope.launch {
            delay(140L) // স্পিকার ইকো ড্রেইন বিরতি
            if (myMicSeq != micSessionSeq.get()) return@launch
            pendingMicJob = null
            startRecognizerInternal(myMicSeq)
        }
    }

    fun stopPushToTalk() {
        micSessionSeq.incrementAndGet()
        pendingMicJob?.cancel()
        pendingMicJob = null
        destroyRecognizerOnly()
        micListening = false
        onMicStateChanged(false)
    }

    private fun destroyRecognizerOnly() {
        val sr = recognizer ?: return
        recognizer = null
        runCatching { sr.stopListening() }
        runCatching { sr.cancel() }
        runCatching { sr.destroy() }
    }

    private fun closeMicForSession(myMicSeq: Long) {
        if (myMicSeq != micSessionSeq.get()) return
        micSessionSeq.incrementAndGet()
        pendingMicJob?.cancel()
        pendingMicJob = null
        destroyRecognizerOnly()
        micListening = false
        onMicStateChanged(false)
    }

    private fun startRecognizerInternal(myMicSeq: Long) {
        if (myMicSeq != micSessionSeq.get()) return
        runCatching {
            destroyRecognizerOnly()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (myMicSeq != micSessionSeq.get()) {
                        runCatching { sr.cancel(); sr.destroy() }
                        return
                    }
                    tMicReadyMs = SystemClock.elapsedRealtime()
                    tSpeechEndMs = 0L
                    tSttResultMs = 0L
                    micListening = true
                    onMicStateChanged(true)
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (myMicSeq != micSessionSeq.get()) return
                    tSpeechEndMs = SystemClock.elapsedRealtime()
                    // কথা শেষ হওয়া মাত্রই UI-তে মাইক বন্ধ দেখাও; রেজাল্ট এলে রিকগনাইজার ধ্বংস হবে, আর নিজে খুলবে না
                    micListening = false
                    onMicStateChanged(false)
                }

                override fun onError(error: Int) {
                    if (myMicSeq != micSessionSeq.get()) return
                    closeMicForSession(myMicSeq)
                    if (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        onNotice("মাইক ব্যবহার করা যায়নি।")
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (myMicSeq != micSessionSeq.get()) return
                    val now = SystemClock.elapsedRealtime()
                    tSttResultMs = now
                    val sttTotalMs = if (tMicReadyMs > 0L) now - tMicReadyMs else -1L
                    val sttFinalizeMs = if (tSpeechEndMs > 0L) now - tSpeechEndMs else -1L
                    lastSttMs = sttTotalMs
                    Log.d("LudoLatency", "[STT] totalMs=$sttTotalMs finalizeAfterSpeechEndMs=$sttFinalizeMs")
                    val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    // অবশ্যই আগে মাইক পুরোপুরি বন্ধ করো, কখনো নিজে থেকে আবার খুলবে না
                    closeMicForSession(myMicSeq)
                    if (heard.isNotEmpty()) {
                        onUserSpeechRecognized(heard)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)
        }.onFailure {
            closeMicForSession(myMicSeq)
            onNotice("মাইক চালু করা যায়নি।")
        }
    }

    private suspend fun synthesizePcm24k(line: LudoBanterLine): ByteArray? = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) return@withContext null

        val contentItem = JSONObject()
            .put("type", "text")
            .put("text", line.text)
            .put(
                "annotations",
                JSONArray().put(
                    JSONObject()
                        .put("type", "speech_metadata")
                        .put("style", line.style.ifBlank { "friendly playful" })
                )
            )
        val payload = JSONObject()
            .put("model", TTS_MODEL)
            .put(
                "input",
                JSONArray().put(
                    JSONObject()
                        .put("type", "user_input")
                        .put("content", JSONArray().put(contentItem))
                )
            )
            .put(
                "response_format",
                JSONObject()
                    .put("type", "audio")
                    .put("mime_type", "audio/l16")
                    .put("sample_rate", SAMPLE_RATE)
            )
            .put(
                "generation_config",
                JSONObject().put(
                    "speech_config",
                    JSONArray().put(JSONObject().put("voice", line.voiceName))
                )
            )

        val req = Request.Builder()
            .url(INTERACTIONS_URL)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.d(TAG, "TTS HTTP ${resp.code}")
                    return@withContext null
                }
                val body = resp.body?.string().orEmpty()
                val b64 = extractAudioBase64(body) ?: return@withContext null
                Base64.decode(b64, Base64.DEFAULT)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "TTS error: ${t.javaClass.simpleName}")
            null
        }
    }

    private fun extractAudioBase64(raw: String): String? = runCatching {
        val root = JSONObject(raw)
        root.optJSONObject("output_audio")?.optString("data")?.takeIf { it.isNotBlank() }?.let { return it }
        val steps = root.optJSONArray("steps")
        if (steps != null) {
            for (i in steps.length() - 1 downTo 0) {
                val content = steps.optJSONObject(i)?.optJSONArray("content") ?: continue
                for (j in content.length() - 1 downTo 0) {
                    val part = content.optJSONObject(j) ?: continue
                    if (part.optString("type") == "audio") {
                        part.optString("data").takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            }
        }
        null
    }.getOrNull()

    private suspend fun playPcm24kBlocking(
        pcm: ByteArray,
        seq: Long,
        logFirstAudio: Boolean = false,
        directorMs: Long = -1L,
        ttsMs: Long = -1L,
        fromUserSpeech: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 4)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return@withContext

        activeTrack = track
        isSpeaking.set(true)
        try {
            track.play()
            var offset = 0
            var loggedFirst = false
            while (offset < pcm.size && seq == playbackSeq.get() && !micListening) {
                val chunk = minOf(4096, pcm.size - offset)
                val written = track.write(pcm, offset, chunk)
                if (written <= 0) break
                if (logFirstAudio && !loggedFirst) {
                    loggedFirst = true
                    val now = SystemClock.elapsedRealtime()
                    val fromResult = if (fromUserSpeech && tSttResultMs > 0L) now - tSttResultMs else -1L
                    val fromSpeechEnd = if (fromUserSpeech && tSpeechEndMs > 0L) now - tSpeechEndMs else -1L
                    Log.d(
                        "LudoLatency",
                        "[FirstAudio] fromUserSpeech=$fromUserSpeech sttMs=${if (fromUserSpeech) lastSttMs else -1L} " +
                            "directorMs=$directorMs ttsMs=$ttsMs " +
                            "firstAudioAfterSttResultMs=$fromResult firstAudioAfterSpeechEndMs=$fromSpeechEnd"
                    )
                }
                offset += written
            }
            // প্লেব্যাক শেষ হওয়া পর্যন্ত হালকা অপেক্ষা
            val estRemainMs = (minBuf * 1000L) / (SAMPLE_RATE * 2)
            delay(estRemainMs.coerceIn(60L, 280L))
        } catch (_: Throwable) {
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.stop() }
            runCatching { track.release() }
            isSpeaking.set(false)
        }
    }

    private fun stopAudioTrackOnly() {
        val t = activeTrack ?: return
        activeTrack = null
        runCatching { t.pause() }
        runCatching { t.flush() }
        runCatching { t.stop() }
        runCatching { t.release() }
    }

    fun release() {
        stopSpeaking()
        micSessionSeq.incrementAndGet()
        pendingMicJob?.cancel()
        pendingMicJob = null
        micListening = false
        destroyRecognizerOnly()
        scope.cancel()
    }

    companion object {
        private const val TAG = "LudoVoice"
        const val TTS_MODEL = "gemini-3.8-flash-lite-tts"
        private const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private const val SAMPLE_RATE = 24_000
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
