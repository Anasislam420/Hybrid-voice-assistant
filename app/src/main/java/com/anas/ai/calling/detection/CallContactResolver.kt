package com.anas.ai.calling.detection

import com.anas.ai.calling.core.SupportedCallingApp
import java.util.Locale

data class ResolvedContact(
    val displayName: String?,
    val contactKey: String?,
    val isReliable: Boolean
)

/**
 * Resolves caller identity strictly. Never authorizes based on generic UI text,
 * call status strings, timers, or app names.
 */
object CallContactResolver {

    private val GENERIC_LABELS = setOf(
        "whatsapp", "whatsapp business", "messenger", "facebook messenger", "imo",
        "calling", "calling...", "calling…", "ringing", "ringing...", "ringing…",
        "incoming call", "incoming voice call", "incoming video call",
        "ongoing call", "ongoing voice call", "ongoing video call",
        "voice call", "video call", "messenger voice call", "messenger video call",
        "whatsapp voice call", "whatsapp video call", "imo call", "imo voice call", "imo video call",
        "end-to-end encrypted", "encrypted",
        "speaker", "mute", "unmute", "video", "end call", "decline", "answer",
        "accept", "hang up", "bluetooth", "add call", "hold",
        "কল করা হচ্ছে", "রিং হচ্ছে", "ইনকামিং কল", "ভয়েস কল", "ভিডিও কল", "কল শেষ"
    )

    fun resolve(
        app: SupportedCallingApp,
        candidateStrings: List<String>
    ): ResolvedContact {
        for (raw in candidateStrings) {
            val clean = raw.trim()
            if (isValidContactCandidate(clean)) {
                val key = buildKey(app, clean)
                return ResolvedContact(
                    displayName = clean,
                    contactKey = key,
                    isReliable = true
                )
            }
        }
        return ResolvedContact(displayName = null, contactKey = null, isReliable = false)
    }

    fun isValidContactCandidate(text: String): Boolean {
        if (text.length < 2 || text.length > 64) return false
        val lower = text.lowercase(Locale.ROOT)
        if (lower in GENERIC_LABELS) return false
        if (CallingAppDetector.isCallTimerText(text)) return false
        if (lower.startsWith("calling") || lower.startsWith("ringing") ||
            lower.startsWith("incoming") || lower.startsWith("ongoing") ||
            lower.contains("voice call") || lower.contains("video call") ||
            lower.contains("call ended") || lower.contains("encrypted")
        ) return false
        // Must contain at least one letter or digit
        return text.any { it.isLetterOrDigit() }
    }

    fun buildKey(app: SupportedCallingApp, displayName: String): String {
        val norm = displayName.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), "_")
        return "${app.id}:$norm"
    }
}
