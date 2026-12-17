package com.anas.ai.calling.audio

/**
 * Prevents acoustic feedback loops when ANAS AI speaks over the phone speaker
 * while the microphone is listening for the remote participant.
 */
class AudioFeedbackGuard(
    private val postSpeechTailGuardMs: Long = 350L,
    private val speakerBargeInThreshold: Float = 0.78f,
    private val headsetBargeInThreshold: Float = 0.35f
) {
    @Volatile
    var isAiSpeaking: Boolean = false
        private set

    @Volatile
    private var lastPlaybackEndMs: Long = 0L

    @Volatile
    private var bargeInCounter: Int = 0

    fun onAiPlaybackStarted() {
        isAiSpeaking = true
        bargeInCounter = 0
    }

    fun onAiPlaybackStopped(nowMs: Long = System.currentTimeMillis()) {
        isAiSpeaking = false
        lastPlaybackEndMs = nowMs
        bargeInCounter = 0
    }

    /**
     * Evaluates whether a captured microphone frame should be forwarded to Gemini Live.
     */
    fun shouldForwardMicAudio(
        level: Float,
        headsetConnected: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): GuardDecision {
        if (isAiSpeaking) {
            val threshold = if (headsetConnected) headsetBargeInThreshold else speakerBargeInThreshold
            if (level >= threshold) {
                bargeInCounter++
                if (bargeInCounter >= 5) {
                    bargeInCounter = 0
                    return GuardDecision.BARGE_IN_DETECTED
                }
            } else {
                bargeInCounter = 0
            }
            // Suppress speaker echo during AI speech when no headset is used
            return if (headsetConnected) GuardDecision.FORWARD else GuardDecision.SUPPRESS_ECHO
        }

        // Tail guard immediately after AI finishes speaking so speaker echo decays
        if (!headsetConnected && lastPlaybackEndMs > 0L && (nowMs - lastPlaybackEndMs) < postSpeechTailGuardMs) {
            return GuardDecision.SUPPRESS_ECHO
        }

        return GuardDecision.FORWARD
    }

    fun reset() {
        isAiSpeaking = false
        lastPlaybackEndMs = 0L
        bargeInCounter = 0
    }
}

enum class GuardDecision {
    FORWARD,
    SUPPRESS_ECHO,
    BARGE_IN_DETECTED
}
