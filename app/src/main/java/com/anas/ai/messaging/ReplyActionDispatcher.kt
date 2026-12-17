package com.anas.ai.messaging

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.anas.ai.automation.JarvisAccessibilityService
import java.util.concurrent.ConcurrentHashMap

object ReplyActionDispatcher {

    private const val TAG = "ReplyActionDispatcher"

    enum class SendStage {
        VALIDATION,
        DUPLICATE_CHECK,
        TARGET_CHECK,
        REMOTE_INPUT,
        ACCESSIBILITY_TYPE,
        ACCESSIBILITY_SEND,
        ROOT_FALLBACK,
        VERIFICATION,
        UNKNOWN
    }

    sealed interface DispatchResult {
        data class SuccessRemoteInput(val actionTitle: CharSequence? = null) : DispatchResult
        data class SuccessAccessibility(val evidence: String) : DispatchResult
        data class UncertainAccessibility(val reason: String) : DispatchResult
        data class SuccessRoot(val evidence: String) : DispatchResult
        data class UncertainRoot(val reason: String) : DispatchResult
        data class Failure(val reason: String, val stage: SendStage = SendStage.UNKNOWN, val error: Throwable? = null) : DispatchResult
    }

    // (targetPackage:conversationId:hash) -> timestamp
    private val recentDispatches = ConcurrentHashMap<String, Long>()

    suspend fun dispatchReply(
        context: Context,
        action: RemoteReplyAction?,
        replyText: String,
        fallbackToAccessibility: Boolean = false,
        fallbackToRoot: Boolean = true,
        targetPackage: String? = null,
        conversationId: String? = null,
        contentIntent: android.app.PendingIntent? = null,
        rootSender: RootWhatsAppSender? = null
    ): DispatchResult {
        if (replyText.isBlank()) {
            return DispatchResult.Failure("Reply text is blank", SendStage.VALIDATION)
        }

        // 1. Duplicate check (prevent duplicate dispatches within 15s)
        val dedupeKey = "${targetPackage.orEmpty()}:${conversationId.orEmpty()}:${replyText.hashCode()}"
        if (checkAndMarkDuplicate(dedupeKey)) {
            Log.w(TAG, "Duplicate reply dispatch blocked for key: $dedupeKey")
            return DispatchResult.Failure("Duplicate reply dispatch blocked (cooldown 15s)", SendStage.DUPLICATE_CHECK)
        }

        // 1st Priority: Notification RemoteInput (WhatsApp supported action)
        if (action != null) {
            val result = sendViaRemoteInput(context, action, replyText)
            if (result is DispatchResult.SuccessRemoteInput) {
                return result
            }
            Log.w(TAG, "RemoteInput failed: $result. Fallback to Accessibility.")
        }

        // 2nd Priority: Authorized Accessibility service
        var accessibilityFailedReason = "Accessibility service is disabled or not running"
        if (fallbackToAccessibility) {
            val a11y = JarvisAccessibilityService.instance
            if (a11y != null) {
                try {
                    contentIntent?.send()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to send contentIntent before Accessibility typing: ${e.message}")
                }

                try {
                    val outcome = a11y.typeAndSendMessage(
                        text = replyText,
                        targetPackage = targetPackage,
                        allowPassword = false
                    )
                    when (outcome.status) {
                        JarvisAccessibilityService.SendStatus.VERIFIED_SUCCESS -> {
                            Log.i(TAG, "Accessibility send verified: ${outcome.details}")
                            return DispatchResult.SuccessAccessibility(outcome.details)
                        }
                        JarvisAccessibilityService.SendStatus.ATTEMPTED_UNCERTAIN -> {
                            Log.w(TAG, "Accessibility send attempted uncertain: ${outcome.details}. Stopping without blind retry.")
                            return DispatchResult.UncertainAccessibility(outcome.details)
                        }
                        else -> {
                            accessibilityFailedReason = outcome.details
                            Log.w(TAG, "Accessibility send failed: ${outcome.details}. Proceeding to Root fallback.")
                        }
                    }
                } catch (e: Exception) {
                    accessibilityFailedReason = "Accessibility exception: ${e.message}"
                    Log.e(TAG, "Accessibility dispatch exception", e)
                }
            }
        }

        // 3rd Priority: Safe Root UI Automation
        if (fallbackToRoot && rootSender != null && !targetPackage.isNullOrBlank()) {
            Log.i(TAG, "Attempting Root UI fallback for package $targetPackage...")
            val rootRes = rootSender.sendReplyViaRoot(
                targetPackage = targetPackage,
                replyText = replyText,
                contentIntent = contentIntent
            )
            return when (rootRes) {
                is RootWhatsAppSender.RootSendResult.Success -> {
                    Log.i(TAG, "Root UI send succeeded: ${rootRes.details}")
                    DispatchResult.SuccessRoot(rootRes.details)
                }
                is RootWhatsAppSender.RootSendResult.Uncertain -> {
                    Log.w(TAG, "Root UI send uncertain: ${rootRes.reason}. Stopping without blind retry.")
                    DispatchResult.UncertainRoot(rootRes.reason)
                }
                is RootWhatsAppSender.RootSendResult.Failed -> {
                    Log.w(TAG, "Root UI send failed: ${rootRes.reason}")
                    DispatchResult.Failure(
                        "All methods failed. RemoteInput: unavailable/failed; Accessibility: $accessibilityFailedReason; Root: ${rootRes.reason}",
                        SendStage.ROOT_FALLBACK
                    )
                }
            }
        }

        return DispatchResult.Failure(
            "All dispatch methods failed or unavailable. RemoteInput: missing/failed; Accessibility: $accessibilityFailedReason; Root: ${if (!fallbackToRoot) "disabled" else "no sender configured"}",
            SendStage.VALIDATION
        )
    }

    fun sendViaRemoteInput(
        context: Context,
        action: RemoteReplyAction,
        replyText: String
    ): DispatchResult {
        return try {
            val intent = Intent()
            val bundle = Bundle()
            bundle.putCharSequence(action.resultKey, replyText)

            val remoteInputs = arrayOf(
                RemoteInput.Builder(action.resultKey)
                    .setLabel(action.actionTitle)
                    .build()
            )
            RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)

            action.actionIntent.send(context, 0, intent)
            Log.i(TAG, "RemoteInput reply dispatched successfully via pending intent")
            DispatchResult.SuccessRemoteInput(action.actionTitle)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send RemoteInput reply", e)
            DispatchResult.Failure("PendingIntent send failed: ${e.message}", SendStage.REMOTE_INPUT, e)
        }
    }

    private fun checkAndMarkDuplicate(key: String): Boolean {
        val now = System.currentTimeMillis()
        val last = recentDispatches[key]
        if (last != null && (now - last) < 15_000L) {
            return true
        }
        recentDispatches[key] = now
        cleanRecentDispatches(now)
        return false
    }

    private fun cleanRecentDispatches(now: Long) {
        if (recentDispatches.size > 100) {
            val it = recentDispatches.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (now - entry.value > 60_000L) {
                    it.remove()
                }
            }
        }
    }

    fun clearRecentDispatches() {
        recentDispatches.clear()
    }
}
