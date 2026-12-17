package com.anas.ai.calling.detection

import android.app.Notification
import android.service.notification.StatusBarNotification
import com.anas.ai.calling.automation.CallingAppAccessibilityController
import com.anas.ai.calling.core.SupportedCallingApp

/**
 * Translates raw Accessibility and Notification events into structured CallDetectionEvents
 * using platform-specific app adapters without aggressive polling.
 */
class CallActivityDetector(
    private val a11yController: CallingAppAccessibilityController = CallingAppAccessibilityController()
) {

    @Volatile
    private var lastContentCheckMs = 0L

    fun inspectNotificationPosted(sbn: StatusBarNotification, foregroundPkg: String?): CallDetectionEvent? {
        val pkg = sbn.packageName ?: return null
        val app = CallingAppDetector.resolveSupportedApp(pkg) ?: return null
        val notif = sbn.notification ?: return null

        val extras = notif.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().trim()
        val category = notif.category.orEmpty()

        val combined = listOf(title, text, subText).joinToString(" ").lowercase()
        val isCallCategory = category == Notification.CATEGORY_CALL
        val looksLikeCall = isCallCategory ||
            combined.contains("incoming") ||
            combined.contains("ongoing") ||
            combined.contains("calling") ||
            combined.contains("ringing") ||
            combined.contains("voice call") ||
            combined.contains("video call") ||
            combined.contains("কল")

        if (!looksLikeCall) return null

        val phase = when {
            combined.contains("incoming") || combined.contains("ইনকামিং") -> DetectedCallPhase.INCOMING_CALL_DISPLAYED
            combined.contains("ringing") || combined.contains("রিং") -> DetectedCallPhase.RINGING
            combined.contains("calling") || combined.contains("dialing") -> DetectedCallPhase.OUTGOING_CALL_INITIATED
            combined.contains("ongoing") || extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true || CallingAppDetector.isCallTimerText(text) -> DetectedCallPhase.CONNECTED
            isCallCategory -> DetectedCallPhase.CALL_SCREEN_OPENED
            else -> DetectedCallPhase.DETECTION_UNCERTAIN
        }

        val resolved = CallContactResolver.resolve(app, listOf(title, text, subText))
        val confidence = when (phase) {
            DetectedCallPhase.CONNECTED -> if (resolved.isReliable) 0.90f else 0.78f
            DetectedCallPhase.INCOMING_CALL_DISPLAYED, DetectedCallPhase.OUTGOING_CALL_INITIATED -> 0.85f
            DetectedCallPhase.DETECTION_UNCERTAIN -> 0.45f
            else -> 0.70f
        }

        return CallDetectionEvent(
            app = app,
            packageName = pkg,
            appDisplayName = app.displayName,
            isForeground = pkg == foregroundPkg,
            detectedPhase = phase,
            contactDisplayName = resolved.displayName,
            contactKey = resolved.contactKey,
            isContactReliable = resolved.isReliable,
            confidence = confidence,
            source = DetectionSource.NOTIFICATION_POSTED,
            diagnosticNote = "cat=$category title=${title.take(24)}"
        )
    }

    fun inspectNotificationRemoved(sbn: StatusBarNotification, foregroundPkg: String?): CallDetectionEvent? {
        val pkg = sbn.packageName ?: return null
        val app = CallingAppDetector.resolveSupportedApp(pkg) ?: return null
        val notif = sbn.notification ?: return null
        val extras = notif.extras
        val combined = listOf(
            extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        ).joinToString(" ").lowercase()

        val wasCall = notif.category == Notification.CATEGORY_CALL ||
            combined.contains("ongoing") || combined.contains("incoming") || combined.contains("call")
        if (!wasCall) return null

        return CallDetectionEvent(
            app = app,
            packageName = pkg,
            appDisplayName = app.displayName,
            isForeground = pkg == foregroundPkg,
            detectedPhase = DetectedCallPhase.CALL_ENDED,
            contactDisplayName = null,
            contactKey = null,
            isContactReliable = false,
            confidence = 0.82f,
            source = DetectionSource.NOTIFICATION_REMOVED,
            diagnosticNote = "Call notification removed"
        )
    }

    fun inspectAccessibilitySnapshot(
        packageName: String?,
        className: String?,
        visibleTexts: List<String>,
        isWindowStateChange: Boolean
    ): CallDetectionEvent? {
        val app = CallingAppDetector.resolveSupportedApp(packageName) ?: return null
        val now = System.currentTimeMillis()
        if (!isWindowStateChange && now - lastContentCheckMs < MIN_CONTENT_INTERVAL_MS) {
            return null
        }
        lastContentCheckMs = now

        return a11yController.evaluateScreen(
            app = app,
            packageName = packageName!!,
            className = className.orEmpty(),
            visibleTexts = visibleTexts,
            source = if (isWindowStateChange) DetectionSource.ACCESSIBILITY_WINDOW else DetectionSource.ACCESSIBILITY_CONTENT
        )
    }

    companion object {
        private const val MIN_CONTENT_INTERVAL_MS = 350L
    }
}
