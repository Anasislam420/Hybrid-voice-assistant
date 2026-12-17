package com.anas.ai.calling.safety

import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.ContactPermissionState

/**
 * Central safety guard ensuring no unauthorized contact or non-consensual AI speech occurs.
 */
class CallSafetyManager(
    private val config: CallingConfiguration,
    val privacyController: CallPrivacyController = CallPrivacyController(config),
    val consentMonitor: ConsentMonitor = ConsentMonitor()
) {
    fun canActivateAudioEngine(
        permissionState: ContactPermissionState,
        userManuallyStoppedSession: Boolean
    ): Boolean {
        if (!config.masterEnabled) return false
        if (userManuallyStoppedSession) return false
        return permissionState == ContactPermissionState.APPROVED ||
            permissionState == ContactPermissionState.TEMPORARY_APPROVED
    }

    fun resetSession() {
        consentMonitor.reset()
    }
}
