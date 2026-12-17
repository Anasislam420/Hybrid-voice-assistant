package com.anas.ai.messaging.agent

import java.util.concurrent.CopyOnWriteArrayList

/**
 * WhatsApp ধারাবাহিক কথোপকথন স্টেট মেশিন (Pure Kotlin)।
 * প্রতিটি দশা পরিবর্তন কড়া নিয়মে সুরক্ষিত যাতে কোনো অবৈধ ট্রানজিশন সম্ভব না হয়।
 */
class ConversationStateMachine(
    val taskId: String,
    val contact: String,
    val maxTurns: Int = 5,
    initialState: ConversationState = ConversationState.IDLE
) {

    @Volatile
    var currentState: ConversationState = initialState
        private set

    @Volatile
    var turnsCompleted: Int = 0
        private set

    @Volatile
    var stopReason: String? = null
        private set

    val timingMetrics = TimingMetrics()

    // স্টেট পরিবর্তন পর্যবেক্ষক লিসেনার
    private val listeners = CopyOnWriteArrayList<(oldState: ConversationState, newState: ConversationState, reason: String?) -> Unit>()

    fun addListener(listener: (oldState: ConversationState, newState: ConversationState, reason: String?) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (oldState: ConversationState, newState: ConversationState, reason: String?) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * স্টেট পরিবর্তনের প্রধান মেথড। অবৈধ ট্রানজিশন হলে IllegalStateException অথবা false দেবে।
     */
    @Synchronized
    fun transitionTo(newState: ConversationState, reason: String? = null): Boolean {
        if (currentState == newState) return true

        if (!isValidTransition(currentState, newState)) {
            val errorMsg = "Illegal state transition from $currentState to $newState (Task $taskId)"
            return false
        }

        val oldState = currentState
        currentState = newState
        if (newState == ConversationState.STOPPED || newState == ConversationState.ERROR) {
            stopReason = reason
        }

        notifyListeners(oldState, newState, reason)
        return true
    }

    /**
     * যেকোনো সক্রিয় অবস্থা থেকে তাৎক্ষণিক বন্ধ করার কমান্ড (ভয়েস বা UI "থামো" কমান্ড)।
     */
    @Synchronized
    fun triggerStop(reason: String = "User requested stop"): Boolean {
        if (currentState == ConversationState.STOPPED || currentState == ConversationState.COMPLETED) {
            return false
        }
        val oldState = currentState
        currentState = ConversationState.STOPPED
        stopReason = reason
        notifyListeners(oldState, currentState, reason)
        return true
    }

    /**
     * সাময়িক বিরতি (যেমন পরিচয় অমিল বা অপর্যাপ্ত প্রসঙ্গ)।
     */
    @Synchronized
    fun pause(reason: String): Boolean {
        if (isTerminalState(currentState)) return false
        val oldState = currentState
        currentState = ConversationState.PAUSED
        stopReason = reason
        notifyListeners(oldState, currentState, reason)
        return true
    }

    /**
     * একটি টার্ন সফলভাবে ভেরিফাই হলে টার্ন গণনা বাড়ানো এবং পরবর্তী অবস্থা নির্ধারণ করা।
     */
    @Synchronized
    fun recordTurnCompletedAndProgress(): ConversationState {
        turnsCompleted++
        val nextState = if (turnsCompleted >= maxTurns) {
            ConversationState.COMPLETED
        } else {
            ConversationState.MONITORING
        }
        val oldState = currentState
        currentState = nextState
        notifyListeners(oldState, nextState, "Turn $turnsCompleted of $maxTurns completed")
        return nextState
    }

    fun isActive(): Boolean {
        return currentState == ConversationState.MONITORING ||
            currentState == ConversationState.OPENING_CHAT ||
            currentState == ConversationState.SENDING_MESSAGE ||
            currentState == ConversationState.VERIFYING_SEND ||
            currentState == ConversationState.PROCESSING_REPLY ||
            currentState == ConversationState.SENDING_RESPONSE ||
            currentState == ConversationState.VERIFYING_RESPONSE
    }

    fun isTerminal(): Boolean = isTerminalState(currentState)

    private fun isTerminalState(state: ConversationState): Boolean {
        return state == ConversationState.STOPPED ||
            state == ConversationState.COMPLETED ||
            state == ConversationState.ERROR
    }

    private fun isValidTransition(from: ConversationState, to: ConversationState): Boolean {
        // টার্মিনাল স্টেট বা পজে যেকোনো সক্রিয় স্টেট থেকে যাওয়া যায়
        if (to == ConversationState.STOPPED || to == ConversationState.ERROR || to == ConversationState.PAUSED) {
            return from != ConversationState.COMPLETED && from != ConversationState.STOPPED
        }

        return when (from) {
            ConversationState.IDLE -> to == ConversationState.OPENING_CHAT
            ConversationState.OPENING_CHAT -> to == ConversationState.SENDING_MESSAGE
            ConversationState.SENDING_MESSAGE -> to == ConversationState.VERIFYING_SEND
            ConversationState.VERIFYING_SEND -> to == ConversationState.MONITORING
            ConversationState.MONITORING -> to == ConversationState.PROCESSING_REPLY
            ConversationState.PROCESSING_REPLY -> to == ConversationState.SENDING_RESPONSE || to == ConversationState.MONITORING
            ConversationState.SENDING_RESPONSE -> to == ConversationState.VERIFYING_RESPONSE
            ConversationState.VERIFYING_RESPONSE -> to == ConversationState.MONITORING || to == ConversationState.COMPLETED
            ConversationState.PAUSED -> to == ConversationState.MONITORING || to == ConversationState.OPENING_CHAT
            ConversationState.COMPLETED -> false
            ConversationState.STOPPED -> false
            ConversationState.ERROR -> false
        }
    }

    private fun notifyListeners(oldState: ConversationState, newState: ConversationState, reason: String?) {
        listeners.forEach { listener ->
            try {
                listener(oldState, newState, reason)
            } catch (_: Throwable) {}
        }
    }
}
