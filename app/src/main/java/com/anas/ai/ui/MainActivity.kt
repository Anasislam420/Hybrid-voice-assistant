package com.anas.ai.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Outline
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.access.AccessDecision
import com.anas.ai.access.AccessGateActivity
import com.anas.ai.access.BlockedActivity
import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterProfile
import com.anas.ai.character.CharacterType
import com.anas.ai.core.AppLockManager
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Confirmation
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.databinding.ActivityMainBinding
import com.anas.ai.databinding.DialogChatModalBinding
import com.anas.ai.girlfriend.EmotionDetector
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassListItemView
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.GlassScreenRouter
import com.anas.ai.ui.design.PersonalityAvatarHelper
import com.anas.ai.ui.view.BeruVideoStageView
import com.anas.ai.voiceid.SpeakerGateUiState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val vm: MainViewModel by viewModels()
    private val adapter = MessageAdapter()
    private var confirmationDialog: AlertDialog? = null
    private val charManager by lazy { CharacterManager.getInstance(this) }

    private var selectedSidebarId: String = "home"
    private var sidebarQuery: String = ""
    private var appUnlockedForSession = false
    private var beruOverlayDismissedByBack = false
    private var lastObservedPersonality: Personality? = null
    private var lastShownAnnouncement: String? = null
    private var lastMoodRenderedKey: Pair<Personality, String?>? = null

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockGreetingAndCards()
            clockHandler.postDelayed(this, 1000)
        }
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            vm.toggleSession()
        } else {
            b.tvError.apply {
                text = getString(R.string.err_no_mic)
                visibility = View.VISIBLE
            }
        }
    }

    private data class SidebarEntry(
        val id: String,
        val title: String,
        @DrawableRes val iconRes: Int,
        val keywords: String,
        val action: () -> Unit
    )

    private data class SidebarGroup(
        val title: String,
        val items: List<SidebarEntry>
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    b.drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                        b.drawerLayout.closeDrawer(GravityCompat.START)
                    }
                    b.beruFullScreenOverlay.visibility == View.VISIBLE -> {
                        dismissBeruOverlayToHome()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        setupTopBarAndSidebar()
        setupHomeActions()
        setupBottomNav()
        setupBeruFullScreenOverlay()
        observeEngineFlows()

        val ac = (application as? AnasApp)?.accessController
        if (ac != null) {
            val cur = ac.decision.value
            if (!ac.hasAcceptedConsent() || cur is AccessDecision.RequireSignIn) {
                startActivity(Intent(this, AccessGateActivity::class.java))
                finish()
                return
            } else if (cur !is AccessDecision.Allow) {
                startActivity(Intent(this, BlockedActivity::class.java))
                finish()
                return
            }
        }

        handleIntent(intent)
        maybePromptAppLock()
        observeAccessGate()
    }

    private fun observeAccessGate() {
        val ac = (application as? AnasApp)?.accessController ?: return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ac.decision.collect { decision ->
                    when (decision) {
                        is AccessDecision.Allow -> {
                            val note = decision.announcement.trim()
                            if (note.isNotEmpty() && note != lastShownAnnouncement) {
                                lastShownAnnouncement = note
                                Toast.makeText(this@MainActivity, note, Toast.LENGTH_LONG).show()
                            }
                        }
                        is AccessDecision.RequireSignIn -> {
                            startActivity(Intent(this@MainActivity, AccessGateActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            })
                            finish()
                        }
                        is AccessDecision.AppDisabled,
                        is AccessDecision.UserBlocked,
                        is AccessDecision.UpdateRequired,
                        is AccessDecision.OfflineVerificationRequired -> {
                            startActivity(Intent(this@MainActivity, BlockedActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            })
                            finish()
                        }
                    }
                }
            }
        }
    }

    private fun setupTopBarAndSidebar() {
        b.topBar.setOnLeftClickListener {
            b.drawerLayout.openDrawer(GravityCompat.START)
        }
        b.topBar.setOnRightClickListener {
            showNotificationSummaryDialog()
        }

        b.etSidebarSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                sidebarQuery = s?.toString()?.trim().orEmpty()
                renderSidebarMenu()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        renderSidebarMenu()
    }

    private fun setupHomeActions() {
        b.cardEnergyChip.setOnClickListener { showPersonalityChooser() }
        b.cardMood.setOnClickListener { showPersonalityChooser() }

        b.globeStage.setOnClickListener {
            if (vm.state.value != AssistantState.OFFLINE) {
                vm.toggleSession()
            } else {
                ensurePermissionThenStart()
            }
        }
        b.globeStage.setOnLongClickListener {
            GlassScreenRouter.openAvatar(this)
            true
        }

        // রোস্ট / গান / মনের কথা পিল বাটন
        b.btnQuickRoast.setOnClickListener {
            vm.engine.switchMode(Personality.COMIC)
            vm.engine.sendTextMessage("একটা মজার বাংলা রোস্ট বা হাস্যরসাত্মক জোকস শোনাও।")
            GlassScreenRouter.handleBottomTab(this, 3)
        }
        b.btnQuickSong.setOnClickListener {
            vm.engine.switchMode(Personality.ASSISTANT)
            vm.engine.sendTextMessage("আমাকে সুন্দর একটা বাংলা গান গেয়ে শোনাও বা সাজেস্ট করো।")
            GlassScreenRouter.handleBottomTab(this, 3)
        }
        b.btnQuickMind.setOnClickListener {
            vm.engine.switchMode(Personality.GIRLFRIEND)
            GlassScreenRouter.handleBottomTab(this, 3)
        }

        b.cardWeather.setOnClickListener {
            vm.engine.sendTextMessage("আজকের আবহাওয়া ও পরিবেশ কেমন?")
            GlassScreenRouter.handleBottomTab(this, 3)
        }

        b.btnCamera.setOnClickListener {
            GlassScreenRouter.handleBottomTab(this, 1)
        }

        b.btnSendHomeChat.setOnClickListener {
            val txt = b.etHomeChat.text?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                vm.engine.sendTextMessage(txt)
                b.etHomeChat.setText("")
                GlassScreenRouter.handleBottomTab(this, 3)
            } else {
                GlassScreenRouter.handleBottomTab(this, 3)
            }
        }
    }

    private fun setupBottomNav() {
        b.bottomNav.setSelectedTab(0)
        b.bottomNav.setOnTabSelectedListener { idx ->
            GlassScreenRouter.handleBottomTab(this, idx)
        }
        b.bottomNav.setOnMicClickListener {
            if (vm.state.value != AssistantState.OFFLINE) {
                vm.toggleSession()
            } else {
                ensurePermissionThenStart()
            }
        }
        b.bottomNav.setOnMicLongClickListener {
            val muted = vm.toggleMicMute()
            Toast.makeText(
                this,
                if (muted) "মাইক্রোফোন মিউট করা হয়েছে। মেসেজিং অটোমেশন চালু থাকবে।" else "মাইক্রোফোন চালু করা হয়েছে।",
                Toast.LENGTH_SHORT
            ).show()
            true
        }
    }

    private fun observeEngineFlows() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.state.collect(::renderState) }
                launch {
                    vm.level.collect { lvl ->
                        b.holographicEarth.setAudioLevel(lvl)
                        b.proceduralGlobe.audioLevel = lvl
                        b.lottieEarthOrb.audioLevel = lvl
                        b.beruEdgeGlow.audioLevel = lvl
                    }
                }
                launch {
                    charManager.activeProfile.collect { profile ->
                        renderCharacterOrbImage(profile)
                    }
                }
                launch {
                    vm.messages.collect { list ->
                        val lastUserText = list.lastOrNull { it.role == Role.USER }?.text
                        val renderUi = {
                            adapter.submitList(list)
                            val moodKey = vm.engine.store.personality to lastUserText
                            if (moodKey != lastMoodRenderedKey) {
                                lastMoodRenderedKey = moodKey
                                updateMoodCard(lastUserText)
                            }
                        }
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            renderUi()
                        } else {
                            runOnUiThread { renderUi() }
                        }
                    }
                }
                launch {
                    vm.error.collect {
                        b.tvError.text = it.orEmpty()
                        b.tvError.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE
                    }
                }
                launch { vm.confirmation.collect(::renderConfirmation) }
                launch {
                    vm.isMicMuted.collect { muted ->
                        b.bottomNav.setMicState(vm.state.value != AssistantState.OFFLINE, muted)
                        updateBeruOverlayControls(vm.state.value, muted)
                    }
                }
                launch {
                    vm.engine.activePersonality.collect { p ->
                        val isBeru = p == Personality.BERU
                        if (isBeru && lastObservedPersonality != Personality.BERU) {
                            beruOverlayDismissedByBack = false
                        }
                        lastObservedPersonality = p

                        b.holographicEarth.shadowAuraMode = isBeru
                        b.lottieEarthOrb.shadowAuraMode = isBeru
                        if (isBeru) {
                            triggerHeavyBeruHaptic(75L, 210)
                            if (!beruOverlayDismissedByBack) {
                                showBeruFullScreenOverlay()
                            }
                        } else {
                            beruOverlayDismissedByBack = false
                            hideBeruFullScreenOverlay()
                        }
                        updateMoodCard(vm.messages.value.lastOrNull { m -> m.role == Role.USER }?.text)
                        renderState(vm.state.value)
                    }
                }
                launch {
                    vm.engine.beruDramaticCue.collect {
                        if (vm.engine.activePersonality.value == Personality.BERU) {
                            triggerHeavyBeruHaptic(55L, 235)
                        }
                    }
                }
                launch {
                    vm.engine.speakerGateStatus.collect {
                        renderState(vm.state.value)
                    }
                }
            }
        }
    }

    private fun buildSidebarGroups(): List<SidebarGroup> = listOf(
        SidebarGroup(
            title = "হোম",
            items = listOf(
                SidebarEntry("home", "হোম", R.drawable.ic_glass_home, "home main") {
                    b.drawerLayout.closeDrawer(GravityCompat.START)
                },
                SidebarEntry("avatar", "অ্যাভাটার ও চরিত্র", R.drawable.ic_glass_user, "avatar character video globe") {
                    GlassScreenRouter.openAvatar(this)
                },
                SidebarEntry("chat", "চ্যাট ও হিস্ট্রি", R.drawable.ic_glass_chat, "chat history conversation") {
                    GlassScreenRouter.handleBottomTab(this, 3)
                }
            )
        ),
        SidebarGroup(
            title = "কাজকর্ম",
            items = listOf(
                SidebarEntry("vision", "স্ক্যান ও ভিশন", R.drawable.ic_glass_scan, "vision camera scan overlay") {
                    GlassScreenRouter.handleBottomTab(this, 1)
                },
                SidebarEntry("memory", "স্মৃতি ও পছন্দ", R.drawable.ic_glass_memory, "memory likes routine") {
                    GlassScreenRouter.handleBottomTab(this, 2)
                },
                SidebarEntry("routines", "রুটিন ও অটোমেশন", R.drawable.ic_glass_routine, "routine automation proactive tools") {
                    GlassScreenRouter.openRoutines(this)
                },
                SidebarEntry("apps", "অ্যাপস ও কানেক্টর", R.drawable.ic_glass_apps, "apps whatsapp gmail connectors") {
                    GlassScreenRouter.openApps(this)
                },
                SidebarEntry("messaging", "ইমেইল ও মেসেজিং", R.drawable.ic_glass_mail, "email message whatsapp messenger") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_MESSAGING)
                },
                SidebarEntry("calling", "AI কলিং এজেন্ট", R.drawable.ic_glass_phone, "calling agent whatsapp imo messenger") {
                    GlassScreenRouter.openCallingAgent(this)
                },
                SidebarEntry("tools", "টুলস ও রুট", R.drawable.ic_glass_terminal, "tools root terminal control") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_ROOT)
                }
            )
        ),
        SidebarGroup(
            title = "সিস্টেম",
            items = listOf(
                SidebarEntry("settings", "সেটিংস", R.drawable.ic_glass_settings, "settings preferences") {
                    GlassScreenRouter.openSettings(this)
                },
                SidebarEntry("gaming_zone", "গেমিং জোন", R.drawable.ic_glass_bolt, "gaming zone ludo game play") {
                    GlassScreenRouter.openGamingZone(this)
                },
                SidebarEntry("creative_studio", "ক্রিয়েটিভ স্টুডিও", R.drawable.ic_glass_globe, "creative studio website landing page html5 game builder code") {
                    GlassScreenRouter.openCreativeStudio(this)
                },
                SidebarEntry("voice", "ভয়েস ও ওয়েক-ওয়ার্ড", R.drawable.ic_glass_mic, "voice wake word hey anas") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_VOICE)
                },
                SidebarEntry("a11y", "অ্যাক্সেসিবিলিটি ও ওভারলে", R.drawable.ic_glass_shield, "accessibility overlay safety") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_A11Y_OVERLAY)
                },
                SidebarEntry("privacy", "প্রাইভেসি ও App Lock", R.drawable.ic_glass_lock, "privacy app lock pin fingerprint") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_PRIVACY)
                }
            )
        ),
        SidebarGroup(
            title = "অন্যান্য",
            items = listOf(
                SidebarEntry("profile", "প্রোফাইল ও অ্যাকাউন্ট", R.drawable.ic_glass_user, "profile account api") {
                    GlassScreenRouter.openProfile(this)
                },
                SidebarEntry("connectors", "যুক্ত অ্যাকাউন্ট", R.drawable.ic_glass_link, "github notion telegram aurelia") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_CONNECTORS)
                },
                SidebarEntry("notif", "নোটিফিকেশন ও অবস্থা", R.drawable.ic_glass_bell, "notifications status") {
                    showNotificationSummaryDialog()
                },
                SidebarEntry("about", "সম্পর্কে ও আপগ্রেড", R.drawable.ic_glass_star, "about upgrade version") {
                    GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_ABOUT)
                }
            )
        )
    )

    private fun renderSidebarMenu() {
        val container = b.llSidebarItems
        container.removeAllViews()
        val t = AnasTheme.tokens
        val d = resources.displayMetrics.density
        val q = sidebarQuery.lowercase()

        for (group in buildSidebarGroups()) {
            val filtered = if (q.isEmpty()) group.items else {
                group.items.filter {
                    it.title.lowercase().contains(q) ||
                        it.keywords.lowercase().contains(q) ||
                        group.title.lowercase().contains(q)
                }
            }
            if (filtered.isEmpty()) continue

            val header = TextView(this).apply {
                text = group.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(t.textSecondary)
                AnasTheme.applyBengaliSafeTypography(this, 1.15f)
                setPadding((6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            }
            container.addView(header)

            for (entry in filtered) {
                val pill = GlassListItemView(this).apply {
                    setTitle(entry.title)
                    setIcon(entry.iconRes)
                    setSoftPastelAccent(AnasTheme.sidebarPastelAccent(entry.id))
                    setSelectedItem(entry.id == selectedSidebarId, bluePinkGradient = true)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * d).toInt() }
                    setOnClickListener {
                        selectedSidebarId = entry.id
                        renderSidebarMenu()
                        b.drawerLayout.closeDrawer(GravityCompat.START)
                        entry.action()
                    }
                }
                pill.applyTokens(t)
                container.addView(pill)
            }
        }
    }

    private fun updateClockGreetingAndCards() {
        try {
            val now = Calendar.getInstance()
            val hour = now.get(Calendar.HOUR_OF_DAY)
            b.tvGreeting.text = when (hour) {
                in 5..11 -> "শুভ সকাল,"
                in 12..15 -> "শুভ দুপুর,"
                in 16..17 -> "শুভ বিকাল,"
                in 18..20 -> "শুভ সন্ধ্যা,"
                else -> "শুভ রাত্রি,"
            }
            b.tvUserName.text = vm.engine.globalMemory.userName

            val dayFmt = SimpleDateFormat("dd", Locale.US)
            val subFmt = SimpleDateFormat("EEE, MMM", Locale.US)
            b.tvDateDay.text = dayFmt.format(now.time)
            b.tvDateSub.text = subFmt.format(now.time)

            val online = isNetworkConnected()
            b.tvWeatherMain.text = if (online) "অনলাইন" else "অফলাইন"
            b.tvWeatherSub.text = when (hour) {
                in 5..11 -> "সতেজ সকাল"
                in 12..16 -> "উজ্জ্বল দিন"
                in 17..20 -> "শীতল সন্ধ্যা"
                else -> "নীরব রাত"
            }
        } catch (_: Throwable) {}
    }

    private fun updateMoodCard(lastUserText: String?) {
        val personality = vm.engine.store.personality
        PersonalityAvatarHelper.bindCircularAvatar(
            b.ivMoodPersonaAvatar,
            glowContainer = null,
            personality = personality,
            strokeWidthDp = 1.2f
        )
        b.tvMoodTitle.text = when (personality) {
            Personality.GIRLFRIEND -> "স্নেহময়ী"
            Personality.COMIC -> "ফুরফুরে (লিয়া)"
            Personality.ROOT_PRO -> "JARVIS"
            Personality.BERU -> "শ্যাডো মার্শাল (বিরু)"
            Personality.ASSISTANT -> "প্রস্তুত (আলিয়া)"
        }
        val emotion = EmotionDetector.detect(lastUserText.orEmpty())
        b.tvMoodSub.text = when (emotion) {
            EmotionDetector.DetectedEmotion.HAPPY -> "আনন্দিত"
            EmotionDetector.DetectedEmotion.EXCITED -> "উৎসাহী"
            EmotionDetector.DetectedEmotion.SAD -> "সহমর্মী"
            EmotionDetector.DetectedEmotion.FRUSTRATED -> "শান্ত পাশে"
            EmotionDetector.DetectedEmotion.ANXIOUS -> "যত্নশীল"
            EmotionDetector.DetectedEmotion.ANGRY -> "ধৈর্যশীল"
            EmotionDetector.DetectedEmotion.NEUTRAL -> "সব ঠিক"
        }
    }

    private fun renderState(s: AssistantState) {
        try {
            b.holographicEarth.state = s
            b.proceduralGlobe.state = s
            b.lottieEarthOrb.state = s
            b.beruEdgeGlow.state = s
            b.bottomNav.setMicState(s != AssistantState.OFFLINE, vm.isMicMuted.value)
            updateBeruOverlayControls(s, vm.isMicMuted.value)

            val gate = vm.engine.speakerGateStatus.value
            b.tvVoiceStateChip.text = when {
                vm.isMicMuted.value -> "মাইক মিউট করা"
                s == AssistantState.LISTENING && gate.uiState == SpeakerGateUiState.STRANGER_BLOCKED ->
                    "অচেনা কণ্ঠ ফিল্টার করা হচ্ছে…"
                s == AssistantState.LISTENING && gate.uiState == SpeakerGateUiState.CHECKING ->
                    "মালিকের কণ্ঠ যাচাই হচ্ছে…"
                s == AssistantState.LISTENING && gate.uiState == SpeakerGateUiState.OWNER_ACTIVE ->
                    "শুনছি… (মালিকের কণ্ঠ)"
                else -> when (s) {
                    AssistantState.OFFLINE -> "ট্যাপ করে কথা বলুন"
                    AssistantState.CONNECTING -> "সংযোগ হচ্ছে…"
                    AssistantState.LISTENING -> "শুনছি…"
                    AssistantState.THINKING -> "ভাবছি…"
                    AssistantState.SPEAKING -> "বলছি…"
                }
            }

            val wakeOn = vm.engine.wakeWordState.value.name
            b.tvEnergyLabel.text = if (s == AssistantState.OFFLINE) {
                if (vm.engine.store.wakeWordEnabled) "ওয়েক\n$wakeOn" else "প্রস্তুত\n${vm.engine.store.personality.voice}"
            } else {
                "সক্রিয়\nলাইভ"
            }
        } catch (_: Throwable) {}
    }

    private fun showPersonalityChooser() {
        PersonalityAvatarHelper.showPersonalityChooserDialog(
            context = this,
            current = vm.engine.store.personality,
            title = getString(R.string.mode_title)
        ) { picked ->
            vm.engine.switchMode(picked)
            updateMoodCard(vm.messages.value.lastOrNull { it.role == Role.USER }?.text)
            renderState(vm.state.value)
        }
    }

    private fun showNotificationSummaryDialog() {
        val wake = if (vm.engine.store.wakeWordEnabled) vm.engine.wakeWordState.value.name else "বন্ধ"
        val auto = if (vm.automationPaused.value) "বিরতিতে" else "সক্রিয়"
        val root = vm.engine.rootChecker.status.name
        AlertDialog.Builder(this)
            .setTitle("সিস্টেম ও নোটিফিকেশন অবস্থা")
            .setMessage(
                "• AI ইঞ্জিন: ${vm.state.value.name}\n" +
                    "• ওয়েক-ওয়ার্ড (Hey Anas): $wake\n" +
                    "• অটোমেশন: $auto\n" +
                    "• Root: $root\n" +
                    "• ইন্টারনেট: ${if (isNetworkConnected()) "অনলাইন" else "অফলাইন"}"
            )
            .setPositiveButton("সেটিংস") { _, _ -> GlassScreenRouter.openSettings(this) }
            .setNegativeButton("ঠিক আছে", null)
            .show()
    }

    private fun showChatModalDialog() {
        val dialogView = DialogChatModalBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this).setView(dialogView.root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialogView.rvModalMessages.layoutManager = LinearLayoutManager(this)
        dialogView.rvModalMessages.adapter = adapter
        dialogView.btnCloseChat.setOnClickListener { dialog.dismiss() }
        dialogView.btnModalSend.setOnClickListener {
            val query = dialogView.etModalInput.text.toString().trim()
            if (query.isNotEmpty()) {
                vm.engine.sendTextMessage(query)
                dialogView.etModalInput.setText("")
            }
        }
        vm.engine.onChatScreenOpened()
        dialog.show()
    }

    private fun maybePromptAppLock() {
        if (appUnlockedForSession) return
        val lock = AppLockManager(this)
        if (!lock.isLockEnabled || !lock.hasPin()) {
            appUnlockedForSession = true
            return
        }
        val input = EditText(this).apply {
            hint = "PIN দিন"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(36, 28, 36, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("ANAS AI আনলক করুন")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("আনলক") { d, _ ->
                if (lock.verifyPin(input.text?.toString().orEmpty())) {
                    appUnlockedForSession = true
                    d.dismiss()
                } else {
                    Toast.makeText(this, "ভুল PIN", Toast.LENGTH_SHORT).show()
                    maybePromptAppLock()
                }
            }
            .setNegativeButton("বন্ধ করুন") { _, _ -> finish() }
            .show()
    }

    private fun isNetworkConnected(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = if (net != null) cm.getNetworkCapabilities(net) else null
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Throwable) {
        false
    }

    private fun ensurePermissionThenStart() {
        val need = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.RECORD_AUDIO
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.CALL_PHONE
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.READ_CONTACTS
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isEmpty()) vm.toggleSession() else permLauncher.launch(need.toTypedArray())
    }

    private fun renderConfirmation(c: Confirmation?) {
        try {
            confirmationDialog?.dismiss()
            confirmationDialog = null
            if (c == null) return
            confirmationDialog = AlertDialog.Builder(this)
                .setTitle(R.string.conf_title)
                .setMessage(c.message)
                .setCancelable(false)
                .setPositiveButton(R.string.conf_allow) { _, _ -> c.result.complete(true) }
                .setNegativeButton(R.string.conf_cancel) { _, _ -> c.result.complete(false) }
                .show()
        } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.bgSidebar.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardEnergyChip.applyTokens(t)
        b.btnQuickRoast.applyTokens(t)
        b.btnQuickSong.applyTokens(t)
        b.btnQuickMind.applyTokens(t)
        b.cardWeather.applyTokens(t)
        b.cardToday.applyTokens(t)
        b.cardMood.applyTokens(t)
        b.cardChatInput.applyTokens(t)
        b.cardSidebarSearch.applyTokens(t)
        b.bottomNav.applyTokens(t)
        b.bottomNav.setSelectedTab(0)
        renderState(vm.state.value)

        b.tvGreeting.setTextColor(t.textSecondary)
        b.tvUserName.setTextColor(t.textPrimary)
        b.tvEnergyLabel.setTextColor(t.textPrimary)
        b.tvVoiceStateChip.setTextColor(t.textSecondary)
        b.tvWeatherLabel.setTextColor(t.textSecondary)
        b.tvWeatherMain.setTextColor(t.textPrimary)
        b.tvWeatherSub.setTextColor(t.textMuted)
        b.tvTodayLabel.setTextColor(t.textSecondary)
        b.tvDateDay.setTextColor(t.textPrimary)
        b.tvDateSub.setTextColor(t.textMuted)
        b.tvMoodLabel.setTextColor(t.textSecondary)
        b.tvMoodTitle.setTextColor(t.textPrimary)
        b.tvMoodSub.setTextColor(t.textMuted)
        b.etHomeChat.setTextColor(t.textPrimary)
        b.etHomeChat.setHintTextColor(t.textMuted)
        b.tvSidebarAppName.setTextColor(t.textPrimary)
        b.tvSidebarSubtitle.setTextColor(t.textSecondary)
        b.etSidebarSearch.setTextColor(t.textPrimary)
        b.etSidebarSearch.setHintTextColor(t.textMuted)
        b.tvSidebarVersion.setTextColor(t.textMuted)

        selectedSidebarId = "home"
        renderSidebarMenu()
        applyHomeOrbStyle()
        clockHandler.post(clockRunnable)
        updateClockGreetingAndCards()
        updateMoodCard(vm.messages.value.lastOrNull { it.role == Role.USER }?.text)

        if (b.beruFullScreenOverlay.visibility == View.VISIBLE) {
            b.beruVideoStage.resumePlayback()
            b.beruEdgeGlow.resumeAnimation()
        }
        vm.engine.resumeBeruBgmIfActive()
        (application as? AnasApp)?.accessController?.analytics?.logScreenView("home")
        if (vm.engine.store.wakeWordEnabled &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            vm.engine.wakeWordState.value == com.anas.ai.wakeword.WakeWordSessionState.OFF
        ) {
            vm.engine.enableWakeWordListening(persist = false)
        }
    }

    private fun applyHomeOrbStyle() {
        val style = vm.engine.store.orbStyle
        b.holographicEarth.applyTokens()
        when (style) {
            SecureKeyStore.ORB_STYLE_EARTH -> {
                b.holographicEarth.visibility = View.GONE
                b.holographicEarth.pauseAnimation()
                b.frameCharacter.visibility = View.GONE
                b.lottieEarthOrb.visibility = View.GONE
                b.lottieEarthOrb.pauseOrb()
                b.proceduralGlobe.visibility = View.VISIBLE
                b.proceduralGlobe.resumeAnimation()
            }
            SecureKeyStore.ORB_STYLE_LOTTIE -> {
                b.holographicEarth.visibility = View.GONE
                b.holographicEarth.pauseAnimation()
                b.frameCharacter.visibility = View.GONE
                b.proceduralGlobe.visibility = View.GONE
                b.proceduralGlobe.pauseAnimation()
                b.lottieEarthOrb.visibility = View.VISIBLE
                b.lottieEarthOrb.resumeOrb()
            }
            else -> {
                b.proceduralGlobe.visibility = View.GONE
                b.proceduralGlobe.pauseAnimation()
                b.lottieEarthOrb.visibility = View.GONE
                b.lottieEarthOrb.pauseOrb()
                b.holographicEarth.visibility = View.VISIBLE
                b.holographicEarth.resumeAnimation()
                b.frameCharacter.visibility = View.VISIBLE
                renderCharacterOrbImage(charManager.activeProfile.value)
            }
        }
    }

    private fun renderCharacterOrbImage(profile: CharacterProfile) {
        if (profile.type == CharacterType.CUSTOM_URI && !profile.customUriString.isNullOrBlank()) {
            b.ivCharacterAvatar.scaleType = ImageView.ScaleType.CENTER_CROP
            b.ivCharacterAvatar.clipToOutline = true
            b.ivCharacterAvatar.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val sz = minOf(view.width, view.height)
                    val left = (view.width - sz) / 2
                    val top = (view.height - sz) / 2
                    outline.setOval(left, top, left + sz, top + sz)
                }
            }
            runCatching { b.ivCharacterAvatar.setImageURI(Uri.parse(profile.customUriString)) }
                .onFailure { b.ivCharacterAvatar.setImageResource(R.drawable.char_anas_operator) }
        } else {
            b.ivCharacterAvatar.clipToOutline = false
            b.ivCharacterAvatar.scaleType = ImageView.ScaleType.FIT_CENTER
            val resId = if (profile.type == CharacterType.HOLOGRAPHIC_ORB) {
                R.drawable.char_anas_operator
            } else {
                profile.drawableResId ?: R.drawable.char_anas_operator
            }
            b.ivCharacterAvatar.setImageResource(resId)
        }
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
        b.holographicEarth.pauseAnimation()
        b.proceduralGlobe.pauseAnimation()
        b.lottieEarthOrb.pauseOrb()
        b.beruVideoStage.pausePlayback()
        b.beruEdgeGlow.pauseAnimation()
        vm.engine.pauseBeruBgmForLifecycle()
    }

    override fun onDestroy() {
        super.onDestroy()
        b.beruVideoStage.release()
    }

    private fun setupBeruFullScreenOverlay() {
        b.beruVideoStage.onEntryStateChanged = { isEntryPlaying ->
            vm.engine.setBeruEntryVideoPlaying(isEntryPlaying)
        }
        b.beruBtnBack.setOnClickListener {
            dismissBeruOverlayToHome()
        }
        b.beruBtnSettings.setOnClickListener {
            GlassScreenRouter.openSettings(this)
        }
        b.beruBtnMicMute.setOnClickListener {
            val muted = vm.toggleMicMute()
            updateBeruOverlayControls(vm.state.value, muted)
            Toast.makeText(
                this,
                if (muted) "মাইক্রোফোন মিউট করা হয়েছে।" else "মাইক্রোফোন চালু করা হয়েছে।",
                Toast.LENGTH_SHORT
            ).show()
        }
        b.beruBtnChat.setOnClickListener {
            GlassScreenRouter.handleBottomTab(this, 3)
        }
        b.beruBtnPower.setOnClickListener {
            if (vm.state.value != AssistantState.OFFLINE) {
                vm.toggleSession()
            } else {
                ensurePermissionThenStart()
            }
        }
        b.beruBtnPower.setOnLongClickListener {
            showPersonalityChooser()
            true
        }
    }

    private fun showBeruFullScreenOverlay() {
        if (b.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            b.drawerLayout.closeDrawer(GravityCompat.START)
        }
        b.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        if (b.beruFullScreenOverlay.visibility != View.VISIBLE) {
            b.beruFullScreenOverlay.visibility = View.VISIBLE
        }
        b.beruEdgeGlow.resumeAnimation()
        if (b.beruVideoStage.phase == BeruVideoStageView.Phase.STOPPED) {
            b.beruVideoStage.startSequence()
        } else {
            b.beruVideoStage.resumePlayback()
        }
        updateBeruOverlayControls(vm.state.value, vm.isMicMuted.value)
    }

    private fun hideBeruFullScreenOverlay() {
        b.beruEdgeGlow.pauseAnimation()
        b.beruVideoStage.release()
        b.beruFullScreenOverlay.visibility = View.GONE
        b.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
    }

    @Suppress("DEPRECATION")
    private fun triggerHeavyBeruHaptic(durationMs: Long, amplitude: Int) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                getSystemService(Vibrator::class.java)
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(
                            durationMs.coerceAtLeast(20L),
                            amplitude.coerceIn(1, 255)
                        )
                    )
                } else {
                    vibrator.vibrate(durationMs.coerceAtLeast(20L))
                }
                return
            }
        } catch (_: Throwable) {}
        b.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun dismissBeruOverlayToHome() {
        beruOverlayDismissedByBack = true
        hideBeruFullScreenOverlay()
    }

    private fun updateBeruOverlayControls(state: AssistantState, muted: Boolean) {
        b.beruBtnMicMute.setImageResource(
            if (muted) R.drawable.ic_cockpit_mic_off else R.drawable.ic_cockpit_mic
        )
        b.beruBtnMicMute.setBackgroundResource(
            if (muted) R.drawable.bg_beru_glass_circle_active else R.drawable.bg_beru_glass_circle
        )
        val live = state != AssistantState.OFFLINE
        b.beruBtnPower.setBackgroundResource(
            if (live) R.drawable.bg_beru_glass_circle_active else R.drawable.bg_beru_glass_circle
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        try {
            val action = intent?.action
            if (action == com.anas.ai.core.VoiceService.ACTION_REARM_MIC) {
                vm.engine.rearmMic()
                return
            }
            if (action == Intent.ACTION_ASSIST ||
                action == Intent.ACTION_VOICE_COMMAND ||
                action == "android.intent.action.SEARCH_LONG_PRESS" ||
                intent?.getBooleanExtra(com.anas.ai.proactive.ProactiveAssistantManager.EXTRA_START_VOICE, false) == true
            ) {
                if (vm.state.value == AssistantState.OFFLINE) {
                    ensurePermissionThenStart()
                }
            }
        } catch (_: Throwable) {}
    }
}
