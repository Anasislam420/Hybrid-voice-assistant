package com.anas.ai.voice.models

import com.anas.ai.core.AssistantState

/**
 * JARVIS-Part-7 (`ConversationState.kt`) থেকে মাইগ্রেট করা কনভারসেশন স্টেট + ANAS AI UI অ্যাডাপ্টার।
 */
enum class ConversationState(val displayName: String, val orbKey: String) {
    IDLE("IDLE", "idle"),
    LISTENING("LISTENING", "listening"),
    THINKING("THINKING", "thinking"),
    SPEAKING("SPEAKING", "speaking");

    fun toAssistantState(isConnected: Boolean): AssistantState = when (this) {
        IDLE -> if (isConnected) AssistantState.LISTENING else AssistantState.OFFLINE
        LISTENING -> AssistantState.LISTENING
        THINKING -> AssistantState.THINKING
        SPEAKING -> AssistantState.SPEAKING
    }
}
