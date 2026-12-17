package com.anas.ai.calling.history

import android.content.Context
import android.content.SharedPreferences
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.SupportedCallingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Privacy-conscious structured diagnostic & session history manager.
 * Redacts potential secrets/OTPs/API keys and bounds log retention.
 */
class CallHistoryManager(context: Context? = null) {

    private val prefs: SharedPreferences? =
        context?.getSharedPreferences("anas_calling_history", Context.MODE_PRIVATE)

    private val summaries = ConcurrentLinkedDeque<CallSummary>()
    private val diagnostics = ConcurrentLinkedDeque<CallDiagnosticRecord>()

    private val _summariesFlow = MutableStateFlow<List<CallSummary>>(emptyList())
    val summariesFlow: StateFlow<List<CallSummary>> = _summariesFlow.asStateFlow()

    private val _diagnosticsFlow = MutableStateFlow<List<CallDiagnosticRecord>>(emptyList())
    val diagnosticsFlow: StateFlow<List<CallDiagnosticRecord>> = _diagnosticsFlow.asStateFlow()

    init {
        loadSummaries()
    }

    fun recordSummary(summary: CallSummary) {
        summaries.addFirst(summary)
        while (summaries.size > MAX_SUMMARIES) summaries.removeLast()
        _summariesFlow.value = summaries.toList()
        persistSummaries()
    }

    fun logDiagnostic(
        eventType: String,
        result: String,
        sessionId: String = "global",
        errorMessage: String? = null
    ) {
        val safeResult = sanitizeSensitiveText(result)
        val safeError = errorMessage?.let { sanitizeSensitiveText(it) }
        val cutoff = System.currentTimeMillis() - MAX_LOG_AGE_MS

        // Prune expired records
        while (diagnostics.peekLast()?.let { it.timestampMs < cutoff } == true) {
            diagnostics.removeLast()
        }

        diagnostics.addFirst(
            CallDiagnosticRecord(
                timestampMs = System.currentTimeMillis(),
                sessionId = sessionId,
                eventType = eventType,
                result = safeResult,
                errorMessage = safeError
            )
        )
        while (diagnostics.size > MAX_DIAGNOSTICS) diagnostics.removeLast()
        _diagnosticsFlow.value = diagnostics.toList()
    }

    fun getSummaries(): List<CallSummary> = summaries.toList()

    fun getDiagnostics(): List<CallDiagnosticRecord> = diagnostics.toList()

    fun clearDiagnosticLogs() {
        diagnostics.clear()
        _diagnosticsFlow.value = emptyList()
    }

    fun clearAll() {
        summaries.clear()
        diagnostics.clear()
        _summariesFlow.value = emptyList()
        _diagnosticsFlow.value = emptyList()
        prefs?.edit()?.clear()?.apply()
    }

    fun buildDiagnosticReportText(healthSummary: String = ""): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("=== ANAS AI 3.0 Calling Agent Diagnostic Report ===\n")
        sb.append("Generated: ${sdf.format(Date())}\n")
        if (healthSummary.isNotBlank()) {
            sb.append("\n[Health & Test Snapshot]\n").append(healthSummary).append("\n")
        }
        sb.append("\n[Recent Sessions (${summaries.size})]\n")
        if (summaries.isEmpty()) {
            sb.append("None\n")
        } else {
            for (s in summaries.take(15)) {
                sb.append("• ${sdf.format(Date(s.startedAtMs))} | ${s.app.displayName} | ${s.contactDisplayName} | ${s.finalState.name} | ${s.outcomeNote}\n")
            }
        }
        sb.append("\n[Diagnostic Events (${diagnostics.size})]\n")
        if (diagnostics.isEmpty()) {
            sb.append("None\n")
        } else {
            for (d in diagnostics.take(50)) {
                sb.append("• [${sdf.format(Date(d.timestampMs))}] (${d.sessionId}) ${d.eventType}: ${d.message}\n")
            }
        }
        return sb.toString()
    }

    private fun loadSummaries() {
        val raw = prefs?.getString(KEY_SUMMARIES, null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val appId = o.optString("app", "whatsapp")
                val app = SupportedCallingApp.entries.firstOrNull { it.id == appId } ?: SupportedCallingApp.WHATSAPP
                val stateStr = o.optString("state", "COMPLETED")
                val state = try { CallState.valueOf(stateStr) } catch (_: Exception) { CallState.COMPLETED }
                summaries.addLast(
                    CallSummary(
                        sessionId = o.optString("id", ""),
                        app = app,
                        contactDisplayName = o.optString("contact", "Unknown"),
                        finalState = state,
                        startedAtMs = o.optLong("start", 0L),
                        endedAtMs = o.optLong("end", 0L),
                        outcomeNote = o.optString("note", "")
                    )
                )
            }
            _summariesFlow.value = summaries.toList()
        } catch (_: Throwable) {}
    }

    private fun persistSummaries() {
        val p = prefs ?: return
        val arr = JSONArray()
        for (s in summaries) {
            arr.put(
                JSONObject()
                    .put("id", s.sessionId)
                    .put("app", s.app.id)
                    .put("contact", s.contactDisplayName)
                    .put("state", s.finalState.name)
                    .put("start", s.startedAtMs)
                    .put("end", s.endedAtMs)
                    .put("note", s.outcomeNote)
            )
        }
        p.edit().putString(KEY_SUMMARIES, arr.toString()).apply()
    }

    companion object {
        private const val KEY_SUMMARIES = "calling_summaries_json"
        private const val MAX_SUMMARIES = 50
        private const val MAX_DIAGNOSTICS = 100
        private const val MAX_LOG_AGE_MS = 24L * 60 * 60 * 1000 // 24 hours max retention

        fun sanitizeSensitiveText(input: String): String {
            return input
                .replace(Regex("""AIza[0-9A-Za-z_-]{20,}"""), "[REDACTED_API_KEY]")
                .replace(Regex("""(?i)(otp|pin|password|পাসওয়ার্ড)\s*[:=]?\s*\S+"""), "$1:[REDACTED]")
                .take(240)
        }
    }
}
