package com.anas.ai.calling.audio

/**
 * Processes captured 16 kHz PCM16 mono audio chunks with VAD and feedback guard.
 */
class CallAudioProcessor(
    private val vad: VoiceActivityDetector = VoiceActivityDetector(),
    private val feedbackGuard: AudioFeedbackGuard = AudioFeedbackGuard()
) {

    data class ProcessedFrame(
        val pcm16k: ByteArray,
        val vadResult: VadResult,
        val decision: GuardDecision
    )

    fun processFrame(
        pcm16k: ByteArray,
        headsetConnected: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): ProcessedFrame {
        val vadRes = vad.analyze(pcm16k, nowMs)
        val decision = feedbackGuard.shouldForwardMicAudio(
            level = vadRes.level,
            headsetConnected = headsetConnected,
            nowMs = nowMs
        )
        return ProcessedFrame(pcm16k = pcm16k, vadResult = vadRes, decision = decision)
    }

    fun onAiPlaybackStarted() = feedbackGuard.onAiPlaybackStarted()

    fun onAiPlaybackStopped(nowMs: Long = System.currentTimeMillis()) = feedbackGuard.onAiPlaybackStopped(nowMs)

    fun reset() {
        vad.reset()
        feedbackGuard.reset()
    }
}
