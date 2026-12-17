package com.anas.ai.calling.automation

import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallContactResolver
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.DetectedCallPhase
import com.anas.ai.calling.detection.DetectionSource

interface CallingAppAdapter {
    val app: SupportedCallingApp
    fun evaluateScreen(
        packageName: String,
        className: String,
        visibleTexts: List<String>,
        source: DetectionSource
    ): CallDetectionEvent
}

class WhatsAppCallAdapter : CallingAppAdapter {
    override val app: SupportedCallingApp = SupportedCallingApp.WHATSAPP

    override fun evaluateScreen(
        packageName: String,
        className: String,
        visibleTexts: List<String>,
        source: DetectionSource
    ): CallDetectionEvent {
        val lowerClass = className.lowercase()
        val lowerTexts = visibleTexts.map { it.lowercase() }
        val joined = lowerTexts.joinToString(" ")

        val isCallActivity = lowerClass.contains("voipactivity") ||
            lowerClass.contains("call") ||
            lowerTexts.any { it.contains("end-to-end encrypted") || it.contains("whatsapp voice") || it.contains("whatsapp video") }

        val hasTimer = visibleTexts.any { com.anas.ai.calling.detection.CallingAppDetector.isCallTimerText(it) }
        val phase = when {
            joined.contains("call ended") || joined.contains("কল শেষ") -> DetectedCallPhase.CALL_ENDED
            isCallActivity && hasTimer -> DetectedCallPhase.CONNECTED
            isCallActivity && (joined.contains("ringing") || joined.contains("রিং")) -> DetectedCallPhase.RINGING
            isCallActivity && (joined.contains("incoming") || joined.contains("answer") || joined.contains("decline")) -> DetectedCallPhase.INCOMING_CALL_DISPLAYED
            isCallActivity && (joined.contains("calling") || joined.contains("কল করা হচ্ছে")) -> DetectedCallPhase.OUTGOING_CALL_INITIATED
            isCallActivity -> DetectedCallPhase.CALL_SCREEN_OPENED
            else -> DetectedCallPhase.APP_OPENED
        }

        val resolved = if (isCallActivity) CallContactResolver.resolve(app, visibleTexts)
        else com.anas.ai.calling.detection.ResolvedContact(null, null, false)

        val confidence = when (phase) {
            DetectedCallPhase.CONNECTED -> if (resolved.isReliable) 0.94f else 0.85f
            DetectedCallPhase.INCOMING_CALL_DISPLAYED, DetectedCallPhase.OUTGOING_CALL_INITIATED, DetectedCallPhase.RINGING -> 0.85f
            DetectedCallPhase.CALL_SCREEN_OPENED -> 0.72f
            DetectedCallPhase.CALL_ENDED -> 0.88f
            DetectedCallPhase.APP_OPENED -> 0.90f
            DetectedCallPhase.DETECTION_UNCERTAIN -> 0.40f
        }

        return CallDetectionEvent(
            app = app,
            packageName = packageName,
            appDisplayName = app.displayName,
            isForeground = true,
            detectedPhase = phase,
            contactDisplayName = resolved.displayName,
            contactKey = resolved.contactKey,
            isContactReliable = resolved.isReliable,
            confidence = confidence,
            source = source,
            diagnosticNote = "cls=${className.substringAfterLast('.')} timer=$hasTimer"
        )
    }
}
