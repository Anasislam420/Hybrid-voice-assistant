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
import android.view.View
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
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
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.databinding.ActivityAvatarBinding
import com.anas.ai.ui.anime.AnimeAssistantBridge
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
        styleFloating3DGlassControls()
        b.waveAvatar.setBarCount(14)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@AvatarActivity)
            }
        })

        b.btnBack.setOnClickListener { GlassNavHelper.finishWithTransition(this) }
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
                        b.btnMute.background = build3DGlassDrawable(
                            cornerRadiusDp = 999f,
                            fillAlpha = if (muted) 0x7A else 0x4A,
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

    private fun styleFloating3DGlassControls() {
        listOf(b.btnBack, b.btnAvatarSettings, b.btnMute, b.btnTypeChat, b.btnOpenVision, b.btnOpenChat).forEach { btn ->
            btn.background = build3DGlassDrawable(cornerRadiusDp = 999f, fillAlpha = 0x4A)
            AnasTheme.attachPressScale(btn, 0.91f)
        }
        b.pillAvatarState.background = build3DGlassDrawable(cornerRadiusDp = 999f, fillAlpha = 0x44)
        b.bottomControlBar.background = build3DGlassDrawable(cornerRadiusDp = 30f, fillAlpha = 0x3D)
        b.btnMainMic.background = build3DCenterGradientMicDrawable(active = false)
        AnasTheme.attachPressScale(b.btnMainMic, 0.91f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val darkShadow = 0x88000000.toInt()
            listOf(b.btnBack, b.btnAvatarSettings, b.bottomControlBar, b.btnMute, b.btnTypeChat, b.btnOpenVision, b.btnOpenChat).forEach { v ->
                v.outlineAmbientShadowColor = darkShadow
                v.outlineSpotShadowColor = darkShadow
            }
            b.btnMainMic.outlineAmbientShadowColor = 0xAA3B9EFF.toInt()
            b.btnMainMic.outlineSpotShadowColor = 0xCC3B9EFF.toInt()
        }
    }

    /**
     * ৩ডি গ্লাসি ইফেক্ট: বহুমুখী শেড-হাইলাইট লেয়ার + নিচে গভীর বেভেল শেড + ১ dp সাদা রিম বর্ডার।
     * Android 12+ এ ব্লার-সামঞ্জস্যপূর্ণ স্বচ্ছতা ও পুরনো ভার্সনে সলিড-স্বচ্ছ ফলব্যাক।
     */
    private fun build3DGlassDrawable(
        cornerRadiusDp: Float,
        fillAlpha: Int = 0x48,
        tintRed: Boolean = false
    ): Drawable {
        val rPx = AnasTheme.dp(this, cornerRadiusDp)
        val borderPx = AnasTheme.dpInt(this, 1f)
        val insetPx = AnasTheme.dpInt(this, 1.5f)
        val aTop = if (AnasTheme.supportsBackgroundBlur()) (fillAlpha + 0x16).coerceAtMost(0x78) else (fillAlpha + 0x26).coerceAtMost(0x88)
        val aMid = if (AnasTheme.supportsBackgroundBlur()) fillAlpha else (fillAlpha + 0x14).coerceAtMost(0x72)
        val aBot = (aMid - 0x12).coerceAtLeast(0x1E)

        val topColor = if (tintRed) Color.argb(aTop, 244, 63, 94) else Color.argb(aTop, 255, 255, 255)
        val midColor = if (tintRed) Color.argb(aMid, 225, 29, 72) else Color.argb(aMid, 232, 242, 255)
        val botColor = if (tintRed) Color.argb(aBot, 159, 18, 57) else Color.argb(aBot, 198, 220, 248)

        // নিচের গভীর 3D রিম শ্যাডো লেয়ার
        val depthShadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rPx
            setColor(0x36081226)
        }

        // মূল স্বচ্ছ ৩ডি গ্লাস বডি
        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(topColor, midColor, botColor)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rPx
            setStroke(borderPx, 0xB5FFFFFF.toInt())
        }

        // উপরের কাঁচের গ্লসি স্পেকুলার হাইলাইট
        val specular = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x58FFFFFF, 0x14FFFFFF, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rPx
        }

        return LayerDrawable(arrayOf(depthShadow, body, specular)).apply {
            setLayerInset(0, 0, insetPx, 0, 0)
            setLayerInset(1, 0, 0, 0, insetPx)
            setLayerInset(2, insetPx, insetPx, insetPx, insetPx * 3)
        }
    }

    private fun build3DCenterGradientMicDrawable(active: Boolean): Drawable {
        val t = AnasTheme.tokens
        val cTop = if (active) t.accentPink else 0xFF7DD3FC.toInt()
        val cMid = if (active) 0xFF8B5CF6.toInt() else t.accentBlue
        val cBot = if (active) t.accentBlueDeep else 0xFF1E40AF.toInt()
        val inset = AnasTheme.dpInt(this, 2f)

        val outerShadow = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x55051026)
        }
        val sphereBody = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(cTop, cMid, cBot)
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(AnasTheme.dpInt(this@AvatarActivity, 1.5f), 0xE6FFFFFF.toInt())
        }
        val topGloss = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x66FFFFFF, 0x00FFFFFF)
        ).apply {
            shape = GradientDrawable.OVAL
        }
        return LayerDrawable(arrayOf(outerShadow, sphereBody, topGloss)).apply {
            setLayerInset(0, 0, inset, 0, 0)
            setLayerInset(1, 0, 0, 0, inset)
            setLayerInset(2, inset * 2, inset, inset * 2, AnasTheme.dpInt(this@AvatarActivity, 26f))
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
        b.btnMainMic.background = build3DCenterGradientMicDrawable(active = s != AssistantState.OFFLINE)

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
