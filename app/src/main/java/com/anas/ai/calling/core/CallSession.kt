package com.anas.ai.calling.core

import com.anas.ai.calling.detection.DetectedCallPhase

/**
 * Section 18 CallSession data model tracking full lifecycle state and completion status.
 */
data class CallSession(
    val sessionId: String,
    val app: SupportedCallingApp,
    val packageName: String,
    val state: CallState = CallState.IDLE,
    val detectedPhase: DetectedCallPhase = DetectedCallPhase.DETECTION_UNCERTAIN,
    val contactKey: String = "",
    val contactDisplayName: String? = null,
    val isContactReliable: Boolean = false,
    val permissionState: ContactPermissionState = ContactPermissionState.UNKNOWN,
    val audioState: String = "IDLE",
    val geminiState: String = "IDLE",
    val identityDisclosed: Boolean = false,
    val remoteConsented: Boolean? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val connectedAtMs: Long? = null,
    val endedAtMs: Long? = null,
    val completionStatus: String = "IN_PROGRESS",
    val failureReason: String? = null,
    val userStoppedManually: Boolean = false
) {
    val appPackage: String get() = packageName
    val appName: String get() = app.displayName
    val contactIdentifier: String get() = contactKey
    val callState: CallState get() = state
    val startedAt: Long get() = startedAtMs
    val endedAt: Long? get() = endedAtMs
}

data class AudioDiagnostic(
    val captureAvailable: Boolean,
    val playbackAvailable: Boolean,
    val selectedInput: String,
    val selectedOutput: String,
    val sampleRate: Int,
    val channelCount: Int,
    val echoCancellationAvailable: Boolean,
    val noiseSuppressionAvailable: Boolean,
    val audioErrors: List<String> = emptyList()
)
