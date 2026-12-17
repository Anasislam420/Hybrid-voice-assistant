package com.anas.ai.proactive

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.automation.JarvisAccessibilityService
import com.anas.ai.girlfriend.GirlfriendConversationEngine
import com.anas.ai.girlfriend.GirlfriendMemoryStore
import com.anas.ai.girlfriend.GirlfriendPreferencesRepository
import com.anas.ai.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque

class ProactiveAssistantManager(
    private val app: Application,
    val prefs: ProactivePreferencesProvider = ProactivePreferencesRepository(app)
) {
    companion object {
        private const val TAG = "ProactiveAssistant"
        const val CHANNEL_ID = "anas_proactive_channel"
        const val NOTIFICATION_ID = 4040
        const val EXTRA_START_VOICE = "extra_start_proactive_voice"

        private val FACEBOOK_PACKAGES = setOf(
            "com.facebook.katana",
            "com.facebook.orca",
            "com.facebook.lite"
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var periodicJob: Job? = null

    private val eventHistory = ConcurrentLinkedDeque<ProactiveEvent>()
    private val _eventsFlow = MutableStateFlow<List<ProactiveEvent>>(emptyList())
    val eventsFlow: StateFlow<List<ProactiveEvent>> = _eventsFlow.asStateFlow()

    private val recentPromptTemplates = ConcurrentLinkedDeque<String>()

    // Optional girlfriend conversation engine for enhanced girlfriend proactive conversation
    private var girlfriendEngine: GirlfriendConversationEngine? = null

    init {
        createNotificationChannel()
        startPeriodicCheck()
    }

    /**
     * Girlfriend Mode-এর কথোপকথন ইঞ্জিন অবজেক্ট তৈরি করা (যখন প্রোগ্রামে এটি চাওয়া হয়)।
     * এটি ইন-অ্যাপ/ব্যাকগ্রাউন্ড সেশন থেকে ইনজিমেট হয়।
     */
    fun getOrCreateGirlfriendEngine(): GirlfriendConversationEngine {
        return girlfriendEngine ?: GirlfriendConversationEngine(
            app,
            GirlfriendPreferencesRepository(app),
            GirlfriendMemoryStore(app)
        ).also { girlfriendEngine = it }
    }

    /** Girlfriend ইঞ্জিনকে বর্তমান_USER_MESSAGE এ grounded করে (ইনজেকশন করা হলেও ব্যবহৃত)। */
    fun setGirlfriendUserMessage(userText: String, aiResponse: String?) {
        getOrCreateGirlfriendEngine().onUserMessage(userText, aiResponse)
    }

    /** Girlfriend ইঞ্জিনে AI রেসপন্স রেজিস্টার করা। */
    fun setGirlfriendAiResponse(aiText: String) {
        getOrCreateGirlfriendEngine().onAiResponse(aiText)
    }

    /** Girlfriend কনভারসেশন স্টেট রিসেট। */
    fun resetGirlfriendSession() {
        getOrCreateGirlfriendEngine().resetSession()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val name = "ANAS AI Proactive Companion"
                val descriptionText = "Notifications for timely wellbeing check-ins and break reminders"
                val importance = NotificationManager.IMPORTANCE_DEFAULT
                val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                    description = descriptionText
                }
                val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.createNotificationChannel(channel)
            } catch (t: Throwable) {
                Log.e(TAG, "Error creating notification channel", t)
            }
        }
    }

    fun startPeriodicCheck() {
        periodicJob?.cancel()
        periodicJob = scope.launch {
            while (true) {
                delay(60_000L) // Check every 1 minute
                try {
                    evaluateAndTrigger()
                } catch (e: Exception) {
                    Log.e(TAG, "Error in proactive evaluation loop", e)
                }
            }
        }
    }

    fun stopPeriodicCheck() {
        periodicJob?.cancel()
        periodicJob = null
    }

    /**
     * Evaluate context, conditions, and decide if a proactive interaction should be triggered.
     */
    fun evaluate(now: Long = System.currentTimeMillis()): TriggerEvaluation {
        if (!prefs.isEnabled) {
            return TriggerEvaluation(false, "Proactive Assistant is disabled")
        }
        if (prefs.isPaused) {
            return TriggerEvaluation(false, "Proactive Assistant is paused")
        }

        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val currentHour = cal.get(Calendar.HOUR_OF_DAY)
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now))

        prefs.resetDailyIfNeeded(todayStr)

        // 1. Quiet hours check
        if (isQuietHour(currentHour, prefs.quietHoursStartHour, prefs.quietHoursEndHour)) {
            return TriggerEvaluation(false, "Current time ($currentHour:00) is within Quiet Hours (${prefs.quietHoursStartHour}:00 - ${prefs.quietHoursEndHour}:00)")
        }

        // 2. Daily limit check
        if (prefs.interactionsTodayCount >= prefs.dailyLimit) {
            return TriggerEvaluation(false, "Daily interaction limit reached (${prefs.interactionsTodayCount}/${prefs.dailyLimit})")
        }

        // 3. Cooldown check
        val cooldownMillis = prefs.cooldownMinutes * 60_000L
        val timeSinceLast = now - prefs.lastInteractionTimestamp
        if (prefs.lastInteractionTimestamp > 0 && timeSinceLast < cooldownMillis) {
            val remainingMin = ((cooldownMillis - timeSinceLast) / 60_000L).coerceAtLeast(1)
            return TriggerEvaluation(false, "In cooldown period ($remainingMin minutes remaining)")
        }

        // 4. Check Facebook continuous foreground duration
        if (prefs.allowAppUsageMonitoring) {
            val a11y = JarvisAccessibilityService.instance
            if (a11y != null) {
                val currentPkg = a11y.currentForegroundPackage
                if (currentPkg != null && currentPkg in FACEBOOK_PACKAGES) {
                    val durationMin = ((now - a11y.foregroundPackageStartTime) / 60_000L).toInt()
                    if (durationMin >= prefs.facebookBreakThresholdMinutes) {
                        val message = "স্যার, আপনি একটানা ${durationMin} মিনিট ধরে ফেসবুক ব্যবহার করছেন। চোখের বিশ্রামের জন্য ৫ মিনিটের বিরতি নিলে ভালো হতো।"
                        return TriggerEvaluation(
                            shouldTrigger = true,
                            reason = "Facebook remained in foreground for $durationMin minutes (threshold: ${prefs.facebookBreakThresholdMinutes}m)",
                            category = ProactiveCategory.APP_BREAK,
                            suggestedMessageBn = message
                        )
                    }
                }
            }
        }

        // 5. Check Girlfriend Mode conversation initiation
        if (prefs.allowGirlfriendConversation) {
            val gfEngine = getOrCreateGirlfriendEngine()
            val (shouldTrigger, gfCat, gfMsg) = gfEngine.evaluateProactiveTrigger()
            if (shouldTrigger && gfMsg != null) {
                return TriggerEvaluation(
                    shouldTrigger = true,
                    reason = "Girlfriend mode proactive check-in (Engine evaluated)",
                    category = gfCat ?: ProactiveCategory.GIRLFRIEND_CONVERSATION,
                    suggestedMessageBn = gfMsg
                )
            } else {
                val gfMsgPair = selectGirlfriendContextualPrompt(currentHour)
                if (gfMsgPair.second != null) {
                    val (gfCategory, gfMessage) = gfMsgPair
                    // Deduplication: ensure the exact prompt wasn't used in recent triggers
                    if (!recentPromptTemplates.contains(gfMessage)) {
                        return TriggerEvaluation(
                            shouldTrigger = true,
                            reason = "Girlfriend mode proactive check-in during active hours ($currentHour:00)",
                            category = gfCategory,
                            suggestedMessageBn = gfMessage
                        )
                    }
                }
            }
        }

        // 6. Context-aware time-of-day & discussion check
        val (category, message) = selectContextualPrompt(currentHour)
        if (message != null) {
            // Deduplication: ensure the exact prompt wasn't used in recent triggers
            if (recentPromptTemplates.contains(message)) {
                return TriggerEvaluation(false, "Prompt was recently used, suppressing repetition")
            }
            return TriggerEvaluation(
                shouldTrigger = true,
                reason = "Timely $category check-in during active hours ($currentHour:00)",
                category = category,
                suggestedMessageBn = message
            )
        }

        return TriggerEvaluation(false, "No suitable proactive trigger at this moment")
    }

    private fun isQuietHour(currentHour: Int, quietStart: Int, quietEnd: Int): Boolean {
        return if (quietStart > quietEnd) {
            // e.g. 22:00 to 07:00
            currentHour >= quietStart || currentHour < quietEnd
        } else {
            currentHour in quietStart until quietEnd
        }
    }

    private fun selectContextualPrompt(hour: Int): Pair<ProactiveCategory, String?> {
        return when (hour) {
            in 8..11 -> Pair(
                ProactiveCategory.WELLBEING,
                "স্যার, কেমন আছেন? আজকের দিনটা কেমন যাচ্ছে? কোনো কাজে কি আপনাকে সাহায্য করতে পারি?"
            )
            in 12..13 -> if (prefs.allowComicEntertainment) Pair(
                ProactiveCategory.COMIC_ENTERTAINMENT,
                "একটু কাজের ফাঁکے মন ভালো করতে কি একটা মজার ধাঁধা শুনবেন?"
            ) else Pair(ProactiveCategory.WELLBEING, null)
            in 14..17 -> Pair(
                ProactiveCategory.TASK_FOLLOWUP,
                "স্যার, এখন কী করছেন? আজকের কোনো গুরুত্বপূর্ণ কাজ কি বাকি আছে?"
            )
            in 18..21 -> Pair(
                ProactiveCategory.PROJECT_CHECKIN,
                "স্যার, আপনার আগের পরিকল্পনার কাজটি কি এগিয়েছে? আপনি চাইলে আমরা আপনার চলমান প্রজেক্টটি নিয়ে একটু আলোচনা করতে পারি।"
            )
            else -> Pair(ProactiveCategory.WELLBEING, null)
        }
    }

    private fun selectGirlfriendContextualPrompt(hour: Int): Pair<ProactiveCategory, String?> {
        return when (hour) {
            in 8..10 -> Pair(
                ProactiveCategory.GIRLFRIEND_CONVERSATION,
                "আচ্ছা, একটা কথা জিজ্ঞেস করি? আজকে সকালে কেমন মনে উঠেছো?"
            )
            in 12..14 -> Pair(
                ProactiveCategory.GIRLFRIEND_CONVERSATION,
                "খেয়াল রাখবে, খাবার ঠিক সময়ে খেয়ো তো, বাবু।"
            )
            in 16..19 -> Pair(
                ProactiveCategory.GIRLFRIEND_CONVERSATION,
                "আজকে তোমার দিনটা কেমন কাটল? একটু বলো তো, শোনি?"
            )
            in 20..22 -> Pair(
                ProactiveCategory.GIRLFRIEND_CONVERSATION,
                "সারা দিনের ক্লান্তির পর একটু বিশ্রাম নিলে ভালো লাগত। তুমি আজ কী করতে পারছ?"
            )
            else -> Pair(ProactiveCategory.GIRLFRIEND_CONVERSATION, null)
        }
    }

    suspend fun evaluateAndTrigger(): Boolean {
        val eval = evaluate()
        if (!eval.shouldTrigger || eval.suggestedMessageBn == null || eval.category == null) {
            return false
        }

        val now = System.currentTimeMillis()
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now))
        prefs.recordInteraction(todayStr, eval.reason)

        recentPromptTemplates.addFirst(eval.suggestedMessageBn)
        if (recentPromptTemplates.size > 10) recentPromptTemplates.removeLast()

        val event = ProactiveEvent(
            id = UUID.randomUUID().toString(),
            timestamp = now,
            category = eval.category,
            messageBn = eval.suggestedMessageBn,
            triggerReason = eval.reason,
            deliveredVia = prefs.deliveryMode
        )

        eventHistory.addFirst(event)
        while (eventHistory.size > 50) eventHistory.removeLast()
        _eventsFlow.value = eventHistory.toList()

        deliverMessage(event)
        return true
    }

    private fun deliverMessage(event: ProactiveEvent) {
        when (event.deliveredVia) {
            ProactiveDeliveryMode.NOTIFICATION_ONLY -> {
                postNotification(event, startVoice = false)
            }
            ProactiveDeliveryMode.NOTIFICATION_WITH_VOICE -> {
                postNotification(event, startVoice = true)
            }
            ProactiveDeliveryMode.VOICE_ANNOUNCEMENT -> {
                val anasApp = app as? AnasApp
                if (anasApp != null && anasApp.appVisible.value) {
                    // If app is currently visible, speak or post to chat
                    postNotification(event, startVoice = true)
                } else {
                    // Fallback to notification when app is backgrounded
                    postNotification(event, startVoice = true)
                }
            }
        }
    }

    private fun postNotification(event: ProactiveEvent, startVoice: Boolean) {
        val intent = Intent(app, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_START_VOICE, startVoice)
        }

        val pendingIntent = PendingIntent.getActivity(
            app,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (event.category) {
            ProactiveCategory.WELLBEING -> "ANAS AI • কেমন আছেন?"
            ProactiveCategory.APP_BREAK -> "ANAS AI • বিরতির পরামর্শ"
            ProactiveCategory.TASK_FOLLOWUP -> "ANAS AI • কাজের খোঁজ"
            ProactiveCategory.PROJECT_CHECKIN -> "ANAS AI • প্রজেক্ট অগ্রগতি"
            ProactiveCategory.COMIC_ENTERTAINMENT -> "ANAS AI (মারি) • ধাঁধা ও বিনোদন"
            ProactiveCategory.GIRLFRIEND_CONVERSATION -> "ANAS AI (মারি) • আজকের কথাবার্তা"
        }

        val builder = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(event.messageBn)
            .setStyle(NotificationCompat.BigTextStyle().bigText(event.messageBn))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.notify(NOTIFICATION_ID, builder.build())
        } catch (t: Throwable) {
            Log.e(TAG, "Error posting proactive notification", t)
        }
    }

    fun getRecentEvents(): List<ProactiveEvent> = eventHistory.toList()

    fun clearHistory() {
        eventHistory.clear()
        _eventsFlow.value = emptyList()
        prefs.clearHistory()
    }
}
