package com.anas.ai.calling.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates the speakerphone acoustic bridge:
 * AudioRouter + CallAudioRecorder + CallAudioProcessor + CallResponsePlayer + AudioFeedbackGuard.
 */
class SpeakerCallAudioListener(
    private val router: CallAudioRouter,
    private val recorder: CallAudioRecorder,
    private val processor: CallAudioProcessor = CallAudioProcessor(),
    private val onAudioLevel: (Float) -> Unit = {}
) {
    private val player = CallResponsePlayer(onAudioLevel)

    private val _routeStatus = MutableStateFlow(router.inspectRoute())
    val routeStatus: StateFlow<AudioRouteStatus> = _routeStatus.asStateFlow()

    @Volatile
    private var running = false

    fun checkRoute(): AudioRouteStatus {
        val status = router.inspectRoute()
        _routeStatus.value = status
        return status
    }

    fun start(
        scope: CoroutineScope,
        onForwardMicPcm16k: (ByteArray) -> Unit,
        onBargeIn: () -> Unit,
        onAudioError: (String) -> Unit
    ): Boolean {
        if (running) return true
        if (!recorder.hasMicPermission()) {
            onAudioError("RECORD_AUDIO permission required")
            return false
        }

        val route = router.prepareSpeakerRoute {
            onAudioError("Audio focus lost")
        }
        _routeStatus.value = route

        processor.reset()
        player.start(scope, if (route.headsetConnected) null else route.preferredSpeakerDevice)

        val recStarted = recorder.start(
            scope = scope,
            onChunk = { rawPcm ->
                val currentHeadset = _routeStatus.value.headsetConnected
                val processed = processor.processFrame(rawPcm, currentHeadset)
                if (!processor.let { false }) {
                    onAudioLevel(processed.vadResult.level)
                }
                when (processed.decision) {
                    GuardDecision.FORWARD -> onForwardMicPcm16k(processed.pcm16k)
                    GuardDecision.BARGE_IN_DETECTED -> {
                        player.flush()
                        processor.onAiPlaybackStopped()
                        onBargeIn()
                        onForwardMicPcm16k(processed.pcm16k)
                    }
                    GuardDecision.SUPPRESS_ECHO -> { /* Suppress speaker echo during AI output */ }
                }
            },
            onError = onAudioError
        )

        if (!recStarted) {
            player.stop()
            router.releaseRoute()
            return false
        }

        running = true
        return true
    }

    fun playAiAudio(pcm24k: ByteArray) {
        if (!running) return
        processor.onAiPlaybackStarted()
        player.enqueue(pcm24k)
    }

    fun pendingPlaybackMs(): Long = player.pendingMs()

    fun notifyAiPlaybackFinished() {
        processor.onAiPlaybackStopped()
    }

    fun flushPlayback() {
        player.flush()
        processor.onAiPlaybackStopped()
    }

    fun getCaptureHealth(): AudioCaptureHealth = recorder.lastHealth

    fun stop() {
        running = false
        recorder.stop()
        player.stop()
        router.releaseRoute()
        processor.reset()
        onAudioLevel(0f)
    }
}
