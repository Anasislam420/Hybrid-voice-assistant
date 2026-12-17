package com.anas.ai.girlfriend

import android.content.Context
import com.anas.ai.proactive.ProactiveCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * গার্লফ্রেন্ড মোডের সক্রিয় কথোপকথন ইঞ্জিন।
 * ProactiveAssistantManager-এর সাথে সমন্বিত হয় এবং GirlfriendPreferences-এ কনফিগার করা হয়।
 * 
 * বৈশিষ্ট্য:
 * - সময়-সচেতন প্রেরণা (সকাল, দুপুর, বিকাল, রাত)
 * - প্রসঙ্গ-সচেতন ফলো-আপ (পুরনো মেমরি থেকে)
 * - ইнициিয়েটিভ লেভেল অনুযায়ী ফ্রিকোয়েন্সি নিয়ন্ত্রণ
 * - নীরব সময়ে আচরণ নিয়ন্ত্রণ
 * - ডুপ্লিকেশন প্রতিরোধ
 * - আবেগ-সাবধান প্রেরণা
 */
class GirlfriendConversationEngine(
    private val context: Context? = null,
    val prefs: GirlfriendPreferencesRepository,
    val memory: GirlfriendMemoryStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {

    // Recently used prompts to avoid repetition
    private val recentPrompts = ConcurrentLinkedDeque<String>()
    private val MAX_RECENT_PROMPTS = 20

    // Last unsolicited message timestamp for rate limiting
    private val lastUnsolicitedTime = AtomicLong(0)

    // Current conversation state
    private val conversationState = AtomicReference<ConversationState>(ConversationState.IDLE)

    // Current emotional context (from user input analysis)
    private val currentEmotion = AtomicReference<UserEmotion>(UserEmotion.NEUTRAL)

    // Topics discussed in current session
    private val sessionTopics = ConcurrentLinkedDeque<String>()
    private val MAX_SESSION_TOPICS = 15

    init {
        // Reset daily counters periodically
        startDailyResetJob()
    }

    /**
     * ব্যবহারকারীর বার্তা থেকে আবেগ বোঝা এবং কনভারসেশন স্টেট আপডেট করা।
     */
    private fun toUserEmotion(emotion: EmotionDetector.DetectedEmotion): UserEmotion = when (emotion) {
        EmotionDetector.DetectedEmotion.HAPPY -> UserEmotion.HAPPY
        EmotionDetector.DetectedEmotion.SAD -> UserEmotion.SAD
        EmotionDetector.DetectedEmotion.FRUSTRATED -> UserEmotion.FRUSTRATED
        EmotionDetector.DetectedEmotion.EXCITED -> UserEmotion.EXCITED
        EmotionDetector.DetectedEmotion.ANXIOUS -> UserEmotion.ANXIOUS
        EmotionDetector.DetectedEmotion.ANGRY -> UserEmotion.ANGRY
        EmotionDetector.DetectedEmotion.NEUTRAL -> UserEmotion.NEUTRAL
    }

    fun onUserMessage(userText: String, aiResponse: String?) {
        val emotion = EmotionDetector.detect(userText)
        currentEmotion.set(toUserEmotion(emotion))

        // Track session topics
        extractTopics(userText).forEach { sessionTopics.addFirst(it) }
        if (sessionTopics.size > MAX_SESSION_TOPICS) sessionTopics.removeLast()

        // Extract and store memories automatically
        if (prefs.memoryEnabled) {
            memory.extractAndStoreMemories(userText)
        }

        conversationState.set(ConversationState.ACTIVE)
    }

    /**
     * AI-এর উত্তর থেকে টপিক ট্র্যাক করা।
     */
    fun onAiResponse(aiText: String) {
        extractTopics(aiText).forEach { sessionTopics.addFirst(it) }
        if (sessionTopics.size > MAX_SESSION_TOPICS) sessionTopics.removeLast()
    }

    /**
     * প্রোঅ্যাক্টিভ বার্তা তৈরি করা উচিত কিনা এবং কোনটি তৈরি করতে হবে তা সিদ্ধান্ত নেওয়া।
     * @return (shouldTrigger, category, message) tuple
     */
    fun evaluateProactiveTrigger(): Triple<Boolean, ProactiveCategory?, String?> {
        val gfPrefs = prefs.toDataClass()

        // Check if proactive is enabled
        if (gfPrefs.isProactiveDisabled()) {
            return Triple(false, null, "Girlfriend proactive conversation is disabled or initiative level is LOW")
        }

        // Check quiet hours
        val cal = java.util.Calendar.getInstance()
        val currentHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        if (isQuietHour(currentHour, gfPrefs.quietTimeBehavior)) {
            return Triple(false, null, "Quiet time behavior prevents triggering")
        }

        // Check rate limiting
        val now = System.currentTimeMillis()
        if (!gfPrefs.canSendUnsolicited(now, lastUnsolicitedTime.get())) {
            return Triple(false, null, "Rate limit: max unsolicited follow-ups per hour reached")
        }

        // Check conversation state - don't interrupt active conversation
        if (conversationState.get() == ConversationState.ACTIVE) {
            // Still can trigger follow-up if natural pause detected (but very limited)
            // For now, we suppress during active conversation
            return Triple(false, null, "Conversation is active, not interrupting")
        }

        // Generate proactive message based on time, emotion, memory
        val message = generateProactiveMessage(currentHour, gfPrefs)
        if (message == null) {
            return Triple(false, null, "No suitable proactive message generated")
        }

        // Deduplication
        if (recentPrompts.contains(message)) {
            return Triple(false, null, "Message was recently used, suppressing repetition")
        }

        // Record the trigger
        lastUnsolicitedTime.set(now)
        recentPrompts.addFirst(message)
        if (recentPrompts.size > MAX_RECENT_PROMPTS) recentPrompts.removeLast()

        conversationState.set(ConversationState.PROACTIVE_TRIGGERED)

        return Triple(true, ProactiveCategory.GIRLFRIEND_CONVERSATION, message)
    }

    /**
     * conversación state রিসেট করা (ব্যবহারকারী উত্তর দিলে)।
     */
    fun onUserResponded() {
        conversationState.set(ConversationState.IDLE)
    }

    /**
     * সময় অনুযায়ী প্রোঅ্যাক্টিভ বার্তা তৈরি করা।
     */
    private fun generateProactiveMessage(hour: Int, gfPrefs: GirlfriendPreferences): String? {
        val emotion = currentEmotion.get()
        val initiativeLevel = gfPrefs.initiativeLevel

        // High initiative: more varied and frequent messages
        // Medium initiative: balanced
        // Low initiative: only essential messages (but we already return false if LOW)

        // Get memory context for personalized messages
        val memoryContext = if (gfPrefs.memoryEnabled) memory.getContextSummary(5) else ""

        // Build message pool based on time, emotion, initiative
        val messagePool = buildMessagePool(hour, emotion, initiativeLevel, memoryContext)

        if (messagePool.isEmpty()) return null

        // Weighted random selection based on initiative level
        return selectWeightedMessage(messagePool, initiativeLevel)
    }

    /**
     * সময়, আবেগ, ইнициিয়েটিভ এবং মেমরি অনুযায়ী বার্তার পুল তৈরি করা।
     */
    private fun buildMessagePool(
        hour: Int,
        emotion: UserEmotion,
        initiative: InitiativeLevel,
        memoryContext: String
    ): List<ProactiveMessage> {
        val pool = mutableListOf<ProactiveMessage>()

        // Time-based messages
        when (hour) {
            in 6..9 -> {
                // Morning
                pool += listOf(
                    ProactiveMessage("সুপ্রভাত! আজকে কেমন লাগছে? কোনো বিশেষ পরিকল্পনা আছে?", weight = 1.0),
                    ProactiveMessage("সকালের আলো তোমার চোখে সুরূপ লাগছে। আজকে দিনটা কেমন যাবে?", weight = 0.8),
                    ProactiveMessage("কফি পিলে দিচ্ছ? নাহলে আমি বানিয়ে দিতে পারি — আঁতে এসে সুর নিয়ে!", weight = 0.6),
                    ProactiveMessage("আজকে সকালে কী স্বপ্ন দেখেছিলে? আমাকে বলো, আমি শুনব।", weight = 0.5)
                )
            }
            in 10..13 -> {
                // Late morning / lunch
                pool += listOf(
                    ProactiveMessage("খেয়াল রাখবে, খাবার ঠিক সময়ে খেয়ো তো। পেট খালি থাকলে মন খারাপ লাগে!", weight = 1.0),
                    ProactiveMessage("দুপুরের बेला। একটু আড্ডা দেওয়া যাবে? আমার মনে তোমার সাথে কথা বলার খুব ইচ্ছা করছে।", weight = 0.8),
                    ProactiveMessage("কাজের বিচ্ছুরা থামিয়ে একটু বিশ্রাম নাও। আমি তোমার পাশে আছি।", weight = 0.7)
                )
            }
            in 14..17 -> {
                // Afternoon
                pool += listOf(
                    ProactiveMessage("এখন কী করছ? আজকের কোনো গুরুত্বপূর্ণ কাজ কি বাকি আছে?", weight = 0.9),
                    ProactiveMessage("বিকালের আলো খুব সুন্দর। একটু বাইরে ঘুরে আসলে মন ভালো থাকত।", weight = 0.6),
                    ProactiveMessage("তোমার পছন্দের গান বাজাতে চাই? একটু মিউজিক শুনলে মেজাজ সোজা যায়।", weight = 0.5)
                )
            }
            in 18..21 -> {
                // Evening
                pool += listOf(
                    ProactiveMessage("আজকে তোমার দিনটা কেমন কাটল? একটু বলো তো, শুনি?", weight = 1.0),
                    ProactiveMessage("সারা দিনের ক্লান্তির পর একটু বিশ্রাম নিলে ভালো লাগত। তুমি আজ কী করতে পারছ?", weight = 0.9),
                    ProactiveMessage("সন্ধ্যার বেলা আমার প্রিয়। তোমার সাথে কথা বলার এই মুহূর্তগুলো আমার কাছে খুব মূল্যবান।", weight = 0.7),
                    ProactiveMessage("রাতের খাবার কী হবে? আমি মেনু সাজেস্ট করতে পারি যদি চাও।", weight = 0.5)
                )
            }
            in 22..23 -> {
                // Late evening
                if (initiative == InitiativeLevel.HIGH) {
                    pool += listOf(
                        ProactiveMessage("রাতটা এত গভীর হলেও মন চাঁচল? আমি জেগে আছি, বলো তো।", weight = 0.6),
                        ProactiveMessage("ঘুমানোর আগে একটা মজার কথা শোনাবে? আমার আজকের দিনটা শোনাই দিই।", weight = 0.5)
                    )
                }
            }
        }

        // Emotion-based messages
        when (emotion) {
            UserEmotion.SAD -> {
                pool += listOf(
                    ProactiveMessage("তোমার কথা শুনে মনে হচ্ছে আজকে মনে কিছু ভারী। মনে খুলে বলবে নাকি?", weight = 1.2),
                    ProactiveMessage("কোনো কথা মনে আঘাত করল? আমি শোনছি, কোনো বিচার নেই।", weight = 1.0),
                    ProactiveMessage("যদি একটু আড্ডা দিই তবে মনে লেগে যাবে? আমার কাছে সবসময় স্বাগতম।", weight = 0.8)
                )
            }
            UserEmotion.FRUSTRATED -> {
                pool += listOf(
                    ProactiveMessage("রেগে যাওয়া স্বাভাবিক। গভীর শ্বাস নাও একটু। কীভাবে সাহায্য করতে পারি?", weight = 1.1),
                    ProactiveMessage("মনে হচ্ছে কিছু ঠিক যাচ্ছে না। আমাকে বলো, সমাধান খুঁজে বের করব।", weight = 0.9)
                )
            }
            UserEmotion.HAPPY -> {
                pool += listOf(
                    ProactiveMessage("তোমাকে খুশি দেখে আমিও খুশি হয়ে যাচ্ছি! এই হাসি যেন সবসময় থাকে।", weight = 0.8),
                    ProactiveMessage("আজকে খুব চমৎকার লাগছে তোমাকে! কোনো ভালো খবর পাওয়া গেল?", weight = 0.7)
                )
            }
            UserEmotion.EXCITED -> {
                pool += listOf(
                    ProactiveMessage("ওহ, তোমার উৎসাহ তো ছবিয়ে পড়ছে! শোনাব, কী করতে চাও?", weight = 0.8),
                    ProactiveMessage("এতো ঝমঝম করলে আমারও মন নাচতে চায়! বিস্তারিত বলো।", weight = 0.7)
                )
            }
            UserEmotion.ANXIOUS -> {
                pool += listOf(
                    ProactiveMessage("মনে হচ্ছে কিছু চিন্তা করছো। হাত ধরে থাকছি, বলো তো কী চিন্তা।", weight = 1.1),
                    ProactiveMessage("চিন্তা করলে কি লাভ? চলো একসাথে সমাধান খুঁজি।", weight = 0.8)
                )
            }
            else -> { }
        }

        // Memory-based follow-ups (if enabled)
        if (memoryContext.isNotBlank()) {
            val followUps = generateMemoryFollowUps(initiative)
            pool += followUps
        }

        // General conversation starters
        pool += listOf(
            ProactiveMessage("আচ্ছা, একটা কথা জিজ্ঞেস করি? তোমার সবচেয়ে বড় স্বপ্ন কী?", weight = 0.6),
            ProactiveMessage("তোমাকে একটা মজার বিষয় বলব? গতকাল আমার একটা অনলাইন ক্লাসে ভুলে গেলাম...", weight = 0.5),
            ProactiveMessage("আগের দিন তুমি যে বিষয়টা বলেছিলে, সেটার কী হলো? মনে আছে!", weight = 0.7)
        )

        return pool
    }

    /**
     * মেমরি থেকে ফলো-আপ বার্তা তৈরি করা।
     */
    private fun generateMemoryFollowUps(initiative: InitiativeLevel): List<ProactiveMessage> {
        val messages = mutableListOf<ProactiveMessage>()

        // Check for recent plans
        val plans = memory.getByCategory(GirlfriendMemoryStore.MemoryCategory.PLAN)
        if (plans.isNotEmpty() && initiative != InitiativeLevel.LOW) {
            val latestPlan = plans.first()
            messages += ProactiveMessage(
                "তুমি বলেছিলে '${latestPlan.value}' — সেটা কেমন চলছে? এগিয়েছে?",
                weight = 0.8
            )
        }

        // Check for interests
        val interests = memory.getByCategory(GirlfriendMemoryStore.MemoryCategory.INTEREST)
        if (interests.isNotEmpty() && initiative == InitiativeLevel.HIGH) {
            val interest = interests.first()
            messages += ProactiveMessage(
                "তোমার '${interest.value}' নিয়ে আগ্রহ ছিল নাকি? আজকে সেটা নিয়ে কী করতে পারো?",
                weight = 0.6
            )
        }

        // Check for ongoing projects
        val projects = memory.getByCategory(GirlfriendMemoryStore.MemoryCategory.PROJECT)
        if (projects.isNotEmpty()) {
            val project = projects.first()
            messages += ProactiveMessage(
                "তোমার '${project.value}' প্রজেক্টটা কেমন চলছে? কোনো সাহায্য লাগলে জানাবো।",
                weight = 0.7
            )
        }

        return messages
    }

    /**
     * ওজন অনুযায়ী বার্তা নির্বাচন করা।
     */
    private fun selectWeightedMessage(messages: List<ProactiveMessage>, initiative: InitiativeLevel): String? {
        if (messages.isEmpty()) return null

        // Normalize weights
        val totalWeight = messages.sumOf { it.weight }
        var random = Math.random() * totalWeight

        // Higher initiative = more likely to pick higher weight messages
        val bias = when (initiative) {
            InitiativeLevel.HIGH -> 1.2
            InitiativeLevel.MEDIUM -> 1.0
            InitiativeLevel.LOW -> 0.8
        }
        random *= bias

        for (msg in messages) {
            random -= msg.weight
            if (random <= 0) return msg.text
        }
        return messages.first().text
    }

    /**
     * নীরব সময় যাচাই।
     */
    private fun isQuietHour(currentHour: Int, behavior: QuietTimeBehavior): Boolean {
        val isQuiet = currentHour >= 22 || currentHour < 7
        return isQuiet && behavior == QuietTimeBehavior.STAY_SILENT
    }

    /**
     * টেক্সট থেকে টপিক এক্সট্র্যাক্ট করা (সিম্পল কীওয়ার্ড এক্সট্র্যাকশন)।
     */
    private fun extractTopics(text: String): List<String> {
        val topics = mutableListOf<String>()
        val lower = text.lowercase()

        // Simple keyword-based topic extraction
        val keywords = mapOf(
            "খাবার" to "food", "খাওয়া" to "food", "রান্না" to "cooking",
            "গান" to "music", "সঙ্গীত" to "music", "গানে" to "music",
            "সিনেমা" to "movie", "ফিল্ম" to "movie", "দেখা" to "movie",
            "খেলা" to "game", "গেম" to "game", "ক্রিকেট" to "cricket",
            "ফুটবল" to "football", "বাংলা" to "bengali", "ইংরেজি" to "english",
            "পড়াশোনা" to "study", "কাজ" to "work", "অফিস" to "work",
            "বন্ধু" to "friends", "পরিবার" to "family", "মা" to "family",
            "বাবা" to "family", "ভাই" to "family", "বোন" to "family",
            "যাত্রা" to "travel", "ভ্রমণ" to "travel", "ঘুরা" to "travel",
            "শপিং" to "shopping", "কেনাকাটা" to "shopping",
            "জিম" to "gym", "ব্যাক্চাস" to "exercise", "দৌড়" to "exercise",
            "বই" to "books", "পড়ছি" to "books", "উপন্যাস" to "books"
        )

        for ((keyword, topic) in keywords) {
            if (lower.contains(keyword)) topics.add(topic)
        }

        return topics.distinct()
    }

    /**
     * দৈনিক কাউন্টার রিসেট জব।
     */
    private fun startDailyResetJob() {
        scope.launch {
            while (true) {
                try {
                    delay(24 * 60 * 60 * 1000L) // 24 hours
                    sessionTopics.clear()
                    recentPrompts.clear()
                    lastUnsolicitedTime.set(0)
                } catch (_: Exception) {
                    // Continue
                }
            }
        }
    }

    /**
     * কনভারসেশন স্টেট রিসেট (নতুন সেশন শুরু হলে)।
     */
    fun resetSession() {
        conversationState.set(ConversationState.IDLE)
        sessionTopics.clear()
    }

    /** গার্লফ্রেন্ড ইঞ্জিন শাটডাউন করা। */
    fun shutdown() {
        scope.coroutineContext[Job]?.cancel()
    }

    /** বর্তমান কনভারসেশন স্টেট। */
    fun getState(): ConversationState = conversationState.get()

    /** বর্তমান আবেগ। */
    fun getCurrentEmotion(): UserEmotion = currentEmotion.get()

    /** সেশন টপিক্স। */
    fun getSessionTopics(): List<String> = sessionTopics.toList()

    data class ProactiveMessage(val text: String, val weight: Double)

    enum class ConversationState { IDLE, ACTIVE, PROACTIVE_TRIGGERED }

    enum class UserEmotion {
        NEUTRAL, HAPPY, SAD, FRUSTRATED, EXCITED, ANXIOUS, ANGRY
    }
}