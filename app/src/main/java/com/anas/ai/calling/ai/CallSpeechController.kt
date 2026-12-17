package com.anas.ai.calling.ai

import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.CallingConfiguration

/**
 * Coordinates AI identity disclosure and remote participant consent flow.
 */
class CallSpeechController(
    private val config: CallingConfiguration
) {
    @Volatile
    var identityDisclosed: Boolean = false
        private set

    @Volatile
    var remoteConsentState: RemoteConsentStatus = RemoteConsentStatus.PENDING
        private set

    fun onSessionStarted() {
        identityDisclosed = false
        remoteConsentState = if (config.remoteConsentRequired) {
            RemoteConsentStatus.PENDING
        } else {
            RemoteConsentStatus.GRANTED
        }
    }

    fun onAiDisclosureSpoken() {
        identityDisclosed = true
    }

    fun nextStateAfterAiSpeechFinished(): CallState {
        return if (config.remoteConsentRequired && remoteConsentState == RemoteConsentStatus.PENDING) {
            CallState.WAITING_FOR_REMOTE_CONSENT
        } else {
            CallState.LISTENING
        }
    }

    fun onTranscriptReceived(text: String): PolicySignal {
        val waiting = remoteConsentState == RemoteConsentStatus.PENDING
        val signal = CallConversationPolicy.evaluateTranscript(text, waitingForConsent = waiting)
        when (signal) {
            PolicySignal.REMOTE_CONSENT_GRANTED -> remoteConsentState = RemoteConsentStatus.GRANTED
            PolicySignal.REMOTE_DECLINED_AI -> remoteConsentState = RemoteConsentStatus.DECLINED
            PolicySignal.REMOTE_REQUESTED_OWNER_HANDOFF -> remoteConsentState = RemoteConsentStatus.HANDOFF_REQUESTED
            else -> {}
        }
        return signal
    }

    fun reset() {
        identityDisclosed = false
        remoteConsentState = RemoteConsentStatus.PENDING
    }
}

enum class RemoteConsentStatus {
    PENDING,
    GRANTED,
    DECLINED,
    HANDOFF_REQUESTED
}
