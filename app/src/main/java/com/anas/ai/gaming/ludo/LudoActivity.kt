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
    private val director by lazy { LudoDirector(engine.http) { engine.store.apiKey } }
    private lateinit var voice: LudoVoiceController

    private lateinit var boardView: LudoBoardView
    private lateinit var diceView: LudoDiceView
    private lateinit var tvTurnStatus: TextView
    private lateinit var tvOfflineBanner: TextView
    private lateinit var micLiveBanner: LinearLayout
    private lateinit var micLiveDot: TextView
    private var micPulseAnimator: ObjectAnimator? = null
    private lateinit var seatsRow: LinearLayout
    private lateinit var banterContainer: LinearLayout
    private lateinit var btnRoll: TextView
    private lateinit var btnVoiceToggle: TextView
    private lateinit var btnPushToTalk: TextView
    private lateinit var btnBanterToggle: TextView

    private var gameState: LudoGameState? = null
    private var aiTurnJob: Job? = null
    private var banterSeq = 1L
    private val recentBubbles = mutableListOf<LudoChatBubble>()
    private var pausedWakeWordByGame = false
    private var isRollingAnim = false

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.startPushToTalk(micEnabled = true)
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

        voice = LudoVoiceController(
            context = this,
            http = engine.http,
            apiKeyProvider = { engine.store.apiKey },
            onSpeakingBubble = { line ->
                val accent = seatAccentForKey(line.speakerKey)
                appendBanterBubble(line.speakerName, line.text, accent, isUser = false)
            },
            onMicStateChanged = { listening ->
                updateMicUi(listening)
            },
            onUserSpeechRecognized = { heard ->
                val humanName = gameState?.activeSeats?.firstOrNull { it.type == SeatType.HUMAN }?.displayName ?: "খেলোয়াড়"
                appendBanterBubble(humanName, heard, 0xFF3656C9.toInt(), isUser = true)
                gameState?.let { st ->
                    triggerDirectorEvent(LudoEvent.UserSpoke(humanName, heard), st)
                }
            },
            onNotice = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@LudoActivity)
            }
        })

        setContentView(buildContentView())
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

    override fun onPause() {
        // স্ক্রিন ছাড়লে বা ব্যাকগ্রাউন্ডে গেলে মাইক সাথে সাথে বন্ধ রাখো
        if (::voice.isInitialized) voice.stopPushToTalk()
        super.onPause()
    }

    override fun onDestroy() {
        stopMicPulse()
        aiTurnJob?.cancel()
        director.invalidatePending()
        voice.release()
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
        val btnSetup = makeCircleBtn("⚙", "নতুন ম্যাচ সেটআপ") { showSeatSetupDialog() }
        header.addView(btnBack, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(tvTitle, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(btnSetup, LinearLayout.LayoutParams(dp(48), dp(48)))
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
            setOnClickListener { voice.stopPushToTalk() }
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

        // আসন স্ট্যাটাস চিপ সারি
        seatsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(seatsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // বোর্ড
        boardView = LudoBoardView(this).apply {
            onTokenTapped = { tokenId -> handleHumanTokenTap(tokenId) }
        }
        root.addView(
            boardView,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        )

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
            storage.voiceEnabled = !storage.voiceEnabled
            if (!storage.voiceEnabled) voice.stopSpeaking()
            refreshControlLabels()
        }
        btnBanterToggle = makeSmallPill {
            val next = when (storage.banterLevel) {
                BanterLevel.OFF -> BanterLevel.LIGHT
                BanterLevel.LIGHT -> BanterLevel.SPICY
                BanterLevel.SPICY -> BanterLevel.OFF
            }
            storage.banterLevel = next
            if (next == BanterLevel.OFF) {
                director.invalidatePending()
                voice.stopSpeaking()
            }
            refreshControlLabels()
        }
        btnPushToTalk = makeSmallPill(highlight = false) {
            if (voice.isMicActive()) {
                voice.stopPushToTalk()
                return@makeSmallPill
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                voice.startPushToTalk(micEnabled = true)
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
        btnVoiceToggle.text = if (storage.voiceEnabled) "🔊 ভয়েস অন" else "🔇 বাবল"
        btnBanterToggle.text = "খোঁচা: ${storage.banterLevel.labelBn}"
        updateMicUi(voice.isMicActive())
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
        voice.stopSpeaking()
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

    private fun startWithState(state: LudoGameState, isResume: Boolean) {
        gameState = state
        reactionThrottle.reset()
        recentBubbles.clear()
        banterContainer.removeAllViews()
        renderGameState(state)
        storage.saveGame(state)
        if (!isResume) {
            triggerDirectorEvent(LudoEvent.GameStarted(state.activeSeats.map { it.displayName }), state)
        }
        maybeScheduleAiTurn(state)
    }

    private fun renderGameState(state: LudoGameState) {
        boardView.updateState(state)
        diceView.accentColor = state.currentSeat.color.primaryHex
        state.lastDice?.let { diceView.diceValue = it }
        tvTurnStatus.text = state.lastEventSummary

        val isHumanRoll = state.phase == TurnPhase.WAITING_ROLL && state.currentSeat.type == SeatType.HUMAN && !isRollingAnim
        btnRoll.isEnabled = isHumanRoll
        btnRoll.alpha = if (isHumanRoll) 1f else 0.55f

        seatsRow.removeAllViews()
        state.activeSeats.forEach { s ->
            val active = s.color == state.currentSeat.color && state.phase != TurnPhase.GAME_OVER
            val chip = TextView(this).apply {
                text = "${s.displayName}\n${s.finishedCount}/4${if (s.finishedRank != null) " • #${s.finishedRank}" else ""}"
                setTextColor(if (active) Color.WHITE else 0xFF1C2140.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(5), dp(6), dp(5))
                background = GradientDrawable().apply {
                    setColor(if (active) s.color.primaryHex else 0xCCFFFFFF.toInt())
                    cornerRadius = dpf(14f)
                    setStroke(dp(if (active) 2 else 1), s.color.primaryHex)
                }
            }
            seatsRow.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
        }
    }

    private fun handleHumanRollClick() {
        val st = gameState ?: return
        if (isRollingAnim || st.phase != TurnPhase.WAITING_ROLL || st.currentSeat.type != SeatType.HUMAN) return
        performRoll(st)
    }

    private fun performRoll(st: LudoGameState) {
        isRollingAnim = true
        btnRoll.isEnabled = false
        val rollRes = rules.rollDice(st)
        diceView.playRollAnimation(rollRes.dice) {
            isRollingAnim = false
            gameState = rollRes.state
            renderGameState(rollRes.state)
            storage.saveGame(rollRes.state)
            rollRes.events.firstOrNull { it.isMajor }?.let { evt ->
                triggerDirectorEvent(evt, rollRes.state)
            }
            maybeScheduleAiTurn(rollRes.state)
        }
    }

    private fun handleHumanTokenTap(tokenId: Int) {
        val st = gameState ?: return
        if (st.phase != TurnPhase.WAITING_MOVE || st.currentSeat.type != SeatType.HUMAN) return
        if (tokenId !in st.validTokenIds) return
        performMove(st, tokenId)
    }

    private fun performMove(st: LudoGameState, tokenId: Int) {
        val moverIdx = st.currentSeatIndex
        val moveRes = rules.applyMove(st, tokenId)
        gameState = moveRes.state
        boardView.animateTokenMove(moverIdx, tokenId, moveRes.fromProgress, moveRes.toProgress)
        renderGameState(moveRes.state)
        storage.saveGame(moveRes.state)

        // সবচেয়ে গুরুত্বপূর্ণ ইভেন্টটি ডিরেক্টরে পাঠাও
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
        if (storage.banterLevel == BanterLevel.OFF || !event.isMajor) return
        if (!reactionThrottle.shouldReact(event)) return
        if (!isOnline()) {
            tvOfflineBanner.visibility = View.VISIBLE
            return
        }
        val fromUser = event is LudoEvent.UserSpoke
        lifecycleScope.launch {
            when (val res = director.requestReactions(event, state, storage.banterLevel, recentBubbles.toList())) {
                is LudoDirector.DirectorOutcome.Success -> {
                    tvOfflineBanner.visibility = View.GONE
                    voice.enqueueLines(res.lines, storage.voiceEnabled, directorMs = res.directorMs, fromUserSpeech = fromUser)
                }
                is LudoDirector.DirectorOutcome.OfflineOrError -> {
                    tvOfflineBanner.text = "${res.reason} — খেলা স্বাভাবিকভাবে চলবে।"
                    tvOfflineBanner.visibility = View.VISIBLE
                }
                LudoDirector.DirectorOutcome.Skipped -> Unit
            }
        }
    }

    private fun appendBanterBubble(speaker: String, text: String, accent: Int, isUser: Boolean) {
        val bubble = LudoChatBubble(banterSeq++, speaker, text, accent, isUser)
        recentBubbles.add(bubble)
        while (recentBubbles.size > 6) recentBubbles.removeAt(0)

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
