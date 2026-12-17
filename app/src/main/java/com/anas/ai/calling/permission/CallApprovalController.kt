package com.anas.ai.calling.permission

import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.core.SupportedCallingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingApprovalRequest(
    val sessionId: String,
    val app: SupportedCallingApp,
    val contactKey: String,
    val displayName: String,
    val isContactReliable: Boolean,
    val requestedAtMs: Long = System.currentTimeMillis()
)

enum class ApprovalDecision {
    APPROVE_PERMANENTLY,
    APPROVE_THIS_CALL_ONLY,
    BLOCK,
    DENY_ONCE
}

/**
 * Coordinates owner permission prompts for UNKNOWN contacts without bypassing
 * Android background activity restrictions.
 */
class CallApprovalController(
    private val permissionManager: ContactPermissionManager
) {
    private val _pendingRequest = MutableStateFlow<PendingApprovalRequest?>(null)
    val pendingRequest: StateFlow<PendingApprovalRequest?> = _pendingRequest.asStateFlow()

    fun requestOwnerApproval(
        sessionId: String,
        app: SupportedCallingApp,
        contactKey: String?,
        displayName: String?,
        isContactReliable: Boolean
    ): PendingApprovalRequest {
        val safeKey = if (isContactReliable && !contactKey.isNullOrBlank()) {
            contactKey
        } else {
            "unknown:${app.id}:$sessionId"
        }
        val safeName = if (isContactReliable && !displayName.isNullOrBlank()) {
            displayName
        } else {
            "Unknown Caller (${app.displayName})"
        }
        val req = PendingApprovalRequest(
            sessionId = sessionId,
            app = app,
            contactKey = safeKey,
            displayName = safeName,
            isContactReliable = isContactReliable
        )
        _pendingRequest.value = req
        return req
    }

    fun submitDecision(decision: ApprovalDecision): ContactPermissionState {
        val req = _pendingRequest.value ?: return ContactPermissionState.UNKNOWN
        _pendingRequest.value = null

        return when (decision) {
            ApprovalDecision.APPROVE_PERMANENTLY -> {
                if (req.isContactReliable) {
                    permissionManager.approvePermanently(req.contactKey, req.displayName, req.app)
                    ContactPermissionState.APPROVED
                } else {
                    // Never permanently approve an unreliably identified contact!
                    permissionManager.approveForCurrentCall(req.contactKey, req.displayName, req.app)
                    ContactPermissionState.TEMPORARY_APPROVED
                }
            }
            ApprovalDecision.APPROVE_THIS_CALL_ONLY -> {
                permissionManager.approveForCurrentCall(req.contactKey, req.displayName, req.app)
                ContactPermissionState.TEMPORARY_APPROVED
            }
            ApprovalDecision.BLOCK -> {
                if (req.isContactReliable) {
                    permissionManager.blockContact(req.contactKey, req.displayName, req.app)
                }
                ContactPermissionState.BLOCKED
            }
            ApprovalDecision.DENY_ONCE -> ContactPermissionState.UNKNOWN
        }
    }

    fun clearPending() {
        _pendingRequest.value = null
    }
}
