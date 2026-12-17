package com.anas.ai.calling.core

/**
 * Coordinates exclusive ownership between regular ANAS AI voice sessions and
 * Calling Agent sessions so two GeminiLive/AudioRecord/AudioPlayer pipelines never collide.
 */
interface AssistantSessionCoordinator {
    fun isRegularSessionActive(): Boolean
    fun acquireCallingOwnership()
    fun releaseCallingOwnership()
}
