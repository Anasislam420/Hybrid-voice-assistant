package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterType
import com.anas.ai.core.AppUiMode
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.databinding.ActivityAvatarBinding
import com.anas.ai.ui.anime.AnimeAssistantBridge
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch

class AvatarActivity : AppCompatActivity() {

    private lateinit var b: ActivityAvatarBinding
    private val engine by lazy { (application as AnasApp).engine }
    private val charManager by lazy { CharacterManager.getInstance(this) }
    private var animeBridge: AnimeAssistantBridge? = null
    private var webViewAnime: WebView? = null
    private var stageMode = 0 // 0=Video Avatar, 1=Procedural Globe, 2=Anime WebView
    private var lastState = AssistantState.OFFLINE

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) toggleVoice() else Toast.makeText(this, "মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityAvatarBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyEdgeToEdgeInsets()
        styleFloatingGlassControls()
        b.waveAvatar.setBarCount(14)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@AvatarActivity)
            }
        })

        b.btnBack.setOnClickListener { GlassNavHelper.finishWithTransition(this) }
        b.btnModeToggle.setOnClickListener { showModePickerBottomSheet() }
        b.btnAvatarSettings.setOnClickListener { GlassScreenRouter.openSettings(this) }

        setupAnimeBridge()

        b.btnMainMic.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                toggleVoice()
            } else {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        b.btnMute.setOnClickListener {
            val muted = engine.toggleMicMute()
            Toast.makeText(this, if (muted) "মাইক মিউট" else "মাইক চালু", Toast.LENGTH_SHORT).show()
        }
        b.btnTypeChat.setOnClickListener { showQuickTypeDialog() }
        b.btnOpenVision.setOnClickListener { GlassScreenRouter.handleBottomTab(this, 1) }
        b.btnOpenChat.setOnClickListener { GlassScreenRouter.handleBottomTab(this, 3) }

        syncStageFromCharacter()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { engine.state.collect(::renderState) }
                launch {
                    engine.level.collect { lvl ->
                        b.waveAvatar.setAudioLevel(lvl)
                        b.avatarGlobeView.audioLevel = lvl
                        if (engine.state.value == AssistantState.SPEAKING) animeBridge?.pushAudioRms(lvl)
                    }
                }
                launch {
                    engine.repo.messages.collect { list ->
                        list.lastOrNull { it.role == Role.AI }?.let { animeBridge?.sendAssistantMessage(it.text) }
                    }
                }
                launch {
                    engine.isMicMuted.collect { muted ->
                        b.btnMute.setImageResource(if (muted) R.drawable.ic_cockpit_mic_off else R.drawable.ic_glass_mic)
                        b.btnMute.background = buildTranslucentGlassDrawable(
                            cornerRadiusDp = 999f,
                            fillAlpha = if (muted) 0x77 else 0x45,
                            tintRed = muted
                        )
                    }
                }
                launch {
                    charManager.activeProfile.collect {
                        syncStageFromCharacter()
                    }
                }
            }
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTopPad = AnasTheme.dpInt(this, 12f)
        val baseBottomPad = AnasTheme.dpInt(this, 14f)
        val sidePad = AnasTheme.dpInt(this, 16f)

        ViewCompat.setOnApplyWindowInsetsListener(b.avatarRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topOverlayGroup.setPadding(sidePad, bars.top + baseTopPad, sidePad, 0)
            b.bottomOverlayGroup.setPadding(sidePad, 0, sidePad, bars.bottom + baseBottomPad)
            insets
        }
        ViewCompat.requestApplyInsets(b.avatarRoot)
    }

    private fun styleFloatingGlassControls() {
        listOf(b.btnBack, b.btnModeToggle, b.btnAvatarSettings, b.btnMute, b.btnTypeChat, b.btnOpenVision, b.btnOpenChat).forEach { btn ->
            btn.background = buildTranslucentGlassDrawable(cornerRadiusDp = 999f, fillAlpha = 0x48)
            AnasTheme.attachPressScale(btn, 0.92f)
        }
        b.pillAvatarState.background = buildTranslucentGlassDrawable(cornerRadiusDp = 999f, fillAlpha = 0x45)
        b.bottomControlBar.background = buildTranslucentGlassDrawable(cornerRadiusDp = 30f, fillAlpha = 0x40)
        b.btnMainMic.background = buildCenterGradientMicDrawable(active = false)
        AnasTheme.attachPressScale(b.btnMainMic, 0.92f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val shadow = 0x55000000
            listOf(b.btnBack, b.btnModeToggle, b.btnAvatarSettings, b.bottomControlBar, b.btnMainMic).forEach { v ->
                v.outlineAmbientShadowColor = shadow
                v.outlineSpotShadowColor = shadow
            }
        }
    }

    /**
     * ২০–৩৫% স্বচ্ছ সাদা ফিল, ১ dp হালকা সাদা বর্ডার ও উপরে নরম হাইলাইট।
     * Android 12+ এ ব্যাকড্রপ সিবলিং থাকলে ব্লার চালু করে, পুরনো ভার্সনে স্বচ্ছ-সলিড ফলব্যাক দেয়।
     */
    private fun buildTranslucentGlassDrawable(
        cornerRadiusDp: Float,
        fillAlpha: Int = 0x48,
        tintRed: Boolean = false
    ): Drawable {
        val rPx = AnasTheme.dp(this, cornerRadiusDp)
        val borderPx = AnasTheme.dpInt(this, 1f)
        val safeAlpha = if (AnasTheme.supportsBackgroundBlur()) fillAlpha else (fillAlpha + 0x18).coerceAtMost(0x78)
        val fillColor = if (tintRed) Color.argb(safeAlpha, 225, 29, 72) else Color.argb(safeAlpha, 255, 255, 255)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rPx
            setColor(fillColor)
            setStroke(borderPx, 0x8CFFFFFF.toInt())
        }
        val highlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x38FFFFFF, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rPx
        }
        return LayerDrawable(arrayOf(base, highlight))
    }

    private fun buildCenterGradientMicDrawable(active: Boolean): Drawable {
        val t = AnasTheme.tokens
        val cStart = if (active) t.accentPink else t.accentBlue
        val cEnd = if (active) t.accentBlueDeep else 0xFF6366F1.toInt()
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cStart, cEnd)).apply {
            shape = GradientDrawable.OVAL
            setStroke(AnasTheme.dpInt(this@AvatarActivity, 2f), 0xCCFFFFFF.toInt())
        }
    }

    private fun applyTransparentSystemBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun syncStageFromCharacter() {
        val profile = charManager.activeProfile.value
        val mode = when (profile.type) {
            CharacterType.WEB_ANIME -> 2
            CharacterType.HOLOGRAPHIC_ORB -> 1
            CharacterType.CUSTOM_URI -> 3
            CharacterType.IMAGE_RESOURCE -> 0
        }
        setStageMode(mode, profile.customUriString)
    }

    private fun setStageMode(mode: Int, customUri: String? = null) {
        stageMode = mode
        b.bgGradient.visibility = if (mode == 1) View.VISIBLE else View.GONE
        b.avatarVideoView.visibility = if (mode == 0) View.VISIBLE else View.GONE
        b.avatarGlobeView.visibility = if (mode == 1) View.VISIBLE else View.GONE
        b.webViewContainer.visibility = if (mode == 2 && webViewAnime != null) View.VISIBLE else View.GONE
        b.ivCharacterPreview.visibility = if (mode == 3 || (mode == 2 && webViewAnime == null)) View.VISIBLE else View.GONE

        if (mode == 3 && !customUri.isNullOrBlank()) {
            runCatching { b.ivCharacterPreview.setImageURI(Uri.parse(customUri)) }
                .onFailure { b.ivCharacterPreview.setImageResource(R.drawable.char_anas_operator) }
        } else if (mode == 2 && webViewAnime == null) {
            b.ivCharacterPreview.setImageResource(R.drawable.char_anas_operator)
        }

        if (mode == 1 && AnasTheme.supportsBackgroundBlur()) {
            AnasTheme.applyBlurIfSupported(b.bgGradient, 18f)
        } else {
            AnasTheme.clearBlur(b.bgGradient)
        }

        if (mode == 0) b.avatarVideoView.resumePlayback() else b.avatarVideoView.pausePlayback()
        if (mode == 1) b.avatarGlobeView.resumeAnimation() else b.avatarGlobeView.pauseAnimation()
    }

    private fun showModePickerBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val t = AnasTheme.tokens
        val d = resources.displayMetrics.density

        val container = GlassCardView(this).apply {
            cornerRadiusDp = 28f
            val inner = LinearLayout(this@AvatarActivity).apply {
                orientation = LinearLayout.VERTICAL
                val pad = (18 * d).toInt()
                setPadding(pad, pad, pad, (24 * d).toInt())
            }
            val title = TextView(this@AvatarActivity).apply {
                text = "অ্যাভাটার মোড নির্বাচন করুন"
                textSize = 17f
                setTextColor(t.textPrimary)
                AnasTheme.applyBengaliSafeTypography(this)
                setPadding((4 * d).toInt(), 0, 0, (12 * d).toInt())
            }
            inner.addView(title)

            fun addOption(titleTxt: String, subTxt: String, iconRes: Int, selected: Boolean, onPick: () -> Unit) {
                val item = GlassListItemView(this@AvatarActivity).apply {
                    setTitle(titleTxt)
                    setSubtitle(subTxt)
                    setIcon(iconRes)
                    setSelectedItem(selected, bluePinkGradient = true)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (10 * d).toInt() }
                    setOnClickListener {
                        dialog.dismiss()
                        onPick()
                    }
                }
                item.applyTokens(t)
                inner.addView(item)
            }

            addOption("ভিডিও অ্যাভাটার", "ফুল-স্ক্রিন লাইভ পোর্ট্রেট ও লিপ-সিঙ্ক", R.drawable.ic_glass_user, stageMode == 0) {
                engine.store.uiMode = AppUiMode.AVATAR
                charManager.setActiveProfile(CharacterManager.ID_ANAS_OPERATOR)
                setStageMode(0)
            }
            addOption("প্রসিডিউরাল পৃথিবী", "ঘূর্ণায়মান থ্রি-ডি ইফেক্ট গ্লোব", R.drawable.ic_glass_globe, stageMode == 1) {
                engine.store.uiMode = AppUiMode.CLASSIC
                charManager.setActiveProfile(CharacterManager.ID_QUANTUM_ORB)
                setStageMode(1)
            }
            addOption("অ্যানিমে ২ডি সঙ্গী", "ইন্টারঅ্যাক্টিভ ২ডি অ্যাভাটার", R.drawable.ic_glass_heart, stageMode == 2) {
                charManager.setActiveProfile(CharacterManager.ID_ANIME_COMPANION)
                setStageMode(2)
            }

            addView(inner)
            applyTokens(t)
        }

        val wrapper = FrameLayout(this).apply {
            val m = (12 * d).toInt()
            setPadding(m, m, m, m)
            addView(container, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        dialog.setContentView(wrapper)
        (wrapper.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)
        dialog.show()
    }

    private fun showQuickTypeDialog() {
        val t = AnasTheme.tokens
        val input = EditText(this).apply {
            hint = "ANAS-কে কিছু লিখুন…"
            setTextColor(t.textPrimary)
            setHintTextColor(t.textMuted)
            AnasTheme.applyBengaliSafeTypography(this)
            background = AnasTheme.buildGlassDrawable(this@AvatarActivity, cornerRadiusDp = 18f, t = t)
            setPadding(34, 24, 34, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("বার্তা পাঠান")
            .setView(input)
            .setPositiveButton("পাঠান") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    engine.sendTextMessage(text)
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun renderState(s: AssistantState) {
        b.avatarVideoView.setAssistantState(s)
        b.avatarGlobeView.state = s
        b.tvAvatarState.text = when (s) {
            AssistantState.OFFLINE -> "READY"
            AssistantState.CONNECTING -> "সংযুক্ত হচ্ছে…"
            AssistantState.LISTENING -> "শুনছি…"
            AssistantState.THINKING -> "ভাবছি…"
            AssistantState.SPEAKING -> "বলছি…"
        }
        b.tvAvatarSubtitle.text = when (s) {
            AssistantState.OFFLINE -> "QUANTUM AVATAR • READY"
            AssistantState.CONNECTING -> "QUANTUM LINK • CONNECTING"
            AssistantState.LISTENING -> "VOICE • LISTENING"
            AssistantState.THINKING -> "NEURAL • THINKING"
            AssistantState.SPEAKING -> "SYNTHESIZED VOICE"
        }
        b.dotAvatarState.setImageResource(
            when (s) {
                AssistantState.OFFLINE -> R.drawable.dot_gray
                AssistantState.CONNECTING -> R.drawable.dot_cyan
                AssistantState.LISTENING -> R.drawable.dot_purple
                AssistantState.THINKING -> R.drawable.dot_amber
                AssistantState.SPEAKING -> R.drawable.dot_green
            }
        )
        b.btnMainMic.background = buildCenterGradientMicDrawable(active = s != AssistantState.OFFLINE)

        animeBridge?.let { bridge ->
            when (s) {
                AssistantState.OFFLINE -> {
                    if (lastState == AssistantState.SPEAKING) bridge.notifySpeechEnd()
                    bridge.setConnectionState("DISCONNECTED"); bridge.setListeningState(false); bridge.setEmotion("IDLE")
                }
                AssistantState.CONNECTING -> {
                    bridge.setConnectionState("CONNECTED"); bridge.setListeningState(false); bridge.setEmotion("THINKING")
                }
                AssistantState.LISTENING -> {
                    bridge.setConnectionState("CONNECTED"); bridge.setListeningState(true); bridge.setEmotion("LISTENING")
                }
                AssistantState.THINKING -> {
                    bridge.setConnectionState("CONNECTED"); bridge.setListeningState(false); bridge.setEmotion("THINKING")
                }
                AssistantState.SPEAKING -> {
                    bridge.setConnectionState("CONNECTED"); bridge.setListeningState(false)
                    bridge.setEmotion(if (engine.store.personality == Personality.GIRLFRIEND) "HAPPY" else "SPEAKING")
                    if (lastState != AssistantState.SPEAKING) bridge.notifySpeechStart("AMPLITUDE_FALLBACK")
                }
            }
        }
        lastState = s
    }

    private fun setupAnimeBridge() {
        try {
            val wv = WebView(this)
            b.webViewContainer.addView(wv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val bridge = AnimeAssistantBridge(this, wv, object : AnimeAssistantBridge.HostListener {
                override fun onUserTextMessage(text: String) { engine.sendTextMessage(text) }
                override fun onStartListeningRequested() { if (engine.state.value == AssistantState.OFFLINE) toggleVoice() }
                override fun onStopListeningRequested() { if (engine.state.value != AssistantState.OFFLINE) toggleVoice() }
                override fun onQuickActionTriggered(category: String) {
                    if (category == "SETTINGS") GlassScreenRouter.openSettings(this@AvatarActivity)
                }
                override fun onCharacterInteraction(interactionType: String) { animeBridge?.setEmotion("HAPPY") }
            })
            bridge.setupWebView()
            webViewAnime = wv
            animeBridge = bridge
        } catch (_: Throwable) {
            webViewAnime = null
            animeBridge = null
        }
    }

    private fun toggleVoice() {
        if (engine.state.value == AssistantState.OFFLINE) engine.startSession() else engine.stopSession()
    }

    override fun onResume() {
        super.onResume()
        applyTransparentSystemBars()
        b.bgGradient.applyTokens()
        if (stageMode == 0) b.avatarVideoView.resumePlayback()
        if (stageMode == 1) b.avatarGlobeView.resumeAnimation()
        animeBridge?.onActivityResume()
    }

    override fun onPause() {
        super.onPause()
        b.avatarVideoView.pausePlayback()
        b.avatarGlobeView.pauseAnimation()
        animeBridge?.onActivityPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        b.avatarVideoView.release()
    }
}
