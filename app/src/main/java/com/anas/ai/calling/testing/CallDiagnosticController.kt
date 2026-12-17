package com.anas.ai.calling.testing

import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.CallingStatusLabel
import com.anas.ai.core.RootStatus
import com.anas.ai.root.RootCapabilityChecker

data class CallingAgentHealthSnapshot(
    val overallLabel: CallingStatusLabel,
    val permissionAudit: PermissionAuditResult,
    val detectionLabel: CallingStatusLabel,
    val audioInputLabel: CallingStatusLabel,
    val audioOutputLabel: CallingStatusLabel,
    val fullDuplexLabel: CallingStatusLabel,
    val echoCancellationStatus: String,
    val rootStatus: RootStatus,
    val geminiStatus: String
)

class CallDiagnosticController(
    private val config: CallingConfiguration,
    private val permissionTest: CallPermissionTest,
    private val detectionTest: CallDetectionTest,
    private val rootChecker: RootCapabilityChecker
) {
    fun snapshot(geminiStatus: String): CallingAgentHealthSnapshot {
        val perms = permissionTest.audit()
        val det = detectionTest.verify()

        val detLabel = if (det.accessibilityConnected || det.notificationListenerConnected) {
            CallingStatusLabel.DETECTION_AVAILABLE
        } else {
            CallingStatusLabel.PERMISSION_REQUIRED
        }

        val inLabel = when {
            !perms.recordAudioGranted -> CallingStatusLabel.PERMISSION_REQUIRED
            config.audioInputTestPassed -> CallingStatusLabel.AUDIO_INPUT_WORKING
            else -> CallingStatusLabel.AUDIO_TEST_REQUIRED
        }

        val outLabel = if (config.audioOutputTestPassed) {
            CallingStatusLabel.AUDIO_OUTPUT_WORKING
        } else {
            CallingStatusLabel.AUDIO_TEST_REQUIRED
        }

        val duplexLabel = if (config.fullDuplexTestPassed && config.audioInputTestPassed && config.audioOutputTestPassed) {
            CallingStatusLabel.FULL_DUPLEX_TEST_PASSED
        } else {
            CallingStatusLabel.AUDIO_TEST_REQUIRED
        }

        val overall = when {
            !perms.allCoreGranted -> CallingStatusLabel.PERMISSION_REQUIRED
            duplexLabel == CallingStatusLabel.FULL_DUPLEX_TEST_PASSED -> CallingStatusLabel.READY
            else -> CallingStatusLabel.AUDIO_TEST_REQUIRED
        }

        return CallingAgentHealthSnapshot(
            overallLabel = overall,
            permissionAudit = perms,
            detectionLabel = detLabel,
            audioInputLabel = inLabel,
            audioOutputLabel = outLabel,
            fullDuplexLabel = duplexLabel,
            echoCancellationStatus = config.lastEchoCancellationStatus,
            rootStatus = rootChecker.status,
            geminiStatus = geminiStatus
        )
    }
}
