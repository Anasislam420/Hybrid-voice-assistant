package com.anas.ai.calling.safety

import com.anas.ai.calling.core.CallingConfiguration

/**
 * Enforces privacy defaults:
 * - Do not record or retain call audio by default.
 * - Do not store full transcripts by default.
 */
class CallPrivacyController(private val config: CallingConfiguration) {

    fun shouldRetainCallAudio(): Boolean = config.retainCallAudio

    fun shouldRetainFullTranscript(): Boolean = config.retainCallTranscripts

    fun sanitizeSummaryNote(rawNote: String): String {
        if (!config.retainCallTranscripts) {
            return "Transcript retention disabled (privacy default)"
        }
        return rawNote.take(500)
    }
}
