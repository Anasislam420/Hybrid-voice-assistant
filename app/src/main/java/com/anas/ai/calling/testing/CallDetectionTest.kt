package com.anas.ai.calling.testing

import android.content.Context
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.calling.automation.CallingAppAccessibilityController
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.DetectedCallPhase
import com.anas.ai.calling.detection.DetectionSource

enum class TestVerdict {
    PASS,
    FAIL,
    NOT_TESTED
}

data class CategoryATestReport(
    val whatsappVerdict: TestVerdict,
    val messengerVerdict: TestVerdict,
    val imoVerdict: TestVerdict,
    val foregroundVerdict: TestVerdict,
    val callScreenVerdict: TestVerdict,
    val callEndVerdict: TestVerdict,
    val contactIdVerdict: TestVerdict,
    val averageConfidence: Float,
    val summaryText: String
)

class CallDetectionTest(private val context: Context) {

    fun runCategoryATests(): CategoryATestReport {
        val ctrl = CallingAppAccessibilityController()

        val waEvent = ctrl.evaluateScreen(
            SupportedCallingApp.WHATSAPP, "com.whatsapp", "com.whatsapp.voipcalling.VoipActivityV2",
            listOf("End-to-end encrypted", "Anas", "00:14"), DetectionSource.ACCESSIBILITY_WINDOW
        )
        val msgEvent = ctrl.evaluateScreen(
            SupportedCallingApp.MESSENGER, "com.facebook.orca", "com.facebook.rtc.activities.RtcCallActivity",
            listOf("Messenger Voice Call", "Karim", "00:08"), DetectionSource.ACCESSIBILITY_WINDOW
        )
        val imoEvent = ctrl.evaluateScreen(
            SupportedCallingApp.IMO, "com.imo.android.imoim", "com.imo.android.call.AvCallActivity",
            listOf("IMO Call", "Rahim", "00:05"), DetectionSource.ACCESSIBILITY_WINDOW
        )
        val fgEvent = ctrl.evaluateScreen(
            SupportedCallingApp.WHATSAPP, "com.whatsapp", "com.whatsapp.HomeActivity",
            listOf("Chats", "Calls"), DetectionSource.ACCESSIBILITY_WINDOW
        )
        val screenEvent = ctrl.evaluateScreen(
            SupportedCallingApp.WHATSAPP, "com.whatsapp", "com.whatsapp.voipcalling.VoipActivityV2",
            listOf("WhatsApp Voice Call"), DetectionSource.ACCESSIBILITY_WINDOW
        )
        val endEvent = ctrl.evaluateScreen(
            SupportedCallingApp.WHATSAPP, "com.whatsapp", "com.whatsapp.voipcalling.VoipActivityV2",
            listOf("Call ended"), DetectionSource.ACCESSIBILITY_CONTENT
        )

        val waOk = waEvent.detectedPhase == DetectedCallPhase.CONNECTED
        val msgOk = msgEvent.detectedPhase == DetectedCallPhase.CONNECTED
        val imoOk = imoEvent.detectedPhase == DetectedCallPhase.CONNECTED
        val fgOk = fgEvent.detectedPhase == DetectedCallPhase.APP_OPENED
        val screenOk = screenEvent.detectedPhase == DetectedCallPhase.CALL_SCREEN_OPENED
        val endOk = endEvent.detectedPhase == DetectedCallPhase.CALL_ENDED
        val contactOk = waEvent.isContactReliable && waEvent.contactDisplayName == "Anas" && !fgEvent.isContactReliable

        val avgConf = listOf(waEvent, msgEvent, imoEvent, fgEvent, screenEvent, endEvent).map { it.confidence }.average().toFloat()

        val a11yLive = AutomationCapabilityChecker.isAccessibilityConnected()
        val notifLive = AutomationCapabilityChecker.isNotificationListenerConnected()

        val summary = buildString {
            appendLine("WhatsApp: ${if (waOk) "PASS" else "FAIL"} (conf=${"%.2f".format(waEvent.confidence)})")
            appendLine("Messenger: ${if (msgOk) "PASS" else "FAIL"} (conf=${"%.2f".format(msgEvent.confidence)})")
            appendLine("IMO: ${if (imoOk) "PASS" else "FAIL"} (conf=${"%.2f".format(imoEvent.confidence)})")
            appendLine("Foreground Only: ${if (fgOk) "PASS" else "FAIL"} (phase=${fgEvent.detectedPhase})")
            appendLine("Call Screen: ${if (screenOk) "PASS" else "FAIL"} (phase=${screenEvent.detectedPhase})")
            appendLine("Call End: ${if (endOk) "PASS" else "FAIL"} (phase=${endEvent.detectedPhase})")
            appendLine("Contact ID: ${if (contactOk) "PASS" else "FAIL"}")
            append("Live Listeners: A11y=$a11yLive, NotifListener=$notifLive")
        }

        return CategoryATestReport(
            whatsappVerdict = if (waOk) TestVerdict.PASS else TestVerdict.FAIL,
            messengerVerdict = if (msgOk) TestVerdict.PASS else TestVerdict.FAIL,
            imoVerdict = if (imoOk) TestVerdict.PASS else TestVerdict.FAIL,
            foregroundVerdict = if (fgOk) TestVerdict.PASS else TestVerdict.FAIL,
            callScreenVerdict = if (screenOk) TestVerdict.PASS else TestVerdict.FAIL,
            callEndVerdict = if (endOk) TestVerdict.PASS else TestVerdict.FAIL,
            contactIdVerdict = if (contactOk) TestVerdict.PASS else TestVerdict.FAIL,
            averageConfidence = avgConf,
            summaryText = summary
        )
    }

    fun verify(): DetectionSelfTestResult {
        val a11y = AutomationCapabilityChecker.isAccessibilityConnected()
        val notif = AutomationCapabilityChecker.isNotificationListenerConnected()
        val report = runCategoryATests()
        val adapterOk = report.whatsappVerdict == TestVerdict.PASS &&
            report.messengerVerdict == TestVerdict.PASS &&
            report.imoVerdict == TestVerdict.PASS &&
            report.contactIdVerdict == TestVerdict.PASS
        return DetectionSelfTestResult(
            accessibilityConnected = a11y,
            notificationListenerConnected = notif,
            adapterSanityPassed = adapterOk,
            detail = "A11y=$a11y, NotifListener=$notif, AvgConf=${"%.2f".format(report.averageConfidence)}"
        )
    }
}

data class DetectionSelfTestResult(
    val accessibilityConnected: Boolean,
    val notificationListenerConnected: Boolean,
    val adapterSanityPassed: Boolean,
    val detail: String
)
