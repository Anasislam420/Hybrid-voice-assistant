package com.anas.ai.calling

import com.anas.ai.calling.ai.CallConversationPolicy
import com.anas.ai.calling.ai.CallPromptBuilder
import com.anas.ai.calling.ai.PolicySignal
import com.anas.ai.calling.audio.AudioFeedbackGuard
import com.anas.ai.calling.audio.GuardDecision
import com.anas.ai.calling.audio.VoiceActivityDetector
import com.anas.ai.calling.automation.CallingAppAccessibilityController
import com.anas.ai.calling.controls.CallModeController
import com.anas.ai.calling.controls.CallStopController
import com.anas.ai.calling.controls.StopTriggerSource
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.CallStateMachine
import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallContactResolver
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.CallSessionMonitor
import com.anas.ai.calling.detection.DetectedCallPhase
import com.anas.ai.calling.detection.DetectionSource
import com.anas.ai.calling.history.CallHistoryManager
import com.anas.ai.calling.permission.ApprovalDecision
import com.anas.ai.calling.permission.CallApprovalController
import com.anas.ai.calling.permission.CallingConsentStore
import com.anas.ai.calling.permission.ContactPermissionManager
import com.anas.ai.calling.safety.CallSafetyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallingAgentCoreTest {

    private lateinit var config: CallingConfiguration
    private lateinit var consentStore: CallingConsentStore
    private lateinit var permManager: ContactPermissionManager
    private lateinit var approvalCtrl: CallApprovalController
    private lateinit var safetyMgr: CallSafetyManager
    private lateinit var stopCtrl: CallStopController
    private lateinit var historyMgr: CallHistoryManager
    private lateinit var sessionMonitor: CallSessionMonitor
    private lateinit var modeController: CallModeController

    @Before
    fun setup() {
        config = CallingConfiguration(context = null).apply {
            masterEnabled = true
            automaticCallDetection = true
            whatsappEnabled = true
            messengerEnabled = true
            imoEnabled = true
        }
        consentStore = CallingConsentStore(context = null)
        permManager = ContactPermissionManager(consentStore)
        approvalCtrl = CallApprovalController(permManager)
        safetyMgr = CallSafetyManager(config)
        stopCtrl = CallStopController()
        historyMgr = CallHistoryManager(context = null)
        sessionMonitor = CallSessionMonitor(config)
        modeController = CallModeController(
            context = null,
            config = config,
            sessionMonitor = sessionMonitor,
            permissionManager = permManager,
            approvalController = approvalCtrl,
            safetyManager = safetyMgr,
            stopController = stopCtrl,
            historyManager = historyMgr,
            audioListener = null,
            callEngine = null,
            notificationManager = null,
            floatingController = null
        )
    }

    @Test
    fun testStateMachineBlocksUnsafeDirectTransitions() {
        assertFalse(CallStateMachine.canTransition(CallState.APP_DETECTED, CallState.AI_SPEAKING))
        assertFalse(CallStateMachine.canTransition(CallState.IDLE, CallState.LISTENING))
        assertFalse(CallStateMachine.canTransition(CallState.UNKNOWN_CONTACT_APPROVAL, CallState.PREPARING_AUDIO_ENGINE))
        assertTrue(CallStateMachine.canTransition(CallState.APPROVED_CONTACT, CallState.AUDIO_PERMISSION_CHECK))
        assertTrue(CallStateMachine.canTransition(CallState.AI_SPEAKING, CallState.STOPPING))
    }

    @Test
    fun testAdaptersDistinguishCallStatesAndContactReliability() {
        val controller = CallingAppAccessibilityController()

        // Just opening WhatsApp must NOT report CONNECTED
        val appOpen = controller.evaluateScreen(
            app = SupportedCallingApp.WHATSAPP,
            packageName = "com.whatsapp",
            className = "com.whatsapp.HomeActivity",
            visibleTexts = listOf("Chats", "Calls", "Rahim"),
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )
        assertEquals(DetectedCallPhase.APP_OPENED, appOpen.detectedPhase)
        assertFalse(appOpen.isContactReliable)

        // Active WhatsApp call with timer -> CONNECTED + reliable contact
        val waCall = controller.evaluateScreen(
            app = SupportedCallingApp.WHATSAPP,
            packageName = "com.whatsapp",
            className = "com.whatsapp.voipcalling.VoipActivityV2",
            visibleTexts = listOf("End-to-end encrypted", "Rahim", "00:18", "Mute", "Speaker"),
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )
        assertEquals(DetectedCallPhase.CONNECTED, waCall.detectedPhase)
        assertTrue(waCall.isContactReliable)
        assertEquals("Rahim", waCall.contactDisplayName)

        // Messenger ringing
        val msgRinging = controller.evaluateScreen(
            app = SupportedCallingApp.MESSENGER,
            packageName = "com.facebook.orca",
            className = "com.facebook.rtc.activities.RtcCallActivity",
            visibleTexts = listOf("Messenger Voice Call", "Ringing...", "Karim"),
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )
        assertEquals(DetectedCallPhase.RINGING, msgRinging.detectedPhase)
        assertEquals("Karim", msgRinging.contactDisplayName)

        // IMO call with only generic strings -> contact unreliable
        val imoCall = controller.evaluateScreen(
            app = SupportedCallingApp.IMO,
            packageName = "com.imo.android.imoim",
            className = "com.imo.android.call.AvCallActivity",
            visibleTexts = listOf("IMO", "Calling...", "00:02"),
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )
        assertEquals(DetectedCallPhase.CONNECTED, imoCall.detectedPhase)
        assertFalse(imoCall.isContactReliable)
        assertNull(imoCall.contactDisplayName)
    }

    @Test
    fun testUnknownContactRequestsApprovalAndNeverActivatesAudio() {
        val event = CallDetectionEvent(
            app = SupportedCallingApp.WHATSAPP,
            packageName = "com.whatsapp",
            appDisplayName = "WhatsApp",
            isForeground = true,
            detectedPhase = DetectedCallPhase.CONNECTED,
            contactDisplayName = "Nadia",
            contactKey = CallContactResolver.buildKey(SupportedCallingApp.WHATSAPP, "Nadia"),
            isContactReliable = true,
            confidence = 0.92f,
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )

        modeController.onDetectionEvent(event)
        assertEquals(CallState.UNKNOWN_CONTACT_APPROVAL, modeController.state.value)
        assertEquals("Nadia", approvalCtrl.pendingRequest.value?.displayName)
    }

    @Test
    fun testBlockedContactNeverActivates() {
        val key = CallContactResolver.buildKey(SupportedCallingApp.MESSENGER, "Spammer")
        permManager.blockContact(key, "Spammer", SupportedCallingApp.MESSENGER)

        val event = CallDetectionEvent(
            app = SupportedCallingApp.MESSENGER,
            packageName = "com.facebook.orca",
            appDisplayName = "Facebook Messenger",
            isForeground = true,
            detectedPhase = DetectedCallPhase.CONNECTED,
            contactDisplayName = "Spammer",
            contactKey = key,
            isContactReliable = true,
            confidence = 0.90f,
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )

        modeController.onDetectionEvent(event)
        // Finalized immediately into IDLE and recorded as BLOCKED_CONTACT
        assertEquals(CallState.IDLE, modeController.state.value)
        val lastSummary = historyMgr.getSummaries().firstOrNull()
        assertEquals(CallState.BLOCKED_CONTACT, lastSummary?.finalState)
    }

    @Test
    fun testTemporaryApprovalRemovedOnSessionEnd() {
        val key = CallContactResolver.buildKey(SupportedCallingApp.IMO, "Guest")
        permManager.approveForCurrentCall(key, "Guest", SupportedCallingApp.IMO)
        assertEquals(ContactPermissionState.TEMPORARY_APPROVED, permManager.evaluatePermission(key, true))

        permManager.onCallSessionEnded()
        assertEquals(ContactPermissionState.UNKNOWN, permManager.evaluatePermission(key, true))
    }

    @Test
    fun testManualStopPreventsRestartDuringSameCall() {
        val key = CallContactResolver.buildKey(SupportedCallingApp.WHATSAPP, "Tariq")
        permManager.approvePermanently(key, "Tariq", SupportedCallingApp.WHATSAPP)

        modeController.stopAgent(StopTriggerSource.NOTIFICATION_ACTION)
        assertTrue(stopCtrl.sessionStoppedManually)

        val event = CallDetectionEvent(
            app = SupportedCallingApp.WHATSAPP,
            packageName = "com.whatsapp",
            appDisplayName = "WhatsApp",
            isForeground = true,
            detectedPhase = DetectedCallPhase.CONNECTED,
            contactDisplayName = "Tariq",
            contactKey = key,
            isContactReliable = true,
            confidence = 0.95f,
            source = DetectionSource.ACCESSIBILITY_WINDOW
        )
        modeController.onDetectionEvent(event)
        assertEquals(CallState.IDLE, modeController.state.value)
    }

    @Test
    fun testPolicyStopAndConsentSignals() {
        assertEquals(
            PolicySignal.OWNER_STOP_COMMAND,
            CallConversationPolicy.evaluateTranscript("ANAS, চুপ করো।", waitingForConsent = true)
        )
        assertEquals(
            PolicySignal.OWNER_STOP_COMMAND,
            CallConversationPolicy.evaluateTranscript("ANAS, stop calling.", waitingForConsent = false)
        )
        assertEquals(
            PolicySignal.REMOTE_DECLINED_AI,
            CallConversationPolicy.evaluateTranscript("না, আমি AI এর সাথে কথা বলব না", waitingForConsent = true)
        )
        assertEquals(
            PolicySignal.REMOTE_REQUESTED_OWNER_HANDOFF,
            CallConversationPolicy.evaluateTranscript("মালিককে দাও, সরাসরি কথা বলব", waitingForConsent = false)
        )
        assertEquals(
            PolicySignal.REMOTE_CONSENT_GRANTED,
            CallConversationPolicy.evaluateTranscript("হ্যাঁ ঠিক আছে বলুন", waitingForConsent = true)
        )
    }

    @Test
    fun testPromptContainsMandatoryIdentityDisclosure() {
        val prompt = CallPromptBuilder.build(SupportedCallingApp.WHATSAPP, "Anas", config)
        assertTrue(prompt.contains("ANAS AI"))
        assertTrue(prompt.contains(CallPromptBuilder.BENGALI_DISCLOSURE))
        assertTrue(prompt.contains("OTP"))
    }

    @Test
    fun testAudioFeedbackGuardAndVad() {
        val guard = AudioFeedbackGuard(postSpeechTailGuardMs = 300L)
        guard.onAiPlaybackStarted()
        // Low-level echo during speaker playback is suppressed
        assertEquals(GuardDecision.SUPPRESS_ECHO, guard.shouldForwardMicAudio(0.25f, headsetConnected = false, nowMs = 1000L))
        // Headset allows duplex forwarding
        assertEquals(GuardDecision.FORWARD, guard.shouldForwardMicAudio(0.25f, headsetConnected = true, nowMs = 1000L))

        // Tail guard suppresses right after speech ends
        guard.onAiPlaybackStopped(nowMs = 2000L)
        assertEquals(GuardDecision.SUPPRESS_ECHO, guard.shouldForwardMicAudio(0.20f, headsetConnected = false, nowMs = 2100L))
        assertEquals(GuardDecision.FORWARD, guard.shouldForwardMicAudio(0.20f, headsetConnected = false, nowMs = 2400L))

        val silentPcm = ByteArray(1280)
        assertFalse(VoiceActivityDetector().analyze(silentPcm).isSpeech)
    }

    @Test
    fun testUnreliableApprovalCannotBePermanent() {
        approvalCtrl.requestOwnerApproval("sess1", SupportedCallingApp.WHATSAPP, null, null, isContactReliable = false)
        val result = approvalCtrl.submitDecision(ApprovalDecision.APPROVE_PERMANENTLY)
        assertEquals(ContactPermissionState.TEMPORARY_APPROVED, result)
    }

    @Test
    fun testDiagnosticLogRedactsSecretsAndExportsReport() {
        historyMgr.logDiagnostic("AUTH", "key=AIzaSyDummySecretKey12345678901234567890 otp=998877", sessionId = "s1")
        val logs = historyMgr.getDiagnostics()
        assertEquals(1, logs.size)
        assertTrue(logs.first().result.contains("[REDACTED_API_KEY]"))
        assertTrue(logs.first().result.contains("otp:[REDACTED]"))
        assertFalse(logs.first().result.contains("998877"))

        val report = historyMgr.buildDiagnosticReportText("Overall=Audio Test Required")
        assertTrue(report.contains("ANAS AI 3.0 Calling Agent Diagnostic Report"))
        assertTrue(report.contains("Overall=Audio Test Required"))
    }

    @Test
    fun testCompleteCallChecklistDefaultsToNotTested() {
        val checklist = com.anas.ai.calling.testing.CompleteCallChecklist()
        assertEquals(com.anas.ai.calling.testing.TestVerdict.NOT_TESTED, checklist.overallVerdict())
        checklist.appDetected = com.anas.ai.calling.testing.TestVerdict.PASS
        assertEquals(com.anas.ai.calling.testing.TestVerdict.NOT_TESTED, checklist.overallVerdict())
    }
}
