package com.anas.ai.messaging

import android.app.Application
import android.service.notification.StatusBarNotification
import android.util.Log
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.email.EmailAutomationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class MessagingAutomationManager(
    val app: Application,
    val http: OkHttpClient,
    val store: SecureKeyStore
) {

    companion object {
        private const val TAG = "MessagingAutomation"
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefs = AutomationPreferencesRepository(app)
    val logger = AutomationEventLogger()
    val ruleEngine = AutoReplyRuleEngine(prefs)
    val aiGenerator = AIReplyGenerator(http, store) {
        com.anas.ai.core.GlobalUserMemory.readUserNameSafely(app)
    }
    val emailManager = EmailAutomationManager(app, http, store, logger)
    val rootSender = RootWhatsAppSender(context = app, store = store)

    val conversationManager = WhatsAppConversationManager(
        context = app,
        scope = scope,
        aiGenerator = aiGenerator,
        rootSender = rootSender,
        prefs = prefs,
        logger = logger,
        onStatusCallback = { _, statusText ->
            try {
                (app as? com.anas.ai.AnasApp)?.engine?.repo?.addSystem(statusText)
            } catch (_: Throwable) {}
        }
    )

    val delayedScheduler = DelayedIntroductoryScheduler(
        context = app,
        scope = scope,
        prefs = prefs,
        ruleEngine = ruleEngine,
        logger = logger,
        generateReply = { message ->
            aiGenerator.generateContextualReply(
                sender = message.sender,
                conversationId = message.conversationId,
                messageText = message.messageText,
                history = message.history,
                defaultReply = prefs.introductoryMessage
            )
        },
        onSendReply = { message, replyText ->
            val result = ReplyActionDispatcher.dispatchReply(
                context = app,
                action = message.replyAction,
                replyText = replyText,
                fallbackToAccessibility = prefs.a11yFallbackEnabled,
                fallbackToRoot = prefs.rootFallbackEnabled,
                targetPackage = message.packageName,
                conversationId = message.conversationId,
                contentIntent = message.contentIntent,
                rootSender = rootSender
            )
            result is ReplyActionDispatcher.DispatchResult.SuccessRemoteInput ||
                result is ReplyActionDispatcher.DispatchResult.SuccessAccessibility ||
                result is ReplyActionDispatcher.DispatchResult.SuccessRoot
        }
    )

    fun onNotificationPosted(sbn: StatusBarNotification) {
        val parsed = NotificationMessageParser.parse(sbn) ?: return

        // If from Gmail, delegate to EmailAutomationManager
        if (parsed.packageName == "com.google.android.gm") {
            if (prefs.isAutomationEnabled && prefs.gmailEnabled) {
                emailManager.triageFromNotification(
                    sender = parsed.sender,
                    subject = parsed.conversationId,
                    snippet = parsed.messageText
                )
            }
            return
        }

        // WhatsApp Continuous Conversation Agent priority
        if (parsed.packageName == "com.whatsapp" || parsed.packageName == "com.whatsapp.w4b") {
            scope.launch {
                val handled = conversationManager.handleIncomingNotification(parsed)
                if (handled) {
                    delayedScheduler.cancelIfPending(parsed.packageName, parsed.conversationId)
                }
            }
        }

        // If message is outgoing (e.g. user manually replied in WhatsApp/Messenger)
        if (parsed.isOutgoing) {
            delayedScheduler.cancelIfPending(parsed.packageName, parsed.conversationId)
            return
        }

        // Evaluate rules
        val eval = ruleEngine.evaluate(parsed, isIntroductory = (prefs.automationMode == AutomationMode.AUTO_REPLY))
        if (eval is AutoReplyRuleEngine.EvaluationResult.Skipped) {
            logger.log(
                packageName = parsed.packageName,
                sender = parsed.sender,
                summary = "Notification ignored: ${eval.reason}",
                status = eval.status,
                details = parsed.messageText
            )
            return
        }

        logger.log(
            packageName = parsed.packageName,
            sender = parsed.sender,
            summary = "New message detected from ${parsed.sender}",
            status = EventStatus.DETECTED,
            details = parsed.messageText
        )

        when (prefs.automationMode) {
            AutomationMode.SUGGESTION_ONLY -> {
                // Generate suggestion using AI
                if (prefs.aiReplySuggestionsEnabled) {
                    scope.launch {
                        val suggestion = aiGenerator.generateSuggestion(parsed.sender, parsed.messageText)
                        logger.log(
                            packageName = parsed.packageName,
                            sender = parsed.sender,
                            summary = "AI reply suggestion generated",
                            status = EventStatus.SUGGESTION_GENERATED,
                            details = suggestion
                        )
                    }
                }
            }

            AutomationMode.AUTO_REPLY -> {
                if (prefs.delayedIntroEnabled) {
                    // Schedule 3-minute delayed introductory reply
                    delayedScheduler.scheduleOrResetIntro(parsed)
                }
            }
        }
    }

    fun onNotificationRemoved(sbn: StatusBarNotification) {
        // Can be used for cleanup if necessary
    }

    /**
     * Notify that user manually replied via Accessibility or typing.
     */
    fun onUserManualReplyDetected(packageName: String, conversationId: String) {
        delayedScheduler.cancelIfPending(packageName, conversationId)
    }
}
