package com.anas.ai.messaging

import android.content.Context
import com.anas.ai.messaging.agent.MessageReconciliationEngine
import com.anas.ai.messaging.agent.WhatsAppAutomationController
import com.anas.ai.messaging.agent.WhatsAppChatUiObserver
import kotlinx.coroutines.CoroutineScope

/**
 * WhatsApp ধারাবাহিক মাল্টি-টার্ন কথোপকথন ম্যানেজার (Continuous Conversation Manager).
 * এটি WhatsAppAutomationController-এর মাধ্যমে মাল্টি-লেয়ার (Notification, Accessibility, Root) সমন্বয় পরিচালনা করে।
 */
class WhatsAppConversationManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val aiGenerator: AIReplyGenerator,
    private val rootSender: RootWhatsAppSender,
    private val prefs: AutomationPreferencesProvider,
    private val logger: AutomationEventLogger,
    var onStatusCallback: ((taskId: String, statusText: String) -> Unit)? = null
) {

    val controller: WhatsAppAutomationController = WhatsAppAutomationController(
        context = context,
        scope = scope,
        aiGenerator = aiGenerator,
        rootSender = rootSender,
        prefs = prefs,
        logger = logger,
        onStatusCallback = { taskId, msg -> onStatusCallback?.invoke(taskId, msg) }
    )

    val reconciliationEngine: MessageReconciliationEngine get() = controller.reconciliationEngine
    val chatObserver: WhatsAppChatUiObserver? get() = controller.chatObserver

    fun stopWatchdog() {
        controller.stopWatchdog()
    }

    fun destroy() {
        controller.destroy()
    }

    internal fun checkTasksTimeout() {
        controller.checkTasksTimeout()
    }

    fun notifyProgress(task: WhatsAppConversationTask, message: String) {
        controller.notifyProgress(task, message)
    }

    suspend fun startConversation(
        contact: String,
        initialMessage: String,
        maxTurns: Int = WhatsAppAutomationController.DEFAULT_MAX_TURNS,
        timeoutMinutes: Int = WhatsAppAutomationController.DEFAULT_TIMEOUT_MINUTES
    ): WhatsAppConversationTask {
        return controller.startConversation(contact, initialMessage, maxTurns, timeoutMinutes)
    }

    suspend fun handleIncomingNotification(message: DetectedMessage): Boolean {
        return controller.handleIncomingNotification(message)
    }

    fun stopConversation(target: String? = null, reason: String = "User requested stop"): Boolean {
        return controller.stopConversation(target, reason)
    }

    fun getActiveTasks(): List<WhatsAppConversationTask> {
        return controller.getActiveTasks()
    }

    fun getTask(taskId: String): WhatsAppConversationTask? {
        return controller.getTask(taskId)
    }
}
