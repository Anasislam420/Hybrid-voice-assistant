package com.anas.ai.calling.permission

import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.core.SupportedCallingApp

/**
 * Enforces contact authorization rules:
 * - Unreliable contact identity -> always treated as UNKNOWN
 * - UNKNOWN -> requires explicit owner approval
 * - APPROVED -> allowed automatically
 * - BLOCKED -> never activated
 * - TEMPORARY_APPROVED -> allowed for current session only
 */
class ContactPermissionManager(
    private val store: CallingConsentStore
) {
    fun evaluatePermission(
        contactKey: String?,
        isContactReliable: Boolean
    ): ContactPermissionState {
        if (!isContactReliable || contactKey.isNullOrBlank()) {
            return ContactPermissionState.UNKNOWN
        }
        return store.getRecord(contactKey)?.state ?: ContactPermissionState.UNKNOWN
    }

    fun approvePermanently(
        contactKey: String,
        displayName: String,
        app: SupportedCallingApp
    ) {
        store.putRecord(
            ContactPermissionRecord(
                contactKey = contactKey,
                displayName = displayName,
                app = app,
                state = ContactPermissionState.APPROVED,
                approvalType = "PERMANENT",
                lastInteractionMs = System.currentTimeMillis()
            )
        )
    }

    fun approveForCurrentCall(
        contactKey: String,
        displayName: String,
        app: SupportedCallingApp
    ) {
        store.putRecord(
            ContactPermissionRecord(
                contactKey = contactKey,
                displayName = displayName,
                app = app,
                state = ContactPermissionState.TEMPORARY_APPROVED,
                approvalType = "THIS_CALL_ONLY",
                lastInteractionMs = System.currentTimeMillis()
            )
        )
    }

    fun blockContact(
        contactKey: String,
        displayName: String,
        app: SupportedCallingApp
    ) {
        store.putRecord(
            ContactPermissionRecord(
                contactKey = contactKey,
                displayName = displayName,
                app = app,
                state = ContactPermissionState.BLOCKED,
                approvalType = "BLOCKED",
                lastInteractionMs = System.currentTimeMillis()
            )
        )
    }

    fun revokeApproval(contactKey: String) {
        store.removeRecord(contactKey)
    }

    fun onCallSessionEnded() {
        store.clearTemporaryApprovals()
    }

    fun listAllContacts(): List<ContactPermissionRecord> = store.getAllRecords()
}
