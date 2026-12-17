package com.anas.ai.messaging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque

class AutomationEventLogger(private val maxEntries: Int = 50) {

    private val buffer = ConcurrentLinkedDeque<AutomationEvent>()
    private val _eventsFlow = MutableStateFlow<List<AutomationEvent>>(emptyList())
    val eventsFlow: StateFlow<List<AutomationEvent>> = _eventsFlow.asStateFlow()

    fun log(
        packageName: String,
        sender: String,
        summary: String,
        status: EventStatus,
        details: String = ""
    ): AutomationEvent {
        val sanitizedSender = sanitize(sender)
        val sanitizedSummary = sanitize(summary)
        val sanitizedDetails = sanitize(details)

        val event = AutomationEvent(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            packageName = packageName,
            sender = sanitizedSender,
            summary = sanitizedSummary,
            status = status,
            details = sanitizedDetails
        )

        buffer.addFirst(event)
        while (buffer.size > maxEntries) {
            buffer.removeLast()
        }
        _eventsFlow.value = buffer.toList()
        return event
    }

    fun getRecentEvents(): List<AutomationEvent> = buffer.toList()

    fun clear() {
        buffer.clear()
        _eventsFlow.value = emptyList()
    }

    private fun sanitize(input: String): String {
        if (input.isBlank()) return ""
        // Redact potential OTPs (4-8 digits in isolated words)
        var out = input.replace(Regex("""\b\d{4,8}\b"""), "[REDACTED_NUM]")
        // Redact potential passwords/passcodes/pins
        out = out.replace(Regex("""(?i)\b(password|passcode|pin|token|secret)\s*[:=]\s*\S+"""), "$1:[REDACTED]")
        // Redact bank/credit card numbers (13-19 digits, possibly spaced or dashed)
        out = out.replace(Regex("""\b(?:\d[ -]*?){13,19}\b"""), "[REDACTED_CARD]")
        // Redact API keys (alphanumeric strings > 25 chars)
        out = out.replace(Regex("""\bAIza[0-9A-Za-z-_]{35}\b"""), "[REDACTED_API_KEY]")
        return out.take(300)
    }
}
