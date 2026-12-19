package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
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
import com.anas.ai.core.Personality
import com.anas.ai.databinding.ActivityChatBinding
import com.anas.ai.ui.MessageAdapter
import kotlinx.coroutines.launch

class ChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityChatBinding
    private val engine by lazy { (application as AnasApp).engine }
    private val adapter = MessageAdapter()

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) toggleVoice() else Toast.makeText(this, "মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityChatBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@ChatActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        b.rvMessages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        b.rvMessages.adapter = adapter

        b.btnModeChip.setOnClickListener { showModePicker() }
        b.btnClearModeChat.setOnClickListener {
            engine.repo.clear()
            Toast.makeText(this, "বর্তমান মোডের ইতিহাস মুছে ফেলা হয়েছে", Toast.LENGTH_SHORT).show()
        }

        b.btnVisionShortcut.setOnClickListener {
            GlassScreenRouter.handleBottomTab(this, 1)
        }

        b.btnSend.setOnClickListener {
            val query = b.etMessage.text?.toString()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                (application as? com.anas.ai.AnasApp)?.accessController?.analytics?.logChatStarted(engine.store.personality.key)
                engine.sendTextMessage(query)
                b.etMessage.setText("")
            }
        }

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
                        adapter.submitList(list) {
                            if (list.isNotEmpty()) b.rvMessages.scrollToPosition(list.lastIndex)
                        }
                        b.tvEmptyChat.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    engine.state.collect { s ->
                        b.bottomNav.setMicState(s != AssistantState.OFFLINE, engine.isMicMuted.value)
                    }
                }
                launch {
                    engine.isMicMuted.collect { muted ->
                        b.bottomNav.setMicState(engine.state.value != AssistantState.OFFLINE, muted)
                    }
                }
                launch {
                    engine.activePersonality.collect {
                        refreshModeLabel()
                    }
                }
            }
        }

        engine.onChatScreenOpened()
        refreshModeLabel()
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        b.bgGradient.applyTokens()
        b.topBar.applyTokens()
        b.cardMessages.applyTokens()
        b.cardInputBar.applyTokens()
        b.btnModeChip.applyTokens()
        b.btnClearModeChat.applyTokens()
        b.btnSend.applyTokens()
        b.bottomNav.applyTokens()
        b.etMessage.setTextColor(AnasTheme.tokens.textPrimary)
        b.etMessage.setHintTextColor(AnasTheme.tokens.textMuted)
        b.tvEmptyChat.setTextColor(AnasTheme.tokens.textSecondary)
        refreshModeLabel()
    }

    private fun refreshModeLabel() {
        b.btnModeChip.setText("মোড: ${engine.store.personality.labelBn}")
    }

    private fun showModePicker() {
        val entries = Personality.entries
        AlertDialog.Builder(this)
            .setTitle("ভয়েস/চ্যাট মোড")
            .setSingleChoiceItems(entries.map { it.labelBn }.toTypedArray(), entries.indexOf(engine.store.personality)) { d, idx ->
                d.dismiss()
                engine.switchMode(entries[idx])
                refreshModeLabel()
            }
            .show()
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
