package com.anas.ai.automation

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.anas.ai.R
import com.anas.ai.core.RootStatus
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.root.RootCapabilityChecker
import com.anas.ai.root.RootCommandExecutor
import com.anas.ai.root.RootOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * AI-এর টুল কল গ্রহণ করে ডিফল্ট ফোন কল, মিউজিক প্লেয়ার, ট্যাব কন্ট্রোল, Accessibility ও হাই-লেভেল Root মডিউলে পাঠায়।
 */
class AutomationCoordinator(
    private val context: Context,
    private val rootChecker: RootCapabilityChecker,
    private val rootExecutor: RootCommandExecutor,
    private val store: SecureKeyStore,
    private val globalMemory: com.anas.ai.core.GlobalUserMemory = com.anas.ai.core.GlobalUserMemory(context),
    private val httpClient: okhttp3.OkHttpClient = okhttp3.OkHttpClient(),
    private val confirm: suspend (String) -> Boolean,
) {
    private val _userPaused = MutableStateFlow(false)
    private val _accessLocked = MutableStateFlow(false)
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    /** ভাসমান ম্যাস্কটে দেখানো বর্তমান কাজের বিবরণ। */
    private val _label = MutableStateFlow<String?>(null)
    val actionLabel: StateFlow<String?> = _label.asStateFlow()

    // ---------- Continuous / Auto Scroll State ----------
    private val scrollScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var continuousScrollJob: Job? = null
    @Volatile private var scrollDirection: String = "down"
    @Volatile private var scrollSpeedLevel: ScrollSpeed = ScrollSpeed.NORMAL
    @Volatile private var continuousScrollSteps: Int = 0
    @Volatile private var lastScrollStopReason: String? = null

    val isContinuousScrollActive: Boolean
        get() = continuousScrollJob?.isActive == true

    fun stopContinuousScroll(reason: String = "stopped"): Boolean {
        val job = continuousScrollJob
        val wasActive = job?.isActive == true
        continuousScrollJob = null
        job?.cancel()
        if (wasActive) {
            lastScrollStopReason = reason
            if (_label.value?.startsWith("টানা স্ক্রল") == true) {
                _label.value = null
            }
        }
        return wasActive
    }

    fun setPaused(value: Boolean) {
        _userPaused.value = value
        _paused.value = computeEffectivePaused(_userPaused.value, _accessLocked.value)
        if (_paused.value) {
            stopContinuousScroll("paused")
            _label.value = null
        }
    }

    fun setAccessLocked(locked: Boolean) {
        _accessLocked.value = locked
        _paused.value = computeEffectivePaused(_userPaused.value, _accessLocked.value)
        if (_paused.value) {
            stopContinuousScroll("access_locked")
            _label.value = null
        }
    }

    private fun ok(vararg kv: Pair<String, Any?>) = JSONObject().put("ok", true).also { o -> kv.forEach { o.put(it.first, it.second) } }
    private fun fail(msg: String) = JSONObject().put("ok", false).put("error", msg)

    suspend fun execute(name: String, args: JSONObject): JSONObject {
        if (_paused.value) {
            return if (_accessLocked.value) {
                fail("অ্যাক্সেস যাচাই পূর্ণ না হওয়ায় অটোমেশন সাময়িকভাবে লক আছে।")
            } else {
                fail("ব্যবহারকারী অটোমেশন বন্ধ রেখেছেন।")
            }
        }
        _label.value = LABELS[name] ?: "কাজ করছি…"
        try {
            return dispatch(name, args)
        } finally {
            _label.value = null
        }
    }

    private suspend fun dispatch(name: String, args: JSONObject): JSONObject = when (name) {
        "wait" -> {
            delay((args.optDouble("seconds", 1.0).coerceIn(0.5, 5.0) * 1000).toLong())
            ok()
        }
        "call_phone" -> callPhone(args)
        "whatsapp_conversation" -> handleWhatsAppConversation(args)
        "run_phone_mission" -> handleRunPhoneMission(args)
        "play_song" -> playSong(args)
        "control_tab" -> controlTab(args)
        "continuous_scroll" -> handleContinuousScroll(args)
        "set_volume" -> setVolume(args.optInt("level", -1))
        "open_url" -> openUrl(args.optString("url"))
        "open_app" -> openApp(args.optString("name"))
        "remember_note" -> rememberNote(args)
        "recall_memory" -> recallMemory(args)
        "aurelia_finance" -> handleAureliaFinance(args)
        "aurelia_voice_command" -> handleAureliaVoiceCommand(args)
        in ToolDispatcher.ROOT_TOOLS -> rootTool(name, args)
        else -> accessibilityTool(name, args)
    }

    // ---------- AURELIA Finance Hybrid Bridge ----------

    private suspend fun handleAureliaFinance(args: JSONObject): JSONObject {
        val router = (context.applicationContext as? com.anas.ai.AnasApp)?.aureliaCommandRouter
            ?: return fail("AURELIA ব্রিজ এখনো ইনিশিয়ালাইজ হয়নি।")
        val action = args.optString("action", "").trim()
        if (action.isEmpty()) return fail("AURELIA অ্যাকশনের নাম উল্লেখ করুন।")
        return router.executeToolAction(action, args)
    }

    private suspend fun handleAureliaVoiceCommand(args: JSONObject): JSONObject {
        val router = (context.applicationContext as? com.anas.ai.AnasApp)?.aureliaCommandRouter
            ?: return fail("AURELIA ব্রিজ এখনো ইনিশিয়ালাইজ হয়নি।")
        val command = args.optString("command", "").trim()
        if (command.isEmpty()) return fail("আর্থিক নির্দেশনা উল্লেখ করুন।")
        val (success, message) = router.executeNaturalCommand(command)
        return JSONObject()
            .put("ok", success)
            .put("message", message)
            .apply { if (!success) put("error", message) }
    }

    private suspend fun handleRunPhoneMission(args: JSONObject): JSONObject {
        if (JarvisAccessibilityService.instance == null) {
            return fail(context.getString(R.string.a11y_not_enabled))
        }
        val goal = args.optString("goal").trim()
        if (goal.isEmpty()) return fail("মিশনের লক্ষ্য (goal) দেওয়া হয়নি।")
        val targetApp = args.optString("target_app").trim().takeIf { it.isNotEmpty() }
        val executor = MissionExecutor(
            http = httpClient,
            apiKeyProvider = { store.apiKey },
            executePrimitive = { toolName, toolArgs -> dispatch(toolName, toolArgs) },
            onProgress = { progressLabel -> _label.value = progressLabel }
        )
        return executor.runMission(goal = goal, targetApp = targetApp).toToolJson()
    }

    // ---------- মেমরি ও নোট সংরক্ষণ ----------

    private fun rememberNote(args: JSONObject): JSONObject {
        val key = args.optString("key").trim()
        val value = args.optString("value").trim()
        val categoryStr = args.optString("category", "TOPIC").trim().uppercase()
        if (key.isEmpty() || value.isEmpty()) return fail("key এবং value প্রদান করতে হবে।")
        val category = try {
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.valueOf(categoryStr)
        } catch (_: Exception) {
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.TOPIC
        }
        val memoryStore = com.anas.ai.girlfriend.GirlfriendMemoryStore(context)
        memoryStore.put(key, value, category)
        when (category) {
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.PREFERENCE,
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.INTEREST -> {
                if (key.contains("অপছন্দ", ignoreCase = true) || key.contains("dislike", ignoreCase = true)) {
                    globalMemory.addDislike(value)
                } else {
                    globalMemory.addLike(value)
                }
                globalMemory.putFact(key, value)
            }
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.PERSONAL_INFO -> {
                if (key.equals("name", ignoreCase = true) || key.contains("নাম")) {
                    globalMemory.userName = value
                } else if (key.contains("routine", ignoreCase = true) || key.contains("রুটিন")) {
                    globalMemory.dailyRoutine = value
                } else {
                    globalMemory.putFact(key, value)
                }
            }
            com.anas.ai.girlfriend.GirlfriendMemoryStore.MemoryCategory.PLAN -> {
                globalMemory.putFact(key, value)
            }
            else -> globalMemory.putFact(key, value)
        }
        return ok("saved" to true, "key" to key, "category" to category.name)
    }

    private fun recallMemory(args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("query দেওয়া হয়নি।")
        val limit = args.optInt("limit", 6).coerceIn(1, 15)
        val matches = globalMemory.recallSemanticContext(query, limit)
        if (matches.isEmpty()) {
            return ok("found" to false, "count" to 0, "memories" to JSONArray())
        }
        val arr = JSONArray()
        matches.forEach { m ->
            arr.put(
                JSONObject()
                    .put("key", m.key)
                    .put("content", m.content)
                    .put("category", m.category)
                    .put("score", String.format(java.util.Locale.US, "%.2f", m.score))
            )
        }
        return ok("found" to true, "count" to matches.size, "memories" to arr)
    }

    // ---------- ডিফল্ট ও ডিরেক্ট ফোন কল ----------

    private suspend fun callPhone(args: JSONObject): JSONObject {
        val contactName = args.optString("name").trim()
        var number = args.optString("number").trim()
        var resolvedName = contactName

        if (number.isEmpty() && contactName.isNotEmpty()) {
            val found = findContactNumber(contactName)
            if (found != null) {
                resolvedName = found.first
                number = found.second
            } else {
                return fail("\"$contactName\" নামে কোনো কন্টাক্ট নাম্বার পাওয়া যায়নি (Contacts অনুমতি দেওয়া আছে কি না দেখুন বা সরাসরি নাম্বার বলুন)।")
            }
        }

        val cleanNum = number.replace(Regex("[\\s()-]"), "")
        if (cleanNum.length < 3) return fail("সঠিক ফোন নাম্বার বা কন্টাক্টের নাম দিন।")

        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val svc = JarvisAccessibilityService.instance

        // ১. CALL_PHONE অনুমতি থাকলে সরাসরি ডিফল্ট কল
        if (hasCallPerm) {
            try {
                val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$cleanNum")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                (svc ?: context).startActivity(intent)
                delay(1000)
                return ok("called" to cleanNum, "contact" to resolvedName, "method" to "direct_call")
            } catch (_: Exception) {}
        }

        // ২. Root থাকলে su দিয়ে সরাসরি কল (কোনো ডায়ালার অপেক্ষা ছাড়াই)
        if (rootReady()) {
            val op = RootOperation.parse("direct_call", mapOf("number" to cleanNum))
            if (op != null && rootExecutor.run(op).ok) {
                delay(1000)
                return ok("called" to cleanNum, "contact" to resolvedName, "method" to "root_direct_call")
            }
        }

        // ৩. ফলব্যাক: ডায়ালার খুলে অটো-কল ট্যাপ
        return try {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleanNum")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (svc ?: context).startActivity(dialIntent)
            delay(1200)
            svc?.let {
                it.tapByText("Call", false) || it.tapByText("কল", false) || it.tapByText("SIM 1", false)
            }
            ok("dialed" to cleanNum, "contact" to resolvedName, "method" to "dialer")
        } catch (e: Exception) {
            fail("কল করা যায়নি: ${e.javaClass.simpleName}")
        }
    }

    private fun findContactNumber(query: String): Pair<String, String>? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val cr = context.contentResolver
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        var bestMatch: Pair<String, String>? = null
        cr.query(uri, projection, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                if (name.isBlank() || num.isBlank()) continue
                if (name.equals(query, ignoreCase = true)) {
                    return name to num
                }
                if (bestMatch == null && (name.contains(query, ignoreCase = true) || query.contains(name, ignoreCase = true))) {
                    bestMatch = name to num
                }
            }
        }
        return bestMatch
    }

    // ---------- WhatsApp ধারাবাহিক কথোপকথন এজেন্ট ----------

    private suspend fun handleWhatsAppConversation(args: JSONObject): JSONObject {
        val app = context.applicationContext as? com.anas.ai.AnasApp
        val manager = app?.messagingManager?.conversationManager
            ?: return fail("WhatsApp Conversation Manager উপলব্ধ নয়।")

        val action = args.optString("action", "start").trim().lowercase()
        return when (action) {
            "start" -> {
                val contact = args.optString("contact").trim()
                if (contact.isEmpty()) return fail("কন্টাক্টের নাম বা নাম্বার প্রয়োজন।")
                val initialMsg = args.optString("initial_message").trim()
                if (initialMsg.isEmpty()) return fail("কথোপকথন শুরুর প্রথম মেসেজ দিন।")
                val maxTurns = args.optInt("max_turns", 5)
                val timeoutMin = args.optInt("timeout_minutes", 10)

                val task = manager.startConversation(
                    contact = contact,
                    initialMessage = initialMsg,
                    maxTurns = maxTurns,
                    timeoutMinutes = timeoutMin
                )
                ok("task_id" to task.taskId, "status" to "started", "contact" to contact)
            }
            "stop" -> {
                val target = args.optString("contact").trim().ifEmpty { args.optString("task_id").trim() }
                val stopped = manager.stopConversation(target.ifEmpty { null }, "ব্যবহারকারীর নির্দেশে কথোপকথন বন্ধ করা হয়েছে")
                if (stopped) {
                    ok("status" to "stopped", "message" to "কথোপকথন বন্ধ করা হয়েছে।")
                } else {
                    ok("status" to "none_active", "message" to "কোনো সক্রিয় কথোপকথন চালু ছিল না।")
                }
            }
            "status" -> {
                val active = manager.getActiveTasks()
                val list = JSONArray()
                active.forEach { t ->
                    list.put(JSONObject().apply {
                        put("task_id", t.taskId)
                        put("contact", t.contact)
                        put("state", t.state.name)
                        put("turns", t.turnsCompleted)
                        put("max_turns", t.maxTurns)
                    })
                }
                ok("active_tasks" to list)
            }
            else -> fail("অজানা অ্যাকশন: $action (ব্যবহার করুন start, stop, অথবা status)")
        }
    }

    // ---------- গান ও মিউজিক অটো-প্লে ----------

    private suspend fun playSong(args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("গানের নাম দেওয়া হয়নি।")
        val platform = args.optString("platform", "youtube").lowercase()
        val rawUrl = if (platform == "ytmusic") {
            "https://music.youtube.com/search?q=$query"
        } else {
            "https://www.youtube.com/results?search_query=$query"
        }
        val opened = openUrl(rawUrl)
        if (!opened.optBoolean("ok")) return opened

        // পেজ লোড হওয়ার পর প্রথম ভিডিও/গানটি অটো-প্লে করার চেষ্টা
        delay(2600)
        val svc = JarvisAccessibilityService.instance
        var autoPlayed = false
        if (svc != null) {
            val firstWord = query.split(" ").firstOrNull { it.length >= 2 } ?: query
            autoPlayed = svc.tapByText(firstWord, false)
            if (!autoPlayed) {
                val dm = context.resources.displayMetrics
                autoPlayed = svc.tapAt((dm.widthPixels * 0.5f).toInt(), (dm.heightPixels * 0.38f).toInt())
            }
        } else if (rootReady()) {
            val dm = context.resources.displayMetrics
            val tapOp = RootOperation.parse("root_tap", mapOf(
                "x" to ((dm.widthPixels * 0.5f).toInt()).toString(),
                "y" to ((dm.heightPixels * 0.38f).toInt()).toString()
            ))
            if (tapOp != null) autoPlayed = rootExecutor.run(tapOp).ok
        }
        return ok("song_query" to query, "auto_triggered" to autoPlayed)
    }

    // ---------- ট্যাব ও অ্যাপ সুইচিং নিয়ন্ত্রণ ----------

    private suspend fun controlTab(args: JSONObject): JSONObject {
        val action = args.optString("action").lowercase().trim()
        val svc = JarvisAccessibilityService.instance
        return when (action) {
            "switch_last_app", "switch_app" -> {
                if (svc != null) {
                    svc.global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    delay(350)
                    svc.global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    ok("action" to "switched_last_app")
                } else if (rootReady()) {
                    RootOperation.parse("key_event", mapOf("key" to "APP_SWITCH"))?.let {
                        rootExecutor.run(it); delay(350); rootExecutor.run(it)
                    }
                    ok("action" to "switched_last_app_root")
                } else fail("Accessibility বা Root চালু নেই।")
            }
            "recents" -> {
                if (svc != null && svc.global(AccessibilityService.GLOBAL_ACTION_RECENTS)) ok("action" to "recents")
                else if (rootReady()) {
                    RootOperation.parse("key_event", mapOf("key" to "APP_SWITCH"))?.let { rootExecutor.run(it) }
                    ok("action" to "recents_root")
                } else fail("রিসেন্ট ট্যাব খোলা যায়নি।")
            }
            "split_screen" -> {
                if (svc != null && Build.VERSION.SDK_INT >= 24 && svc.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)) {
                    ok("action" to "split_screen")
                } else fail("স্প্লিট স্ক্রিন চালু করা যায়নি।")
            }
            "new_tab" -> {
                val tapped = svc?.let { it.tapByText("New tab", false) || it.tapByText("নতুন ট্যাব", false) || it.tapByText("+", false) } ?: false
                ok("action" to "new_tab", "tapped" to tapped)
            }
            "close_tab" -> {
                val tapped = svc?.let { it.tapByText("Close tab", false) || it.tapByText("ট্যাব বন্ধ", false) } ?: false
                ok("action" to "close_tab", "tapped" to tapped)
            }
            "next_tab" -> {
                val swiped = svc?.swipe("left") ?: false
                ok("action" to "next_tab", "swiped" to swiped)
            }
            "prev_tab" -> {
                val swiped = svc?.swipe("right") ?: false
                ok("action" to "prev_tab", "swiped" to swiped)
            }
            else -> fail("অজানা ট্যাব অ্যাকশন: $action")
        }
    }

    // ---------- Accessibility ----------

    private suspend fun accessibilityTool(name: String, args: JSONObject): JSONObject {
        val svc = JarvisAccessibilityService.instance ?: return fail(context.getString(R.string.a11y_not_enabled))
        return when (name) {
            "get_screen" -> {
                val nodes = svc.snapshot()
                if (nodes.isEmpty()) fail("স্ক্রিনের কিছু পড়া যায়নি (অ্যাপটি সুরক্ষিত হতে পারে; প্রয়োজনে Root টুল ব্যবহার করুন)।")
                else {
                    val arr = JSONArray()
                    nodes.forEach {
                        val o = JSONObject()
                            .put("index", it.index)
                            .put("tag", "#${it.index}")
                            .put("text", it.text)
                            .put("desc", it.desc)
                            .put("id", it.id)
                            .put("type", it.cls)
                            .put("clickable", it.clickable)
                            .put("editable", it.editable)
                            .put("scrollable", it.scrollable)
                        val b = it.bounds.split(',').mapNotNull { s -> s.toIntOrNull() }
                        if (b.size == 4) o.put("center", JSONArray().put((b[0] + b[2]) / 2).put((b[1] + b[3]) / 2))
                        arr.put(o)
                    }
                    ok(
                        "nodes" to arr,
                        "count" to nodes.size,
                        "indexed_summary" to svc.formatIndexedScreen(nodes)
                    )
                }
            }
            "look_at_screen" -> {
                val captured = svc.captureScreenJpeg(maxDim = 1024, quality = 70)
                if (captured != null) {
                    val (bmp, jpeg) = captured
                    ok(
                        "captured" to true,
                        "width" to (bmp?.width ?: 0),
                        "height" to (bmp?.height ?: 0),
                        "size_bytes" to jpeg.size,
                        "indexed_summary" to svc.formatIndexedScreen(svc.snapshot())
                    )
                } else {
                    val summary = svc.buildVisibleScreenSummary()
                    if (!summary.isNullOrBlank()) {
                        ok("captured" to false, "fallback_text" to summary)
                    } else {
                        fail("স্ক্রিনশট নেওয়া যায়নি (API < 30 বা সুরক্ষিত স্ক্রিন হতে পারে)।")
                    }
                }
            }
            "tap_index" -> {
                val index = args.optInt("index", -1)
                if (index <= 0) return fail("বৈধ #N index দিন (১ বা তার বেশি)।")
                val longPress = args.optBoolean("long_press", false)
                verified(svc) { svc.tapByIndex(index, longPress) }
            }
            "wait_for_screen_text" -> {
                val targetText = args.optString("text").trim()
                if (targetText.isEmpty()) return fail("অপেক্ষা করার জন্য text দিন।")
                val timeoutMs = (args.optDouble("timeout_seconds", 6.0) * 1000.0).toLong().coerceIn(500L, 15_000L)
                val res = svc.waitForScreenText(targetText, timeoutMs)
                if (res.found) {
                    ok(
                        "found" to true,
                        "matched_index" to (res.matchedIndex ?: -1),
                        "matched_tag" to (res.matchedIndex?.let { "#$it" } ?: ""),
                        "matched_text" to (res.matchedText ?: ""),
                        "elapsed_ms" to res.elapsedMs
                    )
                } else {
                    fail("'${targetText}' ${res.elapsedMs}ms অপেক্ষার পরও স্ক্রিনে আসেনি।")
                }
            }
            "tap_text", "long_press_text" -> {
                val label = args.optString("text").trim()
                if (label.isBlank()) return fail("text দেওয়া হয়নি।")
                val hashIndex = if (label.startsWith("#")) label.drop(1).toIntOrNull() else null
                if (hashIndex != null && hashIndex > 0) {
                    verified(svc) { svc.tapByIndex(hashIndex, longPress = name == "long_press_text") }
                } else {
                    verified(svc) { svc.tapByText(label, longPress = name == "long_press_text") }
                }
            }
            "tap_xy" -> {
                val x = args.optInt("x", -1)
                val y = args.optInt("y", -1)
                if (x < 0 || y < 0) return fail("x ও y দিন।")
                verified(svc) { svc.tapAt(x, y) }
            }
            "scroll" -> {
                val forward = args.optString("direction").lowercase() != "up"
                verified(svc) { svc.scroll(forward) }
            }
            "swipe" -> verified(svc) { svc.swipe(args.optString("direction").lowercase()) }
            "tap_send_button" -> tapSendButton(svc, args)
            "type_text" -> typeText(svc, args)
            "press_system" -> {
                val action = when (args.optString("button").lowercase()) {
                    "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                    "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                    "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                    else -> return fail("অজানা বোতাম।")
                }
                verified(svc) { svc.global(action) }
            }
            else -> fail("অজানা টুল: $name")
        }
    }

    // ---------- টানা স্ক্রল (Continuous Scroll Loop) ----------

    private suspend fun handleContinuousScroll(args: JSONObject): JSONObject {
        val action = args.optString("action", "start").trim().lowercase()
        val parsedDir = parseScrollDirection(args.optString("direction").takeIf { it.isNotBlank() })
        val parsedSpeed = parseScrollSpeed(args.optString("speed").takeIf { it.isNotBlank() })

        return when (action) {
            "stop", "pause", "halt" -> {
                val wasRunning = stopContinuousScroll("user_stop")
                ok(
                    "running" to false,
                    "was_running" to wasRunning,
                    "steps_completed" to continuousScrollSteps,
                    "reason" to "user_stop"
                )
            }
            "status" -> {
                ok(
                    "running" to isContinuousScrollActive,
                    "direction" to scrollDirection,
                    "speed" to scrollSpeedLevel.key,
                    "interval_ms" to scrollSpeedLevel.intervalMs,
                    "steps_completed" to continuousScrollSteps,
                    "last_stop_reason" to (lastScrollStopReason ?: "")
                )
            }
            "faster", "speed_up" -> {
                val next = scrollSpeedLevel.stepFaster()
                scrollSpeedLevel = next
                if (parsedDir != null) scrollDirection = parsedDir
                ok(
                    "running" to isContinuousScrollActive,
                    "direction" to scrollDirection,
                    "speed" to next.key,
                    "speed_label" to next.labelBn,
                    "interval_ms" to next.intervalMs
                )
            }
            "slower", "slow_down" -> {
                val next = scrollSpeedLevel.stepSlower()
                scrollSpeedLevel = next
                if (parsedDir != null) scrollDirection = parsedDir
                ok(
                    "running" to isContinuousScrollActive,
                    "direction" to scrollDirection,
                    "speed" to next.key,
                    "speed_label" to next.labelBn,
                    "interval_ms" to next.intervalMs
                )
            }
            "set_speed" -> {
                val target = parsedSpeed ?: return fail("বৈধ speed দিন: slow, normal, fast, অথবা faster/turbo।")
                scrollSpeedLevel = target
                if (parsedDir != null) scrollDirection = parsedDir
                ok(
                    "running" to isContinuousScrollActive,
                    "direction" to scrollDirection,
                    "speed" to target.key,
                    "speed_label" to target.labelBn,
                    "interval_ms" to target.intervalMs
                )
            }
            "start" -> {
                val hasA11y = JarvisAccessibilityService.instance != null
                if (!hasA11y && !rootReady()) {
                    return fail(context.getString(R.string.a11y_not_enabled))
                }
                if (parsedDir != null) scrollDirection = parsedDir
                if (parsedSpeed != null) scrollSpeedLevel = parsedSpeed

                if (isContinuousScrollActive) {
                    return ok(
                        "running" to true,
                        "updated" to true,
                        "direction" to scrollDirection,
                        "speed" to scrollSpeedLevel.key,
                        "speed_label" to scrollSpeedLevel.labelBn,
                        "interval_ms" to scrollSpeedLevel.intervalMs
                    )
                }

                continuousScrollSteps = 0
                lastScrollStopReason = null
                startContinuousScrollLoop()
                ok(
                    "running" to true,
                    "direction" to scrollDirection,
                    "speed" to scrollSpeedLevel.key,
                    "speed_label" to scrollSpeedLevel.labelBn,
                    "interval_ms" to scrollSpeedLevel.intervalMs,
                    "note" to "টানা স্ক্রল শুরু হয়েছে। থামতে 'থামো' বলো, বা স্ক্রিনের শেষ হলে নিজেই থামবে।"
                )
            }
            else -> fail("অজানা continuous_scroll অ্যাকশন: $action (ব্যবহার করুন start, stop, set_speed, faster, slower, অথবা status)")
        }
    }

    private fun startContinuousScrollLoop() {
        continuousScrollJob?.cancel()
        continuousScrollJob = scrollScope.launch {
            var unchangedCount = 0
            try {
                while (isActive && !_paused.value) {
                    val svc = JarvisAccessibilityService.instance
                    val dir = scrollDirection
                    val speed = scrollSpeedLevel
                    val gestureDir = scrollContentToGestureDirection(dir)

                    if (svc == null && !rootReady()) {
                        lastScrollStopReason = "accessibility_disconnected"
                        break
                    }

                    val before = svc?.signature()
                    var performed = false
                    if (svc != null) {
                        performed = svc.swipe(gestureDir, speed.gestureDurationMs)
                        if (!performed && (dir == "down" || dir == "up")) {
                            performed = svc.scroll(forward = dir == "down")
                        }
                    }
                    if (!performed && rootReady()) {
                        performed = performRootDirectionalSwipe(gestureDir, speed.gestureDurationMs.toInt())
                    }

                    if (!performed) {
                        unchangedCount++
                        if (unchangedCount >= 3) {
                            lastScrollStopReason = "action_failed"
                            break
                        }
                        delay(speed.intervalMs)
                        continue
                    }

                    continuousScrollSteps++
                    val settleMs = 220L.coerceAtMost(speed.intervalMs)
                    delay(settleMs)

                    if (svc != null && before != null && before != 0) {
                        val after = svc.signature()
                        if (after == before) {
                            unchangedCount++
                            if (unchangedCount >= MAX_UNCHANGED_SCROLLS) {
                                lastScrollStopReason = "screen_end"
                                break
                            }
                        } else {
                            unchangedCount = 0
                        }
                    } else {
                        unchangedCount = 0
                    }

                    val remaining = (speed.intervalMs - settleMs).coerceAtLeast(80L)
                    delay(remaining)
                }
            } finally {
                if (continuousScrollJob === coroutineContext[Job]) {
                    continuousScrollJob = null
                }
                if (_label.value?.startsWith("টানা স্ক্রল") == true) {
                    _label.value = null
                }
            }
        }
    }

    private suspend fun performRootDirectionalSwipe(gestureDir: String, durationMs: Int): Boolean {
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val op = when (gestureDir) {
            "up" -> RootOperation.RootSwipe(w / 2, (h * 0.75f).toInt(), w / 2, (h * 0.25f).toInt(), durationMs)
            "down" -> RootOperation.RootSwipe(w / 2, (h * 0.25f).toInt(), w / 2, (h * 0.75f).toInt(), durationMs)
            "left" -> RootOperation.RootSwipe((w * 0.8f).toInt(), h / 2, (w * 0.2f).toInt(), h / 2, durationMs)
            "right" -> RootOperation.RootSwipe((w * 0.2f).toInt(), h / 2, (w * 0.8f).toInt(), h / 2, durationMs)
            else -> return false
        }
        return rootExecutor.run(op).ok
    }

    // ---------- ডেডিকেটেড Send বাটন ট্যাপ ও যাচাই ----------

    private suspend fun tapSendButton(svc: JarvisAccessibilityService, args: JSONObject): JSONObject {
        val verifyText = args.optString("verify_text").trim()
        val before = svc.signature()
        val sendBtn = svc.findSendButton()
            ?: return fail("স্ক্রিনে কোনো Send/পাঠান বাটন খুঁজে পাওয়া যায়নি। get_screen বা look_at_screen দেখে index/xy দিয়ে ট্যাপ করো।")

        var clicked = sendBtn.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        var sendMethod = if (clicked) "action_click" else "none"
        delay(650)

        var verified = if (verifyText.isNotEmpty()) {
            svc.verifyMessageSent(verifyText)
        } else {
            svc.signature() != before
        }

        // প্রথম চেষ্টায় নিশ্চিত না হলে পুনরায় খুঁজে ম্যানুয়াল gesture ট্যাপ / root_tap চালাও
        if (!verified) {
            val retryBtn = svc.findSendButton() ?: sendBtn
            val gestureTapped = svc.tapSendButtonByGesture(retryBtn)
            if (gestureTapped) {
                clicked = true
                sendMethod = "gesture_tap_retry"
                delay(700)
                verified = if (verifyText.isNotEmpty()) svc.verifyMessageSent(verifyText) else svc.signature() != before
            }
            if (!verified && rootReady()) {
                val r = android.graphics.Rect()
                retryBtn.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    val rt = rootExecutor.run(RootOperation.RootTap(r.centerX(), r.centerY()))
                    if (rt.ok) {
                        clicked = true
                        sendMethod = "root_tap_retry"
                        delay(700)
                        verified = if (verifyText.isNotEmpty()) svc.verifyMessageSent(verifyText) else svc.signature() != before
                    }
                }
            }
        }

        val pairs = mutableListOf<Pair<String, Any?>>(
            "button_found" to true,
            "clicked" to clicked,
            "send_verified" to verified,
            "send_method" to sendMethod,
            "screen_changed" to (svc.signature() != before)
        )
        if (!verified) {
            pairs.add("warning" to "Send বাটন চাপার পরও মেসেজ যাওয়া নিশ্চিত হয়নি। কখনো বলবে না 'পাঠিয়ে দিয়েছি'; স্ক্রিন দেখে আবার চেষ্টা করো বা ব্যবহারকারীকে সত্য বলো।")
        }
        return ok(*pairs.toTypedArray())
    }

    /** কাজ চালিয়ে স্ক্রিনের স্বাক্ষর আগে-পরে মিলিয়ে ফলাফল জানায়। */
    private suspend fun verified(svc: JarvisAccessibilityService, action: suspend () -> Boolean): JSONObject {
        val before = svc.signature()
        if (!action()) return fail("কাজটি করা যায়নি (এলিমেন্ট পাওয়া যায়নি বা Android অনুমতি দেয়নি)।")
        delay(700)
        return ok("screen_changed" to (svc.signature() != before))
    }

    private suspend fun typeText(svc: JarvisAccessibilityService, args: JSONObject): JSONObject {
        val text = args.optString("text")
        if (text.isEmpty()) return fail("text দেওয়া হয়নি।")
        val submit = args.optBoolean("submit", false)
        val before = svc.signature()
        var allowPassword = false
        var verification = JarvisAccessibilityService.TypeVerification(JarvisAccessibilityService.TypeResult.NO_FIELD)
        for (attempt in 0 until 6) {
            verification = svc.typeTextVerified(text, allowPassword)
            if (verification.result == JarvisAccessibilityService.TypeResult.PASSWORD_BLOCKED) {
                if (!confirm("একটি পাসওয়ার্ড ঘরে লেখা হবে। অনুমতি দেবেন?")) return fail("ব্যবহারকারী অনুমতি দেননি।")
                allowPassword = true
                verification = svc.typeTextVerified(text, true)
            }
            if (verification.result != JarvisAccessibilityService.TypeResult.NO_FIELD) break
            delay(400)
        }
        when (verification.result) {
            JarvisAccessibilityService.TypeResult.OK -> {}
            JarvisAccessibilityService.TypeResult.NO_FIELD -> return fail("কোনো লেখার ঘর পাওয়া যায়নি। আগে ঘরটিতে ট্যাপ করুন।")
            else -> return fail("লেখা যায়নি।")
        }
        var submitted = false
        var sendVerified = false
        var sendMethod = "none"
        if (submit) {
            delay(300)
            // ১. প্রথম চেষ্টা: সেন্ড বাটনে ACTION_CLICK, না পেলে IME Enter
            val sendBtn = svc.findSendButton()
            if (sendBtn != null) {
                submitted = sendBtn.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                if (submitted) sendMethod = "action_click"
            } else {
                submitted = svc.imeEnter()
                if (submitted) sendMethod = "ime_enter"
            }

            // ২. প্রকৃত যাচাই (অন্ধের মতো sendVerified=true নয়!)
            delay(650)
            sendVerified = svc.verifyMessageSent(text)

            // ৩. না গিয়ে থাকলে নতুন করে সেন্ড বাটন খুঁজে ম্যানুয়াল gesture ট্যাপ / রুট ট্যাপ করো
            if (!sendVerified) {
                val retryBtn = svc.findSendButton()
                if (retryBtn != null) {
                    val tapped = svc.tapSendButtonByGesture(retryBtn)
                    if (tapped) {
                        submitted = true
                        sendMethod = "gesture_tap_retry"
                        delay(700)
                        sendVerified = svc.verifyMessageSent(text)
                    }
                    if (!sendVerified && rootReady()) {
                        val r = android.graphics.Rect()
                        retryBtn.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0) {
                            val rt = rootExecutor.run(RootOperation.RootTap(r.centerX(), r.centerY()))
                            if (rt.ok) {
                                submitted = true
                                sendMethod = "root_tap_retry"
                                delay(700)
                                sendVerified = svc.verifyMessageSent(text)
                            }
                        }
                    }
                } else if (!submitted && rootReady()) {
                    RootOperation.parse("key_event", mapOf("key" to "ENTER"))?.let {
                        submitted = rootExecutor.run(it).ok
                        if (submitted) {
                            sendMethod = "root_enter"
                            delay(650)
                            sendVerified = svc.verifyMessageSent(text)
                        }
                    }
                }
            }
        }
        delay(350)
        val pairs = mutableListOf<Pair<String, Any?>>(
            "typed" to true,
            "verified_text" to verification.currentFieldText,
            "text_matched" to verification.textMatched,
            "submitted" to submitted,
            "send_verified" to sendVerified,
            "send_method" to sendMethod,
            "screen_changed" to (svc.signature() != before)
        )
        if (submit && !sendVerified) {
            pairs.add("warning" to "মেসেজটি এখনো পাঠানো নিশ্চিত হয়নি — ইনপুট ঘরে লেখা রয়ে থাকতে পারে। কখনো বলবে না 'পাঠিয়ে দিয়েছি'; আগে Send/পাঠান বাটন ট্যাপ করে নিশ্চিত করো বা ব্যবহারকারীকে সত্য বলো।")
        }
        return ok(*pairs.toTypedArray())
    }

    // ---------- অ্যাপ/লিংক ----------

    private suspend fun rootReady(): Boolean =
        store.rootEnabled && (rootChecker.status == RootStatus.GRANTED || rootChecker.check().status == RootStatus.GRANTED)

    private suspend fun openUrl(raw: String): JSONObject {
        val url = RootOperation.normalizeUrl(raw)
        if (!(url.startsWith("https://") || url.startsWith("http://"))) return fail("শুধু http/https লিংক খোলা যায়।")
        val svc = JarvisAccessibilityService.instance
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val before = svc?.signature()
        var started = try { (svc ?: context).startActivity(intent); true } catch (e: Exception) { false }
        delay(1800)
        var changed = svc?.let { it.signature() != before } ?: started
        if ((!started || !changed) && rootReady()) {
            RootOperation.parse("open_url", mapOf("url" to url))?.let { started = rootExecutor.run(it).ok }
            delay(1800)
            changed = svc?.let { it.signature() != before } ?: started
        }
        return if (started) ok("opened" to url, "screen_changed" to changed) else fail("লিংক খোলা যায়নি।")
    }

    private suspend fun openApp(query: String): JSONObject {
        if (query.isBlank()) return fail("অ্যাপের নাম দেওয়া হয়নি।")
        val aliases = expandAppQueryAliases(query)
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolvedList = pm.queryIntentActivities(launcher, 0)
            .map { it to it.loadLabel(pm).toString() }

        val match = aliases.firstNotNullOfOrNull { alias ->
            resolvedList.firstOrNull { it.second.equals(alias, true) }
                ?: resolvedList.firstOrNull { it.second.startsWith(alias, true) }
                ?: resolvedList.firstOrNull { it.second.contains(alias, true) }
        }

        val svc = JarvisAccessibilityService.instance
        val before = svc?.signature()

        if (match == null) {
            if (isSettingsAlias(query)) {
                val settingsIntent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = try { (svc ?: context).startActivity(settingsIntent); true } catch (_: Throwable) { false }
                if (opened) {
                    delay(1200)
                    val changed = svc?.let { it.signature() != before } ?: true
                    return ok("opened" to "Settings", "screen_changed" to changed)
                }
            }
            return fail("\"$query\" নামের অ্যাপ পাওয়া যায়নি।")
        }

        val pkg = match.first.activityInfo.packageName
        val intent = pm.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return fail("অ্যাপটি খোলা যায়নি।")
        var started = try { (svc ?: context).startActivity(intent); true } catch (_: Throwable) { false }
        delay(1500)
        var changed = svc?.let { it.signature() != before } ?: started
        if ((!started || !changed) && rootReady()) {
            RootOperation.parse("launch_app", mapOf("package" to pkg))?.let { started = rootExecutor.run(it).ok }
            delay(1500)
            changed = svc?.let { it.signature() != before } ?: started
        }
        return if (started) ok("opened" to match.second, "screen_changed" to changed) else fail("Android অ্যাপ খুলতে দেয়নি।")
    }

    private fun setVolume(percent: Int): JSONObject {
        if (percent !in 0..100) return fail("০ থেকে ১০০ এর মধ্যে দিন।")
        return try {
            val am = context.getSystemService(AudioManager::class.java)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (percent * max / 100.0).roundToInt(), 0)
            ok("percent" to percent)
        } catch (e: Exception) {
            fail("ভলিউম বদলানো যায়নি।")
        }
    }

    // ---------- হাই-লেভেল Root ----------

    private suspend fun rootTool(name: String, args: JSONObject): JSONObject {
        if (!store.rootEnabled) return fail("সেটিংসে Root ব্যবহার বন্ধ আছে। Accessibility দিয়ে চেষ্টা করুন।")
        if (!rootReady()) return fail("Root পাওয়া যায়নি বা অনুমতি নেই। Accessibility দিয়ে চেষ্টা করুন।")
        val (op, map) = when (name) {
            "wifi_connect" -> "wifi_connect" to mapOf(
                "ssid" to args.optString("ssid"),
                "security" to args.optString("security", "wpa2"),
                "password" to args.optString("password"),
            )
            "set_toggle" -> ("set_" + args.optString("name")) to mapOf("enabled" to args.optBoolean("enabled").toString())
            "set_brightness" -> "set_brightness" to mapOf("level" to args.optInt("level", -1).toString())
            "key_event" -> "key_event" to mapOf("key" to args.optString("key"))
            "force_stop_app" -> "force_stop" to mapOf("package" to args.optString("package"))
            "clear_app_cache" -> "clear_cache" to mapOf("package" to args.optString("package", "all"))
            "root_tap" -> "root_tap" to mapOf("x" to args.optInt("x", -1).toString(), "y" to args.optInt("y", -1).toString())
            "root_swipe" -> "root_swipe" to mapOf(
                "x1" to args.optInt("x1", -1).toString(),
                "y1" to args.optInt("y1", -1).toString(),
                "x2" to args.optInt("x2", -1).toString(),
                "y2" to args.optInt("y2", -1).toString(),
                "duration" to args.optInt("duration", 300).toString(),
            )
            "root_type" -> "root_text" to mapOf("text" to args.optString("text"))
            "take_screenshot" -> "take_screenshot" to emptyMap()
            "power_control" -> "power_control" to mapOf("mode" to args.optString("mode"))
            "run_root_shell" -> "custom_shell" to mapOf("command" to args.optString("command"))
            else -> {
                val kind = args.optString("kind")
                val kOp = when (kind) {
                    "apps" -> "list_user_apps"
                    "perf" -> "system_perf"
                    else -> "battery_info"
                }
                kOp to emptyMap<String, String>()
            }
        }
        val parsed = RootOperation.parse(op, map) ?: return fail("অনুমোদিত নয় এমন অপারেশন বা অবৈধ আর্গুমেন্ট।")
        val needsPrompt = parsed.requiresConfirmation && (!store.autoApproveRoot || op == "power_control")
        if (needsPrompt && !confirm("Root দিয়ে: ${parsed.describeBn()}। অনুমতি দেবেন?")) {
            return fail("ব্যবহারকারী অনুমতি দেননি।")
        }
        val r = rootExecutor.run(parsed)
        return JSONObject().put("ok", r.ok).put("exit_code", r.exitCode).put("output", r.output).apply {
            if (!r.ok) put("error", r.error)
        }
    }

    enum class ScrollSpeed(
        val key: String,
        val intervalMs: Long,
        val gestureDurationMs: Long,
        val labelBn: String
    ) {
        SLOW("slow", 1_600L, 480L, "ধীরে"),
        NORMAL("normal", 1_050L, 350L, "স্বাভাবিক"),
        FAST("fast", 580L, 260L, "দ্রুত"),
        TURBO("faster", 320L, 200L, "খুব দ্রুত");

        fun stepFaster(): ScrollSpeed = when (this) {
            SLOW -> NORMAL
            NORMAL -> FAST
            FAST -> TURBO
            TURBO -> TURBO
        }

        fun stepSlower(): ScrollSpeed = when (this) {
            TURBO -> FAST
            FAST -> NORMAL
            NORMAL -> SLOW
            SLOW -> SLOW
        }
    }

    companion object {
        internal const val MAX_UNCHANGED_SCROLLS = 3

        internal fun computeEffectivePaused(userPaused: Boolean, accessLocked: Boolean): Boolean =
            userPaused || accessLocked

        internal fun parseScrollDirection(raw: String?): String? {
            val d = raw?.trim()?.lowercase(java.util.Locale.ROOT) ?: return null
            return when {
                d in setOf("down", "bottom", "below", "নিচে", "নিচের দিকে", "নিচের দিক", "নিচ") -> "down"
                d in setOf("up", "top", "above", "উপরে", "উপরের দিকে", "উপরের দিক", "উপর") -> "up"
                d in setOf("left", "বামে", "বাম দিকে", "বাম দিক", "বাম") -> "left"
                d in setOf("right", "ডানে", "ডান দিকে", "ডান দিক", "ডান") -> "right"
                else -> null
            }
        }

        /**
         * ব্যবহারকারীর কাঙ্ক্ষিত দিক (যেদিকে কনটেন্টে যেতে চায়) থেকে আঙুলের সোয়াইপের দিক বের করে।
         * যেমন "down" (নিচের দিক যেতে) -> আঙুল উপরে সোয়াইপ হবে ("up")।
         */
        internal fun scrollContentToGestureDirection(contentDir: String): String = when (contentDir) {
            "down" -> "up"
            "up" -> "down"
            "right" -> "left"
            "left" -> "right"
            else -> "up"
        }

        internal fun parseScrollSpeed(raw: String?): ScrollSpeed? {
            val s = raw?.trim()?.lowercase(java.util.Locale.ROOT) ?: return null
            return when (s) {
                "slow", "ধীরে", "আস্তে" -> ScrollSpeed.SLOW
                "normal", "medium", "স্বাভাবিক", "মাঝারি" -> ScrollSpeed.NORMAL
                "fast", "দ্রুত", "তাড়াতাড়ি", "তাড়াতাড়ি" -> ScrollSpeed.FAST
                "faster", "turbo", "very_fast", "খুব দ্রুত", "সবচেয়ে দ্রুত" -> ScrollSpeed.TURBO
                else -> null
            }
        }

        private val EN_STOP_REGEX = Regex("\\b(stop|pause|halt)\\b", RegexOption.IGNORE_CASE)
        private val BN_STOP_PHRASES = listOf(
            "থামো", "থামাও", "থামান", "থামবে", "বন্ধ করো", "বন্ধ কর", "স্ক্রল থাম",
            "স্ক্রল বন্ধ", "আর না", "যথেষ্ট"
        )

        internal fun isStopScrollCommand(text: String): Boolean {
            val clean = text.trim()
            if (clean.isEmpty()) return false
            if (clean == "থাম") return true
            if (BN_STOP_PHRASES.any { clean.contains(it) }) return true
            return EN_STOP_REGEX.containsMatchIn(clean)
        }

        private val APP_ALIASES: Map<String, List<String>> = mapOf(
            "সেটিং" to listOf("Settings", "সেটিংস"),
            "সেটিংস" to listOf("Settings", "সেটিংস"),
            "setting" to listOf("Settings"),
            "settings" to listOf("Settings"),
            "হোয়াটসঅ্যাপ" to listOf("WhatsApp"),
            "হোয়াটসঅ্যাপ" to listOf("WhatsApp"),
            "হোয়াটস অ্যাপ" to listOf("WhatsApp"),
            "whatsapp" to listOf("WhatsApp"),
            "ইউটিউব" to listOf("YouTube"),
            "ফেসবুক" to listOf("Facebook"),
            "ক্রোম" to listOf("Chrome"),
            "ক্যামেরা" to listOf("Camera"),
            "ফোন" to listOf("Phone", "Dialer"),
            "ডায়ালার" to listOf("Phone", "Dialer"),
            "ডায়ালার" to listOf("Phone", "Dialer"),
            "মেসেজ" to listOf("Messages"),
            "গ্যালারি" to listOf("Gallery", "Photos"),
            "ফাইল" to listOf("Files", "File Manager"),
            "প্লে স্টোর" to listOf("Play Store", "Google Play Store"),
            "ক্যালকুলেটর" to listOf("Calculator"),
            "ঘড়ি" to listOf("Clock"),
            "ঘড়ি" to listOf("Clock")
        )

        internal fun expandAppQueryAliases(rawQuery: String): List<String> {
            val q = rawQuery.trim()
            if (q.isEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            out += q
            val lower = q.lowercase(java.util.Locale.ROOT)
            APP_ALIASES[lower]?.let { out.addAll(it) }
            APP_ALIASES.forEach { (k, vals) ->
                if (lower.contains(k)) out.addAll(vals)
            }
            return out.toList()
        }

        internal fun isSettingsAlias(rawQuery: String): Boolean {
            val lower = rawQuery.trim().lowercase(java.util.Locale.ROOT)
            return lower.contains("সেটিং") || lower == "setting" || lower == "settings"
        }

        private val LABELS = mapOf(
            "call_phone" to "কল করছি…",
            "run_phone_mission" to "স্বয়ংক্রিয় মিশন চালাচ্ছি…",
            "play_song" to "গান বাজাচ্ছি…",
            "control_tab" to "ট্যাব বদলাচ্ছি…",
            "get_screen" to "স্ক্রিন দেখছি…",
            "look_at_screen" to "ভিশন দিয়ে স্ক্রিন দেখছি…",
            "wait_for_screen_text" to "পেজ লোডের অপেক্ষায়…",
            "tap_index" to "ট্যাপ করছি…", "tap_text" to "ট্যাপ করছি…", "long_press_text" to "ট্যাপ করছি…", "tap_xy" to "ট্যাপ করছি…",
            "recall_memory" to "স্মৃতি খুঁজছি…",
            "scroll" to "স্ক্রল করছি…", "swipe" to "সোয়াইপ করছি…",
            "continuous_scroll" to "টানা স্ক্রল করছি…",
            "tap_send_button" to "সেন্ড বাটন চাপছি…",
            "type_text" to "লিখছি…", "press_system" to "বোতাম চাপছি…",
            "open_app" to "অ্যাপ খুলছি…", "open_url" to "লিংক খুলছি…", "wait" to "অপেক্ষা করছি…",
            "set_volume" to "ভলিউম বদলাচ্ছি…",
            "wifi_connect" to "Wi-Fi সংযোগ করছি…", "set_toggle" to "সেটিংস বদলাচ্ছি…",
            "set_brightness" to "উজ্জ্বলতা বদলাচ্ছি…", "key_event" to "বোতাম চাপছি…",
            "force_stop_app" to "অ্যাপ বন্ধ করছি…", "clear_app_cache" to "র‍্যাম ও ক্যাশ পরিষ্কার করছি…",
            "root_tap" to "রুট ট্যাপ করছি…", "root_swipe" to "রুট সোয়াইপ করছি…", "root_type" to "রুট টাইপ করছি…",
            "take_screenshot" to "স্ক্রিনশট নিচ্ছি…", "power_control" to "পাওয়ার কমান্ড চালাচ্ছি…",
            "run_root_shell" to "রুট শেল চালাচ্ছি…", "root_info" to "তথ্য পড়ছি…",
        )
    }
}
