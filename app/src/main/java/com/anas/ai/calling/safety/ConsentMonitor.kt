package com.anas.ai.calling.safety

import com.anas.ai.calling.ai.PolicySignal

/**
 * Monitors remote consent and owner handoff signals during a live call.
 */
class ConsentMonitor {
    @Volatile
    var remoteDeclined: Boolean = false
        private set

    @Volatile
    var handoffRequested: Boolean = false
        private set

    fun evaluateSignal(signal: PolicySignal): Boolean {
        return when (signal) {
            PolicySignal.REMOTE_DECLINED_AI -> {
                remoteDeclined = true
                false
            }
            PolicySignal.REMOTE_REQUESTED_OWNER_HANDOFF -> {
                handoffRequested = true
                false
            }
            PolicySignal.OWNER_STOP_COMMAND -> false
            else -> !remoteDeclined && !handoffRequested
        }
    }

    fun reset() {
        remoteDeclined = false
        handoffRequested = false
    }
}
