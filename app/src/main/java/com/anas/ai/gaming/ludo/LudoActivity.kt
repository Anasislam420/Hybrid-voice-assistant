package com.anas.ai.gaming.ludo

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Personality
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.PersonalityAvatarHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * ANAS AI লুডো গেম স্ক্রিন — স্থির (No-ScrollView) রয়াল-ব্লু ও সোনালি ক্লাসিক লেআউট।
 *
 * সমাধান:
 * - ScrollView সম্পূর্ণ সরানো হয়েছে; WindowInsets দিয়ে সিস্টেম নেভিগেশন বারের নিচে কিছু ঢাকা পড়ে না।
 * - সব প্লেয়ার প্যানেল সমান ও নির্দিষ্ট উচ্চতার, top-aligned; খালি আসন INVISIBLE (GONE নয়)।
 * - বর্গাকার বোর্ড প্রায় পুরো প্রস্থ জুড়ে (দুপাশে ৪dp), ছোট ফোনে আগে ফাঁকা জায়গা ও প্যানেল ছোট হয়।
 * - মানুষ খেলোয়াড় কখনো কথার জন্য আটকাবে না (শুধু গুটি/ছক্কার অ্যানিমেশনটুকু ছাড়া)।
 * - AI-এর দানে স্বাধীন সর্বোচ্চ ৩ সেকেন্ড অপেক্ষা (`aiTurnSeq` দিয়ে ডাবল চাল অসম্ভব)।
 *   সময় পেরোলেও চলতি কথা কাটে না — খেলা স্বাভাবিকভাবে এগিয়ে যায়।
 */
class LudoActivity : AppCompatActivity() {

    private val engine by lazy { (application as AnasApp).engine }
    private val storage by lazy { LudoStorage(this) }
    private val rules = LudoRulesEngine()
    private val aiEngine = LudoAiEngine(rules)
    private val reactionThrottle = LudoReactionThrottle()
    private lateinit var liveVoice: LudoLiveVoiceEngine
    private lateinit var soundManager: LudoSoundManager
    private lateinit var animController: LudoAnimationController

    private lateinit var rootColumn: LinearLayout
    private lateinit var boardView: LudoBoardView
    private lateinit var confettiView: LudoConfettiView
    private lateinit var tvOfflineBanner: TextView
    private lateinit var tvSpeechBubble: TextView
    private lateinit var btnSkipSpeech: TextView
    private lateinit var micLiveBanner: LinearLayout
    private lateinit var micLiveDot: TextView
    private var micPulseAnimator: ObjectAnimator? = null
    private lateinit var topPanelsRow: LinearLayout
    private lateinit var bottomPanelsRow: LinearLayout
    private val playerPanels = LinkedHashMap<LudoColor, LudoPlayerPanelView>()
    private lateinit var btnVoiceToggle: TextView
    private lateinit var btnBanterToggle: TextView
    private lateinit var btnPushToTalk: TextView

    private var gameState: LudoGameState? = null
    private var aiTurnJob: Job? = null
    private var postMoveJob: Job? = null
    private val aiTurnSeq = AtomicLong(0L)
    private var pausedWakeWordByGame = false
    private var isRollingAnim = false
    private var isCompactScreen = false
    private var liveBadgeLabel: String = "প্রস্তুত"
    private var lastSpeechText: String = "ছক্কায় ট্যাপ করে খেলা শুরু করুন!"

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startOneShotLiveMic()
        else Toast.makeText(this, "ভয়েস আড্ডার জন্য মাইক্রোফোন অনুমতি দিন", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)

        // গেমে ঢুকলে সাধারণ ভয়েস সেশন ও wake word বিরতি নেবে
        if (engine.state.value != AssistantState.OFFLINE) {
            engine.stopSession()
        }
        if (engine.store.wakeWordEnabled && !engine.wakeWordPausedForCall.value) {
            engine.pauseWakeWordForCall()
            pausedWakeWordByGame = true
        }

        soundManager = LudoSoundManager(this, storage)

        liveVoice = LudoLiveVoiceEngine(
            http = engine.http,
            apiKeyProvider = { engine.store.apiKey },
            modelProvider = { engine.store.model },
            voiceEnabledProvider = { storage.voiceEnabled },
            banterLevelProvider = { storage.banterLevel },
            humanNameProvider = {
                gameState?.activeSeats?.firstOrNull { it.type == SeatType.HUMAN }?.displayName ?: "খেলোয়াড়"
            },
            onStatusChanged = { label, _ ->
                liveBadgeLabel = label
            },
            onBubbleAdded = { speaker, text, accent, _, _ ->
                showSpeechBubble(speaker, text, accent)
            },
            onMicStateChanged = { listening ->
                updateMicUi(listening)
            },
            onNotice = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() },
            onHistoryUpdated = { snapshot ->
                storage.saveChatHistory(snapshot)
            },
            onAiSpeakingChanged = { speaking ->
                soundManager.duckedForAiSpeech = speaking
            },
            onActiveSpeakerChanged = { speakerLabel ->
                if (!speakerLabel.isNullOrBlank()) {
                    if (::btnSkipSpeech.isInitialized) btnSkipSpeech.visibility = View.VISIBLE
                    if (::tvSpeechBubble.isInitialized && speakerLabel.endsWith("…")) {
                        showSpeechBubble("", speakerLabel, 0xFF1C2140.toInt())
                    }
                } else {
                    if (::btnSkipSpeech.isInitialized) btnSkipSpeech.visibility = View.GONE
                }
            }
        )

        lifecycleScope.launch {
            liveVoice.isBusyFlow.collect { busy ->
                if (::btnSkipSpeech.isInitialized) {
                    btnSkipSpeech.visibility = if (busy && !liveVoice.isMicActive()) View.VISIBLE else View.GONE
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@LudoActivity)
            }
        })

        setContentView(buildContentView())
        animController = LudoAnimationController(boardView, soundManager, rules)
        refreshControlLabels()
        updateOfflineBanner()

        val saved = storage.loadGame()
        if (saved != null && saved.phase != TurnPhase.GAME_OVER) {
            AlertDialog.Builder(this)
                .setTitle("চলমান খেলা পাওয়া গেছে")
                .setMessage("আগের লুডো ম্যাচটি কি চালু রাখবেন?")
                .setPositiveButton("চালু করুন") { _, _ -> startWithState(saved, isResume = true) }
                .setNegativeButton("নতুন ম্যাচ") { _, _ ->
                    storage.clearSavedGame()
                    showSeatSetupDialog()
                }
                .setCancelable(false)
                .show()
        } else {
            showSeatSetupDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::soundManager.isInitialized) soundManager.resumeAll()
    }

    override fun onPause() {
        cancelAllTurnTimers()
        if (::animController.isInitialized) animController.cancelAll()
        if (::soundManager.isInitialized) {
            soundManager.duckedForAiSpeech = false
            soundManager.pauseAll()
        }
        if (::liveVoice.isInitialized) {
            liveVoice.stopMic(sendEndSignal = false)
            liveVoice.skipCurrentSpeech()
            storage.saveChatHistory(liveVoice.snapshotHistory())
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopMicPulse()
        cancelAllTurnTimers()
        if (::confettiView.isInitialized) confettiView.stop()
        if (::animController.isInitialized) animController.cancelAll()
        if (::soundManager.isInitialized) soundManager.release()
        if (::liveVoice.isInitialized) {
            storage.saveChatHistory(liveVoice.snapshotHistory())
            liveVoice.release()
        }
        if (pausedWakeWordByGame) {
            engine.resumeWakeWordAfterCall()
            pausedWakeWordByGame = false
        }
        super.onDestroy()
    }

    private fun cancelAllTurnTimers() {
        aiTurnSeq.incrementAndGet()
        aiTurnJob?.cancel()
        aiTurnJob = null
        postMoveJob?.cancel()
        postMoveJob = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun buildContentView(): View {
        val dm = resources.displayMetrics
        val density = dm.density
        val heightDp = dm.heightPixels / density
        isCompactScreen = heightDp < 720f

        val outer = FrameLayout(this).apply {
            background = LudoRoyalBackgroundDrawable()
        }

        // স্থির (No ScrollView) ফুল-স্ক্রিন কলাম — System Bars ইনসেট নিরাপদ
        rootColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(if (isCompactScreen) 4 else 8), dp(4), dp(if (isCompactScreen) 6 else 10))
        }

        ViewCompat.setOnApplyWindowInsetsListener(outer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val padTop = bars.top + dp(if (isCompactScreen) 4 else 6)
            val padBot = bars.bottom + dp(if (isCompactScreen) 6 else 10)
            rootColumn.setPadding(bars.left + dp(4), padTop, bars.right + dp(4), padBot)
            recalcFixedBoardSize(bars.top + bars.bottom + bars.left + bars.right, bars.left + bars.right, bars.top + bars.bottom)
            insets
        }

        val headerH = dp(if (isCompactScreen) 38 else 42)
        val panelH = dp(if (isCompactScreen) 74 else 84)
        val rowGap = dp(if (isCompactScreen) 4 else 6)
        val speechH = dp(if (isCompactScreen) 48 else 54)
        val bottomBarH = dp(if (isCompactScreen) 50 else 56)

        // ১. হেডার (৩টি নেভি-সোনালি পিল)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        val btnBack = makeNavyGoldPill("←", minW = dp(58), minH = headerH, textSp = 17f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            GlassNavHelper.finishWithTransition(this)
        }
        val titlePill = makeNavyGoldPill("লুডো জোন", minW = dp(112), minH = headerH, textSp = 14.5f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            Toast.makeText(this, "লাইভ স্ট্যাটাস: $liveBadgeLabel", Toast.LENGTH_SHORT).show()
        }
        val btnSettings = makeNavyGoldPill("⚙", minW = dp(58), minH = headerH, textSp = 17f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            showSettingsMenuDialog()
        }
        header.addView(btnBack, LinearLayout.LayoutParams(-2, headerH))
        header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        header.addView(titlePill, LinearLayout.LayoutParams(-2, headerH))
        header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        header.addView(btnSettings, LinearLayout.LayoutParams(-2, headerH))
        rootColumn.addView(header, LinearLayout.LayoutParams(-1, headerH))

        // অফলাইন বার্তা (স্থির ছোট ফ্লোটিং স্ট্রিপ হিসেবে বোর্ডের ওপর নয়, হেডারের নিচে GONE/VISIBLE)
        tvOfflineBanner = TextView(this).apply {
            text = "ইন্টারনেট নেই — লাইভ আড্ডা বন্ধ, তবে খেলা স্বাভাবিকভাবে চলবে।"
            setTextColor(0xFFFDE68A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xB30A1D47.toInt())
                cornerRadius = dpf(10f)
            }
            visibility = View.GONE
        }

        // ২. উপরের ২ কোণের প্লেয়ার প্যানেল (সবুজ ও হলুদ — নির্দিষ্ট উচ্চতা, top-aligned)
        topPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(4), 0, dp(4), 0)
        }
        rootColumn.addView(topPanelsRow, LinearLayout.LayoutParams(-1, panelH).apply { topMargin = rowGap })

        // ৩. বর্গাকার ক্লাসিক বোর্ড (প্রস্থ প্রায় পুরো স্ক্রিন, দুপাশে ৪dp)
        val initialBoardPx = computeBoardSize(dm.widthPixels, dm.heightPixels, 0, dp(48) + dp(24))
        boardView = LudoBoardView(this).apply {
            onTokenTapped = { tokenId -> handleHumanTokenTap(tokenId) }
            onInvalidTokenTapped = { soundManager.play(LudoSoundEffect.INVALID_MOVE) }
        }
        rootColumn.addView(
            boardView,
            LinearLayout.LayoutParams(initialBoardPx, initialBoardPx).apply {
                topMargin = rowGap
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        // ৪. নিচের ২ কোণের প্লেয়ার প্যানেল (লাল ও নীল — নির্দিষ্ট উচ্চতা, top-aligned)
        bottomPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(4), 0, dp(4), 0)
        }
        rootColumn.addView(bottomPanelsRow, LinearLayout.LayoutParams(-1, panelH).apply { topMargin = rowGap })

        // ৫. স্পিচ বাবল সারি (২ লাইনের জায়গা আগে থেকেই নির্ধারিত; "কথা স্কিপ" শুধু AI বলার সময়)
        val speechRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        tvSpeechBubble = TextView(this).apply {
            text = lastSpeechText
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompactScreen) 11.8f else 12.4f)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            minLines = 2
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpf(16f)
            }
            setOnClickListener {
                soundManager.play(LudoSoundEffect.BUTTON_CLICK)
                showGameChatHistoryDialog()
            }
        }
        AnasTheme.applyBengaliSafeTypography(tvSpeechBubble, 1.10f)
        btnSkipSpeech = makeNavyGoldPill("কথা স্কিপ", minW = dp(74), minH = dp(38), textSp = 11f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            liveVoice.skipCurrentSpeech()
            btnSkipSpeech.visibility = View.GONE
            gameState?.let {
                renderGameState(it)
                maybeScheduleAiTurn(it)
            }
        }.apply {
            visibility = View.GONE
        }
        speechRow.addView(tvSpeechBubble, LinearLayout.LayoutParams(0, speechH, 1f))
        speechRow.addView(btnSkipSpeech, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6) })
        rootColumn.addView(speechRow, LinearLayout.LayoutParams(-1, speechH).apply { topMargin = rowGap })

        // স্পেসার (সব স্ক্রিনে নিচের বার স্থিরভাবে নিচে রাখার জন্য)
        rootColumn.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))

        // ৬. নিচের স্থির বোতাম বার: ভয়েস অন/অফ | বড় মাইক (মাঝখানে) | খোঁচা
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        btnVoiceToggle = makeNavyGoldPill("ভয়েস: অন", minW = dp(86), minH = dp(42), textSp = 12f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            storage.voiceEnabled = !storage.voiceEnabled
            if (!storage.voiceEnabled) liveVoice.onVoiceMuted()
            refreshControlLabels()
        }
        btnPushToTalk = makeNavyGoldPill("🎙 মাইক", minW = dp(104), minH = bottomBarH, textSp = 14f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            if (liveVoice.isMicActive()) {
                liveVoice.stopMic()
                return@makeNavyGoldPill
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startOneShotLiveMic()
            } else {
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        btnBanterToggle = makeNavyGoldPill("খোঁচা: হালকা", minW = dp(88), minH = dp(42), textSp = 12f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            val next = when (storage.banterLevel) {
                BanterLevel.OFF -> BanterLevel.LIGHT
                BanterLevel.LIGHT -> BanterLevel.SPICY
                BanterLevel.SPICY -> BanterLevel.OFF
            }
            storage.banterLevel = next
            if (next == BanterLevel.OFF) liveVoice.onVoiceMuted()
            refreshControlLabels()
        }
        bottomBar.addView(btnVoiceToggle, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        bottomBar.addView(btnPushToTalk, LinearLayout.LayoutParams(0, bottomBarH, 1.32f).apply { marginEnd = dp(8) })
        bottomBar.addView(btnBanterToggle, LinearLayout.LayoutParams(0, dp(42), 1f))
        rootColumn.addView(bottomBar, LinearLayout.LayoutParams(-1, bottomBarH).apply { topMargin = rowGap })

        outer.addView(rootColumn, FrameLayout.LayoutParams(-1, -1))

        // মাইক খোলা থাকার ওভারলে ব্যানার (লেআউট না লাফিয়ে উপরের অংশে ভাসে)
        micLiveBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(0xF0DC2626.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1.5f.toInt()), 0xFFFDE047.toInt())
            }
            visibility = View.GONE
            elevation = dpf(10f)
            setOnClickListener { liveVoice.stopMic() }
        }
        micLiveDot = TextView(this).apply {
            text = "●"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, dp(8), 0)
        }
        val tvMicLiveLabel = TextView(this).apply {
            text = "মাইক খোলা — কথা বলুন"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val tvMicStop = TextView(this).apply {
            text = "বন্ধ"
            setTextColor(0xFFDC2626.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpf(10f)
            }
        }
        micLiveBanner.addView(micLiveDot)
        micLiveBanner.addView(tvMicLiveLabel, LinearLayout.LayoutParams(0, -2, 1f))
        micLiveBanner.addView(tvMicStop, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        outer.addView(
            micLiveBanner,
            FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
                setMargins(dp(10), dp(54), dp(10), 0)
            }
        )

        outer.addView(
            tvOfflineBanner,
            FrameLayout.LayoutParams(-1, dp(24), Gravity.TOP).apply {
                setMargins(dp(14), dp(48), dp(14), 0)
            }
        )

        confettiView = LudoConfettiView(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        outer.addView(confettiView, FrameLayout.LayoutParams(-1, -1))
        return outer
    }

    private fun computeBoardSize(screenW: Int, screenH: Int, horizInsets: Int, vertInsets: Int): Int {
        val headerH = dp(if (isCompactScreen) 38 else 42)
        val panelH = dp(if (isCompactScreen) 74 else 84)
        val rowGap = dp(if (isCompactScreen) 4 else 6)
        val speechH = dp(if (isCompactScreen) 48 else 54)
        val bottomBarH = dp(if (isCompactScreen) 50 else 56)
        val padV = dp(if (isCompactScreen) 10 else 16)
        val fixedOtherH = headerH + panelH * 2 + speechH + bottomBarH + rowGap * 5 + padV + vertInsets
        val maxByW = (screenW - horizInsets - dp(8)).coerceAtLeast(dp(220))
        val maxByH = (screenH - fixedOtherH).coerceAtLeast(dp(220))
        return min(maxByW, maxByH)
    }

    private fun recalcFixedBoardSize(@Suppress("UNUSED_PARAMETER") unused: Int, horizInsets: Int, vertInsets: Int) {
        if (!::boardView.isInitialized) return
        val dm = resources.displayMetrics
        val sz = computeBoardSize(dm.widthPixels, dm.heightPixels, horizInsets, vertInsets)
        val lp = boardView.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.width != sz || lp.height != sz) {
            lp.width = sz
            lp.height = sz
            boardView.layoutParams = lp
        }
    }

    private fun makeNavyGoldPill(
        label: String,
        minW: Int,
        minH: Int,
        textSp: Float,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        minimumWidth = minW
        minHeight = minH
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            setColor(0xFF091B42.toInt())
            cornerRadius = dpf(28f)
            setStroke(dp(2), 0xFFF4C44E.toInt())
        }
        setOnClickListener { onClick() }
    }

    private fun refreshControlLabels() {
        btnVoiceToggle.text = if (storage.voiceEnabled) "ভয়েস: অন" else "ভয়েস: অফ"
        btnBanterToggle.text = "খোঁচা: ${storage.banterLevel.labelBn}"
        updateMicUi(liveVoice.isMicActive())
    }

    private fun updateMicUi(listening: Boolean) {
        if (!::btnPushToTalk.isInitialized || !::micLiveBanner.isInitialized) return
        if (listening) {
            micLiveBanner.visibility = View.VISIBLE
            startMicPulse()
            btnPushToTalk.text = "🔴 থামান"
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = dpf(28f)
                setStroke(dp(2), 0xFFFDE047.toInt())
            }
        } else {
            stopMicPulse()
            micLiveBanner.visibility = View.GONE
            btnPushToTalk.text = "🎙 মাইক"
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xFF091B42.toInt())
                cornerRadius = dpf(28f)
                setStroke(dp(2), 0xFFF4C44E.toInt())
            }
            // মাইক বন্ধ হলে AI দানের জন্য নতুন করে সর্বোচ্চ ৩ সেকেন্ডের টাইমার শুরু
            gameState?.let { st -> maybeScheduleAiTurn(st) }
        }
    }

    private fun startMicPulse() {
        if (micPulseAnimator?.isRunning == true) return
        micPulseAnimator = ObjectAnimator.ofFloat(micLiveDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 550L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopMicPulse() {
        micPulseAnimator?.cancel()
        micPulseAnimator = null
        if (::micLiveDot.isInitialized) micLiveDot.alpha = 1f
    }

    private fun showSpeechBubble(speaker: String, text: String, accentColor: Int) {
        lastSpeechText = text
        if (!::tvSpeechBubble.isInitialized) return
        val ssb = SpannableStringBuilder()
        if (speaker.isNotBlank()) {
            ssb.append("$speaker: ")
            ssb.setSpan(ForegroundColorSpan(accentColor), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(Typeface.BOLD), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ssb.append(text)
        tvSpeechBubble.text = ssb
    }

    private fun showGameChatHistoryDialog() {
        val hist = liveVoice.snapshotHistory()
        val msg = if (hist.isEmpty()) "এখনো কোনো গেম আড্ডা হয়নি।"
        else hist.takeLast(12).joinToString("\n\n") { "${it.speakerName}: ${it.text}" }
        AlertDialog.Builder(this)
            .setTitle("লুডো গেম আড্ডা")
            .setMessage(msg)
            .setPositiveButton("বন্ধ", null)
            .show()
    }

    private fun showSettingsMenuDialog() {
        val st = gameState
        val aiSeats = st?.activeSeats?.filter { it.type == SeatType.AI && it.personalityKey != null }.orEmpty()
        val items = mutableListOf("নতুন ম্যাচ সেটআপ", "সাউন্ড সেটিংস")
        if (aiSeats.size >= 2) items.add("লাইভ AI চরিত্র বদল")
        AlertDialog.Builder(this)
            .setTitle("লুডো মেনু")
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showSeatSetupDialog()
                    1 -> showSoundSettingsDialog()
                    2 -> showLiveSpeakerPicker()
                }
            }
            .show()
    }

    private fun startOneShotLiveMic() {
        val st = gameState ?: return
        if (!isOnline()) {
            tvOfflineBanner.visibility = View.VISIBLE
            Toast.makeText(this, "লাইভ ভয়েসের জন্য ইন্টারনেট প্রয়োজন।", Toast.LENGTH_SHORT).show()
            return
        }
        val target = liveVoice.pickDefaultUserReplySeat(st)
        if (target == null) {
            Toast.makeText(this, "কথা বলার জন্য অন্তত ১টি AI খেলোয়াড় থাকতে হবে।", Toast.LENGTH_SHORT).show()
            return
        }
        // মাইক চাপলে AI-এর দান অপেক্ষা করবে; মাইক বন্ধ হলে আবার সর্বোচ্চ ৩ সেকেন্ড
        cancelAllTurnTimers()
        liveVoice.startMic(target, st)
        renderGameState(st)
    }

    private fun showLiveSpeakerPicker() {
        val st = gameState ?: return
        val aiSeats = st.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.size < 2) return
        val labels = aiSeats.map { "${it.displayName} (${it.color.labelBn})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("লাইভ ভয়েস চরিত্র পরিবর্তন করুন")
            .setItems(labels) { _, which ->
                liveVoice.switchSpeakerManual(aiSeats[which], st)
            }
            .show()
    }

    private fun updateOfflineBanner() {
        tvOfflineBanner.visibility = if (isOnline()) View.GONE else View.VISIBLE
    }

    private fun isOnline(): Boolean = runCatching {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    private fun showSeatSetupDialog() {
        cancelAllTurnTimers()
        if (::animController.isInitialized) animController.cancelAll()
        if (::confettiView.isInitialized) confettiView.stop()
        liveVoice.stopMic(sendEndSignal = false)

        val allPersonas = Personality.entries.toList()
        val types = arrayOf(
            SeatType.HUMAN,
            if (allPersonas.isNotEmpty()) SeatType.AI else SeatType.CLOSED,
            if (allPersonas.size >= 2) SeatType.AI else SeatType.CLOSED,
            if (allPersonas.size >= 3) SeatType.AI else SeatType.CLOSED
        )
        val pickedPersonaIdx = IntArray(4) { i -> i.coerceAtMost((allPersonas.size - 1).coerceAtLeast(0)) }
        if (allPersonas.size >= 3) {
            pickedPersonaIdx[1] = 0
            pickedPersonaIdx[2] = 1
            pickedPersonaIdx[3] = 2
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(6))
        }
        val rowButtons = mutableListOf<Pair<TextView, TextView>>()

        fun refreshRows() {
            rowButtons.forEachIndexed { idx, (btnType, btnAgent) ->
                btnType.text = when (types[idx]) {
                    SeatType.HUMAN -> "মানুষ"
                    SeatType.AI -> "AI"
                    SeatType.CLOSED -> "বন্ধ"
                }
                val p = allPersonas.getOrNull(pickedPersonaIdx[idx])
                btnAgent.visibility = if (types[idx] == SeatType.AI && p != null) View.VISIBLE else View.GONE
                btnAgent.text = if (p != null) "${PersonalityAvatarHelper.metaFor(p).displayNameBn} ▾" else ""
            }
        }

        LudoColor.entries.forEachIndexed { idx, color ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            val dot = TextView(this).apply {
                text = "● ${color.labelBn}"
                setTextColor(color.primaryHex)
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val btnType = TextView(this).apply {
                setTextColor(0xFF1C2140.toInt())
                textSize = 12.5f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    setColor(0xFFEFF6FF.toInt())
                    cornerRadius = dpf(12f)
                    setStroke(dp(1), color.primaryHex)
                }
                setOnClickListener {
                    types[idx] = when (types[idx]) {
                        SeatType.HUMAN -> SeatType.AI
                        SeatType.AI -> SeatType.CLOSED
                        SeatType.CLOSED -> SeatType.HUMAN
                    }
                    refreshRows()
                }
            }
            val btnAgent = TextView(this).apply {
                setTextColor(0xFF3656C9.toInt())
                textSize = 12f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(0xFFF4F0FF.toInt())
                    cornerRadius = dpf(12f)
                }
                setOnClickListener {
                    val names = allPersonas.map { p ->
                        "${PersonalityAvatarHelper.metaFor(p).displayNameBn} (${p.voice})"
                    }.toTypedArray()
                    AlertDialog.Builder(this@LudoActivity)
                        .setTitle("${color.labelBn} আসনের AI চরিত্র")
                        .setItems(names) { _, which ->
                            pickedPersonaIdx[idx] = which
                            refreshRows()
                        }
                        .show()
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(74), -2))
            row.addView(btnType, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            row.addView(btnAgent, LinearLayout.LayoutParams(0, -2, 1.3f))
            container.addView(row)
            rowButtons.add(btnType to btnAgent)
        }
        refreshRows()

        val dialog = AlertDialog.Builder(this)
            .setTitle("লুডো খেলোয়াড় সেটআপ (২–৪ জন)")
            .setView(container)
            .setPositiveButton("খেলা শুরু", null)
            .setNegativeButton("ফিরে যান") { _, _ ->
                if (gameState == null) GlassNavHelper.finishWithTransition(this)
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val activeCount = types.count { it != SeatType.CLOSED }
                val humanCount = types.count { it == SeatType.HUMAN }
                if (activeCount !in 2..4) {
                    Toast.makeText(this, "কমপক্ষে ২ জন খেলোয়াড় নির্বাচন করুন।", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (humanCount < 1) {
                    Toast.makeText(this, "কমপক্ষে ১ জন মানুষ খেলোয়াড় থাকতে হবে।", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val usedAgents = mutableSetOf<String>()
                var humanCounter = 1
                val seats = LudoColor.entries.mapIndexed { i, color ->
                    when (types[i]) {
                        SeatType.CLOSED -> LudoSeat(color, SeatType.CLOSED, "বন্ধ")
                        SeatType.HUMAN -> {
                            val name = if (humanCounter == 1) engine.globalMemory.userName.ifBlank { "খেলোয়াড় ১" }
                            else "বন্ধু $humanCounter"
                            humanCounter++
                            LudoSeat(color, SeatType.HUMAN, name)
                        }
                        SeatType.AI -> {
                            val p = allPersonas[pickedPersonaIdx[i]]
                            if (!usedAgents.add(p.key)) {
                                Toast.makeText(this, "একই AI চরিত্র দুই আসনে রাখা যাবে না!", Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            val meta = PersonalityAvatarHelper.metaFor(p)
                            LudoSeat(
                                color = color,
                                type = SeatType.AI,
                                displayName = meta.displayNameBn,
                                personalityKey = p.key,
                                voiceName = p.voice,
                                playStyle = AiPlayStyle.forPersonalityKey(p.key)
                            )
                        }
                    }
                }
                dialog.dismiss()
                val newState = rules.createNewGame(seats)
                startWithState(newState, isResume = false)
            }
        }
        dialog.show()
    }

    private fun showSoundSettingsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        fun addToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            val sw = Switch(this).apply {
                text = label
                isChecked = checked
                setTextColor(0xFF1C2140.toInt())
                textSize = 14f
                setPadding(0, dp(8), 0, dp(8))
                setOnCheckedChangeListener { _, isChecked ->
                    onChange(isChecked)
                    if (isChecked) soundManager.play(LudoSoundEffect.BUTTON_CLICK)
                }
            }
            box.addView(sw, LinearLayout.LayoutParams(-1, -2))
        }

        addToggle("মাস্টার সাউন্ড", storage.masterSoundEnabled) { storage.masterSoundEnabled = it }
        addToggle("গেম সাউন্ড ইফেক্ট (SFX)", storage.sfxEnabled) { storage.sfxEnabled = it }
        addToggle("গুটি লাফের সাউন্ড (প্রতি ঘর)", storage.hopSoundEnabled) { storage.hopSoundEnabled = it }
        addToggle("চাল পরিবর্তনের সাউন্ড", storage.turnSoundEnabled) { storage.turnSoundEnabled = it }
        addToggle("বাটন ক্লিক সাউন্ড", storage.buttonSoundEnabled) { storage.buttonSoundEnabled = it }

        val volLabel = TextView(this).apply {
            text = "সাউন্ড ভলিউম: ${(storage.soundVolume * 100).toInt()}%"
            setTextColor(0xFF1C2140.toInt())
            textSize = 13.5f
            setPadding(0, dp(10), 0, dp(4))
        }
        val seek = SeekBar(this).apply {
            max = 100
            progress = (storage.soundVolume * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    storage.soundVolume = progress / 100f
                    volLabel.text = "সাউন্ড ভলিউম: $progress%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    soundManager.play(LudoSoundEffect.TOKEN_HOP)
                }
            })
        }
        box.addView(volLabel)
        box.addView(seek, LinearLayout.LayoutParams(-1, -2))

        AlertDialog.Builder(this)
            .setTitle("লুডো সাউন্ড সেটিংস")
            .setView(box)
            .setPositiveButton("ঠিক আছে", null)
            .show()
    }

    private fun startWithState(state: LudoGameState, isResume: Boolean) {
        cancelAllTurnTimers()
        if (::animController.isInitialized) animController.cancelAll()
        if (::confettiView.isInitialized) confettiView.stop()
        gameState = state
        reactionThrottle.reset()
        if (isResume) {
            val savedChat = storage.loadChatHistory()
            liveVoice.loadHistory(savedChat)
            val last = savedChat.lastOrNull()
            if (last != null) {
                showSpeechBubble(last.speakerName, last.text, last.accentColor)
            } else {
                showSpeechBubble("", state.lastEventSummary, 0xFF1C2140.toInt())
            }
        } else {
            liveVoice.resetSessionForNewGame()
            storage.clearChatHistory()
            showSpeechBubble("", state.lastEventSummary, 0xFF1C2140.toInt())
        }
        buildPlayerPanelsForMatch(state)
        renderGameState(state)
        storage.saveGame(state)
        val firstAi = liveVoice.pickDefaultUserReplySeat(state)
        liveBadgeLabel = if (firstAi != null) "প্রস্তুত: ${firstAi.displayName}" else "AI নেই"
        if (!isResume) {
            triggerDirectorEvent(LudoEvent.GameStarted(state.activeSeats.map { it.displayName }), state)
        }
        maybeScheduleAiTurn(state)
    }

    /**
     * একই সারির দুটি প্যানেল সবসময় top-aligned ও সমান নির্দিষ্ট উচ্চতার থাকবে।
     * খালি আসন `INVISIBLE` রাখা হয় (`GONE` নয়), যাতে অন্য প্যানেল না সরে।
     */
    private fun buildPlayerPanelsForMatch(state: LudoGameState) {
        playerPanels.clear()
        topPanelsRow.removeAllViews()
        bottomPanelsRow.removeAllViews()

        val firstHumanSeatIdx = state.seats.indexOfFirst { it.type == SeatType.HUMAN }
        val topColors = listOf(LudoColor.GREEN, LudoColor.YELLOW)
        val bottomColors = listOf(LudoColor.RED, LudoColor.BLUE)

        fun populateRow(row: LinearLayout, colors: List<LudoColor>) {
            colors.forEachIndexed { idx, color ->
                val seat = state.seats[color.seatIndex]
                val panel = LudoPlayerPanelView(
                    context = this,
                    seatColor = color,
                    isPrimaryHuman = (color.seatIndex == firstHumanSeatIdx),
                    compact = isCompactScreen,
                    onDiceTapped = { handleHumanRollClick() }
                )
                playerPanels[color] = panel
                panel.visibility = if (seat.isActive) View.VISIBLE else View.INVISIBLE
                val lp = LinearLayout.LayoutParams(0, panel.fixedHeightPx, 1f).apply {
                    gravity = Gravity.TOP
                    if (idx == 0) marginEnd = dp(8)
                }
                row.addView(panel, lp)
            }
        }
        populateRow(topPanelsRow, topColors)
        populateRow(bottomPanelsRow, bottomColors)
    }

    private fun renderGameState(state: LudoGameState) {
        // মানুষ খেলোয়াড় কখনো কথার জন্য আটকাবে না — শুধু ছক্কা বা গুটির অ্যানিমেশন চলাকালীন লক!
        val animLocked = isRollingAnim || (::animController.isInitialized && animController.isAnimating())
        boardView.updateState(state)
        state.seats.forEachIndexed { idx, seat ->
            if (seat.isActive) {
                playerPanels[seat.color]?.bind(state, idx, interactionLocked = animLocked)
            }
        }
    }

    private fun handleHumanRollClick() {
        val st = gameState ?: return
        val animLocked = isRollingAnim || (::animController.isInitialized && animController.isAnimating())
        if (animLocked || st.phase != TurnPhase.WAITING_ROLL || st.currentSeat.type != SeatType.HUMAN) return
        soundManager.play(LudoSoundEffect.BUTTON_CLICK)
        performRoll(st)
    }

    private fun performRoll(st: LudoGameState) {
        cancelAllTurnTimers()
        isRollingAnim = true
        val prevSeatIdx = st.currentSeatIndex
        val activeColor = st.seats[prevSeatIdx].color
        val rollRes = rules.rollDice(st)
        val activeDice = playerPanels[activeColor]?.diceView

        soundManager.play(LudoSoundEffect.DICE_ROLL)
        if (activeDice != null) {
            activeDice.visibility = View.VISIBLE
            activeDice.playRollAnimation(rollRes.dice) {
                finishRoll(prevSeatIdx, rollRes)
            }
        } else {
            finishRoll(prevSeatIdx, rollRes)
        }
    }

    private fun finishRoll(prevSeatIdx: Int, rollRes: LudoRulesEngine.RollResult) {
        if (isFinishing || isDestroyed) return
        isRollingAnim = false
        gameState = rollRes.state
        soundManager.play(LudoSoundEffect.DICE_RESULT)
        val tripleSixCancelled = rollRes.events.any { it is LudoEvent.TripleSixCancelled }
        if (rollRes.dice == 6 && !tripleSixCancelled) {
            soundManager.play(LudoSoundEffect.SIX_BONUS)
        } else if (rollRes.state.currentSeatIndex != prevSeatIdx && rollRes.state.phase != TurnPhase.GAME_OVER) {
            soundManager.play(LudoSoundEffect.TURN_CHANGE)
        }
        renderGameState(rollRes.state)
        storage.saveGame(rollRes.state)
        rollRes.events.firstOrNull { it.isMajor }?.let { evt ->
            triggerDirectorEvent(evt, rollRes.state)
        }
        maybeScheduleAiTurn(rollRes.state)
    }

    private fun handleHumanTokenTap(tokenId: Int) {
        val st = gameState ?: return
        if (animController.isAnimating() || isRollingAnim) return
        if (st.phase != TurnPhase.WAITING_MOVE || st.currentSeat.type != SeatType.HUMAN) return
        if (tokenId !in st.validTokenIds) {
            soundManager.play(LudoSoundEffect.INVALID_MOVE)
            return
        }
        performMove(st, tokenId)
    }

    private fun performMove(st: LudoGameState, tokenId: Int) {
        if (animController.isAnimating()) return
        cancelAllTurnTimers()
        val moverIdx = st.currentSeatIndex
        val moverSeat = st.seats[moverIdx]
        val moverColor = moverSeat.color
        if (moverSeat.type == SeatType.AI) liveVoice.noteAiTurnActor(moverSeat)
        val moveRes = rules.applyMove(st, tokenId)
        gameState = moveRes.state
        boardView.updateState(moveRes.state)
        st.seats.forEachIndexed { idx, seat ->
            if (seat.isActive) {
                playerPanels[seat.color]?.bind(moveRes.state, idx, interactionLocked = true)
            }
        }
        storage.saveGame(moveRes.state)

        animController.playMove(
            moverSeatIdx = moverIdx,
            moverColor = moverColor,
            tokenId = tokenId,
            moveResult = moveRes,
            previousSeatIdx = moverIdx
        ) {
            if (isFinishing || isDestroyed) return@playMove
            renderGameState(moveRes.state)
            if (moveRes.state.phase == TurnPhase.GAME_OVER) {
                confettiView.startBurst()
                val majorEvt = moveRes.events.lastOrNull { it.isMajor }
                if (majorEvt != null) triggerDirectorEvent(majorEvt, moveRes.state)
                showWinnerDialog(moveRes.state)
                return@playMove
            }
            val majorEvt = moveRes.events.lastOrNull { it.isMajor }
            if (majorEvt != null) {
                triggerDirectorEvent(majorEvt, moveRes.state)
            }
            val pauseMs = if (moveRes.captured) {
                LudoTimingConfig.AFTER_CAPTURE_BEFORE_REACT_MS
            } else {
                LudoTimingConfig.AFTER_TOKEN_LAND_MS
            }
            postMoveJob?.cancel()
            postMoveJob = lifecycleScope.launch {
                delay(pauseMs)
                if (isFinishing || isDestroyed) return@launch
                maybeScheduleAiTurn(moveRes.state)
            }
        }
    }

    /**
     * স্বাধীন সর্বোচ্চ ৩ সেকেন্ডের AI টার্ন টাইমার (`aiTurnSeq` দিয়ে পুরনো টাইমার থেকে দুইবার চাল অসম্ভব):
     * - মাইক খোলা থাকলে অপেক্ষা করবে; মাইক বন্ধ হলে আবার সর্বোচ্চ ৩ সেকেন্ড।
     * - কথা আগে শেষ হলে আগেই চালবে; ৩ সেকেন্ড পেরোলে কথা না কেটেই খেলা এগিয়ে যাবে।
     */
    private fun maybeScheduleAiTurn(state: LudoGameState) {
        aiTurnJob?.cancel()
        val mySeq = aiTurnSeq.incrementAndGet()
        if (state.phase == TurnPhase.GAME_OVER || state.currentSeat.type != SeatType.AI) return
        if (liveVoice.isMicActive()) return

        val startedAtMs = SystemClock.elapsedRealtime()
        val hardDeadlineMs = startedAtMs + LudoTimingConfig.AI_MAX_VOICE_WAIT_MS
        val naturalPauseMs = if (state.phase == TurnPhase.WAITING_ROLL) {
            LudoTimingConfig.randomAiBeforeDiceMs()
        } else {
            LudoTimingConfig.randomAiBeforeMoveMs()
        }

        aiTurnJob = lifecycleScope.launch {
            delay(naturalPauseMs)
            // বাকি সময়ের মধ্যে কথা আগে শেষ হলে আগেই চালবে; ৩ সে. পেরোলে কথা না কেটেই এগিয়ে যাবে
            while (mySeq == aiTurnSeq.get() && liveVoice.isBusyWithSpeechOrMic() && !liveVoice.isMicActive()) {
                if (SystemClock.elapsedRealtime() >= hardDeadlineMs) break
                delay(50L)
            }
            if (mySeq != aiTurnSeq.get() || liveVoice.isMicActive() || isFinishing || isDestroyed) return@launch
            if (isRollingAnim || animController.isAnimating()) return@launch
            val cur = gameState ?: return@launch
            if (cur.phase == TurnPhase.WAITING_ROLL && cur.currentSeat.type == SeatType.AI) {
                liveVoice.noteAiTurnActor(cur.currentSeat)
                performRoll(cur)
            } else if (cur.phase == TurnPhase.WAITING_MOVE && cur.currentSeat.type == SeatType.AI) {
                val chosen = aiEngine.chooseMove(cur) ?: return@launch
                performMove(cur, chosen)
            }
        }
    }

    private fun triggerDirectorEvent(event: LudoEvent, state: LudoGameState) {
        updateOfflineBanner()
        if (!storage.voiceEnabled || storage.banterLevel == BanterLevel.OFF || !event.isMajor) return
        if (!reactionThrottle.shouldReact(event)) return
        if (!isOnline()) {
            tvOfflineBanner.visibility = View.VISIBLE
            return
        }
        tvOfflineBanner.visibility = View.GONE
        liveVoice.enqueueGameEvent(event, state)
    }

    private fun showWinnerDialog(state: LudoGameState) {
        val rankings = state.winnerOrder.mapIndexed { idx, seatIdx ->
            "#${idx + 1}: ${state.seats[seatIdx].displayName} (${state.seats[seatIdx].color.labelBn})"
        }.joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle("ম্যাচ সম্পন্ন! 🏆")
            .setMessage(rankings)
            .setPositiveButton("আবার খেলুন") { _, _ ->
                storage.clearSavedGame()
                showSeatSetupDialog()
            }
            .setNegativeButton("গেমিং জোনে ফিরুন") { _, _ ->
                storage.clearSavedGame()
                GlassNavHelper.finishWithTransition(this)
            }
            .setCancelable(false)
            .show()
    }
}
