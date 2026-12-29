package com.anas.ai.automation

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.core.AssistantEngine
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Confirmation
import com.anas.ai.core.Role
import com.anas.ai.pet.HolographicPetView
import com.anas.ai.pet.PetAnimState
import com.anas.ai.pet.PetInteractionPanel
import com.anas.ai.pet.PetMiniGameEngine
import com.anas.ai.pet.PetMoodEngine
import com.anas.ai.pet.PetPreferences
import com.anas.ai.pet.PetSettings
import com.anas.ai.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * আপগ্রেডেড ANAS AI হোলোগ্রাফিক ফ্লোটিং পেট ওভারলে কন্ট্রোলার।
 *
 * - বিদ্যমান TYPE_ACCESSIBILITY_OVERLAY আর্কিটেকচার অক্ষুণ্ণ রাখে (নতুন পারমিশন লাগে না)।
 * - ড্র্যাগিং, লং-প্রেস ড্র্যাগ, ডাবল-ট্যাপ স্পেশাল রিঅ্যাকশন, স্ক্রিন বাউন্ডারি ক্ল্যাম্পিং ও অটো এজ-স্ন্যাপ।
 * - ট্যাপে প্রিমিয়াম গ্লাসমরফিজম ইন্টারঅ্যাকশন প্যানেল (মুড, ড্যান্স, কথা, আদর, জোক, ৫টি মিনি গেম, সেটিংস)।
 * - বিদ্যমান AssistantEngine-এর state/level/confirmation/messages-এর সাথে সরাসরি সিঙ্কড।
 */
class OverlayController(
    private val svc: AccessibilityService,
    private val engine: AssistantEngine,
    private val app: AnasApp,
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dm = svc.resources.displayMetrics
    private val mainHandler = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun dpf(v: Float) = v * dm.density

    private val petPrefs = PetPreferences.getInstance(svc)
    private val miniGames = PetMiniGameEngine()

    private var bubble: LinearLayout? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var petView: HolographicPetView? = null
    private var chip: TextView? = null
    private var stopBtn: TextView? = null
    private var speechToast: TextView? = null
    private var minimizedPill: TextView? = null
    private var interactionPanel: PetInteractionPanel? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var confirmPanel: LinearLayout? = null
    private var edgeSnapAnimator: ValueAnimator? = null

    private var label: String? = null
    private var lastUserText: String? = null
    private var temporaryReaction: PetAnimState? = null
    private var lastInteractionMs: Long = System.currentTimeMillis()
    private var clearReactionRunnable: Runnable? = null
    private var hideToastRunnable: Runnable? = null
    private var idleCheckRunnable: Runnable? = null
    private var activeSizeDp: Int = petPrefs.current.petSize.dp
    private var hasConfirmation: Boolean = false
    private var currentAnimState: PetAnimState = PetAnimState.IDLE

    fun start() {
        // ভিসিবিলিটি: পেট চালু থাকলে এবং অ্যাপের বাইরে থাকলে দেখায় (ডিফল্টে অ্যাক্টিভ সেশনে; showWhenOffline অন থাকলে সবসময়)
        scope.launch {
            combine(engine.state, app.appVisible, petPrefs.settings) { s, visible, prefs ->
                prefs.enabled && !visible && (s != AssistantState.OFFLINE || prefs.showWhenOffline)
            }
                .distinctUntilChanged()
                .collect { shouldShow ->
                    if (shouldShow) {
                        if (petPrefs.current.isMinimized) showMinimizedPill() else showBubble()
                    } else {
                        closeInteractionPanel(immediate = true)
                        hideBubble()
                        hideMinimizedPill()
                    }
                }
        }

        // সেটিংস পরিবর্তন (সাইজ, পার্টিকেল, মিনিমাইজ, রিডিউসড মোশন, মুড) রিয়েল-টাইমে প্রয়োগ
        scope.launch {
            petPrefs.settings.collect { s ->
                applySettingsToViews(s)
                refreshPetState()
            }
        }

        // বিদ্যমান ভয়েস অ্যাসিস্ট্যান্ট লাইফসাইকেল সিঙ্ক
        scope.launch {
            engine.state.collect {
                lastInteractionMs = System.currentTimeMillis()
                updateChipAndStop()
                refreshPetState()
            }
        }
        scope.launch {
            engine.level.collect { lvl ->
                petView?.audioLevel = lvl
                interactionPanel?.syncState(currentAnimState, lvl)
            }
        }
        scope.launch {
            engine.repo.messages.collect { msgs ->
                lastUserText = msgs.lastOrNull { it.role == Role.USER }?.text
                refreshPetState()
            }
        }
        scope.launch {
            engine.coordinator.actionLabel.collect {
                label = it
                updateChipAndStop()
            }
        }
        scope.launch {
            combine(engine.confirmation, app.appVisible) { c, visible -> if (visible) null else c }
                .distinctUntilChanged()
                .collect { conf ->
                    hasConfirmation = conf != null
                    if (conf != null) closeInteractionPanel(immediate = true)
                    showConfirmationPanel(conf)
                    refreshPetState()
                }
        }

        scheduleIdleCheck()
    }

    fun stop() {
        clearReactionRunnable?.let { mainHandler.removeCallbacks(it) }
        hideToastRunnable?.let { mainHandler.removeCallbacks(it) }
        idleCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        scope.cancel()
        closeInteractionPanel(immediate = true)
        hideBubble()
        hideMinimizedPill()
        showConfirmationPanel(null)
    }

    private fun scheduleIdleCheck() {
        idleCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                refreshPetState()
                mainHandler.postDelayed(this, IDLE_CHECK_INTERVAL_MS)
            }
        }
        idleCheckRunnable = r
        mainHandler.postDelayed(r, IDLE_CHECK_INTERVAL_MS)
    }

    private fun applySettingsToViews(s: PetSettings) {
        val pv = petView
        if (pv != null) {
            pv.showParticles = s.showParticles
            pv.reducedMotion = s.reducedMotion
            if (activeSizeDp != s.petSize.dp) {
                activeSizeDp = s.petSize.dp
                pv.layoutParams = (pv.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    width = dp(activeSizeDp)
                    height = dp(activeSizeDp)
                }
                bubbleLp?.let { lp ->
                    clampLayoutParams(lp, dp(activeSizeDp), dp(activeSizeDp + 34))
                    bubble?.let { root -> runCatching { wm.updateViewLayout(root, lp) } }
                }
            }
        }
        // মিনিমাইজ টগল হ্যান্ডল
        val visibleOutside = s.enabled && !app.appVisible.value &&
            (engine.state.value != AssistantState.OFFLINE || s.showWhenOffline)
        if (visibleOutside) {
            if (s.isMinimized && bubble != null) {
                closeInteractionPanel(immediate = true)
                hideBubble()
                showMinimizedPill()
            } else if (!s.isMinimized && minimizedPill != null) {
                hideMinimizedPill()
                showBubble()
            }
        }
    }

    private fun refreshPetState() {
        val isIdleTimedOut = (System.currentTimeMillis() - lastInteractionMs) > IDLE_TIMEOUT_MS
        val next = PetMoodEngine.resolveAnimState(
            assistantState = engine.state.value,
            settings = petPrefs.current,
            temporaryReaction = temporaryReaction,
            lastUserText = lastUserText,
            isIdleTimedOut = isIdleTimedOut,
            hasConfirmationActive = hasConfirmation
        )
        currentAnimState = next
        petView?.animState = next
        interactionPanel?.syncState(next, engine.level.value)
        updateChipAndStop()
    }

    private fun triggerTemporaryReaction(state: PetAnimState, durationMs: Long, speechText: String? = null) {
        lastInteractionMs = System.currentTimeMillis()
        temporaryReaction = state
        clearReactionRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            temporaryReaction = null
            refreshPetState()
        }
        clearReactionRunnable = r
        mainHandler.postDelayed(r, durationMs)
        refreshPetState()
        if (!speechText.isNullOrBlank()) {
            showSpeechToast(speechText)
        }
    }

    private fun params(w: Int, h: Int, gravity: Int, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { this.gravity = gravity }

    private fun pill(color: Int, radius: Int = 24, strokeColor: Int = 0x55BAE6FD) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radius.toFloat())
        setStroke(dp(1), strokeColor)
    }

    private fun stateText(s: AssistantState) = svc.getString(
        when (s) {
            AssistantState.OFFLINE -> R.string.status_offline
            AssistantState.CONNECTING -> R.string.status_connecting
            AssistantState.LISTENING -> R.string.status_listening
            AssistantState.THINKING -> R.string.status_thinking
            AssistantState.SPEAKING -> R.string.status_speaking
        },
    )

    private fun updateChipAndStop() {
        val st = engine.state.value
        chip?.text = when {
            label != null -> label
            st != AssistantState.OFFLINE -> stateText(st)
            else -> currentAnimState.labelBn
        }
        stopBtn?.visibility = if (st != AssistantState.OFFLINE) View.VISIBLE else View.GONE
    }

    private fun showSpeechToast(text: String) {
        val tv = speechToast ?: return
        hideToastRunnable?.let { mainHandler.removeCallbacks(it) }
        tv.text = text.take(90)
        tv.visibility = View.VISIBLE
        tv.alpha = 0f
        tv.animate().alpha(1f).setDuration(150L).start()
        val hide = Runnable {
            tv.animate().alpha(0f).setDuration(180L).withEndAction { tv.visibility = View.GONE }.start()
        }
        hideToastRunnable = hide
        mainHandler.postDelayed(hide, 3_600L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val prefs = petPrefs.current
        activeSizeDp = prefs.petSize.dp
        val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        lp.x = if (prefs.savedX >= 0) prefs.savedX else dp(14)
        lp.y = if (prefs.savedY >= 0) prefs.savedY else dp(180)
        clampLayoutParams(lp, dp(activeSizeDp), dp(activeSizeDp + 44))

        val toast = TextView(svc).apply {
            setTextColor(0xFF0F172A.toInt())
            textSize = 11f
            maxWidth = dp(170)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = pill(0xF0FFFFFF.toInt(), 14, 0x8838BDF8.toInt())
            visibility = View.GONE
        }

        val m = HolographicPetView(svc).apply {
            animState = currentAnimState
            audioLevel = engine.level.value
            showParticles = prefs.showParticles
            reducedMotion = prefs.reducedMotion
            showHologramBase = true
        }

        val c = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 10.5f
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = pill(0xDD0B1530.toInt(), 12, 0x6638BDF8)
        }
        val stop = TextView(svc).apply {
            text = "■"
            setTextColor(Color.WHITE)
            textSize = 10.5f
            gravity = Gravity.CENTER
            background = pill(0xFFF43F5E.toInt(), 12, 0x55FFFFFF)
            visibility = if (engine.state.value != AssistantState.OFFLINE) View.VISIBLE else View.GONE
            setOnClickListener { engine.stopSession() }
        }
        val row = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(c)
            addView(stop, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(4) })
        }

        val petFrame = FrameLayout(svc).apply {
            addView(m, FrameLayout.LayoutParams(dp(activeSizeDp), dp(activeSizeDp)))
        }
        val root = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(toast, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(2) })
            addView(petFrame)
            addView(row)
        }

        var dragStartX = 0f
        var dragStartY = 0f
        var originX = 0
        var originY = 0
        var isDragging = false

        val gestureDetector = GestureDetector(svc, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!isDragging) {
                    toggleInteractionPanel()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isDragging) {
                    val (msg, state) = PetMoodEngine.pickDoubleTapReaction()
                    root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    triggerTemporaryReaction(state, 4_200L, msg)
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                petView?.isLifted = true
                isDragging = true
            }
        })

        root.setOnTouchListener { _, e ->
            gestureDetector.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeSnapAnimator?.cancel()
                    dragStartX = e.rawX
                    dragStartY = e.rawY
                    originX = lp.x
                    originY = lp.y
                    isDragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - dragStartX).toInt()
                    val dy = (e.rawY - dragStartY).toInt()
                    if (!isDragging && (abs(dx) > dp(8) || abs(dy) > dp(8))) {
                        isDragging = true
                        petView?.isLifted = true
                    }
                    if (isDragging) {
                        lp.x = originX + dx
                        lp.y = originY + dy
                        clampLayoutParams(lp, root.width.takeIf { it > 0 } ?: dp(activeSizeDp), root.height.takeIf { it > 0 } ?: dp(activeSizeDp))
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    petView?.isLifted = false
                    if (isDragging) {
                        val vw = root.width.takeIf { it > 0 } ?: dp(activeSizeDp)
                        if (petPrefs.current.autoEdgeSnap) {
                            animateEdgeSnap(root, lp, vw)
                        } else {
                            petPrefs.update { it.copy(savedX = lp.x, savedY = lp.y) }
                        }
                    }
                    isDragging = false
                }
            }
            true
        }

        try {
            wm.addView(root, lp)
            bubble = root
            bubbleLp = lp
            petView = m
            chip = c
            stopBtn = stop
            speechToast = toast
            updateChipAndStop()
            refreshPetState()
        } catch (_: Exception) {}
    }

    private fun animateEdgeSnap(view: View, lp: WindowManager.LayoutParams, viewWidth: Int) {
        val margin = dp(10)
        val maxX = (dm.widthPixels - viewWidth - margin).coerceAtLeast(margin)
        val targetX = if (lp.x + viewWidth / 2 < dm.widthPixels / 2) margin else maxX
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(view, lp) }
            }
            start()
        }
        petPrefs.update { it.copy(savedX = targetX, savedY = lp.y) }
    }

    private fun clampLayoutParams(lp: WindowManager.LayoutParams, viewWidth: Int, viewHeight: Int) {
        val minY = dp(32)
        val maxY = (dm.heightPixels - viewHeight - dp(48)).coerceAtLeast(minY)
        val maxX = (dm.widthPixels - viewWidth - dp(4)).coerceAtLeast(dp(4))
        lp.x = lp.x.coerceIn(dp(4), maxX)
        lp.y = lp.y.coerceIn(minY, maxY)
    }

    private fun hideBubble() {
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        petView?.pauseAnimation()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        bubbleLp = null
        petView = null
        chip = null
        stopBtn = null
        speechToast = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showMinimizedPill() {
        if (minimizedPill != null) return
        val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
        lp.x = dp(6)
        lp.y = if (petPrefs.current.savedY >= 0) petPrefs.current.savedY else dp(200)
        val pillView = TextView(svc).apply {
            text = "🐾"
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xE622D3EE.toInt(), 0xE66366F1.toInt())
            ).apply {
                cornerRadius = dpf(24f)
                setStroke(dp(1), 0xCCFFFFFF.toInt())
            }
            setOnClickListener {
                petPrefs.update { it.copy(isMinimized = false) }
            }
        }
        runCatching {
            wm.addView(pillView, lp)
            minimizedPill = pillView
        }
    }

    private fun hideMinimizedPill() {
        minimizedPill?.let { runCatching { wm.removeView(it) } }
        minimizedPill = null
    }

    private fun toggleInteractionPanel() {
        if (interactionPanel != null) {
            closeInteractionPanel(immediate = false)
            return
        }
        openInteractionPanel()
    }

    private fun openInteractionPanel() {
        if (interactionPanel != null) return
        lastInteractionMs = System.currentTimeMillis()
        val panel = PetInteractionPanel(
            context = svc,
            prefs = petPrefs,
            games = miniGames,
            onTriggerReaction = { state, durationMs, msg ->
                triggerTemporaryReaction(state, durationMs, msg)
            },
            onTalkWithPet = { openChat ->
                closeInteractionPanel(immediate = false)
                if (engine.state.value == AssistantState.OFFLINE) {
                    engine.startSession()
                }
                if (openChat) openApp()
            },
            onMinimize = {
                closeInteractionPanel(immediate = true)
                petPrefs.update { it.copy(isMinimized = true) }
            },
            onHidePet = {
                closeInteractionPanel(immediate = true)
                petPrefs.update { it.copy(enabled = false) }
            },
            onResetPosition = {
                petPrefs.resetPosition()
                val root = bubble
                val lp = bubbleLp
                if (root != null && lp != null) {
                    lp.x = dp(14)
                    lp.y = dp(180)
                    runCatching { wm.updateViewLayout(root, lp) }
                }
            },
            onFocusNeeded = { needsFocus ->
                val lp = panelLp ?: return@PetInteractionPanel
                val view = interactionPanel?.root ?: return@PetInteractionPanel
                lp.flags = (if (needsFocus) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                runCatching { wm.updateViewLayout(view, lp) }
            },
            onClose = { closeInteractionPanel(immediate = false) }
        )

        val panelWidth = (dm.widthPixels * 0.90f).toInt().coerceAtMost(dp(360))
        val lp = params(panelWidth, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        try {
            wm.addView(panel.root, lp)
            interactionPanel = panel
            panelLp = lp
            panel.syncState(currentAnimState, engine.level.value)
            panel.showAnimated()
        } catch (_: Exception) {
            panel.release()
        }
    }

    private fun closeInteractionPanel(immediate: Boolean) {
        val panel = interactionPanel ?: return
        if (immediate) {
            panel.release()
            runCatching { wm.removeView(panel.root) }
            interactionPanel = null
            panelLp = null
        } else {
            interactionPanel = null
            panelLp = null
            panel.hideAnimated {
                panel.release()
                runCatching { wm.removeView(panel.root) }
            }
        }
    }

    private fun showConfirmationPanel(c: Confirmation?) {
        confirmPanel?.let { runCatching { wm.removeView(it) } }
        confirmPanel = null
        if (c == null) return
        val msg = TextView(svc).apply { text = c.message; setTextColor(Color.WHITE); textSize = 15f }
        fun btn(text: String, color: Int, result: Boolean) = TextView(svc).apply {
            this.text = text; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = pill(color, 20)
            setOnClickListener { c.result.complete(result) }
        }
        val buttons = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            addView(btn(svc.getString(R.string.conf_cancel), 0x33FFFFFF, false))
            addView(btn(svc.getString(R.string.conf_allow), 0xFF6366F1.toInt(), true),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        }
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = pill(0xF2101A33.toInt(), 22)
            addView(msg)
            addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        val lp = params((dm.widthPixels * 0.9f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.y = dp(96)
        runCatching { wm.addView(card, lp); confirmPanel = card }
    }

    private fun openApp() {
        runCatching {
            svc.startActivity(Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        private const val IDLE_TIMEOUT_MS = 120_000L // ২ মিনিট নিষ্ক্রিয় থাকলে Idle / রাতে Sleepy
        private const val IDLE_CHECK_INTERVAL_MS = 30_000L
    }
}
