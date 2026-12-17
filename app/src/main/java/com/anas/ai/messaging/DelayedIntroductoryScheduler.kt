package com.anas.ai.messaging

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class DelayedIntroductoryScheduler(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: AutomationPreferencesProvider,
    private val ruleEngine: AutoReplyRuleEngine,
    private val logger: AutomationEventLogger,
    private val generateReply: (suspend (message: DetectedMessage) -> String?)? = null,
    private val onSendReply: suspend (message: DetectedMessage, text: String) -> Boolean
) {

    companion object {
        private const val TAG = "DelayedIntroScheduler"
    }

    private data class PendingIntro(
        val job: Job,
        val message: DetectedMessage,
        val scheduledTime: Long
    )

    // (packageName:conversationId) -> PendingIntro
    private val pendingTasks = ConcurrentHashMap<String, PendingIntro>()

    fun scheduleOrResetIntro(message: DetectedMessage) {
        val convKey = "${message.packageName}:${message.conversationId}"

        // Check if there is already a pending reply for this conversation
        val existing = pendingTasks.remove(convKey)
        if (existing != null) {
            existing.job.cancel()
            Log.i(TAG, "Resetting pending intro timer for conversation $convKey due to newer message")
        }

        val delaySeconds = prefs.delayedIntroSeconds.coerceAtLeast(5)
        logger.log(
            packageName = message.packageName,
            sender = message.sender,
            summary = "Introductory auto-reply scheduled (${delaySeconds}s delay)",
            status = EventStatus.AUTO_REPLY_SCHEDULED,
            details = "Conversation: ${message.conversationId}. Timer will reset on new incoming messages or cancel on manual reply."
        )

        val job = scope.launch {
            try {
                delay(delaySeconds * 1000L)

                // Re-verify rules right before sending
                val eval = ruleEngine.evaluate(message, isIntroductory = true)
                if (eval is AutoReplyRuleEngine.EvaluationResult.Skipped) {
                    logger.log(
                        packageName = message.packageName,
                        sender = message.sender,
                        summary = "Delayed intro reply cancelled",
                        status = eval.status,
                        details = eval.reason
                    )
                    pendingTasks.remove(convKey)
                    return@launch
                }

                val replyText = if (generateReply != null) {
                    generateReply.invoke(message)
                } else {
                    prefs.introductoryMessage.trim().takeIf { it.isNotEmpty() }
                }

                if (replyText.isNullOrBlank()) {
                    logger.log(
                        packageName = message.packageName,
                        sender = message.sender,
                        summary = "Auto-reply skipped: insufficient context and no default reply configured",
                        status = EventStatus.SKIPPED_NO_CONTENT,
                        details = "Context is insufficient and default introductory message is blank."
                    )
                    pendingTasks.remove(convKey)
                    return@launch
                }

                val sent = onSendReply(message, replyText)
                if (sent) {
                    ruleEngine.recordReplySent(message.packageName, message.conversationId, isIntroductory = true)
                    logger.log(
                        packageName = message.packageName,
                        sender = message.sender,
                        summary = "Delayed intro auto-reply sent successfully",
                        status = EventStatus.AUTO_REPLY_SENT,
                        details = "Introductory message sent after ${delaySeconds}s delay"
                    )
                } else {
                    logger.log(
                        packageName = message.packageName,
                        sender = message.sender,
                        summary = "Failed to dispatch intro reply",
                        status = EventStatus.ERROR,
                        details = "Could not send reply through any configured delivery method"
                    )
                }
            } catch (e: Exception) {
                Log.d(TAG, "Scheduled job cancelled or interrupted: ${e.message}")
            } finally {
                pendingTasks.remove(convKey)
            }
        }

        pendingTasks[convKey] = PendingIntro(
            job = job,
            message = message,
            scheduledTime = System.currentTimeMillis()
        )
    }

    /**
     * Cancel pending auto-reply when user replies manually.
     */
    fun cancelIfPending(packageName: String, conversationId: String): Boolean {
        val convKey = "$packageName:$conversationId"
        val pending = pendingTasks.remove(convKey) ?: return false
        pending.job.cancel()
        logger.log(
            packageName = packageName,
            sender = pending.message.sender,
            summary = "Auto-reply cancelled due to manual reply by owner",
            status = EventStatus.CANCELLED_BY_USER_REPLY,
            details = "Manual outgoing interaction detected for conversation: $conversationId"
        )
        Log.i(TAG, "Cancelled pending intro for $convKey because owner manually replied")
        return true
    }

    fun hasPending(packageName: String, conversationId: String): Boolean {
        return pendingTasks.containsKey("$packageName:$conversationId")
    }

    fun clearAll() {
        pendingTasks.values.forEach { it.job.cancel() }
        pendingTasks.clear()
    }
}
