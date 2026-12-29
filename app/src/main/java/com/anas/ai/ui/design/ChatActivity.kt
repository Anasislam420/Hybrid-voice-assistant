package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.anas.ai.AnasApp
import com.anas.ai.core.AssistantState
import com.anas.ai.databinding.ActivityChatBinding
import kotlinx.coroutines.launch

class ChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityChatBinding
    private val engine by lazy { (application as AnasApp).engine }
    private val adapter = ChatMessageAdapter()
    private var lastMessageCount = 0

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) toggleVoice() else Toast.makeText(this, "মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        b = ActivityChatBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@ChatActivity)
            }
        })

        // হেডার বাটনসমূহ
        b.btnBack.setOnClickListener { GlassNavHelper.finishWithTransition(this) }
        b.btnSettings.setOnClickListener { GlassScreenRouter.openSettings(this) }
        b.btnClearModeChat.setOnClickListener { confirmClearHistory() }
        b.btnModeChip.setOnClickListener { showModePicker() }

        AnasTheme.applyBengaliSafeTypography(b.tvHeaderTitle, 1.12f)
        AnasTheme.applyBengaliSafeTypography(b.tvPersonaStatus, 1.12f)
        AnasTheme.applyBengaliSafeTypography(b.tvModeLabel, 1.12f)

        val lm = LinearLayoutManager(this).apply { stackFromEnd = true }
        b.rvMessages.layoutManager = lm
        b.rvMessages.adapter = adapter
        b.rvMessages.itemAnimator = null // দীর্ঘ চ্যাট ও স্ট্রিমিংয়ে স্মুথ স্ক্রল

        // ইনপুট বার (অপরিবর্তিত লজিক)
        b.btnVisionShortcut.setOnClickListener {
            GlassScreenRouter.handleBottomTab(this, 1)
        }
        b.btnSend.setOnClickListener {
            val query = b.etMessage.text?.toString()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                (application as? AnasApp)?.accessController?.analytics?.logChatStarted(engine.store.personality.key)
                engine.sendTextMessage(query)
                b.etMessage.setText("")
            }
        }

        // নিচের নেভিগেশন (অপরিবর্তিত)
        b.bottomNav.setSelectedTab(3)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener { toggleVoiceWithPerm() }
        b.bottomNav.setOnMicLongClickListener {
            val muted = engine.toggleMicMute()
            Toast.makeText(this, if (muted) "মাইক মিউট" else "মাইক চালু", Toast.LENGTH_SHORT).show()
            true
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    engine.repo.messages.collect { list ->
                        val isNewMessage = list.size > lastMessageCount
                        val nearBottom = lm.findLastVisibleItemPosition() >= (adapter.itemCount - 3)
                        val shouldScroll = list.isNotEmpty() && (lastMessageCount == 0 || isNewMessage || nearBottom)
                        lastMessageCount = list.size

                        adapter.submitMessages(list) {
                            if (shouldScroll && adapter.itemCount > 0) {
                                b.rvMessages.scrollToPosition(adapter.itemCount - 1)
                            }
                        }
                        b.tvEmptyChat.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    engine.state.collect { s ->
                        b.bottomNav.setMicState(s != AssistantState.OFFLINE, engine.isMicMuted.value)
                        refreshHeaderAndMode(s)
                    }
                }
                launch {
                    engine.isMicMuted.collect { muted ->
                        b.bottomNav.setMicState(engine.state.value != AssistantState.OFFLINE, muted)
                    }
                }
                launch {
                    engine.activePersonality.collect {
                        refreshHeaderAndMode(engine.state.value)
                    }
                }
            }
        }

        engine.onChatScreenOpened()
        refreshHeaderAndMode(engine.state.value)
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        b.cardInputBar.applyTokens()
        b.btnSend.applyTokens()
        b.bottomNav.applyTokens()
        b.etMessage.setTextColor(AnasTheme.tokens.textPrimary)
        b.etMessage.setHintTextColor(AnasTheme.tokens.textMuted)
        refreshHeaderAndMode(engine.state.value)
    }

    private fun refreshHeaderAndMode(state: AssistantState) {
        val persona = engine.store.personality
        val statusText = when (state) {
            AssistantState.OFFLINE -> "অফলাইন"
            AssistantState.CONNECTING -> "সংযোগ হচ্ছে…"
            AssistantState.LISTENING -> "শুনছি…"
            AssistantState.THINKING -> "ভাবছি…"
            AssistantState.SPEAKING -> "বলছি…"
        }
        b.tvPersonaStatus.text = "${persona.labelBn} • $statusText"
        b.tvModeLabel.text = persona.labelBn
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setMessage("এই চ্যাট ইতিহাস মুছবেন?")
            .setNegativeButton("বাতিল", null)
            .setPositiveButton("মুছুন") { _, _ ->
                engine.repo.clear()
                Toast.makeText(this, "বর্তমান মোডের ইতিহাস মুছে ফেলা হয়েছে", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showModePicker() {
        PersonalityAvatarHelper.showPersonalityChooserDialog(
            context = this,
            current = engine.store.personality,
            title = "ভয়েস/চ্যাট মোড"
        ) { picked ->
            engine.switchMode(picked)
            refreshHeaderAndMode(engine.state.value)
        }
    }

    private fun toggleVoiceWithPerm() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            toggleVoice()
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun toggleVoice() {
        if (engine.state.value == AssistantState.OFFLINE) engine.startSession() else engine.stopSession()
    }
}
