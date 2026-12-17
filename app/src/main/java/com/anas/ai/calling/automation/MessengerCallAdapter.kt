package com.anas.ai.calling.automation

import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallContactResolver
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.CallingAppDetector
import com.anas.ai.calling.detection.DetectedCallPhase
import com.anas.ai.calling.detection.DetectionSource
import com.anas.ai.calling.detection.ResolvedContact

class MessengerCallAdapter : CallingAppAdapter {
    override val app: SupportedCallingApp = SupportedCallingApp.MESSENGER

    override fun evaluateScreen(
        packageName: String,
        className: String,
        visibleTexts: List<String>,
        source: DetectionSource
    ): CallDetectionEvent {
        val lowerClass = className.lowercase()
        val lowerTexts = visibleTexts.map { it.lowercase() }
        val joined = lowerTexts.joinToString(" ")

        val isCallActivity = lowerClass.contains("rtc") ||
            lowerClass.contains("call") ||
            joined.contains("messenger voice") ||
            joined.contains("video chat")

        val hasTimer = visibleTexts.any { CallingAppDetector.isCallTimerText(it) }
        val phase = when {
            joined.contains("call ended") || joined.contains("ended") -> DetectedCallPhase.CALL_ENDED
            isCallActivity && hasTimer -> DetectedCallPhase.CONNECTED
            isCallActivity && joined.contains("ringing") -> DetectedCallPhase.RINGING
            isCallActivity && (joined.contains("incoming") || joined.contains("accept") || joined.contains("decline")) -> DetectedCallPhase.INCOMING_CALL_DISPLAYED
            isCallActivity && joined.contains("calling") -> DetectedCallPhase.OUTGOING_CALL_INITIATED
            isCallActivity -> DetectedCallPhase.CALL_SCREEN_OPENED
            else -> DetectedCallPhase.APP_OPENED
        }

        val resolved = if (isCallActivity) CallContactResolver.resolve(app, visibleTexts)
        else ResolvedContact(null, null, false)

        return CallDetectionEvent(
            app = app,
            packageName = packageName,
            appDisplayName = app.displayName,
            isForeground = true,
            detectedPhase = phase,
            contactDisplayName = resolved.displayName,
            contactKey = resolved.contactKey,
            isContactReliable = resolved.isReliable,
            confidence = if (phase == DetectedCallPhase.CONNECTED) 0.90f else 0.78f,
            source = source,
            diagnosticNote = "cls=${className.substringAfterLast('.')} timer=$hasTimer"
        )
    }
}
