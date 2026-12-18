package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.character.CharacterManager
import com.anas.ai.core.AppUiMode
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
        b = ActivityAvatarBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@AvatarActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        setupAnimeBridge()

        b.btnCharVideo.setOnClickListener {
            engine.store.uiMode = AppUiMode.AVATAR
            charManager.setActiveProfile(CharacterManager.ID_ANAS_OPERATOR)
            setStageMode(0)
        }
        b.btnCharGlobe.setOnClickListener {
            engine.store.uiMode = AppUiMode.CLASSIC
            charManager.setActiveProfile(CharacterManager.ID_QUANTUM_ORB)
            setStageMode(1)
        }
        b.btnCharAnime.setOnClickListener {
            charManager.setActiveProfile(CharacterManager.ID_ANIME_COMPANION)
            setStageMode(2)
        }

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
        b.btnOpenVision.setOnClickListener { GlassScreenRouter.handleBottomTab(this, 1) }
        b.btnOpenChat.setOnClickListener { GlassScreenRouter.handleBottomTab(this, 3) }

        stageMode = when {
            charManager.activeProfile.value.id == CharacterManager.ID_ANIME_COMPANION -> 2
            charManager.activeProfile.value.id == CharacterManager.ID_QUANTUM_ORB -> 1
            else -> 0
        }
        setStageMode(stageMode)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    engine.state.collect { s ->
                        renderState(s)
                    }
                }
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
                        b.btnMute.setIcon(if (muted) R.drawable.ic_cockpit_mic_off else R.drawable.ic_glass_mic)
                    }
                }
            }
        }
    }

    private fun setStageMode(mode: Int) {
        stageMode = mode
        b.avatarVideoView.visibility = if (mode == 0) View.VISIBLE else View.GONE
        b.avatarGlobeView.visibility = if (mode == 1) View.VISIBLE else View.GONE
        b.webViewContainer.visibility = if (mode == 2 && webViewAnime != null) View.VISIBLE else View.GONE
        b.ivCharacterPreview.visibility = if (mode == 2 && webViewAnime == null) View.VISIBLE else View.GONE
        if (mode == 0) b.avatarVideoView.resumePlayback() else b.avatarVideoView.pausePlayback()
        if (mode == 1) b.avatarGlobeView.resumeAnimation() else b.avatarGlobeView.pauseAnimation()
    }

    private fun renderState(s: AssistantState) {
        b.avatarVideoView.setAssistantState(s)
        b.avatarGlobeView.state = s
        b.btnAvatarState.setText(
            when (s) {
                AssistantState.OFFLINE -> "প্রস্তুত • অ্যাভাটার"
                AssistantState.CONNECTING -> "সংযুক্ত হচ্ছে…"
                AssistantState.LISTENING -> "শুনছি…"
                AssistantState.THINKING -> "ভাবছি…"
                AssistantState.SPEAKING -> "কথা বলছি…"
            }
        )
        b.btnMainMic.setText(if (s == AssistantState.OFFLINE) "কথা বলুন" else "থামান")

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
        AnasTheme.applySystemBars(this)
        b.bgGradient.applyTokens()
        b.topBar.applyTokens()
        b.cardStage.applyTokens()
        b.cardControls.applyTokens()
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
