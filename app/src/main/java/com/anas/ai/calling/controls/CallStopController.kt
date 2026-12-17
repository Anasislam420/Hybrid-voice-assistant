package com.anas.ai.calling.controls

enum class StopTriggerSource {
    VOICE_COMMAND,
    NOTIFICATION_ACTION,
    FLOATING_BUTTON,
    EMERGENCY_UI_STOP,
    REMOTE_DECLINE,
    REMOTE_HANDOFF,
    CALL_ENDED,
    SERVICE_DESTROYED
}

/**
 * Highest-priority Stop coordinator for the AI Calling Agent.
 * Guarantees immediate teardown of AI speech, Gemini Live, and microphone capture
 * while NEVER terminating the underlying WhatsApp/Messenger/IMO call.
 */
class CallStopController {

    @Volatile
    var sessionStoppedManually: Boolean = false
        private set

    @Volatile
    var lastStopSource: StopTriggerSource? = null
        private set

    fun triggerStop(
        source: StopTriggerSource,
        onStopPipeline: () -> Unit
    ) {
        lastStopSource = source
        if (source == StopTriggerSource.VOICE_COMMAND ||
            source == StopTriggerSource.NOTIFICATION_ACTION ||
            source == StopTriggerSource.FLOATING_BUTTON ||
            source == StopTriggerSource.EMERGENCY_UI_STOP
        ) {
            sessionStoppedManually = true
        }
        onStopPipeline()
    }

    fun resetForNewCall() {
        sessionStoppedManually = false
    }
}
