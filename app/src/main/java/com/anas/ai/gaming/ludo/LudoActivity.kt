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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Personality
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.PersonalityAvatarHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ANAS AI লুডো গেম স্ক্রিন (একই ফোনে ২–৪ জন + লাইভ AI ডিরেক্টর ও ভয়েস)।
 *
 * - প্রবেশ করলে সাধারণ ভয়েস সেশন ও wake word বিরতি নেয়; বের হলে ফিরিয়ে আনে।
 * - কোনো ব্যক্তিগত চ্যাট বা মেমোরি ডিরেক্টর/আড্ডায় পাঠানো হয় না।
 * - ইন্টারনেট না থাকলেও খেলা নির্বিঘ্নে চলবে।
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
    private lateinit var diceView: LudoDiceView
    private lateinit var tvTurnStatus: TextView
    private lateinit var tvOfflineBanner: TextView
    private lateinit var tvLiveBadge: TextView
    private lateinit var micLiveBanner: LinearLayout
    private lateinit var micLiveDot: TextView
    private var micPulseAnimator: ObjectAnimator? = null
    private lateinit var topPanelsRow: LinearLayout
    private lateinit var bottomPanelsRow: LinearLayout
    private val playerPanels = LinkedHashMap<LudoColor, LudoPlayerPanelView>()
    private lateinit var banterContainer: LinearLayout
    private lateinit var btnRoll: TextView
    private lateinit var btnVoiceToggle: TextView
    private lateinit var btnPushToTalk: TextView
    private lateinit var btnBanterToggle: TextView

    private var gameState: LudoGameState? = null
    private var aiTurnJob: Job? = null
    private var pausedWakeWordByGame = false
    private var isRollingAnim = false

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
            onStatusChanged = { label, isConnected ->
                updateLiveBadge(label, isConnected)
            },
            onBubbleAdded = { speaker, text, accent, isUser, replaceLast ->
                renderBanterBubble(speaker, text, accent, isUser, replaceLast)
            },
            onMicStateChanged = { listening ->
                updateMicUi(listening)
            },
            onNotice = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() },
            onHistoryUpdated = { snapshot ->
                storage.saveChatHistory(snapshot)
            }
        )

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
        // স্ক্রিন ছাড়লে বা ব্যাকগ্রাউন্ডে গেলে মাইক ও সাউন্ড বন্ধ রাখো, চলমান অ্যানিমেশন নিরাপদভাবে শেষ করো
        if (::soundManager.isInitialized) soundManager.pauseAll()
        if (::liveVoice.isInitialized) {
            liveVoice.stopMic(sendEndSignal = false)
            storage.saveChatHistory(liveVoice.snapshotHistory())
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopMicPulse()
        aiTurnJob?.cancel()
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
        val scroll = ScrollView(this).apply {
            fitsSystemWindows = true
            isFillViewport = true
            setBackgroundResource(R.drawable.bg_chat_screen_gradient)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }

        // হেডার
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnBack = makeCircleBtn("←", "ফিরে যান") { GlassNavHelper.finishWithTransition(this) }
        val tvTitle = TextView(this).apply {
            text = "লুডো জোন"
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), 0, dp(6), 0)
        }
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.12f)
        // সক্রিয় লাইভ AI চরিত্র ব্যাজ (২+ AI থাকলে ট্যাপ করে ম্যানুয়ালি সুইচ করা যাবে)
        tvLiveBadge = TextView(this).apply {
            text = "লাইভ প্রস্তুত"
            setTextColor(0xFF475569.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(0xD9FFFFFF.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x8094A3B8.toInt())
            }
            setOnClickListener { showLiveSpeakerPicker() }
        }
        val btnSound = makeCircleBtn("🔊", "সাউন্ড সেটিংস") {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            showSoundSettingsDialog()
        }
        val btnSetup = makeCircleBtn("⚙", "নতুন ম্যাচ সেটআপ") {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            showSeatSetupDialog()
        }
        header.addView(btnBack, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(tvTitle, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(tvLiveBadge, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(5) })
        header.addView(btnSound, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(5) })
        header.addView(btnSetup, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(header)

        // মাইক খোলা থাকার স্পষ্ট লাইভ চিহ্ন (ডিফল্টে লুকানো; ট্যাপ করলে সাথে সাথে বন্ধ হবে)
        micLiveBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x80FFFFFF.toInt())
            }
            visibility = View.GONE
            setOnClickListener { liveVoice.stopMic() }
        }
        micLiveDot = TextView(this).apply {
            text = "●"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, 0, dp(8), 0)
        }
        val tvMicLiveLabel = TextView(this).apply {
            text = "মাইক খোলা — কথা বলুন (শেষ হলে নিজে বন্ধ হবে)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        AnasTheme.applyBengaliSafeTypography(tvMicLiveLabel, 1.12f)
        val tvMicStopHint = TextView(this).apply {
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
        micLiveBanner.addView(tvMicStopHint, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(micLiveBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // অফলাইন বার্তা ব্যানার
        tvOfflineBanner = TextView(this).apply {
            text = "ইন্টারনেট নেই — লাইভ আড্ডা বন্ধ, তবে খেলা স্বাভাবিকভাবে চলবে।"
            setTextColor(0xFFA01C4B.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(0xFFFDE8EE.toInt())
                cornerRadius = dpf(12f)
            }
            visibility = View.GONE
        }
        root.addView(tvOfflineBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        // উপরের প্লেয়ার-সাইড টোকেন প্যানেল (সবুজ ও হলুদ ইয়ার্ডের পাশে — শুধু সক্রিয় আসন)
        topPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(topPanelsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // বোর্ড
        boardView = LudoBoardView(this).apply {
            onTokenTapped = { tokenId -> handleHumanTokenTap(tokenId) }
            onInvalidTokenTapped = { soundManager.play(LudoSoundEffect.INVALID_MOVE) }
        }
        root.addView(
            boardView,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        )

        // নিচের প্লেয়ার-সাইড টোকেন প্যানেল (লাল ও নীল ইয়ার্ডের পাশে — শুধু সক্রিয় আসন)
        bottomPanelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(bottomPanelsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // টার্ন স্ট্যাটাস ও ছক্কা বার
        val actionCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0xD9FFFFFF.toInt())
                cornerRadius = dpf(20f)
                setStroke(dp(1), 0xB3FFFFFF.toInt())
            }
        }
        diceView = LudoDiceView(this).apply {
            setOnClickListener { handleHumanRollClick() }
        }
        actionCard.addView(diceView, LinearLayout.LayoutParams(dp(56), dp(56)))

        tvTurnStatus = TextView(this).apply {
            text = "ম্যাচ সেটআপ করুন…"
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), 0, dp(8), 0)
        }
        AnasTheme.applyBengaliSafeTypography(tvTurnStatus, 1.18f)
        actionCard.addView(tvTurnStatus, LinearLayout.LayoutParams(0, -2, 1f))

        btnRoll = TextView(this).apply {
            text = "ছক্কা"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(76)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF3656C9.toInt(), 0xFF6A3FB5.toInt())
            ).apply { cornerRadius = dpf(16f) }
            setOnClickListener { handleHumanRollClick() }
        }
        actionCard.addView(btnRoll)
        root.addView(actionCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // কন্ট্রোল বার (ভয়েস অন/অফ, খোঁচা লেভেল, ওয়ান-শট মাইক — ডিফল্টে বন্ধ)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnVoiceToggle = makeSmallPill {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            storage.voiceEnabled = !storage.voiceEnabled
            if (!storage.voiceEnabled) liveVoice.onVoiceMuted()
            refreshControlLabels()
        }
        btnBanterToggle = makeSmallPill {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            val next = when (storage.banterLevel) {
                BanterLevel.OFF -> BanterLevel.LIGHT
                BanterLevel.LIGHT -> BanterLevel.SPICY
                BanterLevel.SPICY -> BanterLevel.OFF
            }
            storage.banterLevel = next
            if (next == BanterLevel.OFF) {
                liveVoice.onVoiceMuted()
            }
            refreshControlLabels()
        }
        btnPushToTalk = makeSmallPill(highlight = false) {
            soundManager.play(LudoSoundEffect.BUTTON_CLICK)
            if (liveVoice.isMicActive()) {
                liveVoice.stopMic()
                return@makeSmallPill
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startOneShotLiveMic()
            } else {
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        listOf(btnVoiceToggle, btnBanterToggle, btnPushToTalk).forEachIndexed { idx, v ->
            controls.addView(
                v,
                LinearLayout.LayoutParams(0, -2, if (idx == 2) 1.35f else 1f).apply {
                    marginEnd = if (idx < 2) dp(6) else 0
                }
            )
        }
        root.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // লাইভ আড্ডা স্পিচ বাবল এরিয়া
        banterContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
        root.addView(banterContainer, LinearLayout.LayoutParams(-1, -2))

        scroll.addView(root)
        return scroll
    }

    private fun refreshControlLabels() {
        btnVoiceToggle.text = if (storage.voiceEnabled) "🔊 লাইভ অন" else "🔇 মিউট"
        btnBanterToggle.text = "খোঁচা: ${storage.banterLevel.labelBn}"
        updateMicUi(liveVoice.isMicActive())
    }

    private fun updateLiveBadge(label: String, isConnected: Boolean) {
        if (!::tvLiveBadge.isInitialized) return
        tvLiveBadge.text = if (isConnected) "● $label" else label
        tvLiveBadge.setTextColor(if (isConnected) 0xFF15803D.toInt() else 0xFF475569.toInt())
        tvLiveBadge.background = GradientDrawable().apply {
            setColor(if (isConnected) 0xFFDCFCE7.toInt() else 0xD9FFFFFF.toInt())
            cornerRadius = dpf(14f)
            setStroke(dp(1), if (isConnected) 0xFF16A34A.toInt() else 0x8094A3B8.toInt())
        }
    }

    private fun pickTargetAiSeat(state: LudoGameState): LudoSeat? {
        val aiSeats = state.activeSeats.filter { it.type == SeatType.AI && it.personalityKey != null }
        if (aiSeats.isEmpty()) return null
        // সক্রিয় সংযুক্ত AI থাকলে তাকেই রাখো (১v১ বা চলমান আড্ডায় কোনো রিকানেক্ট দেরি নেই)
        val connected = liveVoice.currentSeat()
        if (connected != null && aiSeats.any { it.color == connected.color }) return connected
        return state.currentSeat.takeIf { it.type == SeatType.AI && it.personalityKey != null } ?: aiSeats.first()
    }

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
        liveVoice.startMic(target, st)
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

    private fun updateMicUi(listening: Boolean) {
        if (!::btnPushToTalk.isInitialized || !::micLiveBanner.isInitialized) return
        if (listening) {
            micLiveBanner.visibility = View.VISIBLE
            startMicPulse()
            btnPushToTalk.text = "🔴 শুনছে… বন্ধ"
            btnPushToTalk.setTextColor(Color.WHITE)
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0xB3FFFFFF.toInt())
            }
        } else {
            stopMicPulse()
            micLiveBanner.visibility = View.GONE
            btnPushToTalk.text = "🎙 বলুন (বন্ধ)"
            btnPushToTalk.setTextColor(0xFF1C2140.toInt())
            btnPushToTalk.background = GradientDrawable().apply {
                setColor(0xD9FFFFFF.toInt())
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x88FFFFFF.toInt())
            }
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

    private fun updateOfflineBanner() {
        val online = isOnline()
        tvOfflineBanner.visibility = if (online) View.GONE else View.VISIBLE
    }

    private fun isOnline(): Boolean = runCatching {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    /** ২–৪ আসন সেটআপ ডায়ালগ (Personality.entries থেকে ডাইনামিক তালিকা, ডুপ্লিকেট এজেন্ট নিষিদ্ধ)। */
    private fun showSeatSetupDialog() {
        aiTurnJob?.cancel()
        if (::animController.isInitialized) animController.cancelAll()
        liveVoice.stopMic(sendEndSignal = false)
        val allPersonas = Personality.entries.toList()
        val types = arrayOf(
            SeatType.HUMAN,
            if (allPersonas.isNotEmpty()) SeatType.AI else SeatType.CLOSED,
            if (allPersonas.size >= 2) SeatType.AI else SeatType.CLOSED,
            SeatType.CLOSED
        )
        val pickedPersonaIdx = IntArray(4) { i -> i.coerceAtMost((allPersonas.size - 1).coerceAtLeast(0)) }
        // ডিফল্টে দ্বিতীয় ও তৃতীয় আসনে আলাদা AI এজেন্ট
        if (allPersonas.size >= 2) {
            pickedPersonaIdx[1] = 0
            pickedPersonaIdx[2] = 1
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
                        val meta = PersonalityAvatarHelper.metaFor(p)
                        "${meta.displayNameBn} (${p.voice})"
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
                // একই এজেন্ট দুই আসনে নয়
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
        if (::animController.isInitialized) animController.cancelAll()
        gameState = state
        reactionThrottle.reset()
        banterContainer.removeAllViews()
        playerPanels.clear()
        topPanelsRow.removeAllViews()
        bottomPanelsRow.removeAllViews()
        if (isResume) {
            val savedChat = storage.loadChatHistory()
            liveVoice.loadHistory(savedChat)
            savedChat.takeLast(4).forEach { b ->
                renderBanterBubble(b.speakerName, b.text, b.accentColor, b.isUser, replaceLast = false)
            }
        } else {
            liveVoice.resetSessionForNewGame()
            storage.clearChatHistory()
        }
        buildPlayerPanelsForMatch(state)
        renderGameState(state)
        storage.saveGame(state)
        val firstAi = pickTargetAiSeat(state)
        if (firstAi != null) {
            updateLiveBadge("প্রস্তুত: ${firstAi.displayName}", liveVoice.isConnectedTo(firstAi.personalityKey))
        } else {
            updateLiveBadge("AI নেই", false)
        }
        if (!isResume) {
            triggerDirectorEvent(LudoEvent.GameStarted(state.activeSeats.map { it.displayName }), state)
        }
        maybeScheduleAiTurn(state)
    }

    /** বোর্ডের চার কোণের সাথে মিল রেখে শুধু সক্রিয় আসনগুলোর প্রোফাইল ও ৪-গুটি প্যানেল তৈরি করে। */
    private fun buildPlayerPanelsForMatch(state: LudoGameState) {
        playerPanels.clear()
        topPanelsRow.removeAllViews()
        bottomPanelsRow.removeAllViews()

        val topColors = listOf(LudoColor.GREEN, LudoColor.YELLOW)
        val bottomColors = listOf(LudoColor.RED, LudoColor.BLUE)

        fun populateRow(row: LinearLayout, colors: List<LudoColor>) {
            val activeInRow = colors.filter { c -> state.seats[c.seatIndex].isActive }
            row.visibility = if (activeInRow.isEmpty()) View.GONE else View.VISIBLE
            activeInRow.forEachIndexed { idx, color ->
                val panel = LudoPlayerPanelView(
                    context = this,
                    seatColor = color,
                    rules = rules,
                    onTokenSelected = { seatIdx, tokenId ->
                        handlePanelTokenTap(seatIdx, tokenId)
                    },
                    onInvalidTap = {
                        soundManager.play(LudoSoundEffect.INVALID_MOVE)
                    }
                )
                playerPanels[color] = panel
                row.addView(
                    panel,
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginEnd = if (idx < activeInRow.lastIndex) dp(6) else 0
                    }
                )
            }
        }
        populateRow(topPanelsRow, topColors)
        populateRow(bottomPanelsRow, bottomColors)
    }

    private fun renderGameState(state: LudoGameState) {
        val animLocked = isRollingAnim || (::animController.isInitialized && animController.isAnimating())
        boardView.updateState(state)
        diceView.accentColor = state.currentSeat.color.primaryHex
        state.lastDice?.let { diceView.diceValue = it }
        tvTurnStatus.text = state.lastEventSummary

        val isHumanRoll = state.phase == TurnPhase.WAITING_ROLL && state.currentSeat.type == SeatType.HUMAN && !animLocked
        btnRoll.isEnabled = isHumanRoll
        btnRoll.alpha = if (isHumanRoll) 1f else 0.55f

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
        isRollingAnim = true
        btnRoll.isEnabled = false
        val prevSeatIdx = st.currentSeatIndex
        val rollRes = rules.rollDice(st)
        soundManager.play(LudoSoundEffect.DICE_ROLL)
        diceView.playRollAnimation(rollRes.dice) {
            if (isFinishing || isDestroyed) return@playRollAnimation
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
    }

    private fun handlePanelTokenTap(seatIdx: Int, tokenId: Int) {
        val st = gameState ?: return
        if (animController.isAnimating() || isRollingAnim) {
            soundManager.play(LudoSoundEffect.INVALID_MOVE)
            return
        }
        if (seatIdx != st.currentSeatIndex || st.phase != TurnPhase.WAITING_MOVE || st.currentSeat.type != SeatType.HUMAN) {
            soundManager.play(LudoSoundEffect.INVALID_MOVE)
            return
        }
        if (tokenId !in st.validTokenIds) {
            soundManager.play(LudoSoundEffect.INVALID_MOVE)
            return
        }
        performMove(st, tokenId)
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
        val moverColor = st.seats[moverIdx].color
        val moveRes = rules.applyMove(st, tokenId)
        gameState = moveRes.state
        // হপ-বাই-হপ অ্যানিমেশন চলাকালীন প্রি-ক্যাপচার ভিকটিম ধরে রাখতে আগে স্টেট আপডেট
        boardView.updateState(moveRes.state)
        statePanelsLocked(moveRes.state)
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
            val majorEvt = moveRes.events.lastOrNull { it.isMajor }
            if (majorEvt != null) {
                triggerDirectorEvent(majorEvt, moveRes.state)
            }
            if (moveRes.state.phase == TurnPhase.GAME_OVER) {
                showWinnerDialog(moveRes.state)
            } else {
                maybeScheduleAiTurn(moveRes.state)
            }
        }
    }

    private fun statePanelsLocked(state: LudoGameState) {
        diceView.accentColor = state.currentSeat.color.primaryHex
        state.lastDice?.let { diceView.diceValue = it }
        tvTurnStatus.text = state.lastEventSummary
        btnRoll.isEnabled = false
        btnRoll.alpha = 0.55f
        state.seats.forEachIndexed { idx, seat ->
            if (seat.isActive) {
                playerPanels[seat.color]?.bind(state, idx, interactionLocked = true)
            }
        }
    }

    private fun maybeScheduleAiTurn(state: LudoGameState) {
        aiTurnJob?.cancel()
        if (state.phase == TurnPhase.GAME_OVER || state.currentSeat.type != SeatType.AI) return

        aiTurnJob = lifecycleScope.launch {
            delay(aiEngine.nextThinkDelayMs())
            val cur = gameState ?: return@launch
            if (cur.phase == TurnPhase.WAITING_ROLL && cur.currentSeat.type == SeatType.AI) {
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

    private var lastBubbleMsgView: TextView? = null

    private fun renderBanterBubble(speaker: String, text: String, accent: Int, isUser: Boolean, replaceLast: Boolean) {
        if (replaceLast && lastBubbleMsgView != null) {
            lastBubbleMsgView?.text = text
            return
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(if (isUser) 0xFF3656C9.toInt() else ColorUtils.setAlphaComponent(Color.WHITE, 215))
                cornerRadius = dpf(16f)
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 140))
            }
        }
        val tvName = TextView(this).apply {
            this.text = speaker
            setTextColor(if (isUser) 0xFFE0F2FE.toInt() else accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val tvMsg = TextView(this).apply {
            this.text = text
            setTextColor(if (isUser) Color.WHITE else 0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        AnasTheme.applyBengaliSafeTypography(tvMsg, 1.15f)
        row.addView(tvName)
        row.addView(tvMsg)
        lastBubbleMsgView = tvMsg

        banterContainer.addView(
            row,
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
        )
        while (banterContainer.childCount > 4) {
            banterContainer.removeViewAt(0)
        }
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

    private fun seatAccentForKey(personalityKey: String): Int {
        val p = Personality.entries.firstOrNull { it.key == personalityKey } ?: return 0xFF3656C9.toInt()
        return PersonalityAvatarHelper.metaFor(p).glowColor
    }

    private fun makeCircleBtn(symbol: String, desc: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = symbol
        contentDescription = desc
        setTextColor(0xFF1C2140.toInt())
        textSize = 18f
        gravity = Gravity.CENTER
        background = ContextCompat.getDrawable(this@LudoActivity, R.drawable.bg_chat_circle_btn)
        setOnClickListener { onClick() }
    }

    private fun makeSmallPill(highlight: Boolean = false, onClick: () -> Unit): TextView = TextView(this).apply {
        setTextColor(if (highlight) Color.WHITE else 0xFF1C2140.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = GradientDrawable().apply {
            setColor(if (highlight) 0xFF3656C9.toInt() else 0xD9FFFFFF.toInt())
            cornerRadius = dpf(14f)
            setStroke(dp(1), 0x88FFFFFF.toInt())
        }
        setOnClickListener { onClick() }
    }
}
