package com.anas.ai.calling.controls

import android.content.Context
import com.anas.ai.calling.ai.GeminiLiveCallEngine
import com.anas.ai.calling.ai.PolicySignal
import com.anas.ai.calling.audio.SpeakerCallAudioListener
import com.anas.ai.calling.core.CallSession
import com.anas.ai.calling.core.CallState
import com.anas.ai.calling.core.CallStateMachine
import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.CallSessionMonitor
import com.anas.ai.calling.detection.DetectedCallPhase
import com.anas.ai.calling.history.CallHistoryManager
import com.anas.ai.calling.history.CallSummary
import com.anas.ai.calling.permission.ApprovalDecision
import com.anas.ai.calling.permission.CallApprovalController
import com.anas.ai.calling.permission.ContactPermissionManager
import com.anas.ai.calling.safety.CallSafetyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Orchestrates the complete Calling Agent State Machine, detection-to-activation pipeline,
 * owner approval, remote consent, safety guards, and history logging.
 */
class CallModeController(
    private val context: Context?,
    val config: CallingConfiguration,
    val sessionMonitor: CallSessionMonitor,
    val permissionManager: ContactPermissionManager,
    val approvalController: CallApprovalController,
    val safetyManager: CallSafetyManager,
    val stopController: CallStopController,
    val historyManager: CallHistoryManager,
    private val audioListener: SpeakerCallAudioListener?,
    private val callEngine: GeminiLiveCallEngine?,
    private val notificationManager: CallNotificationManager?,
    private val floatingController: FloatingCallController?
) {
    private val _session = MutableStateFlow<CallSession?>(null)
    val session: StateFlow<CallSession?> = _session.asStateFlow()

    private val _state = MutableStateFlow(CallState.IDLE)
    val state: StateFlow<CallState> = _state.asStateFlow()

    init {
        callEngine?.setListener(object : GeminiLiveCallEngine.CallEngineListener {
            override fun onCallEngineState(state: CallState) {
                transitionTo(state)
                if (state == CallState.AUDIO_UNAVAILABLE) {
                    finalizeSession(CallState.AUDIO_UNAVAILABLE, "Microphone/audio route unavailable")
                }
            }

            override fun onPolicySignal(signal: PolicySignal, transcript: String) {
                when (signal) {
                    PolicySignal.OWNER_STOP_COMMAND -> {
                        stopAgent(StopTriggerSource.VOICE_COMMAND)
                    }
                    PolicySignal.REMOTE_DECLINED_AI -> {
                        safetyManager.consentMonitor.evaluateSignal(signal)
                        notificationManager?.notifyOwnerHandoff("অপর প্রান্তের ব্যক্তি AI-এর সাথে কথা বলতে অসম্মতি জানিয়েছেন।")
                        stopAgent(StopTriggerSource.REMOTE_DECLINE)
                    }
                    PolicySignal.REMOTE_REQUESTED_OWNER_HANDOFF -> {
                        safetyManager.consentMonitor.evaluateSignal(signal)
                        transitionTo(CallState.USER_HANDOFF)
                        notificationManager?.notifyOwnerHandoff("অপর প্রান্তের ব্যক্তি সরাসরি আপনার সাথে কথা বলতে চাইছেন।")
                        stopAgent(StopTriggerSource.REMOTE_HANDOFF)
                    }
                    PolicySignal.REMOTE_CONSENT_GRANTED -> {
                        _session.value = _session.value?.copy(remoteConsented = true)
                        transitionTo(CallState.LISTENING)
                    }
                    PolicySignal.NONE -> {}
                }
            }

            override fun onTranscriptTurn(isUser: Boolean, text: String) {
                if (config.retainCallTranscripts) {
                    historyManager.logDiagnostic("TRANSCRIPT", "${if (isUser) "Remote" else "AI"}: ${text.take(80)}")
                }
            }

            override fun onEngineError(reason: String) {
                historyManager.logDiagnostic("ENGINE_ERROR", reason)
                finalizeSession(CallState.FAILED, reason)
            }
        })
    }

    fun onDetectionEvent(rawEvent: CallDetectionEvent) {
        val event = sessionMonitor.processEvent(rawEvent) ?: return
        historyManager.logDiagnostic(
            "DETECTION",
            "${event.appDisplayName}: ${event.detectedPhase} (conf=${event.confidence}, contact=${event.contactDisplayName ?: "UNKNOWN"})"
        )

        val currentSession = _session.value
        if (event.detectedPhase == DetectedCallPhase.CALL_ENDED) {
            if (currentSession != null && !CallStateMachine.isTerminalOrIdle(_state.value)) {
                stopAgent(StopTriggerSource.CALL_ENDED)
            }
            stopController.resetForNewCall()
            return
        }

        // Never auto-restart after manual Stop for the same ongoing call
        if (stopController.sessionStoppedManually) {
            return
        }

        when (event.detectedPhase) {
            DetectedCallPhase.APP_OPENED -> {
                if (_state.value == CallState.IDLE) {
                    transitionTo(CallState.APP_DETECTED)
                }
            }
            DetectedCallPhase.CALL_SCREEN_OPENED,
            DetectedCallPhase.INCOMING_CALL_DISPLAYED,
            DetectedCallPhase.OUTGOING_CALL_INITIATED,
            DetectedCallPhase.RINGING -> {
                if (_state.value == CallState.IDLE || _state.value == CallState.APP_DETECTED) {
                    transitionTo(CallState.CALL_ACTIVITY_DETECTED)
                }
            }
            DetectedCallPhase.CONNECTED -> {
                handleConnectedCall(event)
            }
            DetectedCallPhase.DETECTION_UNCERTAIN -> {
                // Remain safe and inactive when detection is uncertain
            }
            else -> {}
        }
    }

    private fun handleConnectedCall(event: CallDetectionEvent) {
        // Prevent duplicate active sessions for the same call
        if (CallStateMachine.isActiveAudioState(_state.value)) {
            return
        }

        val existing = _session.value
        val sessId = existing?.sessionId ?: UUID.randomUUID().toString()
        val perm = permissionManager.evaluatePermission(event.contactKey, event.isContactReliable)

        val newSession = CallSession(
            sessionId = sessId,
            app = event.app,
            packageName = event.packageName,
            state = _state.value,
            detectedPhase = event.detectedPhase,
            contactKey = event.contactKey.orEmpty(),
            contactDisplayName = event.contactDisplayName,
            isContactReliable = event.isContactReliable,
            permissionState = perm,
            connectedAtMs = event.timestampMs
        )
        _session.value = newSession

        transitionTo(CallState.CALL_ACTIVITY_DETECTED)
        transitionTo(CallState.CONTACT_IDENTIFICATION_PENDING)

        when (perm) {
            ContactPermissionState.BLOCKED -> {
                transitionTo(CallState.BLOCKED_CONTACT)
                historyManager.logDiagnostic("PERMISSION", "Blocked contact: ${event.contactDisplayName ?: "unknown"} — AI suppressed")
                finalizeSession(CallState.BLOCKED_CONTACT, "Blocked contact")
            }
            ContactPermissionState.UNKNOWN -> {
                transitionTo(CallState.UNKNOWN_CONTACT_APPROVAL)
                val req = approvalController.requestOwnerApproval(
                    sessionId = sessId,
                    app = event.app,
                    contactKey = event.contactKey,
                    displayName = event.contactDisplayName,
                    isContactReliable = event.isContactReliable
                )
                notificationManager?.showUnknownContactApprovalNotification(req)
                historyManager.logDiagnostic("PERMISSION", "Awaiting owner approval for ${req.displayName}")
            }
            ContactPermissionState.APPROVED, ContactPermissionState.TEMPORARY_APPROVED -> {
                if (perm == ContactPermissionState.APPROVED && !config.autoActivateApprovedContacts) {
                    transitionTo(CallState.UNKNOWN_CONTACT_APPROVAL)
                    val req = approvalController.requestOwnerApproval(
                        sessionId = sessId,
                        app = event.app,
                        contactKey = event.contactKey,
                        displayName = event.contactDisplayName,
                        isContactReliable = event.isContactReliable
                    )
                    notificationManager?.showUnknownContactApprovalNotification(req)
                } else {
                    activateAuthorizedCall(newSession, perm)
                }
            }
        }
    }

    fun submitOwnerApproval(decision: ApprovalDecision) {
        notificationManager?.cancelApprovalNotification()
        val resultingPerm = approvalController.submitDecision(decision)
        val curr = _session.value ?: return
        val updated = curr.copy(permissionState = resultingPerm)
        _session.value = updated

        when (resultingPerm) {
            ContactPermissionState.APPROVED, ContactPermissionState.TEMPORARY_APPROVED -> {
                activateAuthorizedCall(updated, resultingPerm)
            }
            ContactPermissionState.BLOCKED -> {
                transitionTo(CallState.BLOCKED_CONTACT)
                finalizeSession(CallState.BLOCKED_CONTACT, "Blocked by owner")
            }
            ContactPermissionState.UNKNOWN -> {
                finalizeSession(CallState.COMPLETED, "Denied for this call")
            }
        }
    }

    private fun activateAuthorizedCall(session: CallSession, perm: ContactPermissionState) {
        if (!safetyManager.canActivateAudioEngine(perm, stopController.sessionStoppedManually)) {
            return
        }
        transitionTo(CallState.APPROVED_CONTACT)
        transitionTo(CallState.AUDIO_PERMISSION_CHECK)

        val listener = audioListener
        if (listener == null) {
            transitionTo(CallState.AUDIO_UNAVAILABLE)
            finalizeSession(CallState.AUDIO_UNAVAILABLE, "Audio engine unavailable")
            return
        }

        transitionTo(CallState.AUDIO_ROUTE_CHECK)
        val route = listener.checkRoute()
        historyManager.logDiagnostic("AUDIO_ROUTE", "Route check: ${route.activeRouteDescription}")

        transitionTo(CallState.PREPARING_AUDIO_ENGINE)
        if (context != null) {
            CallingAgentService.start(context)
        }
        if (config.floatingStopEnabled) {
            floatingController?.show(session.app.displayName)
        }

        val started = callEngine?.startCallConversation(session.app, session.contactDisplayName) ?: false
        if (!started) {
            finalizeSession(CallState.FAILED, "Failed to start Gemini Live Call Engine")
        }
    }

    fun stopAgent(source: StopTriggerSource) {
        stopController.triggerStop(source) {
            transitionTo(CallState.STOPPING)
            callEngine?.stop()
            audioListener?.stop()
            approvalController.clearPending()
            notificationManager?.cancelApprovalNotification()
            floatingController?.hide()
            if (context != null) {
                CallingAgentService.stop(context)
            }
            val finalOutcome = when (source) {
                StopTriggerSource.REMOTE_HANDOFF -> CallState.USER_HANDOFF
                else -> CallState.COMPLETED
            }
            finalizeSession(finalOutcome, "Stopped via $source (underlying call preserved)")
        }
    }

    private fun finalizeSession(finalState: CallState, note: String) {
        val curr = _session.value
        transitionTo(finalState)
        if (curr != null) {
            historyManager.recordSummary(
                CallSummary(
                    sessionId = curr.sessionId,
                    app = curr.app,
                    contactDisplayName = curr.contactDisplayName ?: "Unknown Caller",
                    finalState = finalState,
                    startedAtMs = curr.startedAtMs,
                    endedAtMs = System.currentTimeMillis(),
                    outcomeNote = safetyManager.privacyController.sanitizeSummaryNote(note)
                )
            )
        }
        permissionManager.onCallSessionEnded()
        safetyManager.resetSession()
        floatingController?.hide()
        _session.value = null
        transitionTo(CallState.IDLE)
    }

    fun transitionTo(target: CallState): Boolean {
        val current = _state.value
        if (!CallStateMachine.canTransition(current, target)) {
            historyManager.logDiagnostic("STATE_BLOCKED", "Blocked invalid transition $current -> $target")
            return false
        }
        _state.value = target
        _session.value = _session.value?.copy(state = target)
        if (CallStateMachine.isActiveAudioState(target)) {
            notificationManager?.updateActiveNotification(_session.value?.app, target)
            if (config.floatingStopEnabled) {
                floatingController?.show(target.name)
            }
        }
        return true
    }
}
