package com.anas.ai.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.anas.ai.AnasApp
import com.anas.ai.vision.VisionFrameEncoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * ব্যবহারকারীর স্পষ্ট অনুমতিতে (Android Settings থেকে চালু করা) দৃশ্যমান স্ক্রিন পড়া ও কাজ করা।
 * সব অ্যাপের সব UI দেখা যায় না (FLAG_SECURE, কাস্টম রেন্ডারিং, গেম ইত্যাদি) — সেক্ষেত্রে ব্যর্থতা জানানো হয়।
 * এখান থেকেই ভাসমান ম্যাস্কট/নিশ্চিতকরণ overlay দেখানো হয় (TYPE_ACCESSIBILITY_OVERLAY — আলাদা অনুমতি লাগে না)।
 */
class JarvisAccessibilityService : AccessibilityService() {

    data class UiNode(
        val text: String,
        val desc: String,
        val id: String,
        val cls: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val bounds: String,
        val index: Int = 0,
    )

    data class WaitTextResult(
        val found: Boolean,
        val matchedIndex: Int?,
        val matchedText: String?,
        val elapsedMs: Long,
        val nodes: List<UiNode>,
    )

    enum class TypeResult { OK, NO_FIELD, PASSWORD_BLOCKED, FAILED }

    data class TypeVerification(
        val result: TypeResult,
        val currentFieldText: String = "",
        val textMatched: Boolean = false
    )

    enum class SendStatus {
        VERIFIED_SUCCESS,
        ATTEMPTED_UNCERTAIN,
        TEXT_ENTERED_BUTTON_NOT_FOUND,
        TARGET_APP_MISMATCH,
        NO_INPUT_FIELD,
        FAILED
    }

    data class SendOutcome(
        val status: SendStatus,
        val details: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    private var overlay: OverlayController? = null

    // Track foreground app and duration
    @Volatile var currentForegroundPackage: String? = null
        private set
    @Volatile var foregroundPackageStartTime: Long = System.currentTimeMillis()
        private set

    // WhatsApp Continuous Conversation Agent UI Observer (Step 2)
    @Volatile var chatObserver: com.anas.ai.messaging.agent.WhatsAppChatUiObserver? = null

    private val indexedBounds = java.util.concurrent.ConcurrentHashMap<Int, Rect>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        try {
            val app = application as AnasApp
            overlay = OverlayController(this, app.engine, app).also { it.start() }
        } catch (_: Exception) { /* overlay ছাড়াও সার্ভিস কাজ করবে */ }
        try {
            val app = application as? AnasApp
            val obs = app?.messagingManager?.conversationManager?.chatObserver
            if (obs != null) {
                chatObserver = obs
            }
        } catch (_: Throwable) {}
        try {
            (application as? AnasApp)?.callingAgentManager?.attachAccessibilityService(this)
        } catch (_: Throwable) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrBlank() && pkg != currentForegroundPackage) {
                currentForegroundPackage = pkg
                foregroundPackageStartTime = System.currentTimeMillis()
                chatObserver?.currentForegroundPackage = pkg
            }
        }
        try {
            chatObserver?.onAccessibilityEvent(event)
        } catch (_: Throwable) {
            // সেফটি গার্ড: কোনো অপ্রত্যাশিত ত্রুটিতে অ্যাক্সেসিবিলিটি সার্ভিস বিঘ্নিত হবে না
        }
        try {
            (application as? AnasApp)?.callingAgentManager?.onAccessibilityEvent(event, this)
        } catch (_: Throwable) {}
    }
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        instance = null
        overlay?.stop()
        overlay = null
        try {
            chatObserver?.stopObserving()
        } catch (_: Throwable) {}
        try {
            (application as? AnasApp)?.callingAgentManager?.attachAccessibilityService(null)
        } catch (_: Throwable) {}
        chatObserver = null
    }

    // ---------- পড়া ----------

    fun snapshot(max: Int = 80): List<UiNode> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = ArrayList<UiNode>()
        walk(root, out, max)
        indexedBounds.clear()
        out.forEach { n ->
            val parts = n.bounds.split(',').mapNotNull { it.toIntOrNull() }
            if (parts.size == 4) {
                indexedBounds[n.index] = Rect(parts[0], parts[1], parts[2], parts[3])
            }
        }
        return out
    }

    private fun walk(node: AccessibilityNodeInfo, out: MutableList<UiNode>, max: Int) {
        if (out.size >= max) return
        if (node.isVisibleToUser) {
            val text = if (node.isPassword) "[গোপন]" else node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26 && text.isBlank()) node.hintText?.toString().orEmpty() else ""
            val interesting = text.isNotBlank() || desc.isNotBlank() || hint.isNotBlank() || node.isClickable || node.isEditable
            if (interesting) {
                val r = Rect()
                node.getBoundsInScreen(r)
                val nextIdx = out.size + 1
                out.add(
                    UiNode(
                        (text.ifBlank { hint }).take(120), desc.take(120), node.viewIdResourceName.orEmpty(),
                        node.className?.toString()?.substringAfterLast('.').orEmpty(),
                        node.isClickable, node.isEditable, node.isScrollable,
                        "${r.left},${r.top},${r.right},${r.bottom}",
                        index = nextIdx,
                    ),
                )
            }
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, out, max) }
    }

    fun signature(): Int = snapshot(200).hashCode()

    /**
     * API 30+ (Android 11+) ডিভাইসে দৃশ্যমান স্ক্রিনের একটি JPEG স্ন্যাপশট ও প্রিভিউ Bitmap ক্যাপচার করে।
     * `FLAG_SECURE` বা পুরনো API (< 30)-এর ক্ষেত্রে `null` ফেরত দেয়।
     */
    suspend fun captureScreenJpeg(
        maxDim: Int = VisionFrameEncoder.DEFAULT_STILL_MAX_DIM,
        quality: Int = VisionFrameEncoder.DEFAULT_JPEG_QUALITY
    ): Pair<Bitmap?, ByteArray>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hwBuffer = screenshot.hardwareBuffer
                            var hwBmp: Bitmap? = null
                            try {
                                hwBmp = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                val softBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                                if (softBmp != null) {
                                    val jpeg = VisionFrameEncoder.encodeBitmapToJpeg(
                                        softBmp,
                                        maxDim = maxDim,
                                        quality = quality
                                    )
                                    if (cont.isActive) cont.resume(softBmp to jpeg) else softBmp.recycle()
                                } else if (cont.isActive) {
                                    cont.resume(null)
                                }
                            } catch (_: Throwable) {
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                hwBmp?.recycle()
                                hwBuffer.close()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    /** স্ক্রিনশট সম্ভব না হলে দৃশ্যমান UI নোডের টেক্সট সারাংশ তৈরি করে। */
    fun buildVisibleScreenSummary(maxNodes: Int = 60): String? {
        val nodes = snapshot(maxNodes)
        if (nodes.isEmpty()) return null
        val lines = nodes.mapNotNull { n ->
            val label = n.text.ifBlank { n.desc }.trim()
            label.takeIf { it.isNotEmpty() }
        }.distinct().take(35)
        return if (lines.isEmpty()) null else lines.joinToString("\n")
    }

    // ---------- ট্যাপ/স্ক্রল ----------

    private fun findTarget(label: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val matches = root.findAccessibilityNodeInfosByText(label).filter { it.isVisibleToUser }
        if (matches.isEmpty()) return null
        return matches.firstOrNull {
            it.text?.toString().equals(label, true) || it.contentDescription?.toString().equals(label, true)
        } ?: matches.first()
    }

    private fun clickableAncestor(start: AccessibilityNodeInfo, longPress: Boolean): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = start
        while (n != null) {
            if (if (longPress) n.isLongClickable else n.isClickable) return n
            n = n.parent
        }
        return null
    }

    fun tapByText(label: String, longPress: Boolean): Boolean {
        val target = findTarget(label) ?: return false
        val clickable = clickableAncestor(target, longPress) ?: return false
        return clickable.performAction(
            if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK,
        )
    }

    /** `#N` ইনডেক্স দিয়ে স্ক্রিনের নির্দিষ্ট এলিমেন্টে ট্যাপ বা লং-প্রেস করে। */
    suspend fun tapByIndex(index: Int, longPress: Boolean = false): Boolean {
        if (index <= 0) return false
        var rect = indexedBounds[index]
        if (rect == null) {
            snapshot()
            rect = indexedBounds[index]
        }
        rect ?: return false
        val cx = rect.centerX()
        val cy = rect.centerY()
        if (cx < 0 || cy < 0) return false
        if (!longPress) {
            return tapAt(cx, cy)
        }
        val p = Path().apply { moveTo(cx.toFloat(), cy.toFloat()) }
        return dispatch(p, 650)
    }

    /** নির্দিষ্ট লেখা স্ক্রিনে আসা পর্যন্ত ডায়নামিক পোলিং ওয়েট করে। */
    suspend fun waitForScreenText(
        query: String,
        timeoutMs: Long = 6_000L,
        pollIntervalMs: Long = 350L
    ): WaitTextResult {
        val clean = query.trim()
        val t0 = SystemClock.elapsedRealtime()
        val deadline = t0 + timeoutMs.coerceIn(500L, 15_000L)
        while (true) {
            val nodes = snapshot(100)
            val hit = nodes.firstOrNull { n ->
                n.text.contains(clean, ignoreCase = true) || n.desc.contains(clean, ignoreCase = true)
            }
            val elapsed = SystemClock.elapsedRealtime() - t0
            if (hit != null) {
                val matchedLabel = hit.text.ifBlank { hit.desc }
                return WaitTextResult(true, hit.index, matchedLabel, elapsed, nodes)
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                return WaitTextResult(false, null, null, elapsed, nodes)
            }
            delay(pollIntervalMs)
        }
    }

    fun scroll(forward: Boolean): Boolean {
        val node = rootInActiveWindow?.let { findScrollable(it) } ?: return false
        return node.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
        )
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            findScrollable(c)?.let { return it }
        }
        return null
    }

    // ---------- জেসচার (স্থানাঙ্ক) ----------

    private suspend fun dispatch(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!accepted && cont.isActive) cont.resume(false)
    }

    suspend fun tapAt(x: Int, y: Int): Boolean =
        dispatch(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 60)

    /** direction = আঙুল যেদিকে সরে: up/down/left/right */
    suspend fun swipe(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val p = Path()
        when (direction) {
            "up" -> { p.moveTo(w / 2, h * 0.75f); p.lineTo(w / 2, h * 0.25f) }
            "down" -> { p.moveTo(w / 2, h * 0.25f); p.lineTo(w / 2, h * 0.75f) }
            "left" -> { p.moveTo(w * 0.8f, h / 2); p.lineTo(w * 0.2f, h / 2) }
            "right" -> { p.moveTo(w * 0.2f, h / 2); p.lineTo(w * 0.8f, h / 2) }
            else -> return false
        }
        return dispatch(p, 350)
    }

    // ---------- টাইপ ----------

    /** পাসওয়ার্ড ফিল্ডে লিখতে [allowPassword] true লাগে; কল করার আগে ব্যবহারকারীর সম্মতি নিতে হবে। */
    fun typeText(text: String, allowPassword: Boolean): TypeResult =
        typeTextVerified(text, allowPassword).result

    /** ইনপুট ফিল্ড খুঁজে ফোকাস করে টাইপ করে এবং ফিল্ডের টেক্সট আপডেট হয়েছে কি না যাচাই করে। */
    fun typeTextVerified(text: String, allowPassword: Boolean): TypeVerification {
        val root = rootInActiveWindow ?: return TypeVerification(TypeResult.NO_FIELD)
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: findEditable(root)
            ?: return TypeVerification(TypeResult.NO_FIELD)
        if (field.isPassword && !allowPassword) return TypeVerification(TypeResult.PASSWORD_BLOCKED)
        field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return TypeVerification(TypeResult.FAILED)
        }
        val readBack = field.text?.toString().orEmpty()
        val matched = readBack == text || readBack.contains(text)
        return TypeVerification(TypeResult.OK, currentFieldText = readBack, textMatched = matched)
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if ((node.isEditable || node.className?.toString()?.contains("EditText", true) == true) && node.isVisibleToUser) {
            return node
        }
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            findEditable(c)?.let { return it }
        }
        return null
    }

    /** `#N` ইনডেক্স, রোল ট্যাগ (`[editable]`, `[clickable]`, `[scrollable]`), `text`, `desc` ও `resourceId` সহ পাঠযোগ্য সারাংশ। */
    fun formatIndexedScreen(nodes: List<UiNode>): String =
        nodes.take(45).joinToString("\n") { n ->
            val tags = buildList {
                if (n.editable) add("editable")
                if (n.clickable) add("clickable")
                if (n.scrollable) add("scrollable")
            }.joinToString(",")
            val tagPart = if (tags.isNotEmpty()) " [$tags]" else ""
            val resId = n.id.substringAfterLast('/').takeIf { it.isNotBlank() }?.let { " id=\"$it\"" }.orEmpty()
            val tPart = if (n.text.isNotBlank()) " text=\"${n.text}\"" else ""
            val dPart = if (n.desc.isNotBlank()) " desc=\"${n.desc}\"" else ""
            "#${n.index} [${n.cls}]$tagPart$tPart$dPart$resId (${n.bounds})"
        }

    /** কীবোর্ডের Enter/Search (Android 11+)। */
    fun imeEnter(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val f = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    // ---------- নিরাপদ মেসেজ সেন্ড ও ভেরিফিকেশন ----------

    private val sendKeywords = listOf(
        "send", "send message", "পাঠান", "সেন্ড", "submit", "পোস্ট", "post", "reply"
    )

    private val sendIdPatterns = listOf(
        "send", "send_button", "button_send", "composer_send", "send_btn", "msg_send", "action_send", "send_message", "send_icon"
    )

    /**
     * সক্রিয় উইন্ডো থেকে বা নির্দিষ্ট নোড থেকে সেন্ড বাটন খুঁজে বের করে।
     * ইমেজভিউ বা লেবেলের জন্য ক্লিকেবল প্যারেন্ট খোঁজে।
     */
    fun findSendButton(root: AccessibilityNodeInfo? = rootInActiveWindow): AccessibilityNodeInfo? {
        if (root == null) return null
        return searchSendNode(root)
    }

    private fun searchSendNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()

        val idMatches = sendIdPatterns.any { pattern ->
            viewId.endsWith(":id/$pattern") || viewId.contains("/$pattern") || viewId.endsWith("_$pattern")
        }
        val textMatches = sendKeywords.any { kw ->
            desc == kw || desc.startsWith("$kw ") || text == kw
        }

        if (idMatches || textMatches) {
            val clickable = clickableAncestor(node, false) ?: node.takeIf { it.isClickable }
            if (clickable != null && clickable.isEnabled) {
                return clickable
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = searchSendNode(child)
            if (found != null) return found
        }
        return null
    }

    /**
     * টেক্সট টাইপ করে সেন্ড বোতামে ট্যাপ করে এবং ফলাফল প্রমাণসহ যাচাই করে।
     */
    suspend fun typeAndSendMessage(
        text: String,
        targetPackage: String? = null,
        allowPassword: Boolean = false
    ): SendOutcome {
        val root = rootInActiveWindow ?: return SendOutcome(SendStatus.FAILED, "Active window root node is null")

        // ১. টার্গেট অ্যাপ যাচাই (যদি দেওয়া থাকে)
        if (targetPackage != null) {
            val currentPkg = root.packageName?.toString()
            if (currentPkg != targetPackage) {
                return SendOutcome(
                    SendStatus.TARGET_APP_MISMATCH,
                    "Target app mismatch: expected $targetPackage, but active is $currentPkg"
                )
            }
        }

        // ২. এডিটেবল টেক্সট ফিল্ড খুঁজে বের করা
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: findEditable(root)
            ?: return SendOutcome(SendStatus.NO_INPUT_FIELD, "No editable input field found on screen")

        if (field.isPassword && !allowPassword) {
            return SendOutcome(SendStatus.FAILED, "Password field blocked without explicit authorization")
        }

        // ৩. টেক্সট ফিল্ডে ফোকাস ও লেখা
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val textSet = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!textSet) {
            return SendOutcome(SendStatus.FAILED, "Accessibility ACTION_SET_TEXT returned false")
        }

        delay(250)

        // ৪. সেন্ড বোতাম খোঁজা
        val refreshedRoot = rootInActiveWindow ?: root
        val sendBtn = findSendButton(refreshedRoot)

        if (sendBtn == null) {
            // IME Enter চেষ্টা করা
            val imeSent = imeEnter()
            if (imeSent) {
                delay(400)
                return SendOutcome(SendStatus.ATTEMPTED_UNCERTAIN, "Text entered; IME Enter fallback sent (Send button not found)")
            }
            return SendOutcome(SendStatus.TEXT_ENTERED_BUTTON_NOT_FOUND, "Text was entered into field, but Send button could not be identified")
        }

        // ৫. সেন্ড বোতামে ক্লিক
        val clicked = sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!clicked) {
            return SendOutcome(SendStatus.FAILED, "Failed to perform click on Send button")
        }

        // ৬. ফলাফল প্রমাণসহ যাচাই (Field cleared or message node appeared)
        delay(600)
        val postRoot = rootInActiveWindow
        if (postRoot != null) {
            val postField = postRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                ?: findEditable(postRoot)
            val postFieldText = postField?.text?.toString().orEmpty()

            // ফিল্ড ফাঁকা হওয়া সেন্ড সফল হওয়ার নির্ভরযোগ্য প্রমাণ
            if (postField == null || postFieldText.isBlank() || !postFieldText.contains(text)) {
                return SendOutcome(SendStatus.VERIFIED_SUCCESS, "Verified: Input field cleared after Send action")
            }

            // অথবা চ্যাটে মেসেজটি উপস্থিত থাকা
            val matchingNodes = postRoot.findAccessibilityNodeInfosByText(text)
            if (matchingNodes.any { it != postField }) {
                return SendOutcome(SendStatus.VERIFIED_SUCCESS, "Verified: Sent message appears in chat view")
            }
        }

        return SendOutcome(SendStatus.ATTEMPTED_UNCERTAIN, "Send button clicked, but field-cleared verification was inconclusive")
    }

    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
    }
}
