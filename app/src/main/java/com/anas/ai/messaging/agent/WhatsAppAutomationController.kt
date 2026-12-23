package com.anas.ai.messaging.agent

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.anas.ai.automation.JarvisAccessibilityService
import com.anas.ai.messaging.AIReplyGenerator
import com.anas.ai.messaging.AutomationEventLogger
import com.anas.ai.messaging.AutomationPreferencesProvider
import com.anas.ai.messaging.ChatMessageItem
import com.anas.ai.messaging.ConversationTaskState
import com.anas.ai.messaging.DetectedMessage
import com.anas.ai.messaging.EventStatus
import com.anas.ai.messaging.NotificationMessageParser
import com.anas.ai.messaging.RemoteReplyAction
import com.anas.ai.messaging.ReplyActionDispatcher
import com.anas.ai.messaging.RootWhatsAppSender
import com.anas.ai.messaging.WhatsAppConversationTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * WhatsApp ধারাবাহিক মাল্টি-টার্ন অটোমেশন কন্ট্রোলার (WhatsApp Automation Controller).
 * 
 * এটি Layer 1 (Notification), Layer 2 (Accessibility Observer) এবং Layer 3 (Root-Assisted Evaluator)-কে
 * সমন্বয় করে অবিচ্ছিন্ন কথোপকথন লুপ নিশ্চিত করে।
 */
class WhatsAppAutomationController(
    val context: Context,
    val scope: CoroutineScope,
    val aiGenerator: AIReplyGenerator,
    val reconciliationEngine: MessageReconciliationEngine = MessageReconciliationEngine(),
    val rootSender: RootWhatsAppSender? = null,
    val rootEvaluator: RootDiagnosticEvaluator? = null,
    val prefs: AutomationPreferencesProvider,
    val logger: AutomationEventLogger,
    var onStatusCallback: ((taskId: String, statusText: String) -> Unit)? = null,
    chatObserverProvider: (() -> WhatsAppChatUiObserver?)? = null
) {

    companion object {
        private const val TAG = "WhatsAppAutoController"
        const val DEFAULT_MAX_TURNS = 5
        const val DEFAULT_TIMEOUT_MINUTES = 10
        private const val NATURAL_REPLY_DELAY_MS = 600L
    }

    data class Session(
        val task: WhatsAppConversationTask,
        val stateMachine: ConversationStateMachine,
        var currentJob: Job? = null
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private val controllerMutex = Mutex()
    private var watchdogJob: Job? = null

    // Accessibility Observer
    var chatObserver: WhatsAppChatUiObserver? = null

    init {
        // Observer সেটআপ
        chatObserver = chatObserverProvider?.invoke() ?: run {
            WhatsAppChatUiObserver(
                scope = scope,
                reconciliationEngine = reconciliationEngine,
                isFeatureEnabled = { prefs.a11yFallbackEnabled },
                getRootNode = { JarvisAccessibilityService.instance?.rootInActiveWindow }
            )
        }

        // Accessibility সার্ভিসে অবজারভার কানেক্ট করা
        JarvisAccessibilityService.instance?.chatObserver = chatObserver

        // Layer 2 (Accessibility) থেকে প্রাপ্ত মেসেজের জন্য হ্যান্ডলার
        reconciliationEngine.onMessageConfirmed = { event, metrics ->
            if (event.source != DetectionSource.NOTIFICATION) {
                scope.launch {
                    val session = findActiveSession(event.sender, event.chatId)
                    if (session != null) {
                        processConfirmedMessage(
                            session = session,
                            event = event,
                            metrics = metrics,
                            replyAction = null,
                            contentIntent = null
                        )
                    }
                }
            }
        }

        startWatchdog()
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(4000)
                checkTasksTimeout()
            }
        }
    }

    fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    fun destroy() {
        stopWatchdog()
        chatObserver?.stopObserving()
        sessions.values.forEach { session ->
            session.currentJob?.cancel()
            session.stateMachine.triggerStop("Controller destroyed")
        }
        sessions.clear()
    }

    fun notifyProgress(task: WhatsAppConversationTask, message: String) {
        if (task.lastStatusMessage == message) return
        task.lastStatusMessage = message
        Log.i(TAG, "[Task ${task.taskId}] Progress: $message")
        onStatusCallback?.invoke(task.taskId, message)
    }

    /**
     * নতুন ধারাবাহিক কথোপকথন শুরু করে।
     */
    suspend fun startConversation(
        contact: String,
        initialMessage: String,
        maxTurns: Int = DEFAULT_MAX_TURNS,
        timeoutMinutes: Int = DEFAULT_TIMEOUT_MINUTES
    ): WhatsAppConversationTask = controllerMutex.withLock {
        val cleanContact = contact.trim()
        val cleanInitialMsg = initialMessage.trim()

        // পূর্বে চলমান থাকলে একই কন্টাক্টের টাস্ক বন্ধ করা
        stopConversationForContact(cleanContact, "New conversation task started")

        val taskId = "conv_${System.currentTimeMillis()}_${sessions.size + 1}"
        val boundedTurns = maxTurns.coerceIn(1, 20)
        val stateMachine = ConversationStateMachine(
            taskId = taskId,
            contact = cleanContact,
            maxTurns = boundedTurns
        )

        val task = WhatsAppConversationTask(
            taskId = taskId,
            contact = cleanContact,
            initialMessage = cleanInitialMsg,
            maxTurns = boundedTurns,
            timeoutMs = (timeoutMinutes.coerceIn(1, 60) * 60 * 1000L),
            state = ConversationTaskState.CREATED,
            lastActivityTimestamp = System.currentTimeMillis()
        )

        stateMachine.addListener { _, newState, reason ->
            task.state = newState.toTaskState()
            if (reason != null && (newState == ConversationState.STOPPED || newState == ConversationState.ERROR)) {
                task.stopReason = reason
            }
        }

        val session = Session(task = task, stateMachine = stateMachine)
        sessions[taskId] = session

        // রিকনসিলিয়েশন ইঞ্জিনে অনুমোদিত চ্যাট রেজিস্টার
        reconciliationEngine.registerActiveTaskChat(cleanContact, cleanContact)

        // অ্যাক্সেসিবিলিটি অবজারভার সক্রিয় করা
        chatObserver?.let { obs ->
            JarvisAccessibilityService.instance?.chatObserver = obs
            obs.startObserving(taskId, cleanContact, stateProvider = { stateMachine.currentState })
        }

        logger.log(
            packageName = "com.whatsapp",
            sender = cleanContact,
            summary = "Continuous conversation task created: $taskId",
            status = EventStatus.DETECTED
        )

        // প্রথম মেসেজ পাঠানো শুরু
        session.currentJob = scope.launch {
            executeInitialTurn(session)
        }

        task
    }

    private suspend fun executeInitialTurn(session: Session) {
        val task = session.task
        val sm = session.stateMachine
        val owner = ownerName()

        sm.transitionTo(ConversationState.OPENING_CHAT, "Opening WhatsApp")
        notifyProgress(task, "$owner, তোমার নির্দেশ পেয়েছি। এখন WhatsApp খুলছি।")

        // ধাপ ১: WhatsApp ওপেন করা
        openWhatsAppChat(task.contact)
        delay(600)

        notifyProgress(task, "$owner, WhatsApp খুলেছি। এখন নির্দিষ্ট ব্যক্তির চ্যাট খুঁজছি।")
        delay(800)

        // ধাপ ২: সঠিক চ্যাটে মেসেজ পাঠানো
        sm.transitionTo(ConversationState.SENDING_MESSAGE, "Typing initial message")
        notifyProgress(task, "$owner, সঠিক চ্যাটটি পেয়েছি। এখন প্রথম মেসেজটি টাইপ করছি।")

        val sendResult = ReplyActionDispatcher.dispatchReply(
            context = context,
            action = null,
            replyText = task.initialMessage,
            fallbackToAccessibility = true,
            fallbackToRoot = prefs.rootFallbackEnabled,
            targetPackage = "com.whatsapp",
            conversationId = task.contact,
            contentIntent = null,
            rootSender = rootSender
        )

        sm.transitionTo(ConversationState.VERIFYING_SEND, "Verifying initial send")

        val isSuccess = sendResult is ReplyActionDispatcher.DispatchResult.SuccessRemoteInput ||
            sendResult is ReplyActionDispatcher.DispatchResult.SuccessAccessibility ||
            sendResult is ReplyActionDispatcher.DispatchResult.SuccessRoot

        if (isSuccess) {
            // নিজের পাঠানো মেসেজ আউটগোয়িং রেজিস্ট্রিতে যুক্ত করা
            reconciliationEngine.registerSentReply(task.contact, task.initialMessage, senderName = owner)

            sm.recordTurnCompletedAndProgress()
            task.turnsCompleted = sm.turnsCompleted
            task.lastActivityTimestamp = System.currentTimeMillis()
            task.history.add(
                ChatMessageItem(
                    sender = owner,
                    text = task.initialMessage,
                    isSelf = true,
                    timestamp = System.currentTimeMillis()
                )
            )

            notifyProgress(task, "$owner, মেসেজটি পাঠানো হয়েছে। এখন উত্তরের জন্য অপেক্ষা করছি।")

            logger.log(
                packageName = "com.whatsapp",
                sender = task.contact,
                summary = "Initial message sent successfully for task ${task.taskId}",
                status = EventStatus.AUTO_REPLY_SENT
            )
        } else {
            sm.transitionTo(ConversationState.ERROR, "Failed to send initial message: $sendResult")
            notifyProgress(task, "$owner, মেসেজ পাঠাতে ব্যর্থ হয়েছে।")

            logger.log(
                packageName = "com.whatsapp",
                sender = task.contact,
                summary = "Failed to send initial message for task ${task.taskId}: $sendResult",
                status = EventStatus.ERROR
            )
        }
    }

    /**
     * Layer 1: ইনকামিং নোটিফিকেশন থেকে বার্তা প্রসেস করা।
     */
    suspend fun handleIncomingNotification(message: DetectedMessage): Boolean {
        if (message.packageName !in NotificationMessageParser.TARGET_PACKAGES) return false
        if (message.packageName != "com.whatsapp" && message.packageName != "com.whatsapp.w4b") return false

        val session = findActiveSession(message.sender, message.conversationId) ?: return false
        val task = session.task
        val sm = session.stateMachine

        // বাহ্যিক টেস্ট বা কোড থেকে স্টেট জোরপূর্বক সেট হয়ে থাকলে সিঙ্ক করা
        if (task.turnsCompleted > sm.turnsCompleted) {
            while (sm.turnsCompleted < task.turnsCompleted && !sm.isTerminal()) {
                sm.recordTurnCompletedAndProgress()
            }
        }
        if (task.state == ConversationTaskState.WAITING_FOR_REPLY && sm.currentState != ConversationState.MONITORING && !sm.isTerminal()) {
            sm.transitionTo(ConversationState.MONITORING, "Sync state from task")
        }

        // ইউজার নিজে উত্তর দিলে (Outgoing)
        val owner = ownerName()
        if (message.isOutgoing) {
            task.lastActivityTimestamp = System.currentTimeMillis()
            reconciliationEngine.registerSentReply(task.contact, message.messageText, senderName = owner)
            task.history.add(
                ChatMessageItem(
                    sender = owner,
                    text = message.messageText,
                    isSelf = true,
                    timestamp = message.timestamp
                )
            )
            return true
        }

        // মেসেজ টেক্সট খালি ফিল্টার
        if (message.messageText.isBlank()) {
            notifyProgress(task, "$owner, নতুন মেসেজের লেখা অস্পষ্ট বা খালি; অপেক্ষা করছি।")
            return true
        }

        // টার্ন লিমিট শেষ কিনা যাচাই
        if (task.turnsCompleted >= task.maxTurns || sm.turnsCompleted >= task.maxTurns) {
            sm.transitionTo(ConversationState.COMPLETED, "Max turns reached")
            task.state = ConversationTaskState.COMPLETED
            notifyProgress(task, "$owner, কথোপকথন শেষ হয়েছে।")
            chatObserver?.stopObserving(task.taskId)
            return true
        }

        // রিকনসিলিয়েশন ইঞ্জিনে নোটিফিকেশন ইভেন্ট জমা
        val normEvent = NormalizedMessageEvent(
            source = DetectionSource.NOTIFICATION,
            timestamp = message.timestamp,
            chatId = message.conversationId.ifBlank { message.sender },
            sender = message.sender,
            text = message.messageText,
            direction = MessageDirection.INCOMING,
            confidence = 1.0f,
            anchor = "${message.sender}:${message.timestamp}"
        )

        val reconResult = reconciliationEngine.submitNotificationEvent(normEvent)
        return when (reconResult) {
            is MessageReconciliationEngine.ReconciliationResult.NewMessageConfirmed -> {
                processConfirmedMessage(
                    session = session,
                    event = reconResult.event,
                    metrics = reconResult.metrics,
                    replyAction = message.replyAction,
                    contentIntent = message.contentIntent
                )
                true
            }
            is MessageReconciliationEngine.ReconciliationResult.Ignored -> {
                // ডুপ্লিকেট বা পূর্বে হ্যান্ডল হওয়া মেসেজ
                true
            }
            is MessageReconciliationEngine.ReconciliationResult.RejectedIdentity -> {
                Log.w(TAG, "Notification rejected by identity resolver: ${reconResult.reason}")
                false
            }
        }
    }

    /**
     * সমন্বিত ও নিশ্চিত হওয়া নতুন মেসেজের জন্য স্বয়ংক্রিয় এআই রেসপন্স তৈরি ও প্রেরণ।
     */
    internal suspend fun processConfirmedMessage(
        session: Session,
        event: NormalizedMessageEvent,
        metrics: TimingMetrics,
        replyAction: RemoteReplyAction? = null,
        contentIntent: PendingIntent? = null
    ) = controllerMutex.withLock {
        val task = session.task
        val sm = session.stateMachine

        // কেবলমাত্র MONITORING দশায় থাকলেই নতুন উত্তর গ্রহণ করা হবে
        if (sm.currentState != ConversationState.MONITORING) {
            Log.d(TAG, "Ignoring incoming message because state is ${sm.currentState} (Task ${task.taskId})")
            return@withLock
        }

        task.lastActivityTimestamp = System.currentTimeMillis()
        task.conversationId = event.chatId

        // টার্ন লিমিট শেষ কিনা যাচাই
        val owner = ownerName()
        if (sm.turnsCompleted >= task.maxTurns) {
            sm.transitionTo(ConversationState.COMPLETED, "Max turns reached")
            task.state = ConversationTaskState.COMPLETED
            notifyProgress(task, "$owner, কথোপকথন শেষ হয়েছে।")
            chatObserver?.stopObserving(task.taskId)
            return@withLock
        }

        // প্রাকৃতিক বিরতি (Natural pacing)
        delay(NATURAL_REPLY_DELAY_MS)

        // ধাপ ৩: উত্তর বোঝা ও এআই জবাব তৈরি
        sm.transitionTo(ConversationState.PROCESSING_REPLY, "Processing AI contextual reply")
        notifyProgress(task, "$owner, নতুন উত্তর এসেছে। এখন কথোপকথনের প্রসঙ্গ বুঝে জবাব তৈরি করছি।")

        // হিস্ট্রি পার-চ্যাট কনটেক্সট স্টোর থেকে নেওয়া
        val historyContext = reconciliationEngine.contextStore.getHistory(task.contact).map {
            ChatMessageItem(
                sender = it.sender,
                text = it.text,
                isSelf = it.isSelf,
                timestamp = it.timestamp
            )
        }

        // টাস্ক হিস্ট্রিতে ইনকামিং মেসেজ যোগ করা
        if (task.history.none { it.text == event.text && !it.isSelf }) {
            task.history.add(
                ChatMessageItem(
                    sender = event.sender,
                    text = event.text,
                    isSelf = false,
                    timestamp = event.timestamp
                )
            )
        }

        metrics.aiStartTimestamp = System.currentTimeMillis()
        val replyText = aiGenerator.generateContextualReply(
            sender = event.sender,
            conversationId = event.chatId,
            messageText = event.text,
            history = historyContext.ifEmpty { task.history },
            defaultReply = null
        )
        metrics.aiCompleteTimestamp = System.currentTimeMillis()

        // প্রসঙ্গ অপর্যাপ্ত বা সংবেদনশীল হলে নিরাপদ বিরতি
        if (replyText.isNullOrBlank() || replyText.contains("[INSUFFICIENT_CONTEXT]", ignoreCase = true)) {
            sm.pause("Insufficient context or sensitive query")
            notifyProgress(task, "$owner, নতুন বার্তার সঠিক প্রসঙ্গ পাওয়া যায়নি; টাস্কটি আপাতত বিরতিতে রয়েছে।")
            return@withLock
        }

        // নিরাপত্তা গার্ড: মেসেজ পাঠানোর ঠিক পূর্বে পরিচয় যাচাই
        val identityResult = reconciliationEngine.identityResolver.resolve(
            observedTitle = event.sender,
            targetContact = task.contact
        )
        if (!identityResult.isMatch) {
            sm.pause("Strict identity mismatch before dispatch: ${identityResult.reason}")
            notifyProgress(task, "$owner, চ্যাটের পরিচয় সন্দেহজনক হওয়ায় মেসেজ পাঠানো বন্ধ রাখা হয়েছে।")
            return@withLock
        }

        // ধাপ ৪: উত্তর পাঠানো
        sm.transitionTo(ConversationState.SENDING_RESPONSE, "Dispatching response")
        metrics.sendTimestamp = System.currentTimeMillis()

        // পাঠানো মেসেজ আউটগোয়িং রেজিস্ট্রিতে আগে থেকেই রেজিস্টার করা (Echo Loop প্রতিরোধ)
        reconciliationEngine.registerSentReply(task.contact, replyText, senderName = owner)

        val sendResult = ReplyActionDispatcher.dispatchReply(
            context = context,
            action = replyAction,
            replyText = replyText,
            fallbackToAccessibility = prefs.a11yFallbackEnabled,
            fallbackToRoot = prefs.rootFallbackEnabled,
            targetPackage = "com.whatsapp",
            conversationId = task.contact,
            contentIntent = contentIntent,
            rootSender = rootSender
        )

        sm.transitionTo(ConversationState.VERIFYING_RESPONSE, "Verifying response dispatch")
        metrics.verifiedTimestamp = System.currentTimeMillis()

        val isSent = sendResult is ReplyActionDispatcher.DispatchResult.SuccessRemoteInput ||
            sendResult is ReplyActionDispatcher.DispatchResult.SuccessAccessibility ||
            sendResult is ReplyActionDispatcher.DispatchResult.SuccessRoot

        if (isSent) {
            val nextState = sm.recordTurnCompletedAndProgress()
            task.turnsCompleted = sm.turnsCompleted
            task.lastActivityTimestamp = System.currentTimeMillis()
            task.history.add(
                ChatMessageItem(
                    sender = owner,
                    text = replyText,
                    isSelf = true,
                    timestamp = System.currentTimeMillis()
                )
            )

            if (nextState == ConversationState.COMPLETED) {
                notifyProgress(task, "$owner, কথোপকথন শেষ হয়েছে।")
                chatObserver?.stopObserving(task.taskId)
                reconciliationEngine.unregisterActiveTaskChat(task.contact)
            } else {
                notifyProgress(task, "$owner, উত্তরটি পাঠানো হয়েছে। এখন পরবর্তী মেসেজের জন্য অপেক্ষা করছি।")
            }

            logger.log(
                packageName = "com.whatsapp",
                sender = task.contact,
                summary = "AI auto-reply sent in task ${task.taskId} (Turn ${sm.turnsCompleted}/${task.maxTurns})",
                status = EventStatus.AUTO_REPLY_SENT
            )
        } else {
            notifyProgress(task, "$owner, উত্তর পাঠাতে সমস্যা হয়েছে; পুনরায় চেষ্টা করা হচ্ছে না।")
            sm.transitionTo(ConversationState.ERROR, "Failed to dispatch reply: $sendResult")
            logger.log(
                packageName = "com.whatsapp",
                sender = task.contact,
                summary = "Failed to dispatch reply in task ${task.taskId}: $sendResult",
                status = EventStatus.ERROR
            )
        }
    }

    private fun ownerName(): String =
        com.anas.ai.core.GlobalUserMemory.readUserNameSafely(context)

    /**
     * নিষ্ক্রিয়তা টাইমআউট যাচাই।
     */
    internal fun checkTasksTimeout() {
        val now = System.currentTimeMillis()
        val owner = ownerName()
        sessions.values.forEach { session ->
            val task = session.task
            val sm = session.stateMachine
            val isWaiting = sm.currentState == ConversationState.MONITORING || task.state == ConversationTaskState.WAITING_FOR_REPLY
            if (isWaiting && !sm.isTerminal()) {
                if (now - task.lastActivityTimestamp > task.timeoutMs) {
                    sm.triggerStop("Inactivity timeout")
                    task.state = ConversationTaskState.STOPPED
                    task.stopReason = "Inactivity timeout"
                    chatObserver?.stopObserving(task.taskId)
                    reconciliationEngine.unregisterActiveTaskChat(task.contact)
                    notifyProgress(task, "$owner, নতুন মেসেজ শনাক্ত করা যাচ্ছে না; টাস্কটি আপাতত বিরতিতে রয়েছে।")
                    logger.log(
                        packageName = "com.whatsapp",
                        sender = task.contact,
                        summary = "Continuous conversation task ${task.taskId} stopped due to inactivity timeout",
                        status = EventStatus.SKIPPED_NO_CONTENT
                    )
                }
            }
        }
    }

    /**
     * ব্যবহারকারীর "থামো", "বন্ধ করো" বা স্পষ্ট নির্দেশে কথোপকথন বন্ধ করা।
     */
    fun stopConversation(target: String? = null, reason: String = "User requested stop"): Boolean {
        var stoppedAny = false
        val owner = ownerName()
        sessions.values.forEach { session ->
            val task = session.task
            val sm = session.stateMachine
            val isActiveState = !sm.isTerminal() || (task.state != ConversationTaskState.STOPPED && task.state != ConversationTaskState.COMPLETED)
            if (isActiveState) {
                if (target == null || task.taskId == target || task.contact.contains(target, ignoreCase = true)) {
                    session.currentJob?.cancel()
                    sm.triggerStop(reason)
                    task.state = ConversationTaskState.STOPPED
                    task.stopReason = reason
                    chatObserver?.stopObserving(task.taskId)
                    reconciliationEngine.unregisterActiveTaskChat(task.contact)
                    notifyProgress(task, "$owner, কথোপকথন বন্ধ করা হয়েছে।")
                    stoppedAny = true
                    logger.log(
                        packageName = "com.whatsapp",
                        sender = task.contact,
                        summary = "Conversation task ${task.taskId} stopped ($reason)",
                        status = EventStatus.CANCELLED_BY_USER_REPLY
                    )
                }
            }
        }
        return stoppedAny
    }

    private fun stopConversationForContact(contact: String, reason: String) {
        sessions.values.filter {
            it.task.contact.equals(contact, ignoreCase = true) && !it.stateMachine.isTerminal()
        }.forEach { session ->
            session.currentJob?.cancel()
            session.stateMachine.triggerStop(reason)
            chatObserver?.stopObserving(session.task.taskId)
            reconciliationEngine.unregisterActiveTaskChat(session.task.contact)
        }
    }

    fun findActiveSession(sender: String, conversationId: String): Session? {
        val s = sender.trim()
        val c = conversationId.trim()

        return sessions.values.firstOrNull { session ->
            if (session.stateMachine.isTerminal() && session.task.state != ConversationTaskState.WAITING_FOR_REPLY) return@firstOrNull false
            val target = session.task.contact

            s.equals(target, ignoreCase = true) ||
                c.equals(target, ignoreCase = true) ||
                s.contains(target, ignoreCase = true) ||
                target.contains(s, ignoreCase = true) ||
                cleanNumber(s) == cleanNumber(target)
        }
    }

    fun getActiveTasks(): List<WhatsAppConversationTask> {
        return sessions.values.filter { !it.stateMachine.isTerminal() }.map { it.task }
    }

    fun getTask(taskId: String): WhatsAppConversationTask? = sessions[taskId]?.task

    fun getSession(taskId: String): Session? = sessions[taskId]

    private fun cleanNumber(str: String): String = str.filter { it.isDigit() }

    private fun openWhatsAppChat(contact: String): Boolean {
        val digitsOnly = cleanNumber(contact)
        if (digitsOnly.length >= 7) {
            val intlNumber = if (digitsOnly.startsWith("01")) "88$digitsOnly" else digitsOnly
            try {
                val uri = Uri.parse("https://api.whatsapp.com/send?phone=$intlNumber")
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Direct WhatsApp URI failed: ${e.message}")
            }
        }

        return try {
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage("com.whatsapp") ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch WhatsApp: ${e.message}")
            false
        }
    }
}

/**
 * ConversationState কে WhatsAppConversationTask-এর ConversationTaskState এ রূপান্তর।
 */
fun ConversationState.toTaskState(): ConversationTaskState = when (this) {
    ConversationState.IDLE -> ConversationTaskState.CREATED
    ConversationState.OPENING_CHAT -> ConversationTaskState.OPENING_CHAT
    ConversationState.SENDING_MESSAGE -> ConversationTaskState.SENDING_MESSAGE
    ConversationState.VERIFYING_SEND -> ConversationTaskState.SENDING_MESSAGE
    ConversationState.MONITORING -> ConversationTaskState.WAITING_FOR_REPLY
    ConversationState.PROCESSING_REPLY -> ConversationTaskState.PROCESSING_REPLY
    ConversationState.SENDING_RESPONSE -> ConversationTaskState.SENDING_RESPONSE
    ConversationState.VERIFYING_RESPONSE -> ConversationTaskState.SENDING_RESPONSE
    ConversationState.PAUSED -> ConversationTaskState.WAITING_FOR_REPLY
    ConversationState.STOPPED -> ConversationTaskState.STOPPED
    ConversationState.COMPLETED -> ConversationTaskState.COMPLETED
    ConversationState.ERROR -> ConversationTaskState.ERROR
}
