package com.anas.ai.calling.history

import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.SupportedCallingApp

data class CallSummary(
    val sessionId: String,
    val app: SupportedCallingApp,
    val contactDisplayName: String,
    val finalState: CallState,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val outcomeNote: String
)

data class CallDiagnosticRecord(
    val timestampMs: Long = System.currentTimeMillis(),
    val sessionId: String = "global",
    val eventType: String,
    val result: String = "INFO",
    val errorMessage: String? = null
) {
    val timestamp: Long get() = timestampMs
    val category: String get() = eventType
    val message: String get() = if (errorMessage.isNullOrBlank()) result else "$result — $errorMessage"
}
