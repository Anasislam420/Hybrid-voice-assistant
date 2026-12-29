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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import kotlin.math.min

/**
 * ANAS AI লুডো গেম স্ক্রিন (রেফারেন্স ছবি অনুযায়ী রয়াল-ব্লু ও সোনালি ক্লাসিক রিডিজাইন)।
 *
 * - নিয়ম (`LudoRulesEngine`), AI চাল (`LudoAiEngine`), ডাইনামিক Gemini Live আড্ডা (`LudoLiveVoiceEngine`),
 *   আলাদা গেম চ্যাট হিস্ট্রি ও সেভ লজিক (`LudoStorage`) অপরিবর্তিত রাখা হয়েছে।
 * - প্রতি কোণে ছবি/অ্যাভাটার ও ছক্কার ঘর (শুধু যার দান, তার ঘরেই ছক্কা ও সোনালি আভা)।
 * - আলাদা "ছক্কা" বোতাম নেই — মানুষ সরাসরি নিজের ছক্কায় ট্যাপ করে চালবে।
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
    private var pausedWakeWordByGame = false
    private var isRollingAnim = false
    private var liveBadgeLabel: String = "প্রস্তুত"
    private var lastSpeechSpeaker: String = ""
    private var lastSpeechColor: Int = 0xFF1A963A.toInt()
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
                gameState?.let { renderGameState(it) }
            }
        )

        lifecycleScope.launch {
            liveVoice.isBusyFlow.collect { busy ->
                if (::btnSkipSpeech.isInitialized) {
                    btnSkipSpeech.visibility = if (busy && !liveVoice.isMicActive()) View.VISIBLE else View.GONE
                }
                gameState?.let { renderGameState(it) }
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
        aiTurnJob?.cancel()
        postMoveJob?.cancel()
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
        aiTurnJob?.cancel()
        postMoveJob?.cancel()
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun buildContentView(): View {
        val dm = resources.displayMetrics
        val outer = FrameLayout(this).apply {
            background = LudoRoyalBackgroundDrawable()
            fitsSystemWindows = true
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(14))
        }

        // ১. উপরের ৩টি নেভি-সোনালি পিল (বামে ব্যাক, মাঝে লুডো জোন, ডানে সেটিংস)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnBack = makeNavyGoldPill("←", minW = dp(64), minH = dp(42), textSp = 17f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            GlassNavHelper.finishWithTransition(this)
        }
        val titlePill = makeNavyGoldPill("লুডো জোন", minW = dp(116), minH = dp(42), textSp = 15f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            Toast.makeText(this, "লাইভ স্ট্যাটাস: $liveBadgeLabel", Toast.LENGTH_SHORT).show()
        }
        val btnSettings = makeNavyGoldPill("⚙", minW = dp(64), minH = dp(42), textSp = 17f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            showSettingsMenuDialog()
        }
        header.addView(btnBack)
        header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        header.addView(titlePill)
        header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        header.addView(btnSettings)
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        // মাইক খোলা থাকার স্পষ্ট লাল লাইভ ব্যানার (ডিফল্টে লুকানো)
        micLiveBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0xB3FFFFFF.toInt())
            }
            visibility = View.GONE
            setOnClickListener { liveVoice.stopMic() }
        }
        micLiveDot = TextView(this).apply {
            text = "●"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, dp(8), 0)
        }
        val tvMicLiveLabel = TextView(this).apply {
            text = "মাইক খোলা — কথা বলুন (শেষ হলে নিজে বন্ধ হবে)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        AnasTheme.applyBengaliSafeTypography(tvMicLiveLabel, 1.12f)
        val tvMicStop = TextView(this).apply {
            text = "বন্ধ"
            setTextColor(0xFFDC2626.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpf(10f)
            }
        }
        micLiveBanner.addView(micLiveDot)
        micLiveBanner.addView(tvMicLiveLabel, LinearLayout.LayoutParams(0, -2, 1f))
        micLiveBanner.addView(tvMicStop, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(micLiveBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // অফলাইন বার্তা ব্যানার
        tvOfflineBanner = TextView(this).apply {
            text = "ইন্টারনেট নেই — লাইভ আড্ডা বন্ধ, তবে খেলা স্বাভাবিকভাবে চলবে।"
            setTextColor(0xFFFDE68A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(0x990A1D47.toInt())
                cornerRadius = dpf(12f)
            }
            visibility = View.GONE
        }
        root.addView(tvOfflineBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // ২. উপরের ২ কোণের প্লেয়ার প্যানেল (সবুজ ও হলুদ)
        topPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(topPanelsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // ৩. সোনালি ফ্রেমের ক্লাসিক বোর্ড (ছোট ও বড় স্ক্রিনে নিরাপদ সাইজ)
        val boardMaxByW = dm.widthPixels - dp(24)
        val boardMaxByH = (dm.heightPixels * 0.50f).toInt()
        val boardPx = min(boardMaxByW, boardMaxByH).coerceAtLeast(dp(240))
        boardView = LudoBoardView(this).apply {
            onTokenTapped = { tokenId -> handleHumanTokenTap(tokenId) }
            onInvalidTokenTapped = { soundManager.play(LudoSoundEffect.INVALID_MOVE) }
        }
        root.addView(
            boardView,
            LinearLayout.LayoutParams(boardPx, boardPx).apply {
                topMargin = dp(8)
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        // ৪. নিচের ২ কোণের প্লেয়ার প্যানেল (লাল ও নীল)
        bottomPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(bottomPanelsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // ৫. একক সাদা স্পিচ বাবল + "কথা স্কিপ" বোতাম
        val speechRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvSpeechBubble = TextView(this).apply {
            text = lastSpeechText
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxLines = 2
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpf(20f)
            }
            elevation = dpf(3f)
            setOnClickListener {
                soundManager.play(LudoSoundEffect.BUTTON_CLICK)
                showGameChatHistoryDialog()
            }
        }
        AnasTheme.applyBengaliSafeTypography(tvSpeechBubble, 1.15f)
        btnSkipSpeech = makeNavyGoldPill("কথা স্কিপ", minW = dp(78), minH = dp(38), textSp = 11f) {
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
        speechRow.addView(tvSpeechBubble, LinearLayout.LayoutParams(0, -2, 1f))
        speechRow.addView(btnSkipSpeech, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6) })
        root.addView(speechRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // স্পেসার যাতে নিচের ৩টি বাটন বড় স্ক্রিনে সুন্দরভাবে নিচে বসে
        root.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))

        // ৬. নিচের ৩টি নেভি-সোনালি পিল (ভয়েস, খোঁচা, মাইক)
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        btnVoiceToggle = makeNavyGoldPill("ভয়েস: অন", minW = dp(96), minH = dp(42), textSp = 12.5f) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            storage.voiceEnabled = !storage.voiceEnabled
            if (!storage.voiceEnabled) liveVoice.onVoiceMuted()
            refreshControlLabels()
        }
        btnBanterToggle = makeNavyGoldPill("খোঁচা: হালকা", minW = dp(104), minH = dp(42), textSp = 12.5f) {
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
        btnPushToTalk = makeNavyGoldPill("মাইক: বন্ধ", minW = dp(98), minH = dp(42), textSp = 12.5f) {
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
        listOf(btnVoiceToggle, btnBanterToggle, btnPushToTalk).forEachIndexed { idx, v ->
            bottomBar.addView(
                v,
                LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    marginEnd = if (idx < 2) dp(8) else 0
                }
            )
        }
        root.addView(bottomBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        scroll.addView(root)
        outer.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        // জয়ের কনফেটি ওভারলে (ইভেন্ট ব্লক করে না)
        confettiView = LudoConfettiView(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        outer.addView(confettiView, FrameLayout.LayoutParams(-1, -1))
        return outer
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
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = GradientDrawable().apply {
            setColor(0xFF091B42.toInt())
            cornerRadius = dpf(24f)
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
            btnPushToTalk.text = "🔴 বন্ধ করুন"
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = dpf(24f)
                setStroke(dp(2), 0xFFFDE047.toInt())
            }
        } else {
            stopMicPulse()
            micLiveBanner.visibility = View.GONE
            btnPushToTalk.text = "মাইক: বন্ধ"
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xFF091B42.toInt())
                cornerRadius = dpf(24f)
                setStroke(dp(2), 0xFFF4C44E.toInt())
            }
            // মাইক বন্ধ হয়ে গেলে ও উত্তর শেষ হলে খেলা আবার চলবে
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
        lastSpeechSpeaker = speaker
        lastSpeechColor = accentColor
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
        val msg = if (hist.isEmpty()) {
            "এখনো কোনো গেম আড্ডা হয়নি।"
        } else {
            hist.takeLast(12).joinToString("\n\n") { "${it.speakerName}: ${it.text}" }
        }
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

    private fun pickTargetAiSeat(state: LudoGameState): LudoSeat? =
        liveVoice.pickDefaultUserReplySeat(state)

    private fun startOneShotLiveMic() {
        val st = gameState ?: return
        if (!isOnline()) {
            tvOfflineBanner.visibility = View.VISIBLE
            Toast.makeText(this, "লাইভ ভয়েসের জন্য ইন্টারনেট প্রয়োজন।", Toast.LENGTH_SHORT).show()
            return
        }
        val target = pickTargetAiSeat(st)
        if (target == null) {
            Toast.makeText(this, "কথা বলার জন্য অন্তত ১টি AI খেলোয়াড় থাকতে হবে।", Toast.LENGTH_SHORT).show()
            return
        }
        // আমি মাইক চাপলে AI থামবে, খেলাও অপেক্ষা করবে
        aiTurnJob?.cancel()
        postMoveJob?.cancel()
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
        aiTurnJob?.cancel()
        postMoveJob?.cancel()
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
        aiTurnJob?.cancel()
        postMoveJob?.cancel()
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
        val firstAi = pickTargetAiSeat(state)
        liveBadgeLabel = if (firstAi != null) "প্রস্তুত: ${firstAi.displayName}" else "AI নেই"
        if (!isResume) {
            triggerDirectorEvent(LudoEvent.GameStarted(state.activeSeats.map { it.displayName }), state)
        }
        maybeScheduleAiTurn(state)
    }

    /** বোর্ডের চার কোণের সাথে মিল রেখে শুধু সক্রিয় আসনগুলোর প্যানেল বসায় (খালি আসন লুকানো থাকে)। */
    private fun buildPlayerPanelsForMatch(state: LudoGameState) {
        playerPanels.clear()
        topPanelsRow.removeAllViews()
        bottomPanelsRow.removeAllViews()

        val firstHumanSeatIdx = state.seats.indexOfFirst { it.type == SeatType.HUMAN }
        val topColors = listOf(LudoColor.GREEN, LudoColor.YELLOW)
        val bottomColors = listOf(LudoColor.RED, LudoColor.BLUE)

        fun populateRow(row: LinearLayout, colors: List<LudoColor>) {
            val activeInRow = colors.filter { state.seats[it.seatIndex].isActive }
            row.visibility = if (activeInRow.isEmpty()) View.GONE else View.VISIBLE
            row.gravity = Gravity.CENTER
            activeInRow.forEachIndexed { idx, color ->
                val panel = LudoPlayerPanelView(
                    context = this,
                    seatColor = color,
                    isPrimaryHuman = (color.seatIndex == firstHumanSeatIdx),
                    onDiceTapped = { handleHumanRollClick() }
                )
                playerPanels[color] = panel
                val lp = if (activeInRow.size == 2) {
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginEnd = if (idx == 0) dp(16) else 0
                    }
                } else {
                    LinearLayout.LayoutParams(-2, -2)
                }
                row.addView(panel, lp)
            }
        }
        populateRow(topPanelsRow, topColors)
        populateRow(bottomPanelsRow, bottomColors)
    }

    private fun renderGameState(state: LudoGameState) {
        val voiceBusy = ::liveVoice.isInitialized && liveVoice.isBusyWithSpeechOrMic()
        val animLocked = isRollingAnim || (::animController.isInitialized && animController.isAnimating()) || voiceBusy
        boardView.updateState(state)
        state.seats.forEachIndexed { idx, seat ->
            if (seat.isActive) {
                playerPanels[seat.color]?.bind(state, idx, interactionLocked = animLocked)
            }
        }
    }

    private fun handleHumanRollClick() {
        val st = gameState ?: return
        val voiceBusy = liveVoice.isBusyWithSpeechOrMic()
        val animLocked = isRollingAnim || (::animController.isInitialized && animController.isAnimating()) || voiceBusy
        if (animLocked || st.phase != TurnPhase.WAITING_ROLL || st.currentSeat.type != SeatType.HUMAN) {
            if (voiceBusy) soundManager.play(LudoSoundEffect.INVALID_MOVE)
            return
        }
        soundManager.play(LudoSoundEffect.BUTTON_CLICK)
        performRoll(st)
    }

    private fun performRoll(st: LudoGameState) {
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
            // গুটি পৌঁছানোর পর ০.৮ সেকেন্ড, আর গুটি কাটার পর ১.৫ সেকেন্ড বিরতি — তারপর প্রতিক্রিয়া ও পরের দান!
            postMoveJob?.cancel()
            postMoveJob = lifecycleScope.launch {
                val pauseMs = if (moveRes.captured) {
                    LudoTimingConfig.AFTER_CAPTURE_BEFORE_REACT_MS
                } else {
                    LudoTimingConfig.AFTER_TOKEN_LAND_MS
                }
                delay(pauseMs)
                if (isFinishing || isDestroyed) return@launch
                val majorEvt = moveRes.events.lastOrNull { it.isMajor }
                if (majorEvt != null) {
                    triggerDirectorEvent(majorEvt, moveRes.state)
                }
                maybeScheduleAiTurn(moveRes.state)
            }
        }
    }

    private fun maybeScheduleAiTurn(state: LudoGameState) {
        aiTurnJob?.cancel()
        if (state.phase == TurnPhase.GAME_OVER || state.currentSeat.type != SeatType.AI) return

        aiTurnJob = lifecycleScope.launch {
            // ১) বর্তমান কথা বা মাইক আসলেই শেষ না হওয়া পর্যন্ত পরের দান অপেক্ষা করবে
            if (liveVoice.isBusyWithSpeechOrMic()) {
                liveVoice.awaitIdle()
            }
            val curBeforeDelay = gameState ?: return@launch
            if (curBeforeDelay.phase == TurnPhase.GAME_OVER || curBeforeDelay.currentSeat.type != SeatType.AI) return@launch

            // ২) ছক্কা ফেলার আগে ০.৫–১.০ সে., আর ছক্কা থামার পর গুটি চালার আগে ১.০–১.৮ সে.
            val waitMs = if (curBeforeDelay.phase == TurnPhase.WAITING_ROLL) {
                LudoTimingConfig.randomAiBeforeDiceMs()
            } else {
                LudoTimingConfig.randomAiBeforeMoveMs()
            }
            delay(waitMs)

            // বিরতির মাঝে যদি কেউ মাইক চাপে বা AI বলা শুরু করে, আবার অপেক্ষা করো
            if (liveVoice.isBusyWithSpeechOrMic()) {
                liveVoice.awaitIdle()
            }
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
