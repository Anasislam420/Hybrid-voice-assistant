package com.anas.ai.voiceid

import android.util.Log
import com.anas.ai.voice.audio.AudioFrame
import com.anas.ai.audio.CircularAudioRingBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

enum class SpeakerGateUiState {
    BYPASS,
    READY_UNVERIFIED,
    CHECKING,
    OWNER_ACTIVE,
    STRANGER_BLOCKED
}

data class SpeakerGateStatus(
    val uiState: SpeakerGateUiState = SpeakerGateUiState.BYPASS,
    val lastRawCosine: Float = 0f,
    val lastAsNorm: Float = 0f
)

/**
 * লাইভ ভয়েস কথোপকথন চলাকালীন মালিক বনাম আশেপাশের মানুষ / ভিডিওর কণ্ঠ ফিল্টার করার গেট।
 * - সুইচ বন্ধ থাকলে বা ভয়েসপ্রিন্ট না থাকলে শূন্য-লেটেন্সি বাইপাস।
 * - চালু থাকলে: কথা শুরুর বাফার যাচাই + কথা চলাকালীন প্রতি ~১.৫ সেকেন্ডে ব্যাকগ্রাউন্ড চেক;
 *   অচেনা কণ্ঠ শনাক্ত হলেই Gemini Live-এ অডিও পাঠানো বন্ধ করে দেয়।
 */
class LiveSpeakerGate(
    private val store: OwnerVoiceStore,
    private val runner: SpeakerModelRunner,
    private val scope: CoroutineScope
) {
    enum class InternalState { UNVERIFIED, OWNER_VERIFIED, STRANGER_REJECTED }

    private val lock = Any()
    private val verifying = AtomicBoolean(false)
    private val pendingChunks = ArrayDeque<ByteArray>()

    @Volatile private var internalState = InternalState.UNVERIFIED
    @Volatile private var lastOwnerVerifiedMs = 0L
    @Volatile private var lastVerifyAttemptMs = 0L
    @Volatile private var lastVoicedFrameMs = 0L
    @Volatile private var consecutiveStrangerHits = 0
    @Volatile private var pendingVoicedFrames = 0

    private val _status = MutableStateFlow(SpeakerGateStatus())
    val status: StateFlow<SpeakerGateStatus> = _status.asStateFlow()

    fun isLockActive(): Boolean =
        SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED &&
            store.ownerVoiceLockEnabled &&
            store.hasEnrolledVoiceprint()

    fun warmUpIfEnabled() {
        if (isLockActive()) {
            scope.launch(Dispatchers.Default) {
                runner.ensureLoaded()
            }
            _status.value = SpeakerGateStatus(SpeakerGateUiState.READY_UNVERIFIED)
        } else {
            _status.value = SpeakerGateStatus(SpeakerGateUiState.BYPASS)
        }
    }

    fun resetForNewSession() {
        synchronized(lock) {
            pendingChunks.clear()
            pendingVoicedFrames = 0
            internalState = InternalState.UNVERIFIED
            lastOwnerVerifiedMs = 0L
            lastVerifyAttemptMs = 0L
            lastVoicedFrameMs = 0L
            consecutiveStrangerHits = 0
        }
        _status.value = if (isLockActive()) {
            SpeakerGateStatus(SpeakerGateUiState.READY_UNVERIFIED)
        } else {
            SpeakerGateStatus(SpeakerGateUiState.BYPASS)
        }
    }

    /**
     * প্রতিটি ৪০ms অডিও ফ্রেম প্রসেস করে। অনুমোদিত মালিকের ফ্রেমগুলো [onApprovedChunk]-এ পাঠায়।
     * @return `true` যদি কমপক্ষে একটি ফ্রেম Gemini Live-এ অনুমোদিত হয়ে থাকে।
     */
    fun processLiveFrame(
        frame: AudioFrame,
        ringBuffer: CircularAudioRingBuffer,
        nowMs: Long,
        onStrangerBlocked: () -> Unit,
        onApprovedChunk: (ByteArray) -> Unit
    ): Boolean {
        val ownerEmb = if (SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED && store.ownerVoiceLockEnabled) {
            store.loadOwnerEmbedding()
        } else {
            null
        }
        if (ownerEmb == null) {
            if (_status.value.uiState != SpeakerGateUiState.BYPASS) {
                _status.value = SpeakerGateStatus(SpeakerGateUiState.BYPASS)
            }
            onApprovedChunk(frame.data)
            return true
        }

        val sensitivity = store.sensitivity
        var immediateChunksToSend: List<ByteArray> = emptyList()
        var launchBackgroundVerify = false
        var verifyPcmSnapshot: ByteArray? = null

        synchronized(lock) {
            if (frame.isAboveEnergyGate) {
                lastVoicedFrameMs = nowMs
            }

            when (internalState) {
                InternalState.OWNER_VERIFIED -> {
                    // দীর্ঘ নীরবতার পর আবার যাচাই চালু করা যাতে নতুন কেউ কথা বললে ধরা পড়ে
                    if (!frame.isAboveEnergyGate &&
                        lastOwnerVerifiedMs > 0L &&
                        nowMs - lastVoicedFrameMs > SILENCE_LEASE_RESET_MS
                    ) {
                        internalState = InternalState.UNVERIFIED
                        consecutiveStrangerHits = 0
                        _status.value = _status.value.copy(uiState = SpeakerGateUiState.READY_UNVERIFIED)
                    } else {
                        immediateChunksToSend = listOf(frame.data)
                        if (frame.isAboveEnergyGate &&
                            nowMs - lastVerifyAttemptMs >= CONTINUOUS_REVERIFY_INTERVAL_MS &&
                            !verifying.get()
                        ) {
                            lastVerifyAttemptMs = nowMs
                            verifyPcmSnapshot = captureVerificationWindow(ringBuffer, null)
                            launchBackgroundVerify = verifyPcmSnapshot != null
                        }
                    }
                }

                InternalState.UNVERIFIED,
                InternalState.STRANGER_REJECTED -> {
                    if (frame.isAboveEnergyGate) {
                        if (pendingChunks.size >= MAX_PENDING_FRAMES) {
                            pendingChunks.removeFirst()
                        }
                        pendingChunks.addLast(frame.data)
                        pendingVoicedFrames++

                        val cooldown = if (internalState == InternalState.STRANGER_REJECTED) {
                            STRANGER_RECHECK_COOLDOWN_MS
                        } else {
                            INITIAL_CHECK_COOLDOWN_MS
                        }

                        if (pendingVoicedFrames >= MIN_VOICED_FRAMES_FOR_CHECK &&
                            nowMs - lastVerifyAttemptMs >= cooldown &&
                            !verifying.get()
                        ) {
                            lastVerifyAttemptMs = nowMs
                            // শুধু নতুন সক্রিয় কথার অংশ নিয়ে যাচাই (পুরনো অচেনা কণ্ঠ বাফার মেশানো এড়াতে)
                            verifyPcmSnapshot = captureVerificationWindow(ringBuffer, pendingChunks)
                            launchBackgroundVerify = verifyPcmSnapshot != null
                            if (launchBackgroundVerify && internalState == InternalState.UNVERIFIED) {
                                _status.value = _status.value.copy(uiState = SpeakerGateUiState.CHECKING)
                            }
                        }
                    } else {
                        // কথার শুরু হওয়ার আগেই নীরবতা ফিরে এলে পুরনো অসম্পূর্ণ বাফার পরিষ্কার
                        if (pendingChunks.isNotEmpty() && nowMs - lastVoicedFrameMs > 450L) {
                            pendingChunks.clear()
                            pendingVoicedFrames = 0
                            if (internalState == InternalState.STRANGER_REJECTED &&
                                nowMs - lastVoicedFrameMs > STRANGER_RESET_SILENCE_MS
                            ) {
                                internalState = InternalState.UNVERIFIED
                                _status.value = _status.value.copy(uiState = SpeakerGateUiState.READY_UNVERIFIED)
                            }
                        }
                    }
                }
            }
        }

        for (chunk in immediateChunksToSend) {
            onApprovedChunk(chunk)
        }

        val snapshot = verifyPcmSnapshot
        if (launchBackgroundVerify && snapshot != null && verifying.compareAndSet(false, true)) {
            scope.launch(Dispatchers.Default) {
                try {
                    val res = runner.verify(snapshot, ownerEmb, sensitivity)
                    if (res != null) {
                        handleVerifyResult(res, onStrangerBlocked, onApprovedChunk)
                    }
                } finally {
                    verifying.set(false)
                }
            }
        }

        return immediateChunksToSend.isNotEmpty()
    }

    /** Wake-word ট্রিগারের সময় প্রি-রোল অডিও মালিকের কি না তা ব্লক না করে যাচাই করে। */
    fun verifyPreRollForWakeWord(preRollPcm: ByteArray): Boolean {
        if (!SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED) return true
        val ownerEmb = if (store.ownerVoiceLockEnabled) store.loadOwnerEmbedding() else null
        if (ownerEmb == null) return true
        val res = runner.verify(preRollPcm, ownerEmb, store.sensitivity) ?: return true
        Log.i(TAG, "WakeWord owner verify: isOwner=${res.isOwner}, cos=${res.rawCosine}, asNorm=${res.asNormScore} (${res.inferenceMs}ms)")
        _status.value = SpeakerGateStatus(
            uiState = if (res.isOwner) SpeakerGateUiState.OWNER_ACTIVE else SpeakerGateUiState.STRANGER_BLOCKED,
            lastRawCosine = res.rawCosine,
            lastAsNorm = res.asNormScore
        )
        if (res.isOwner) {
            synchronized(lock) {
                internalState = InternalState.OWNER_VERIFIED
                lastOwnerVerifiedMs = System.currentTimeMillis()
                consecutiveStrangerHits = 0
            }
        }
        return res.isOwner
    }

    private fun handleVerifyResult(
        res: SpeakerVerifyResult,
        onStrangerBlocked: () -> Unit,
        onApprovedChunk: (ByteArray) -> Unit
    ) {
        var flushList: List<ByteArray> = emptyList()
        var triggeredBlock = false

        synchronized(lock) {
            Log.i(
                TAG,
                "Speaker check: state=$internalState, isOwner=${res.isOwner}, cos=${"%.3f".format(res.rawCosine)}, asNorm=${"%.2f".format(res.asNormScore)} (${res.inferenceMs}ms)"
            )
            if (res.isOwner) {
                internalState = InternalState.OWNER_VERIFIED
                lastOwnerVerifiedMs = System.currentTimeMillis()
                consecutiveStrangerHits = 0
                if (pendingChunks.isNotEmpty()) {
                    flushList = pendingChunks.toList()
                    pendingChunks.clear()
                }
                pendingVoicedFrames = 0
                _status.value = SpeakerGateStatus(
                    uiState = SpeakerGateUiState.OWNER_ACTIVE,
                    lastRawCosine = res.rawCosine,
                    lastAsNorm = res.asNormScore
                )
            } else {
                val hardReject = res.rawCosine < (store.sensitivity.minRawCosine - 0.14f)
                if (internalState == InternalState.OWNER_VERIFIED) {
                    consecutiveStrangerHits++
                    if (consecutiveStrangerHits >= 2 || hardReject) {
                        internalState = InternalState.STRANGER_REJECTED
                        pendingChunks.clear()
                        pendingVoicedFrames = 0
                        triggeredBlock = true
                    }
                } else {
                    internalState = InternalState.STRANGER_REJECTED
                    pendingChunks.clear()
                    pendingVoicedFrames = 0
                    triggeredBlock = true
                }
                if (internalState == InternalState.STRANGER_REJECTED) {
                    _status.value = SpeakerGateStatus(
                        uiState = SpeakerGateUiState.STRANGER_BLOCKED,
                        lastRawCosine = res.rawCosine,
                        lastAsNorm = res.asNormScore
                    )
                }
            }
        }

        for (chunk in flushList) {
            onApprovedChunk(chunk)
        }
        if (triggeredBlock) {
            onStrangerBlocked()
        }
    }

    private fun captureVerificationWindow(
        ringBuffer: CircularAudioRingBuffer,
        pending: ArrayDeque<ByteArray>?
    ): ByteArray? {
        if (pending != null && pending.isNotEmpty()) {
            val out = ByteArrayOutputStream(pending.size * 1280)
            for (c in pending) out.write(c)
            val bytes = out.toByteArray()
            if (bytes.size >= SpeakerModelRunner.MIN_PCM_BYTES) return bytes
        }
        val ringBytes = ringBuffer.readLastBytes(SpeakerModelRunner.INPUT_BYTES)
        return if (ringBytes.size >= SpeakerModelRunner.MIN_PCM_BYTES) ringBytes else null
    }

    companion object {
        private const val TAG = "LiveSpeakerGate"
        private const val MAX_PENDING_FRAMES = 45 // ~1.8s at 40ms/frame
        private const val MIN_VOICED_FRAMES_FOR_CHECK = 16 // ~640ms voiced speech before verify
        private const val INITIAL_CHECK_COOLDOWN_MS = 650L
        private const val STRANGER_RECHECK_COOLDOWN_MS = 900L
        private const val CONTINUOUS_REVERIFY_INTERVAL_MS = 1_500L
        private const val SILENCE_LEASE_RESET_MS = 3_500L
        private const val STRANGER_RESET_SILENCE_MS = 1_800L
    }
}
