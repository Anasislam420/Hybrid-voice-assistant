package com.anas.ai.wakeword

import java.util.ArrayDeque

/**
 * ধাপ ৩: জিরো-ড্রপ হ্যান্ডঅফ স্টেট মেশিন।
 * OFF -> LISTENING -> DETECTED -> CONNECTING -> SESSION -> LISTENING
 */
enum class WakeWordSessionState {
    OFF,
    LISTENING,
    DETECTED,
    CONNECTING,
    SESSION
}

/**
 * ওয়েক-ওয়ার্ড শনাক্তকরণ (`DETECTED`) থেকে WebSocket + `setupComplete` (`SESSION`) পর্যন্ত
 * অডিও ফ্রেমগুলোকে কোনো ফাঁক বা ডুপ্লিকেট ছাড়া ক্রমানুসারে বাফার ও ফ্লাশ করে।
 *
 * - `OFF` ও `LISTENING` অবস্থায় কোনো অডিও নেটওয়ার্কে যায় না বা ডিস্কে সেভ হয় না।
 * - `DETECTED` হলে মাইক বন্ধ না করেই প্রি-রোল (~১.৫ সেকেন্ড) ও পরবর্তী ৪০ms ফ্রেমগুলো বাফারে জমায়।
 * - বাফার overflow (সর্বোচ্চ ~১০ সেকেন্ড), কানেকশন ফেল ও timeout পরিচ্ছন্নভাবে হ্যান্ডল করে।
 */
class ZeroDropHandoffManager(
    private val maxBufferedBytes: Int = DEFAULT_MAX_BUFFER_BYTES,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_BYTES,
    private val onStateChanged: ((WakeWordSessionState) -> Unit)? = null,
    private val maxBufferDurationMs: Long = MAX_BUFFER_DURATION_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private val lock = Any()
    private val queue = ArrayDeque<ByteArray>()
    private var bufferedBytes = 0
    private var bufferStartedAtMs = 0L

    @Volatile
    var isBufferExpired: Boolean = false
        private set

    @Volatile
    var state: WakeWordSessionState = WakeWordSessionState.OFF
        private set

    @Volatile
    var overflowDroppedChunks: Int = 0
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun startListening(): Boolean = synchronized(lock) {
        clearBufferLocked()
        lastError = null
        transitionLocked(WakeWordSessionState.LISTENING)
        true
    }

    /**
     * সরাসরি ম্যানুয়াল সেশন শুরুর জন্য (`OFF/LISTENING -> CONNECTING`)।
     * মাইক আগে থেকেই চালু থাকলে [preRollBytes] প্রি-রোলও কানেকশন ওপেন হওয়ার সাথে সাথেই ফ্লাশ হয়।
     */
    fun startManualConnecting(preRollBytes: ByteArray = ByteArray(0)): Boolean = synchronized(lock) {
        clearBufferLocked()
        lastError = null
        bufferStartedAtMs = clockMs()
        if (preRollBytes.isNotEmpty()) {
            enqueueChunkedLocked(preRollBytes)
        }
        transitionLocked(WakeWordSessionState.CONNECTING)
        true
    }

    /**
     * ওয়েক-ওয়ার্ড শনাক্ত হলে (`LISTENING -> DETECTED -> CONNECTING`):
     * রিং বাফারের শেষ ~১.৫ সেকেন্ড অডিও (যা ইতিমধ্যে বর্তমান চাঙ্কসহ রয়েছে) ক্রমানুসারে বাফারে যুক্ত করে।
     */
    fun onWakeWordDetected(preRollBytes: ByteArray): Boolean = synchronized(lock) {
        if (state != WakeWordSessionState.LISTENING) return false
        clearBufferLocked()
        lastError = null
        bufferStartedAtMs = clockMs()
        transitionLocked(WakeWordSessionState.DETECTED)
        if (preRollBytes.isNotEmpty()) {
            enqueueChunkedLocked(preRollBytes)
        }
        transitionLocked(WakeWordSessionState.CONNECTING)
        true
    }

    /**
     * প্রতিটি ৪০ms অডিও চাঙ্কে কল করা হয়।
     * - `OFF` / `LISTENING`: নেটওয়ার্কে কিছু পাঠায় না (রিটার্ন false)।
     * - `DETECTED` / `CONNECTING`: ৪ সেকেন্ডের মধ্যে থাকলে FIFO বাফারে জমায় (চলমান বাক্যের মাঝখান থেকে কাটে না);
     *   ৪ সেকেন্ড পেরোলে পুরো বাফার বাতিল করে `isBufferExpired = true` করে দেয়।
     * - `SESSION`: সরাসরি `sendDirect` কল করে।
     */
    fun onAudioChunk(pcm16Le: ByteArray, sendDirect: (ByteArray) -> Unit): Boolean {
        if (pcm16Le.isEmpty()) return false
        synchronized(lock) {
            return when (state) {
                WakeWordSessionState.OFF,
                WakeWordSessionState.LISTENING -> false
                WakeWordSessionState.DETECTED,
                WakeWordSessionState.CONNECTING -> {
                    if (isBufferExpired || checkAndExpireLocked(clockMs())) {
                        false
                    } else {
                        enqueueSingleLocked(pcm16Le)
                        false
                    }
                }
                WakeWordSessionState.SESSION -> {
                    sendDirect(pcm16Le)
                    true
                }
            }
        }
    }

    /** ৪ সেকেন্ড পেরোলে বাফার বাতিল হয়েছে কি না তা যাচাই করে। */
    fun discardIfExpired(nowMs: Long = clockMs()): Boolean = synchronized(lock) {
        checkAndExpireLocked(nowMs)
    }

    /** ৪ সেকেন্ড টাইমআউটে চলমান বাক্যের পুরো বাফার নিরাপদভাবে বাতিল করে। */
    fun forceDiscardBuffer() = synchronized(lock) {
        if (state == WakeWordSessionState.CONNECTING || state == WakeWordSessionState.DETECTED) {
            queue.clear()
            bufferedBytes = 0
            bufferStartedAtMs = 0L
            isBufferExpired = true
        }
    }

    /**
     * WebSocket ও `setupComplete` সফল হলে (`CONNECTING -> SESSION`):
     * ৪ সেকেন্ডের মধ্যে হলে বাফারে জমে থাকা সমস্ত অডিও ক্রমানুসারে ফ্লাশ করে;
     * ৪ সেকেন্ড পেরিয়ে গেলে কিছু না পাঠিয়ে `0` রিটার্ন করে।
     */
    fun onSetupComplete(sendDirect: (ByteArray) -> Unit): Int = synchronized(lock) {
        if (state != WakeWordSessionState.CONNECTING && state != WakeWordSessionState.DETECTED) {
            return 0
        }
        val expiredNow = isBufferExpired || checkAndExpireLocked(clockMs())
        if (expiredNow) {
            transitionLocked(WakeWordSessionState.SESSION)
            return 0
        }
        var flushed = 0
        while (queue.isNotEmpty()) {
            val chunk = queue.removeFirst()
            bufferedBytes = (bufferedBytes - chunk.size).coerceAtLeast(0)
            sendDirect(chunk)
            flushed++
        }
        bufferStartedAtMs = 0L
        transitionLocked(WakeWordSessionState.SESSION)
        flushed
    }

    /**
     * কানেকশনের পর বাফারে জমা থাকা পুরো অডিও একসাথে ক্রম অনুযায়ী একটি লিস্ট হিসেবে ফ্লাশ করে,
     * এবং ফ্লাশ কিউতে ঢোকার পরই `SESSION` স্টেটে যায় (যেন কোনো লাইভ ফ্রেম আগেই না চলে যায়)।
     * ৪ সেকেন্ড পেরিয়ে গেলে কিছু না পাঠিয়ে `0` রিটার্ন করে।
     */
    fun onSetupCompleteBatch(onFlushBatch: (List<ByteArray>) -> Unit): Int = synchronized(lock) {
        if (state != WakeWordSessionState.CONNECTING && state != WakeWordSessionState.DETECTED) {
            return 0
        }
        val expiredNow = isBufferExpired || checkAndExpireLocked(clockMs())
        if (expiredNow) {
            transitionLocked(WakeWordSessionState.SESSION)
            return 0
        }
        val batch = ArrayList<ByteArray>(queue.size)
        while (queue.isNotEmpty()) {
            batch.add(queue.removeFirst())
        }
        bufferedBytes = 0
        bufferStartedAtMs = 0L
        if (batch.isNotEmpty()) {
            onFlushBatch(batch)
        }
        transitionLocked(WakeWordSessionState.SESSION)
        batch.size
    }

    /**
     * কানেকশন ফেল বা টাইমআউট হলে (`CONNECTING -> LISTENING` বা `OFF`) বাফার পরিষ্কার করে।
     */
    fun onConnectionFailedOrTimeout(reason: String, resumeListening: Boolean) = synchronized(lock) {
        lastError = reason
        clearBufferLocked()
        transitionLocked(if (resumeListening) WakeWordSessionState.LISTENING else WakeWordSessionState.OFF)
    }

    /**
     * সেশন শেষ হলে (`SESSION -> LISTENING` বা `OFF`)।
     */
    fun onSessionEnded(resumeListening: Boolean) = synchronized(lock) {
        clearBufferLocked()
        transitionLocked(if (resumeListening) WakeWordSessionState.LISTENING else WakeWordSessionState.OFF)
    }

    fun stopAll() = synchronized(lock) {
        clearBufferLocked()
        transitionLocked(WakeWordSessionState.OFF)
    }

    fun bufferedByteCount(): Int = synchronized(lock) { bufferedBytes }

    fun bufferedChunkCount(): Int = synchronized(lock) { queue.size }

    private fun enqueueChunkedLocked(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + chunkSizeBytes, data.size)
            enqueueSingleLocked(data.copyOfRange(offset, end))
            offset = end
        }
    }

    private fun enqueueSingleLocked(chunk: ByteArray) {
        while (bufferedBytes + chunk.size > maxBufferedBytes && queue.isNotEmpty()) {
            val dropped = queue.removeFirst()
            bufferedBytes = (bufferedBytes - dropped.size).coerceAtLeast(0)
            overflowDroppedChunks++
        }
        if (chunk.size <= maxBufferedBytes) {
            queue.addLast(chunk)
            bufferedBytes += chunk.size
        }
    }

    private fun checkAndExpireLocked(nowMs: Long): Boolean {
        if (isBufferExpired) return true
        val started = bufferStartedAtMs
        if (started > 0L && maxBufferDurationMs > 0L && (nowMs - started) > maxBufferDurationMs) {
            queue.clear()
            bufferedBytes = 0
            bufferStartedAtMs = 0L
            isBufferExpired = true
            return true
        }
        return false
    }

    private fun clearBufferLocked() {
        queue.clear()
        bufferedBytes = 0
        bufferStartedAtMs = 0L
        isBufferExpired = false
    }

    private fun transitionLocked(next: WakeWordSessionState) {
        if (state != next) {
            state = next
            onStateChanged?.invoke(next)
        }
    }

    companion object {
        const val DEFAULT_CHUNK_BYTES = 1280 // 40ms @ 16kHz mono PCM16
        const val DEFAULT_MAX_BUFFER_BYTES = 320_000 // ~10 seconds (holds 1.5s pre-roll + 4s live audio without clipping)
        const val WAKE_PREROLL_BYTES = 48_000 // ~1.5 seconds lookback so "Hey Anas, command" never clips
        const val MAX_BUFFER_DURATION_MS = 4_000L // ৪ সেকেন্ডের মধ্যে setupComplete না এলে পুরনো বাফার বাতিল
        const val CONNECT_TIMEOUT_MS = 20_000L
    }
}
