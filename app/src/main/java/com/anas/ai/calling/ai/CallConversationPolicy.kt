package com.anas.ai.calling.ai

enum class PolicySignal {
    NONE,
    OWNER_STOP_COMMAND,
    REMOTE_DECLINED_AI,
    REMOTE_REQUESTED_OWNER_HANDOFF,
    REMOTE_CONSENT_GRANTED
}

/**
 * Evaluates transcribed speech for highest-priority Stop commands,
 * remote participant consent/decline, and owner handoff requests.
 */
object CallConversationPolicy {

    private val OWNER_STOP_PHRASES = listOf(
        "anas, stop calling",
        "anas stop calling",
        "stop calling agent",
        "anas, চুপ করো",
        "anas চুপ করো",
        "বন্ধ করো",
        "কলিং এজেন্ট বন্ধ করো",
        "এআই থামো"
    )

    private val REMOTE_DECLINE_PHRASES = listOf(
        "no ai", "don't want to talk to ai", "do not want to talk to ai",
        "not comfortable", "stop ai", "no robot", "hang up ai",
        "না এআই", "এআই এর সাথে না", "কথা বলব না", "চাই না", "স্বাচ্ছন্দ্যবোধ করছি না", "না"
    )

    private val HANDOFF_PHRASES = listOf(
        "talk to owner", "speak to the owner", "human please", "real person",
        "call owner", "give phone to", "মালিককে দাও", "মানুষের সাথে কথা",
        "ফোন দাও", "সরাসরি কথা বলব", "তার সাথে কথা বলব", "ওনাকে দাও"
    )

    private val CONSENT_PHRASES = listOf(
        "yes", "sure", "okay", "ok", "fine", "go ahead", "comfortable",
        "হ্যাঁ", "জি", "ঠিক আছে", "বলুন", "বলেন", "সমস্যা নেই", "অসুবিধা নেই"
    )

    fun evaluateTranscript(transcript: String, waitingForConsent: Boolean): PolicySignal {
        val clean = transcript.trim().lowercase()
        if (clean.isBlank()) return PolicySignal.NONE

        if (OWNER_STOP_PHRASES.any { clean.contains(it) }) {
            return PolicySignal.OWNER_STOP_COMMAND
        }

        if (HANDOFF_PHRASES.any { clean.contains(it) }) {
            return PolicySignal.REMOTE_REQUESTED_OWNER_HANDOFF
        }

        if (waitingForConsent) {
            // Check exact/strong decline phrases first so "no" inside other words doesn't false trigger
            if (REMOTE_DECLINE_PHRASES.any { phrase ->
                    if (phrase == "না") clean == "না" || clean.startsWith("না ") || clean.endsWith(" না")
                    else clean.contains(phrase)
                }
            ) {
                return PolicySignal.REMOTE_DECLINED_AI
            }
            if (CONSENT_PHRASES.any { clean.contains(it) }) {
                return PolicySignal.REMOTE_CONSENT_GRANTED
            }
        }

        return PolicySignal.NONE
    }
}
