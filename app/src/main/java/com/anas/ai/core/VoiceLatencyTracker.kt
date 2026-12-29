package com.anas.ai.core

import android.os.SystemClock
import android.util.Log

/**
 * ভয়েস টার্ন লেটেন্সি ট্র্যাকার (Voice Latency Instrumentation).
 * প্রতিটি ভয়েস টার্নে মনোটোনিক ঘড়ি (SystemClock.elapsedRealtime) ব্যবহার করে
 * এন্ড-অব-স্পিচ, সার্ভার রেসপন্স, অডিওট্র্যাক রাইট এবং প্লেব্যাকের সময় নিখুঁতভাবে রেকর্ড করে।
 * 
 * গুরুত্বপূর্ণ: কোনো ব্যক্তিগত অডিও ডেটা বা ট্রান্সক্রিপ্ট টেক্সট লগ করা হয় না।
 */
object VoiceLatencyTracker {
    private const val TAG = "VoiceLatency"
    private const val LATENCY_TAG = "LatencyTracker"

    /** ক্লক প্রোভাইডার (ডিফল্ট: SystemClock.elapsedRealtime, টেস্টে কাস্টমাইজযোগ্য) */
    var clock: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    var currentTurnId: Long = 0L
        private set

    @Volatile
    var isTurnInProgress: Boolean = false
        private set

    // Monotonic timestamps (ms)
    @Volatile private var tUserSpeechStart: Long = 0L
    @Volatile private var tUserLastVoice: Long = 0L
    @Volatile private var tClientSilenceDetected: Long = 0L
    @Volatile private var tServerFirstAudioWs: Long = 0L
    @Volatile private var tFirstServerChunk: Long = 0L
    @Volatile private var tAudioTrackWriteStart: Long = 0L
    @Volatile private var tAudioTrackWriteDone: Long = 0L
    @Volatile private var tFirstAudioPlaybackObserved: Long = 0L
    @Volatile private var tServerTurnComplete: Long = 0L
    @Volatile private var tPlaybackComplete: Long = 0L

    @Volatile private var audioChunksReceivedInTurn: Int = 0
    @Volatile private var totalAudioBytesInTurn: Int = 0
    @Volatile private var firstAudioTrackChunkWritten: Boolean = false
    @Volatile private var latencyLoggedForTurn: Boolean = false

    /** ইউজার কথা বলা শুরু করলে (প্রথম ভয়েস অ্যাক্টিভ ফ্রেম) কল হয় */
    fun onUserSpeechStart() {
        val now = clock()
        if (!isTurnInProgress) {
            currentTurnId++
            isTurnInProgress = true
            firstAudioTrackChunkWritten = false
            audioChunksReceivedInTurn = 0
            totalAudioBytesInTurn = 0

            tUserSpeechStart = now
            tUserLastVoice = now
            tClientSilenceDetected = 0L
            tServerFirstAudioWs = 0L
            tFirstServerChunk = 0L
            tAudioTrackWriteStart = 0L
            tAudioTrackWriteDone = 0L
            tFirstAudioPlaybackObserved = 0L
            tServerTurnComplete = 0L
            tPlaybackComplete = 0L
            latencyLoggedForTurn = false

            Log.i(TAG, "[Turn #$currentTurnId] [1. SPEECH_START] t=${now}ms")
        }
    }

    /** ব্যবহারকারীর কথা বলার সময় প্রতি অ্যাক্টিভ ভয়েস ফ্রেমে টাইমস্ট্যাম্প আপডেট করে */
    fun onUserVoiceFrame() {
        tUserLastVoice = clock()
    }

    /** ক্লায়েন্টে সাইলেন্স পজ ডিটেক্ট হলে কল হয় */
    fun onClientSilenceDetected(silencePauseMs: Long) {
        if (isTurnInProgress && tClientSilenceDetected == 0L) {
            tClientSilenceDetected = clock()
            val speechDuration = if (tUserLastVoice >= tUserSpeechStart) tUserLastVoice - tUserSpeechStart else 0L
            Log.i(
                TAG,
                "[Turn #$currentTurnId] [2. SILENCE_DETECTED] t=${tClientSilenceDetected}ms | " +
                    "speechDuration=${speechDuration}ms | silencePauseThreshold=${silencePauseMs}ms"
            )
        }
    }

    /** সার্ভার থেকে প্রথম অডিও বা টেক্সট চাঙ্ক পৌঁছালে প্রথম চাঙ্ক টাইমস্ট্যাম্প রেকর্ড করে */
    fun onServerFirstChunkReceived(chunkBytes: Int = 0) {
        val now = clock()
        if (isTurnInProgress && tFirstServerChunk == 0L) {
            tFirstServerChunk = now
            val fromLastVoice = if (tUserLastVoice > 0L) now - tUserLastVoice else -1L
            val fromSilence = if (tClientSilenceDetected > 0L) now - tClientSilenceDetected else -1L
            runCatching {
                Log.d(
                    LATENCY_TAG,
                    "turn=#$currentTurnId firstResponseMs=$now fromLastVoiceMs=$fromLastVoice fromSilenceMs=$fromSilence source=chunk"
                )
            }
        }
    }

    /** সার্ভার থেকে প্রথম অডিও চাঙ্ক WebSocket-এ পৌঁছালে কল হয় */
    fun onServerFirstAudioReceivedWs(chunkBytes: Int) {
        val now = clock()
        val recordedFirstChunkNow = isTurnInProgress && tFirstServerChunk == 0L
        if (recordedFirstChunkNow) {
            tFirstServerChunk = now
        }
        if (isTurnInProgress && tServerFirstAudioWs == 0L) {
            tServerFirstAudioWs = now
            val serverResponseTimeFromLastVoice = if (tUserLastVoice > 0) now - tUserLastVoice else -1L
            val serverResponseTimeFromSilence = if (tClientSilenceDetected > 0) now - tClientSilenceDetected else -1L

            if (recordedFirstChunkNow) {
                runCatching {
                    Log.d(
                        LATENCY_TAG,
                        "turn=#$currentTurnId firstResponseMs=$now fromLastVoiceMs=$serverResponseTimeFromLastVoice fromSilenceMs=$serverResponseTimeFromSilence source=audio"
                    )
                }
            }
            Log.i(
                TAG,
                "[Turn #$currentTurnId] [3. SERVER_FIRST_AUDIO_WS] t=${now}ms | chunkBytes=$chunkBytes | " +
                    "serverTTFTFromLastVoice=${serverResponseTimeFromLastVoice}ms | " +
                    "serverTTFTFromSilence=${serverResponseTimeFromSilence}ms"
            )
        }
        audioChunksReceivedInTurn++
        totalAudioBytesInTurn += chunkBytes
    }

    /** AudioPlayer প্রথম চাঙ্ক AudioTrack-এ রাইট শুরু করার মুহূর্তে কল হয় */
    fun onAudioTrackFirstWriteStart() {
        val now = clock()
        if (isTurnInProgress && !firstAudioTrackChunkWritten && tAudioTrackWriteStart == 0L) {
            tAudioTrackWriteStart = now
            val wsToPlayerQueueDelay = if (tServerFirstAudioWs > 0) now - tServerFirstAudioWs else -1L
            Log.i(
                TAG,
                "[Turn #$currentTurnId] [4. AUDIOTRACK_WRITE_START] t=${now}ms | " +
                    "wsToPlayerQueueDelay=${wsToPlayerQueueDelay}ms"
            )
        }
    }

    /** AudioPlayer প্রথম চাঙ্ক AudioTrack-এ রাইট শেষ করার মুহূর্তে কল হয় */
    fun onAudioTrackFirstWriteDone(writtenBytes: Int, headPosition: Int) {
        val now = clock()
        if (isTurnInProgress && !firstAudioTrackChunkWritten) {
            firstAudioTrackChunkWritten = true
            tAudioTrackWriteDone = now
            val writeBlockingDuration = if (tAudioTrackWriteStart > 0) now - tAudioTrackWriteStart else 0L
            val totalTimeToAudioTrackWritten = if (tUserLastVoice > 0) now - tUserLastVoice else -1L

            Log.i(
                TAG,
                "[Turn #$currentTurnId] [5. AUDIOTRACK_WRITE_DONE] t=${now}ms | writtenBytes=$writtenBytes | " +
                    "headPos=$headPosition | writeDuration=${writeBlockingDuration}ms | " +
                    "totalTimeToTrackWritten=${totalTimeToAudioTrackWritten}ms"
            )
        }
    }

    /**
     * অডিওট্র্যাক প্লেব্যাক শুরুর ফ্রেম হেড মুভমেন্ট পর্যবেক্ষণ
     * (AudioTrack.playbackHeadPosition অগ্রগতি বা হার্ডওয়্যার প্লেব্যাক সূচনা)
     */
    fun onPlaybackObserved(headPosition: Int) {
        val now = clock()
        if (isTurnInProgress && tFirstAudioPlaybackObserved == 0L && firstAudioTrackChunkWritten) {
            tFirstAudioPlaybackObserved = now
            val hwBufferDrainDelay = if (tAudioTrackWriteDone > 0) now - tAudioTrackWriteDone else 0L
            val totalAudibleLatency = if (tUserLastVoice > 0) now - tUserLastVoice else -1L

            Log.i(
                TAG,
                "[Turn #$currentTurnId] [6. PLAYBACK_STARTED] t=${now}ms | headPos=$headPosition | " +
                    "hwDrainEst=${hwBufferDrainDelay}ms | TOTAL_AUDIBLE_LATENCY=${totalAudibleLatency}ms"
            )
            emitLatencyBreakdownLog()
        }
    }

    private fun emitLatencyBreakdownLog() {
        if (latencyLoggedForTurn) return
        latencyLoggedForTurn = true
        val userSpeechEndMs = if (tClientSilenceDetected > 0L) tClientSilenceDetected else tUserLastVoice
        val firstServerChunkMs = if (tFirstServerChunk > 0L) tFirstServerChunk else tServerFirstAudioWs
        val speakerPlayStartMs = if (tFirstAudioPlaybackObserved > 0L) tFirstAudioPlaybackObserved else tAudioTrackWriteDone
        val ttfa = if (userSpeechEndMs > 0L && firstServerChunkMs >= userSpeechEndMs) firstServerChunkMs - userSpeechEndMs else -1L
        val playDelay = if (firstServerChunkMs > 0L && speakerPlayStartMs >= firstServerChunkMs) speakerPlayStartMs - firstServerChunkMs else -1L
        val totalLatencyMs = if (userSpeechEndMs > 0L && speakerPlayStartMs >= userSpeechEndMs) speakerPlayStartMs - userSpeechEndMs else -1L
        runCatching {
            Log.d(
                LATENCY_TAG,
                "turn=#$currentTurnId userSpeechEndMs=$userSpeechEndMs " +
                    "firstServerChunkMs=$firstServerChunkMs (TTFA=${ttfa}ms) " +
                    "speakerPlayStartMs=$speakerPlayStartMs (PlayDelay=${playDelay}ms) " +
                    "totalLatencyMs=$totalLatencyMs"
            )
        }
    }

    /** সার্ভার যখন TurnComplete ইভেন্ট পাঠায় */
    fun onServerTurnComplete() {
        val now = clock()
        if (isTurnInProgress && tServerTurnComplete == 0L) {
            tServerTurnComplete = now
            val serverStreamDuration = if (tServerFirstAudioWs > 0) now - tServerFirstAudioWs else 0L
            Log.i(
                TAG,
                "[Turn #$currentTurnId] [7. SERVER_TURN_COMPLETE] t=${now}ms | chunksReceived=$audioChunksReceivedInTurn | " +
                    "totalAudioBytes=$totalAudioBytesInTurn | serverStreamDuration=${serverStreamDuration}ms"
            )
        }
    }

    /** প্লেয়ারের সব কিউড অডিও বাজানো সম্পন্ন হলে কল হয় */
    fun onPlaybackComplete() {
        val now = clock()
        if (isTurnInProgress) {
            emitLatencyBreakdownLog()
            tPlaybackComplete = now
            val totalTurnDuration = if (tUserSpeechStart > 0) now - tUserSpeechStart else 0L
            val totalTimeToSpeech = if (tUserLastVoice > 0 && tFirstAudioPlaybackObserved > 0) {
                tFirstAudioPlaybackObserved - tUserLastVoice
            } else if (tUserLastVoice > 0 && tAudioTrackWriteDone > 0) {
                tAudioTrackWriteDone - tUserLastVoice
            } else {
                -1L
            }

            Log.i(
                TAG,
                "[Turn #$currentTurnId] [8. TURN_FINISHED] t=${now}ms | " +
                    "totalTurnTurnaround=${totalTimeToSpeech}ms | totalTurnDuration=${totalTurnDuration}ms | " +
                    "SUMMARY: [last_voice=${tUserLastVoice}ms -> server_first_audio=${tServerFirstAudioWs}ms -> " +
                    "audiotrack_write=${tAudioTrackWriteDone}ms -> audible=${tFirstAudioPlaybackObserved}ms]"
            )
            isTurnInProgress = false
        }
    }

    /** ব্যবহারকারী কথার মাঝে ইন্টারাপ্ট (Barge-in) করলে কল হয় */
    fun onTurnInterrupted() {
        if (isTurnInProgress) {
            val now = clock()
            Log.i(TAG, "[Turn #$currentTurnId] [INTERRUPTED] t=${now}ms (Barge-in detected)")
            isTurnInProgress = false
        }
    }

    /** টেস্ট বা ডিবাগিংয়ের জন্য বর্তমান স্টেট রিসেট */
    fun resetForTest() {
        currentTurnId = 0L
        isTurnInProgress = false
        firstAudioTrackChunkWritten = false
        audioChunksReceivedInTurn = 0
        totalAudioBytesInTurn = 0
        tUserSpeechStart = 0L
        tUserLastVoice = 0L
        tClientSilenceDetected = 0L
        tServerFirstAudioWs = 0L
        tFirstServerChunk = 0L
        tAudioTrackWriteStart = 0L
        tAudioTrackWriteDone = 0L
        tFirstAudioPlaybackObserved = 0L
        tServerTurnComplete = 0L
        tPlaybackComplete = 0L
        latencyLoggedForTurn = false
    }

    // গেটার মেথড টেস্টের জন্য
    fun getUserLastVoice(): Long = tUserLastVoice
    fun getServerFirstAudioWs(): Long = tServerFirstAudioWs
    fun getAudioTrackWriteDone(): Long = tAudioTrackWriteDone
    fun getFirstAudioPlaybackObserved(): Long = tFirstAudioPlaybackObserved
}
