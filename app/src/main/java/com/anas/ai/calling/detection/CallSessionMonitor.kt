package com.anas.ai.calling.detection

import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.SupportedCallingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors call detection events, suppresses duplicate session triggers,
 * and enforces timeouts on uncertain detection states.
 */
class CallSessionMonitor(
    private val config: CallingConfiguration
) {
    private val _latestEvent = MutableStateFlow<CallDetectionEvent?>(null)
    val latestEvent: StateFlow<CallDetectionEvent?> = _latestEvent.asStateFlow()

    @Volatile
    private var lastUncertainTimestampMs: Long = 0L

    @Volatile
    private var activeCallApp: SupportedCallingApp? = null

    fun processEvent(event: CallDetectionEvent): CallDetectionEvent? {
        if (!config.masterEnabled || !config.automaticCallDetection) {
            return null
        }
        if (!config.isAppEnabled(event.app)) {
            return null
        }

        val now = event.timestampMs
        if (event.detectedPhase == DetectedCallPhase.DETECTION_UNCERTAIN) {
            if (lastUncertainTimestampMs == 0L) {
                lastUncertainTimestampMs = now
            } else if (now - lastUncertainTimestampMs > UNCERTAIN_TIMEOUT_MS) {
                // Timed out in uncertain state without confirmation
                lastUncertainTimestampMs = 0L
                val expired = event.copy(
                    detectedPhase = DetectedCallPhase.DETECTION_UNCERTAIN,
                    confidence = 0.0f,
                    diagnosticNote = "Uncertain state timed out"
                )
                _latestEvent.value = expired
                return null
            }
        } else {
            lastUncertainTimestampMs = 0L
        }

        when (event.detectedPhase) {
            DetectedCallPhase.CONNECTED,
            DetectedCallPhase.INCOMING_CALL_DISPLAYED,
            DetectedCallPhase.OUTGOING_CALL_INITIATED,
            DetectedCallPhase.RINGING -> {
                activeCallApp = event.app
            }
            DetectedCallPhase.CALL_ENDED -> {
                activeCallApp = null
            }
            else -> {}
        }

        _latestEvent.value = event
        return event
    }

    fun getActiveDetectedApp(): SupportedCallingApp? = activeCallApp

    fun reset() {
        lastUncertainTimestampMs = 0L
        activeCallApp = null
        _latestEvent.value = null
    }

    companion object {
        private const val UNCERTAIN_TIMEOUT_MS = 15_000L
    }
}
