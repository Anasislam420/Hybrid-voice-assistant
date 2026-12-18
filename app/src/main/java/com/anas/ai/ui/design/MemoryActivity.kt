package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp
import com.anas.ai.core.AssistantState
import com.anas.ai.databinding.ActivityMemoryBinding
import com.anas.ai.girlfriend.GirlfriendMemoryStore

class MemoryActivity : AppCompatActivity() {

    private lateinit var b: ActivityMemoryBinding
    private val engine by lazy { (application as AnasApp).engine }
    private val gfMemoryStore by lazy { GirlfriendMemoryStore(this) }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) toggleVoice()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityMemoryBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@MemoryActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        b.btnSaveIdentity.setOnClickListener {
            engine.globalMemory.userName = b.etUserName.text?.toString().orEmpty()
            engine.globalMemory.dailyRoutine = b.etDailyRoutine.text?.toString().orEmpty()
            refreshMemoryViews()
            Toast.makeText(this, "ব্যক্তিগত তথ্য সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
        }

        b.btnAddLike.setOnClickListener {
            val item = b.etNewLike.text?.toString()?.trim().orEmpty()
            if (item.isNotEmpty()) {
                engine.globalMemory.addLike(item)
                b.etNewLike.setText("")
                refreshMemoryViews()
            }
        }

        b.btnAddDislike.setOnClickListener {
            val item = b.etNewLike.text?.toString()?.trim().orEmpty()
            if (item.isNotEmpty()) {
                engine.globalMemory.addDislike(item)
                b.etNewLike.setText("")
                refreshMemoryViews()
            }
        }

        b.btnResetGlobalMemory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("মেমরি মুছবেন?")
                .setMessage("সব সংরক্ষিত গ্লোবাল পছন্দ ও তথ্য মুছে ফেলা হবে।")
                .setPositiveButton("মুছুন") { _, _ ->
                    engine.globalMemory.clear()
                    refreshMemoryViews()
                }
                .setNegativeButton("বাতিল", null)
                .show()
        }

        b.bottomNav.setSelectedTab(2)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                toggleVoice()
            } else {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        refreshMemoryViews()
    }

    private fun refreshMemoryViews() {
        val gm = engine.globalMemory
        b.etUserName.setText(gm.userName)
        b.etDailyRoutine.setText(gm.dailyRoutine)
        val likes = gm.getLikes().joinToString(", ").ifBlank { "কিছু যোগ করা হয়নি" }
        val dislikes = gm.getDislikes().joinToString(", ").ifBlank { "কিছু যোগ করা হয়নি" }
        val facts = gm.getFacts().entries.joinToString("\n") { "• ${it.key}: ${it.value}" }.ifBlank { "অতিরিক্ত তথ্য নেই" }
        b.tvMemorySummary.text = "পছন্দ: $likes\nঅপছন্দ: $dislikes\n\nতথ্য:\n$facts"

        val gfCount = gfMemoryStore.getAllRecent(200).size
        val modeCount = engine.repo.messages.value.size
        b.tvStatsDetail.text = "সক্রিয় মোড (${engine.store.personality.labelBn}): $modeCount টি বার্তা\nপার্সোনাল/গার্লফ্রেন্ড মেমরি: $gfCount টি নোট"
    }

    private fun toggleVoice() {
        if (engine.state.value == AssistantState.OFFLINE) engine.startSession() else engine.stopSession()
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardIdentity.applyTokens(t)
        b.cardLikesDislikes.applyTokens(t)
        b.cardGfStats.applyTokens(t)
        b.bottomNav.applyTokens(t)
        b.tvIdentityHeader.setTextColor(t.textPrimary)
        b.tvPrefHeader.setTextColor(t.textPrimary)
        b.tvMemorySummary.setTextColor(t.textSecondary)
        b.tvStatsDetail.setTextColor(t.textPrimary)
        b.etUserName.setTextColor(t.textPrimary)
        b.etDailyRoutine.setTextColor(t.textPrimary)
        b.etNewLike.setTextColor(t.textPrimary)
        refreshMemoryViews()
    }
}
