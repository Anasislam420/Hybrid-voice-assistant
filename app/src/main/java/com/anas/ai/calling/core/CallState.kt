package com.anas.ai.calling.core

/**
 * Explicit state machine for ANAS AI 3.0 Automatic AI Calling Agent.
 */
enum class CallState {
    IDLE,
    APP_DETECTED,
    CALL_ACTIVITY_DETECTED,
    CONTACT_IDENTIFICATION_PENDING,
    UNKNOWN_CONTACT_APPROVAL,
    BLOCKED_CONTACT,
    APPROVED_CONTACT,
    AUDIO_ROUTE_CHECK,
    AUDIO_PERMISSION_CHECK,
    PREPARING_AUDIO_ENGINE,
    LISTENING,
    DISCLOSING_IDENTITY,
    WAITING_FOR_REMOTE_CONSENT,
    AI_THINKING,
    AI_SPEAKING,
    USER_HANDOFF,
    STOPPING,
    COMPLETED,
    FAILED,
    AUDIO_UNAVAILABLE
}

/**
 * Enforces validated transitions in the Calling Agent state machine.
 * Prevents direct transitions from APP_DETECTED -> AI_SPEAKING or activating
 * audio/AI before contact authorization, route check, and permission verification.
 */
object CallStateMachine {

    private val ALLOWED_TRANSITIONS: Map<CallState, Set<CallState>> = mapOf(
        CallState.IDLE to setOf(
            CallState.APP_DETECTED,
            CallState.CALL_ACTIVITY_DETECTED,
            CallState.STOPPING
        ),
        CallState.APP_DETECTED to setOf(
            CallState.CALL_ACTIVITY_DETECTED,
            CallState.CONTACT_IDENTIFICATION_PENDING,
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING,
            CallState.FAILED
        ),
        CallState.CALL_ACTIVITY_DETECTED to setOf(
            CallState.CONTACT_IDENTIFICATION_PENDING,
            CallState.UNKNOWN_CONTACT_APPROVAL,
            CallState.BLOCKED_CONTACT,
            CallState.APPROVED_CONTACT,
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING,
            CallState.FAILED
        ),
        CallState.CONTACT_IDENTIFICATION_PENDING to setOf(
            CallState.UNKNOWN_CONTACT_APPROVAL,
            CallState.BLOCKED_CONTACT,
            CallState.APPROVED_CONTACT,
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING,
            CallState.FAILED
        ),
        CallState.UNKNOWN_CONTACT_APPROVAL to setOf(
            CallState.APPROVED_CONTACT,
            CallState.BLOCKED_CONTACT,
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING,
            CallState.FAILED
        ),
        CallState.BLOCKED_CONTACT to setOf(
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING
        ),
        CallState.APPROVED_CONTACT to setOf(
            CallState.AUDIO_PERMISSION_CHECK,
            CallState.AUDIO_ROUTE_CHECK,
            CallState.STOPPING,
            CallState.FAILED,
            CallState.COMPLETED
        ),
        CallState.AUDIO_PERMISSION_CHECK to setOf(
            CallState.AUDIO_ROUTE_CHECK,
            CallState.AUDIO_UNAVAILABLE,
            CallState.FAILED,
            CallState.STOPPING
        ),
        CallState.AUDIO_ROUTE_CHECK to setOf(
            CallState.AUDIO_PERMISSION_CHECK,
            CallState.PREPARING_AUDIO_ENGINE,
            CallState.AUDIO_UNAVAILABLE,
            CallState.FAILED,
            CallState.STOPPING
        ),
        CallState.PREPARING_AUDIO_ENGINE to setOf(
            CallState.LISTENING,
            CallState.DISCLOSING_IDENTITY,
            CallState.AUDIO_UNAVAILABLE,
            CallState.FAILED,
            CallState.STOPPING
        ),
        CallState.DISCLOSING_IDENTITY to setOf(
            CallState.WAITING_FOR_REMOTE_CONSENT,
            CallState.AI_SPEAKING,
            CallState.USER_HANDOFF,
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.FAILED
        ),
        CallState.WAITING_FOR_REMOTE_CONSENT to setOf(
            CallState.LISTENING,
            CallState.AI_THINKING,
            CallState.AI_SPEAKING,
            CallState.USER_HANDOFF,
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.FAILED
        ),
        CallState.LISTENING to setOf(
            CallState.DISCLOSING_IDENTITY,
            CallState.WAITING_FOR_REMOTE_CONSENT,
            CallState.AI_THINKING,
            CallState.AI_SPEAKING,
            CallState.USER_HANDOFF,
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.FAILED,
            CallState.AUDIO_UNAVAILABLE
        ),
        CallState.AI_THINKING to setOf(
            CallState.AI_SPEAKING,
            CallState.LISTENING,
            CallState.DISCLOSING_IDENTITY,
            CallState.USER_HANDOFF,
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.FAILED
        ),
        CallState.AI_SPEAKING to setOf(
            CallState.LISTENING,
            CallState.WAITING_FOR_REMOTE_CONSENT,
            CallState.AI_THINKING,
            CallState.USER_HANDOFF,
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.FAILED
        ),
        CallState.USER_HANDOFF to setOf(
            CallState.STOPPING,
            CallState.COMPLETED,
            CallState.IDLE
        ),
        CallState.STOPPING to setOf(
            CallState.COMPLETED,
            CallState.IDLE,
            CallState.FAILED
        ),
        CallState.COMPLETED to setOf(
            CallState.IDLE,
            CallState.APP_DETECTED,
            CallState.CALL_ACTIVITY_DETECTED
        ),
        CallState.FAILED to setOf(
            CallState.IDLE,
            CallState.APP_DETECTED,
            CallState.CALL_ACTIVITY_DETECTED
        ),
        CallState.AUDIO_UNAVAILABLE to setOf(
            CallState.IDLE,
            CallState.COMPLETED,
            CallState.STOPPING
        )
    )

    fun canTransition(from: CallState, to: CallState): Boolean {
        if (from == to) return true
        if (to == CallState.STOPPING) return true // Stop is always highest priority
        return ALLOWED_TRANSITIONS[from]?.contains(to) == true
    }

    fun isActiveAudioState(state: CallState): Boolean = state in setOf(
        CallState.PREPARING_AUDIO_ENGINE,
        CallState.LISTENING,
        CallState.DISCLOSING_IDENTITY,
        CallState.WAITING_FOR_REMOTE_CONSENT,
        CallState.AI_THINKING,
        CallState.AI_SPEAKING
    )

    fun isTerminalOrIdle(state: CallState): Boolean = state in setOf(
        CallState.IDLE,
        CallState.COMPLETED,
        CallState.FAILED,
        CallState.AUDIO_UNAVAILABLE,
        CallState.BLOCKED_CONTACT
    )
}
