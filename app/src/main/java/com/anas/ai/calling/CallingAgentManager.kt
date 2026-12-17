package com.anas.ai.calling

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import com.anas.ai.AnasApp
import com.anas.ai.automation.JarvisAccessibilityService
import com.anas.ai.calling.ai.GeminiLiveCallEngine
import com.anas.ai.calling.audio.CallAudioProcessor
import com.anas.ai.calling.audio.CallAudioRecorder
import com.anas.ai.calling.audio.CallAudioRouter
import com.anas.ai.calling.audio.SpeakerCallAudioListener
import com.anas.ai.calling.controls.CallModeController
import com.anas.ai.calling.controls.CallNotificationManager
import com.anas.ai.calling.controls.CallStopController
import com.anas.ai.calling.controls.FloatingCallController
import com.anas.ai.calling.controls.StopTriggerSource
import com.anas.ai.calling.core.AssistantSessionCoordinator
import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.detection.CallActivityDetector
import com.anas.ai.calling.detection.CallSessionMonitor
import com.anas.ai.calling.history.CallHistoryManager
import com.anas.ai.calling.permission.CallApprovalController
import com.anas.ai.calling.permission.CallingConsentStore
import com.anas.ai.calling.permission.ContactPermissionManager
import com.anas.ai.calling.safety.CallSafetyManager
import com.anas.ai.calling.testing.AudioLoopbackTest
import com.anas.ai.calling.testing.CallDetectionTest
import com.anas.ai.calling.testing.CallDiagnosticController
import com.anas.ai.calling.testing.CallPermissionTest
import com.anas.ai.calling.testing.CallingAgentTestManager
import com.anas.ai.core.AssistantEngine
import com.anas.ai.core.AssistantState
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.root.RootCapabilityChecker
import okhttp3.OkHttpClient

/**
 * Top-level facade connecting all ANAS AI 3.0 Calling Agent subsystems
 * to AnasApp, JarvisAccessibilityService, and AnasNotificationListenerService.
 */
class CallingAgentManager(
    private val app: Application,
    private val http: OkHttpClient,
    private val keyStore: SecureKeyStore,
    private val rootChecker: RootCapabilityChecker,
    private val regularEngineProvider: () -> AssistantEngine?
) {
    val config = CallingConfiguration(app)
    val consentStore = CallingConsentStore(app)
    val permissionManager = ContactPermissionManager(consentStore)
    val approvalController = CallApprovalController(permissionManager)
    val safetyManager = CallSafetyManager(config)
    val stopController = CallStopController()
    val historyManager = CallHistoryManager(app)
    val sessionMonitor = CallSessionMonitor(config)
    val activityDetector = CallActivityDetector()
    val notificationManager = CallNotificationManager(app)

    val audioRouter = CallAudioRouter(app)
    val audioRecorder = CallAudioRecorder(app)
    val audioProcessor = CallAudioProcessor()
    val audioListener = SpeakerCallAudioListener(audioRouter, audioRecorder, audioProcessor)

    val sessionCoordinator = object : AssistantSessionCoordinator {
        override fun isRegularSessionActive(): Boolean =
            regularEngineProvider()?.state?.value != AssistantState.OFFLINE

        override fun acquireCallingOwnership() {
            val eng = regularEngineProvider()
            if (eng != null && eng.state.value != AssistantState.OFFLINE) {
                eng.stopSession()
                historyManager.logDiagnostic("OWNERSHIP", "Stopped regular voice session for Calling Agent")
            }
        }

        override fun releaseCallingOwnership() {
            // Regular voice session remains idle until user manually activates it
        }
    }

    val callEngine = GeminiLiveCallEngine(
        http = http,
        keyStore = keyStore,
        audioListener = audioListener,
        config = config,
        sessionCoordinator = sessionCoordinator
    )

    val floatingController: FloatingCallController = FloatingCallController {
        modeController.stopAgent(StopTriggerSource.FLOATING_BUTTON)
    }

    val modeController: CallModeController = CallModeController(
        context = app,
        config = config,
        sessionMonitor = sessionMonitor,
        permissionManager = permissionManager,
        approvalController = approvalController,
        safetyManager = safetyManager,
        stopController = stopController,
        historyManager = historyManager,
        audioListener = audioListener,
        callEngine = callEngine,
        notificationManager = notificationManager,
        floatingController = floatingController
    )

    private val permTest = CallPermissionTest(app, permissionManager, rootChecker)
    private val detTest = CallDetectionTest(app)

    val testManager = CallingAgentTestManager(
        loopbackTest = AudioLoopbackTest(app, config, audioRecorder, audioRouter),
        detectionTest = detTest,
        permissionTest = permTest,
        diagnosticController = CallDiagnosticController(
            config = config,
            permissionTest = permTest,
            detectionTest = detTest,
            rootChecker = rootChecker
        ),
        http = http,
        keyStore = keyStore
    )

    fun attachAccessibilityService(service: AccessibilityService?) {
        floatingController.attachAccessibilityService(service)
    }

    fun onAccessibilityEvent(event: AccessibilityEvent, service: JarvisAccessibilityService) {
        if (!config.masterEnabled || !config.automaticCallDetection) return
        val pkg = event.packageName?.toString() ?: return
        if (com.anas.ai.calling.detection.CallingAppDetector.resolveSupportedApp(pkg) == null) return

        val isWindow = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!isWindow && event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return

        val visibleTexts = try {
            service.snapshot(40).flatMap { listOfNotNull(it.text.takeIf { t -> t.isNotBlank() }, it.desc.takeIf { d -> d.isNotBlank() }) }
        } catch (_: Throwable) {
            emptyList()
        }
        val detected = activityDetector.inspectAccessibilitySnapshot(
            packageName = pkg,
            className = event.className?.toString(),
            visibleTexts = visibleTexts,
            isWindowStateChange = isWindow
        ) ?: return

        modeController.onDetectionEvent(detected)
    }

    fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!config.masterEnabled || !config.automaticCallDetection) return
        val fg = JarvisAccessibilityService.instance?.currentForegroundPackage
        val detected = activityDetector.inspectNotificationPosted(sbn, fg) ?: return
        modeController.onDetectionEvent(detected)
    }

    fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (!config.masterEnabled || !config.automaticCallDetection) return
        val fg = JarvisAccessibilityService.instance?.currentForegroundPackage
        val detected = activityDetector.inspectNotificationRemoved(sbn, fg) ?: return
        modeController.onDetectionEvent(detected)
    }

    fun emergencyStop() {
        modeController.stopAgent(StopTriggerSource.EMERGENCY_UI_STOP)
    }
}
