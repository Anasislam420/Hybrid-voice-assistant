package com.anas.ai.calling.detection

import com.anas.ai.calling.core.SupportedCallingApp

enum class DetectedCallPhase {
    APP_OPENED,
    CALL_SCREEN_OPENED,
    OUTGOING_CALL_INITIATED,
    INCOMING_CALL_DISPLAYED,
    RINGING,
    CONNECTED,
    CALL_ENDED,
    DETECTION_UNCERTAIN
}

enum class DetectionSource {
    ACCESSIBILITY_WINDOW,
    ACCESSIBILITY_CONTENT,
    NOTIFICATION_POSTED,
    NOTIFICATION_REMOVED
}

data class CallDetectionEvent(
    val app: SupportedCallingApp,
    val packageName: String,
    val appDisplayName: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isForeground: Boolean,
    val detectedPhase: DetectedCallPhase,
    val contactDisplayName: String?,
    val contactKey: String?,
    val isContactReliable: Boolean,
    val confidence: Float,
    val source: DetectionSource,
    val diagnosticNote: String = ""
)

object CallingAppDetector {
    fun resolveSupportedApp(packageName: String?): SupportedCallingApp? =
        SupportedCallingApp.fromPackage(packageName)

    fun isCallTimerText(text: String): Boolean {
        val trimmed = text.trim()
        return TIMER_REGEX.matches(trimmed)
    }

    private val TIMER_REGEX = Regex("""^(?:\d{1,2}:)?\d{1,2}:\d{2}$""")
}
