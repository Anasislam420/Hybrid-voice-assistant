package com.anas.ai.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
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

        b.btnAddFact.setOnClickListener {
            val key = b.etFactKey.text?.toString()?.trim().orEmpty().ifBlank { "নোট" }
            val value = b.etFactValue.text?.toString()?.trim().orEmpty()
            if (value.isEmpty()) {
                Toast.makeText(this, "স্মৃতির বিস্তারিত লিখুন", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            engine.globalMemory.putFact(key, value)
            b.etFactKey.setText("")
            b.etFactValue.setText("")
            refreshMemoryViews()
            Toast.makeText(this, "স্মৃতিতে সেভ হয়েছে", Toast.LENGTH_SHORT).show()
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
        val likesList = gm.getLikes()
        val dislikesList = gm.getDislikes()
        val factsMap = gm.getFacts()
        val totalItems = likesList.size + dislikesList.size + factsMap.size
        b.tvMemorySummary.text = if (totalItems == 0) {
            "এখনো কোনো গ্লোবাল স্মৃতি যোগ করা হয়নি। নিচ থেকে নিজে লিখুন অথবা কথা বলার সময় AI নিজেই সেভ করবে।"
        } else {
            "মোট সংরক্ষিত স্মৃতি: $totalItems টি (সম্পাদনা বা মুছতে নিচের আইটেমে ট্যাপ করুন)"
        }

        renderEditableMemoryRows(likesList, dislikesList, factsMap)

        val gfCount = gfMemoryStore.getAllRecent(200).size
        val modeCount = engine.repo.messages.value.size
        b.tvStatsDetail.text = "সক্রিয় মোড (${engine.store.personality.labelBn}): $modeCount টি বার্তা\n" +
            "গ্লোবাল স্মৃতি: $totalItems টি • পার্সোনাল মেমরি: $gfCount টি নোট"
    }

    private fun renderEditableMemoryRows(
        likes: List<String>,
        dislikes: List<String>,
        facts: Map<String, String>
    ) {
        val container = b.llMemoryItems
        container.removeAllViews()
        val t = AnasTheme.tokens
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        fun addRow(badge: String, title: String, onEdit: () -> Unit, onDelete: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = AnasTheme.buildGlassDrawable(this@MemoryActivity, cornerRadiusDp = 16f, t = t)
                setPadding(dp(12), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
            val tv = TextView(this).apply {
                text = "$badge  $title"
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                AnasTheme.applyBengaliSafeTypography(this, 1.2f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnEdit = TextView(this).apply {
                text = "✎"
                setTextColor(t.accentBlue)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener { onEdit() }
            }
            val btnDel = TextView(this).apply {
                text = "✕"
                setTextColor(t.accentPink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(8), dp(6), dp(10), dp(6))
                setOnClickListener { onDelete() }
            }
            row.addView(tv)
            row.addView(btnEdit)
            row.addView(btnDel)
            container.addView(row)
        }

        likes.forEach { item ->
            addRow(
                badge = "💙 পছন্দ:",
                title = item,
                onEdit = {
                    promptEditSingleValue("পছন্দ সম্পাদনা করুন", item) { updated ->
                        engine.globalMemory.updateLike(item, updated)
                        refreshMemoryViews()
                    }
                },
                onDelete = {
                    engine.globalMemory.removeLike(item)
                    refreshMemoryViews()
                }
            )
        }
        dislikes.forEach { item ->
            addRow(
                badge = "🚫 অপছন্দ:",
                title = item,
                onEdit = {
                    promptEditSingleValue("অপছন্দ সম্পাদনা করুন", item) { updated ->
                        engine.globalMemory.updateDislike(item, updated)
                        refreshMemoryViews()
                    }
                },
                onDelete = {
                    engine.globalMemory.removeDislike(item)
                    refreshMemoryViews()
                }
            )
        }
        facts.forEach { (k, v) ->
            addRow(
                badge = "🧠 $k:",
                title = v,
                onEdit = {
                    promptEditFact(k, v) { newKey, newVal ->
                        if (newKey != k) engine.globalMemory.removeFact(k)
                        engine.globalMemory.putFact(newKey, newVal)
                        refreshMemoryViews()
                    }
                },
                onDelete = {
                    engine.globalMemory.removeFact(k)
                    refreshMemoryViews()
                }
            )
        }
    }

    private fun promptEditSingleValue(title: String, current: String, onSave: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(current)
            setSelection(current.length)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("সংরক্ষণ") { _, _ ->
                val v = et.text?.toString()?.trim().orEmpty()
                if (v.isNotEmpty()) onSave(v)
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun promptEditFact(currentKey: String, currentVal: String, onSave: (String, String) -> Unit) {
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        val etKey = EditText(this).apply {
            hint = "বিষয়"
            setText(currentKey)
        }
        val etVal = EditText(this).apply {
            hint = "তথ্য"
            setText(currentVal)
        }
        box.addView(etKey)
        box.addView(etVal)
        AlertDialog.Builder(this)
            .setTitle("স্মৃতি সম্পাদনা করুন")
            .setView(box)
            .setPositiveButton("সংরক্ষণ") { _, _ ->
                val nk = etKey.text?.toString()?.trim().orEmpty().ifBlank { currentKey }
                val nv = etVal.text?.toString()?.trim().orEmpty()
                if (nv.isNotEmpty()) onSave(nk, nv)
            }
            .setNegativeButton("বাতিল", null)
            .show()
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
        b.etFactKey.setTextColor(t.textPrimary)
        b.etFactValue.setTextColor(t.textPrimary)
        refreshMemoryViews()
    }
}
