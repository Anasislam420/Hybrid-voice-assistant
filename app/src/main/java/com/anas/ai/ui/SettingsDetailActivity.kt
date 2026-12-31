package com.anas.ai.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.audio.MicNoiseGateLevel
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.bridge.aurelia.AureliaPermissionStateManager
import com.anas.ai.bridge.aurelia.AureliaVoiceResponseHandler
import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterProfile
import com.anas.ai.character.CharacterType
import com.anas.ai.core.AppLockManager
import com.anas.ai.core.Personality
import com.anas.ai.core.RootStatus
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.databinding.ActivitySettingsDetailBinding
import com.anas.ai.gemini.GeminiKeyValidator
import com.anas.ai.gemini.KeyValidation
import com.anas.ai.girlfriend.GirlfriendMemoryStore
import com.anas.ai.girlfriend.GirlfriendPreferencesRepository
import com.anas.ai.messaging.AutomationMode
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.AnasThemeMode
import com.anas.ai.ui.design.GlassButtonView
import com.anas.ai.ui.design.GlassCardView
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.GlassScreenRouter
import com.anas.ai.ui.design.PersonalityAvatarHelper
import com.anas.ai.voiceid.OwnerVoiceEnrollDialog
import com.anas.ai.voiceid.OwnerVoiceSensitivity
import com.anas.ai.voiceid.SpeakerModelRunner
import com.anas.ai.wakeword.WakeWordModelResolver
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * প্রতিটি সেটিংস গ্রুপের গ্লাস সাব-স্ক্রিন।
 * সব পুরনো ফাংশনালিটি ও সেটিংস এখানে সংরক্ষিত ও সক্রিয় রাখা হয়েছে।
 */
class SettingsDetailActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsDetailBinding
    private val app by lazy { application as AnasApp }
    private val engine by lazy { app.engine }
    private val charManager by lazy { CharacterManager.getInstance(this) }
    private val section: String by lazy { intent.getStringExtra(EXTRA_SECTION) ?: SEC_ACCOUNT }

    private var onResumeRefresh: (() -> Unit)? = null
    private var wakeSwitchRef: MaterialSwitch? = null
    private var wakeStatusRef: TextView? = null
    private var pendingMicAction: (() -> Unit)? = null

    private val micActionPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingMicAction
        pendingMicAction = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(this, "ভয়েস রেকর্ড করার জন্য মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
        }
    }

    private val wakeWordPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        val micOk = res[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            val started = engine.enableWakeWordListening()
            wakeSwitchRef?.isChecked = started
        } else {
            wakeSwitchRef?.isChecked = false
            engine.store.wakeWordEnabled = false
            Toast.makeText(this, "ওয়েক-ওয়ার্ডের জন্য RECORD_AUDIO অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
        }
        onResumeRefresh?.invoke()
    }

    private val importModelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || !WakeWordModelResolver.isValidTfliteBytes(bytes)) {
                Toast.makeText(this, "বৈধ .tflite মডেল ফাইল বেছে নিন", Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            val dest = WakeWordModelResolver.customModelFile(this)
            dest.parentFile?.mkdirs()
            dest.writeBytes(bytes)
            val ok = engine.reloadWakeWordModel()
            Toast.makeText(this, if (ok) "hey_anas.tflite ইমপোর্ট হয়েছে" else "ফাইল সেভ হয়েছে", Toast.LENGTH_SHORT).show()
            onResumeRefresh?.invoke()
        } catch (t: Throwable) {
            Toast.makeText(this, "ইমপোর্ট ব্যর্থ: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val exportBackupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val obj = JSONObject().apply {
                put("userName", engine.globalMemory.userName)
                put("dailyRoutine", engine.globalMemory.dailyRoutine)
                put("likes", JSONArray(engine.globalMemory.getLikes()))
                put("dislikes", JSONArray(engine.globalMemory.getDislikes()))
                put("personality", engine.store.personality.key)
                put("messageCount", engine.repo.messages.value.size)
            }
            contentResolver.openOutputStream(uri)?.use { it.write(obj.toString(2).toByteArray()) }
            Toast.makeText(this, "ব্যাকআপ সফলভাবে সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "ব্যাকআপ ব্যর্থ: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivitySettingsDetailBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@SettingsDetailActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener {
            Toast.makeText(this, "পরিবর্তন স্বয়ংক্রিয়ভাবে সংরক্ষিত হয়", Toast.LENGTH_SHORT).show()
        }

        renderSection()
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        b.bgGradient.applyTokens()
        b.topBar.applyTokens()
        onResumeRefresh?.invoke()
    }

    private fun renderSection() {
        b.llDetailContent.removeAllViews()
        when (section) {
            SEC_ACCOUNT -> {
                b.topBar.setTitle("ব্যক্তিগত ও অ্যাকাউন্ট")
                buildAccountSection()
            }
            SEC_PERSONA -> {
                b.topBar.setTitle("পারসোনা, ভাষা ও অ্যাভাটার")
                buildPersonaSection()
            }
            SEC_ORB_STYLE -> {
                b.topBar.setTitle("অর্ব স্টাইল")
                buildOrbStyleSection()
            }
            SEC_VOICE -> {
                b.topBar.setTitle("ভয়েস ও ওয়েক-ওয়ার্ড")
                buildVoiceSection()
            }
            SEC_MODES -> {
                b.topBar.setTitle("মোড ও সিক্রেট সেটিংস")
                buildModesSection()
            }
            SEC_SKILLS -> {
                b.topBar.setTitle("স্কিল ও সাব-এজেন্ট")
                buildSkillsSection()
            }
            SEC_A11Y_OVERLAY -> {
                b.topBar.setTitle("অ্যাক্সেসিবিলিটি ও ওভারলে")
                buildA11yOverlaySection()
            }
            SEC_ROOT -> {
                b.topBar.setTitle("রুট ও সেফটি")
                buildRootSection()
            }
            SEC_PROACTIVE -> {
                b.topBar.setTitle("রুটিন ও প্রোঅ্যাক্টিভ")
                buildProactiveSection()
            }
            SEC_MESSAGING -> {
                b.topBar.setTitle("কাজ, মেসেজ ও ইমেইল")
                buildMessagingSection()
            }
            SEC_CONNECTORS -> {
                b.topBar.setTitle("যুক্ত অ্যাকাউন্ট ও ব্রিজ")
                buildConnectorsSection()
            }
            SEC_PRIVACY -> {
                b.topBar.setTitle("প্রাইভেসি ও App Lock")
                buildPrivacySection()
            }
            SEC_DATA -> {
                b.topBar.setTitle("স্মৃতি, ব্যাকআপ ও ডেটা")
                buildDataSection()
            }
            SEC_ABOUT -> {
                b.topBar.setTitle("সম্পর্কে ও আপগ্রেড")
                buildAboutSection()
            }
        }
    }

    private fun buildAccountSection() {
        val card = addCard("ব্যক্তিগত তথ্য ও Gemini API")
        val etName = addInput("আপনার নাম", engine.globalMemory.userName, card)
        addButton("নাম সংরক্ষণ করুন", true, card) {
            engine.globalMemory.userName = etName.text?.toString().orEmpty()
            Toast.makeText(this, "নাম সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
        }

        val tvKeyState = addInfoText("", card)
        val etKey = addInput(getString(R.string.hint_api_key), "", card, password = true)
        // পরিমার্জিত ড্রপডাউন মডেল সিলেক্টর (ডিফল্টে শুধু নির্বাচিত মডেলটি দেখাবে; চাপ দিলে নিচে বাকিগুলো খুলবে)
        val t = AnasTheme.tokens
        var liveModels: List<com.anas.ai.gemini.LiveModelInfo> = GeminiKeyValidator.DEFAULT_LIVE_MODELS
        var selectedModelId = engine.store.model.trim().removePrefix("models/").ifEmpty { SecureKeyStore.DEFAULT_MODEL }
        var isDropdownExpanded = false

        val tvModelLabel = TextView(this).apply {
            text = "লাইভ ভয়েস মডেল"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(t.textSecondary)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
            setPadding(dp(2), dp(6), 0, dp(4))
        }
        card.addView(tvModelLabel)

        val dropdownWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AnasTheme.buildGlassDrawable(this@SettingsDetailActivity, cornerRadiusDp = 18f, t = t)
            clipToPadding = true
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }

        val selectorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val headerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val headerTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val tvSelectedTitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
        }
        val tvDefaultBadge = TextView(this).apply {
            text = "ডিফল্ট"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(t.accentBlueDeep)
            }
        }
        headerTitleRow.addView(tvSelectedTitle, LinearLayout.LayoutParams(-2, -2))
        headerTitleRow.addView(tvDefaultBadge, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })

        val tvSelectedSubtitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(t.textSecondary)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
            setPadding(0, dp(2), 0, 0)
        }
        headerTextCol.addView(headerTitleRow, LinearLayout.LayoutParams(-1, -2))
        headerTextCol.addView(tvSelectedSubtitle, LinearLayout.LayoutParams(-1, -2))

        val tvChevron = TextView(this).apply {
            text = "▾"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(t.accentBlueDeep)
            gravity = android.view.Gravity.CENTER
            setPadding(dp(8), 0, dp(2), 0)
        }

        selectorHeader.addView(headerTextCol, LinearLayout.LayoutParams(0, -2, 1f))
        selectorHeader.addView(tvChevron, LinearLayout.LayoutParams(-2, -2))
        dropdownWrapper.addView(selectorHeader, LinearLayout.LayoutParams(-1, -2))

        val dropdownDivider = android.view.View(this).apply {
            setBackgroundColor(0x22000000)
            visibility = android.view.View.GONE
        }
        dropdownWrapper.addView(dropdownDivider, LinearLayout.LayoutParams(-1, dp(1)).apply {
            leftMargin = dp(12); rightMargin = dp(12)
        })

        val dropdownBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(8), dp(6), dp(8), dp(10))
        }
        val modelListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        dropdownBody.addView(modelListContainer, LinearLayout.LayoutParams(-1, -2))

        val customInputContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        val etCustomModel = EditText(this).apply {
            hint = getString(R.string.hint_model)
            setText(selectedModelId)
            setTextColor(t.textPrimary)
            setHintTextColor(t.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0x14000000)
                setStroke(dp(1), 0x333B82F6)
            }
        }
        val btnApplyCustom = TextView(this).apply {
            text = "বসান"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(t.accentBlueDeep)
            }
        }
        customInputContainer.addView(etCustomModel, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        customInputContainer.addView(btnApplyCustom, LinearLayout.LayoutParams(-2, -2))
        dropdownBody.addView(customInputContainer, LinearLayout.LayoutParams(-1, -2))

        val tvLiveStatus = TextView(this).apply {
            text = "তালিকা: ${liveModels.size}টি লাইভ ভয়েস মডেল"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(t.textSecondary)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
            setPadding(dp(6), dp(6), dp(6), dp(2))
        }
        dropdownBody.addView(tvLiveStatus, LinearLayout.LayoutParams(-1, -2))

        val actionFooterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(2))
        }
        val btnToggleCustom = TextView(this).apply {
            text = "কাস্টম মডেল লিখুন"
            gravity = android.view.Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(t.accentBlueDeep)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0x143B82F6)
                setStroke(dp(1), 0x3A3B82F6)
            }
        }
        val btnRefreshLiveModels = TextView(this).apply {
            text = "রিফ্রেশ"
            gravity = android.view.Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(t.textPrimary)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0x12000000)
                setStroke(dp(1), 0x26000000)
            }
        }
        actionFooterRow.addView(btnToggleCustom, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        actionFooterRow.addView(btnRefreshLiveModels, LinearLayout.LayoutParams(-2, -2))
        dropdownBody.addView(actionFooterRow, LinearLayout.LayoutParams(-1, -2))

        dropdownWrapper.addView(dropdownBody, LinearLayout.LayoutParams(-1, -2))
        card.addView(dropdownWrapper)

        fun updateHeader() {
            val matched = liveModels.firstOrNull { it.id.equals(selectedModelId, ignoreCase = true) }
            tvSelectedTitle.text = matched?.displayName ?: selectedModelId
            tvSelectedSubtitle.text = selectedModelId
            tvDefaultBadge.visibility = if (selectedModelId.equals(SecureKeyStore.DEFAULT_MODEL, ignoreCase = true)) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }

        fun setExpanded(expanded: Boolean) {
            isDropdownExpanded = expanded
            android.transition.TransitionManager.beginDelayedTransition(dropdownWrapper)
            dropdownDivider.visibility = if (expanded) android.view.View.VISIBLE else android.view.View.GONE
            dropdownBody.visibility = if (expanded) android.view.View.VISIBLE else android.view.View.GONE
            tvChevron.animate().rotation(if (expanded) 180f else 0f).setDuration(180L).start()
        }

        fun renderModelDropdown() {
            updateHeader()
            modelListContainer.removeAllViews()
            for (m in liveModels) {
                val isSelected = m.id.equals(selectedModelId, ignoreCase = true)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(if (isSelected) 0x223B82F6 else 0x00000000)
                        if (isSelected) setStroke(dp(1), 0x553B82F6)
                    }
                    setOnClickListener {
                        selectedModelId = m.id
                        etCustomModel.setText(m.id)
                        renderModelDropdown()
                        setExpanded(false)
                    }
                }
                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val titleLine = TextView(this).apply {
                    text = if (m.id.equals(SecureKeyStore.DEFAULT_MODEL, ignoreCase = true)) {
                        "${m.displayName} (ডিফল্ট)"
                    } else {
                        m.displayName
                    }
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    setTextColor(if (isSelected) t.accentBlueDeep else t.textPrimary)
                    AnasTheme.applyBengaliSafeTypography(this, 1.15f)
                }
                val subLine = TextView(this).apply {
                    val desc = m.description.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                    text = "${m.id}$desc"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(t.textSecondary)
                    AnasTheme.applyBengaliSafeTypography(this, 1.15f)
                }
                textCol.addView(titleLine, LinearLayout.LayoutParams(-1, -2))
                textCol.addView(subLine, LinearLayout.LayoutParams(-1, -2))

                val check = TextView(this).apply {
                    text = if (isSelected) "✓" else ""
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(t.accentBlueDeep)
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(8), 0, dp(2), 0)
                }
                row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(check, LinearLayout.LayoutParams(-2, -2))
                modelListContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            }
        }
        renderModelDropdown()

        selectorHeader.setOnClickListener { setExpanded(!isDropdownExpanded) }

        btnToggleCustom.setOnClickListener {
            val show = customInputContainer.visibility != android.view.View.VISIBLE
            android.transition.TransitionManager.beginDelayedTransition(dropdownWrapper)
            customInputContainer.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            if (show) {
                etCustomModel.setText(selectedModelId)
                etCustomModel.setSelection(etCustomModel.text.length)
                etCustomModel.requestFocus()
            }
        }
        btnApplyCustom.setOnClickListener {
            val typed = etCustomModel.text.toString().trim().removePrefix("models/")
            if (typed.isNotEmpty()) {
                selectedModelId = typed
                renderModelDropdown()
                customInputContainer.visibility = android.view.View.GONE
                setExpanded(false)
            }
        }

        fun refreshLiveModelsFromServer(silentIfNoKey: Boolean) {
            val key = etKey.text.toString().trim().ifEmpty { engine.store.apiKey.orEmpty() }
            if (key.isEmpty()) {
                if (!silentIfNoKey) {
                    Toast.makeText(this, "লাইভ মডেল আনতে আগে API কী দিন", Toast.LENGTH_SHORT).show()
                }
                return
            }
            btnRefreshLiveModels.isEnabled = false
            tvLiveStatus.text = "Google থেকে লাইভ ভয়েস মডেল লোড হচ্ছে…"
            lifecycleScope.launch {
                val res = GeminiKeyValidator.fetchLiveModels(engine.http, key)
                res.onSuccess { fetched ->
                    if (fetched.isNotEmpty()) {
                        liveModels = fetched
                        tvLiveStatus.text = "Google থেকে ${fetched.size}টি লাইভ মডেল লোড হয়েছে"
                    } else {
                        liveModels = GeminiKeyValidator.DEFAULT_LIVE_MODELS
                        tvLiveStatus.text = "ডিফল্ট ${liveModels.size}টি লাইভ মডেল দেখানো হচ্ছে"
                    }
                    renderModelDropdown()
                }.onFailure { err ->
                    tvLiveStatus.text = "লোড ব্যর্থ (${err.message ?: "নেটওয়ার্ক"}) — ডিফল্ট ${liveModels.size}টি মডেল"
                    renderModelDropdown()
                }
                btnRefreshLiveModels.isEnabled = true
            }
        }
        btnRefreshLiveModels.setOnClickListener { refreshLiveModelsFromServer(silentIfNoKey = false) }
        refreshLiveModelsFromServer(silentIfNoKey = true)

        val tvKeyResult = addInfoText("", card)
        val btnSaveKey = addButton(getString(R.string.btn_validate_save), true, card) {}

        fun refreshKey() {
            val k = engine.store.apiKey
            tvKeyState.text = if (k == null) getString(R.string.key_none) else getString(R.string.key_saved_fmt, SecureKeyStore.mask(k))
        }
        refreshKey()

        btnSaveKey.setOnClickListener {
            val key = etKey.text.toString().trim().ifEmpty { engine.store.apiKey.orEmpty() }
            val model = selectedModelId.trim().removePrefix("models/").ifEmpty { SecureKeyStore.DEFAULT_MODEL }
            if (key.isEmpty()) { tvKeyResult.setText(R.string.key_empty); return@setOnClickListener }
            if (!engine.store.isSecureAvailable) { tvKeyResult.setText(R.string.key_secure_unavailable); return@setOnClickListener }
            tvKeyResult.setText(R.string.validating)
            btnSaveKey.isEnabled = false
            lifecycleScope.launch {
                val res = GeminiKeyValidator.validate(engine.http, key, model)
                when (res) {
                    KeyValidation.Valid -> {
                        engine.store.apiKey = key; engine.store.model = model; etKey.setText("")
                        tvKeyResult.setText(R.string.key_ok); refreshKey()
                        refreshLiveModelsFromServer(silentIfNoKey = true)
                    }
                    KeyValidation.ValidModelMissing -> {
                        engine.store.apiKey = key; engine.store.model = model; etKey.setText("")
                        tvKeyResult.setText(R.string.key_ok_model_missing); refreshKey()
                        refreshLiveModelsFromServer(silentIfNoKey = true)
                    }
                    is KeyValidation.ValidModelNotLive -> {
                        engine.store.apiKey = key; engine.store.model = model; etKey.setText("")
                        tvKeyResult.text = "কী বৈধ ও সংরক্ষিত, কিন্তু '${res.modelId}' মডেলটি লাইভ ভয়েস (bidiGenerateContent) সমর্থন করে না। নিচের লাইভ তালিকা থেকে একটি বেছে নিন।"
                        refreshKey()
                        refreshLiveModelsFromServer(silentIfNoKey = true)
                    }
                    is KeyValidation.Invalid -> tvKeyResult.text = getString(R.string.key_invalid, res.message)
                    is KeyValidation.NetworkError -> tvKeyResult.text = getString(R.string.err_network, res.message)
                }
                btnSaveKey.isEnabled = true
            }
        }

        val searchCard = addCard("রিয়েল-টাইম ইন্টারনেট সার্চ")
        addInfoText(
            "চালু থাকলে কথা বলার সময় প্রয়োজনে Gemini Live স্বয়ংক্রিয়ভাবে ইন্টারনেট সার্চ করে আজকের খবর, আবহাওয়া, স্কোর ও সাম্প্রতিক তথ্য দেবে।",
            searchCard
        )
        val swGoogleSearch = addSwitch(
            "লাইভ ইন্টারনেট সার্চ (Google Search)",
            engine.store.enableGoogleSearchGrounding,
            searchCard
        )
        swGoogleSearch.setOnCheckedChangeListener { _, checked ->
            engine.store.enableGoogleSearchGrounding = checked
            if (engine.state.value != com.anas.ai.core.AssistantState.OFFLINE) {
                Toast.makeText(this, "পরিবর্তন পরবর্তী ভয়েস সেশন থেকে কার্যকর হবে", Toast.LENGTH_SHORT).show()
            }
        }

        val voiceCard = addCard("মারি (গার্লফ্রেন্ড মোড) কণ্ঠস্বর")
        addInfoText(
            "Gemini 3.1 Live-এর জন্য উষ্ণ ও রোমান্টিক কণ্ঠস্বর বেছে নিন (ডিফল্ট: Sulafat — সবচেয়ে উষ্ণ)। পরিবর্তন পরবর্তী ভয়েস সেশন থেকে কার্যকর হবে।",
            voiceCard
        )
        val gfVoiceScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val gfVoiceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        gfVoiceScroll.addView(gfVoiceRow)
        voiceCard.addView(gfVoiceScroll, LinearLayout.LayoutParams(-1, -2))

        fun renderGfVoiceChips() {
            gfVoiceRow.removeAllViews()
            val activeVoice = engine.store.girlfriendVoice
            val t = AnasTheme.tokens
            for ((voiceId, labelBn) in SecureKeyStore.GIRLFRIEND_VOICE_OPTIONS) {
                val isSelected = voiceId.equals(activeVoice, ignoreCase = true)
                val chip = TextView(this).apply {
                    text = if (isSelected) "✓ $voiceId • $labelBn" else "$voiceId • $labelBn"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(if (isSelected) 0xFFFFFFFF.toInt() else t.textPrimary)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(if (isSelected) 0xFFDB2777.toInt() else 0x1FDB2777)
                        setStroke(dp(1), if (isSelected) 0xFFDB2777.toInt() else 0x55DB2777)
                    }
                    setOnClickListener {
                        engine.store.girlfriendVoice = voiceId
                        renderGfVoiceChips()
                        Toast.makeText(
                            this@SettingsDetailActivity,
                            "মারির কণ্ঠস্বর: $voiceId ($labelBn)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                gfVoiceRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            }
        }
        renderGfVoiceChips()
    }

    private fun buildOrbStyleSection() {
        val card = addCard("হোম স্ক্রিন অর্ব স্টাইল")
        addInfoText("হোম স্ক্রিনের কেন্দ্রে কোন ভিজ্যুয়াল অর্ব দেখাবে তা বেছে নিন। পরিবর্তন সাথে সাথে হোমে কার্যকর হবে।", card)

        val t = AnasTheme.tokens
        lateinit var optCharacter: com.anas.ai.ui.design.GlassListItemView
        lateinit var optEarth: com.anas.ai.ui.design.GlassListItemView
        lateinit var optLottie: com.anas.ai.ui.design.GlassListItemView

        fun refreshSelection() {
            val style = engine.store.orbStyle
            optLottie.setSelectedItem(style != SecureKeyStore.ORB_STYLE_CHARACTER && style != SecureKeyStore.ORB_STYLE_EARTH, bluePinkGradient = true)
            optCharacter.setSelectedItem(style == SecureKeyStore.ORB_STYLE_CHARACTER, bluePinkGradient = true)
            optEarth.setSelectedItem(style == SecureKeyStore.ORB_STYLE_EARTH, bluePinkGradient = true)
        }

        optLottie = com.anas.ai.ui.design.GlassListItemView(this).apply {
            setTitle("নীল-বেগুনি ওয়েভ অর্ব (ডিফল্ট)")
            setSubtitle("ক্লিন অ্যানিমেটেড রিং ওয়েভ অর্ব ও আকাশি-গোলাপি আভা")
            setIcon(R.drawable.ic_glass_bolt)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                engine.store.orbStyle = SecureKeyStore.ORB_STYLE_LOTTIE
                app.accessController?.analytics?.logOrbStyleChanged(SecureKeyStore.ORB_STYLE_LOTTIE)
                refreshSelection()
                Toast.makeText(this@SettingsDetailActivity, "নীল-বেগুনি ওয়েভ অর্ব নির্বাচিত", Toast.LENGTH_SHORT).show()
            }
        }
        optLottie.applyTokens(t)

        optCharacter = com.anas.ai.ui.design.GlassListItemView(this).apply {
            setTitle("ক্যারেক্টার ছবি")
            setSubtitle("বৃত্তাকার হলোগ্রাফিক রিং ফ্রেমের ভেতর আপনার ক্যারেক্টারের ছবি")
            setIcon(R.drawable.ic_glass_user)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                engine.store.orbStyle = SecureKeyStore.ORB_STYLE_CHARACTER
                app.accessController?.analytics?.logOrbStyleChanged(SecureKeyStore.ORB_STYLE_CHARACTER)
                refreshSelection()
                Toast.makeText(this@SettingsDetailActivity, "ক্যারেক্টার ছবি অর্ব নির্বাচিত", Toast.LENGTH_SHORT).show()
            }
        }
        optCharacter.applyTokens(t)

        optEarth = com.anas.ai.ui.design.GlassListItemView(this).apply {
            setTitle("প্রসিডিউরাল পৃথিবী")
            setSubtitle("ঘূর্ণায়মান ৩ডি প্রসিডিউরাল গ্লোব ও অরবিট রিং")
            setIcon(R.drawable.ic_glass_globe)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                engine.store.orbStyle = SecureKeyStore.ORB_STYLE_EARTH
                app.accessController?.analytics?.logOrbStyleChanged(SecureKeyStore.ORB_STYLE_EARTH)
                refreshSelection()
                Toast.makeText(this@SettingsDetailActivity, "প্রসিডিউরাল পৃথিবী নির্বাচিত", Toast.LENGTH_SHORT).show()
            }
        }
        optEarth.applyTokens(t)

        card.addView(optLottie)
        card.addView(optCharacter)
        card.addView(optEarth)
        refreshSelection()
    }

    private fun buildPersonaSection() {
        val card1 = addCard(getString(R.string.sec_personality))
        val items = Personality.entries
        val rowCards = mutableMapOf<Personality, GlassCardView>()
        for (p in items) {
            lateinit var cardRow: GlassCardView
            cardRow = PersonalityAvatarHelper.buildModeRowView(
                context = this,
                personality = p,
                selected = p == engine.store.personality
            ) {
                if (p != engine.store.personality) engine.switchMode(p)
                rowCards.forEach { (mode, row) ->
                    PersonalityAvatarHelper.styleModeRowCard(row, mode, mode == engine.store.personality)
                }
            }
            rowCards[p] = cardRow
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            card1.addView(cardRow, lp)
        }

        val card2 = addCard("AI অ্যাভাটার ও চরিত্র")
        val profiles = charManager.getAllProfiles()
        val preview = ImageView(this).apply {
            val sz = dp(64)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
        }
        val tvDesc = addInfoText("", card2)
        card2.addView(preview)
        fun updatePrev(p: CharacterProfile) {
            tvDesc.text = p.description
            when (p.type) {
                CharacterType.IMAGE_RESOURCE -> preview.setImageResource(p.drawableResId ?: R.drawable.char_anas_operator)
                CharacterType.HOLOGRAPHIC_ORB -> preview.setImageResource(R.drawable.ic_glass_globe)
                CharacterType.WEB_ANIME -> preview.setImageResource(R.drawable.ic_glass_heart)
                CharacterType.CUSTOM_URI -> runCatching { preview.setImageURI(Uri.parse(p.customUriString)) }
                    .onFailure { preview.setImageResource(R.drawable.char_anas_operator) }
            }
        }
        val idx = profiles.indexOfFirst { it.id == charManager.activeProfile.value.id }.coerceAtLeast(0)
        updatePrev(profiles[idx])
        val spChar = addSpinner(profiles.map { it.name }, idx, card2)
        spChar.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                charManager.setActiveProfile(profiles[pos].id)
                updatePrev(profiles[pos])
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun buildVoiceSection() {
        val card = addCard("ওয়েক-ওয়ার্ড (Hey Anas) ও ভয়েস ইঞ্জিন")
        val swWake = addSwitch("ওয়েক-ওয়ার্ড লিসেনিং চালু", engine.store.wakeWordEnabled, card)
        val tvStatus = addInfoText("", card)
        wakeSwitchRef = swWake
        wakeStatusRef = tvStatus

        fun refreshWake() {
            val resolved = WakeWordModelResolver.resolveClassifier(this)
            val modelLabel = when {
                resolved == null -> "পাওয়া যায়নি"
                resolved.isCustomHeyAnas -> "hey_anas.tflite (প্রস্তুত)"
                else -> resolved.modelName
            }
            val pm = getSystemService(PowerManager::class.java)
            val exempt = pm?.isIgnoringBatteryOptimizations(packageName) == true
            val stateLabel = if (engine.wakeWordPausedForCall.value) "PAUSED_FOR_CALL" else engine.wakeWordState.value.name
            tvStatus.text = "অবস্থা: $stateLabel\nমডেল: $modelLabel\nব্যাটারি ছাড়: ${if (exempt) "অনুমোদিত" else "চালু করুন"}"
        }
        onResumeRefresh = ::refreshWake

        swWake.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                val need = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.RECORD_AUDIO
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.POST_NOTIFICATIONS
                if (need.isNotEmpty()) {
                    wakeWordPermLauncher.launch(need.toTypedArray())
                } else {
                    val ok = engine.enableWakeWordListening()
                    if (!ok) swWake.isChecked = false
                    refreshWake()
                }
            } else {
                engine.disableWakeWordListening()
                refreshWake()
            }
        }

        val initThresh = engine.store.wakeWordThreshold
        val tvThresh = addInfoText(String.format(Locale.US, "সেন্সিটিভিটি থ্রেশহোল্ড: %.2f", initThresh), card)
        val sb = SeekBar(this).apply {
            max = 75
            progress = ((initThresh - 0.10f) * 100f).toInt().coerceIn(0, 75)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val th = 0.10f + p / 100f
                    tvThresh.text = String.format(Locale.US, "সেন্সিটিভিটি থ্রেশহোল্ড: %.2f", th)
                    if (fromUser) engine.updateWakeWordThreshold(th)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        card.addView(sb)

        addInfoText("মাইক নয়েজ ও দূরের ভয়েস ফিল্টার (Noise Gate):", card)
        val noiseLevels = MicNoiseGateLevel.entries
        val spNoiseGate = addSpinner(
            noiseLevels.map { it.labelBn },
            noiseLevels.indexOf(engine.store.micNoiseGateLevel).coerceAtLeast(0),
            card
        )
        spNoiseGate.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val picked = noiseLevels.getOrNull(pos) ?: return
                if (engine.store.micNoiseGateLevel != picked) {
                    engine.updateMicNoiseGateLevel(picked)
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        addButton("কাস্টম .tflite মডেল ইমপোর্ট", true, card) { importModelLauncher.launch(arrayOf("*/*")) }
        addButton("ব্যাটারি অপ্টিমাইজেশন ছাড়", false, card) {
            runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
        addButton("ডিফল্ট ভয়েস অ্যাসিস্ট্যান্ট", false, card) {
            var launched = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                    if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                        Toast.makeText(this, "ANAS AI ইতোমধ্যেই ডিফল্ট অ্যাসিস্ট্যান্ট হিসেবে সেট আছে ✓", Toast.LENGTH_SHORT).show()
                        launched = true
                    } else {
                        runCatching {
                            @Suppress("DEPRECATION")
                            startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT), 4091)
                            launched = true
                        }
                    }
                }
            }
            if (!launched) {
                runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                    .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
            }
        }

        val ownerCard = addCard("মালিকের কণ্ঠ সুরক্ষা (Owner Voice Lock)")
        val ownerStore = engine.ownerVoiceStore
        val modelEnabled = SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED
        addInfoText(
            if (modelEnabled) {
                "চালু থাকলে লাইভ কথা বলার সময় আশপাশের মানুষ বা ভিডিও/টিভির অচেনা কণ্ঠ ফিল্টার করে বাদ দেওয়া হবে।"
            } else {
                "APK সাইজ কমানোর জন্য ভারী কণ্ঠ-শনাক্তকরণ মডেলটি সাময়িকভাবে এই বিল্ড থেকে সরানো হয়েছে (পরের বিল্ডে আবার যুক্ত হবে)।"
            },
            ownerCard
        )
        val swOwnerLock = addSwitch(
            "শুধু মালিকের কণ্ঠ গ্রহণ করুন",
            modelEnabled && ownerStore.ownerVoiceLockEnabled,
            ownerCard
        ).apply { isEnabled = modelEnabled }
        val tvOwnerStatus = addInfoText("", ownerCard)

        fun runWithMicPermission(action: () -> Unit) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                action()
            } else {
                pendingMicAction = action
                micActionPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        fun refreshOwnerLock() {
            if (!modelEnabled) {
                tvOwnerStatus.text = "অবস্থা: সাময়িকভাবে নিষ্ক্রিয় (পরের আপডেটে যুক্ত হবে)"
                return
            }
            val enrolled = ownerStore.hasEnrolledVoiceprint()
            val enabled = ownerStore.ownerVoiceLockEnabled
            val enrollInfo = if (enrolled) {
                val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                val whenStr = if (ownerStore.enrolledAtMs > 0L) sdf.format(Date(ownerStore.enrolledAtMs)) else "সেভ করা আছে"
                "সেভ করা আছে (${ownerStore.enrolledSampleCount} টি নমুনা • $whenStr)"
            } else {
                "এখনো যোগ করা হয়নি"
            }
            val activeInfo = when {
                !enabled -> "নিষ্ক্রিয় (সব কণ্ঠ গ্রহণ করবে)"
                !enrolled -> "সতর্কতা: সুরক্ষা চালু, কিন্তু আগে মালিকের কণ্ঠ যোগ করুন"
                else -> "সক্রিয় (অচেনা কণ্ঠ ও ব্যাকগ্রাউন্ড ভিডিও ফিল্টার হবে)"
            }
            tvOwnerStatus.text = "অবস্থা: $activeInfo\nভয়েসপ্রিন্ট: $enrollInfo\nকঠোরতা: ${ownerStore.sensitivity.labelBn}"
        }

        onResumeRefresh = {
            refreshWake()
            refreshOwnerLock()
        }

        swOwnerLock.setOnCheckedChangeListener { _, checked ->
            ownerStore.ownerVoiceLockEnabled = checked
            if (checked) {
                engine.liveSpeakerGate.warmUpIfEnabled()
                if (!ownerStore.hasEnrolledVoiceprint()) {
                    Toast.makeText(this, "এখন নিচে থেকে 'মালিকের কণ্ঠ যোগ করুন' চাপুন", Toast.LENGTH_LONG).show()
                }
            } else {
                engine.liveSpeakerGate.resetForNewSession()
            }
            refreshOwnerLock()
        }

        addInfoText("যাচাইয়ের কঠোরতা (Sensitivity):", ownerCard)
        val sensList = OwnerVoiceSensitivity.entries
        val spSens = addSpinner(sensList.map { it.labelBn }, sensList.indexOf(ownerStore.sensitivity), ownerCard)
        spSens.isEnabled = modelEnabled
        spSens.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val picked = sensList.getOrNull(pos) ?: return
                if (ownerStore.sensitivity != picked) {
                    ownerStore.sensitivity = picked
                    refreshOwnerLock()
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val btnEnroll = addButton("মালিকের কণ্ঠ যোগ / আপডেট করুন (৩ বার)", true, ownerCard) {
            runWithMicPermission {
                OwnerVoiceEnrollDialog.showEnroll(
                    context = this,
                    scope = lifecycleScope,
                    store = ownerStore,
                    runner = engine.speakerModelRunner,
                    onSaved = {
                        swOwnerLock.isChecked = ownerStore.ownerVoiceLockEnabled
                        engine.liveSpeakerGate.warmUpIfEnabled()
                        refreshOwnerLock()
                    }
                )
            }
        }
        btnEnroll.isEnabled = modelEnabled
        val btnLiveTest = addButton("লাইভ ভয়েস টেস্ট (মালিক বনাম অচেনা)", false, ownerCard) {
            runWithMicPermission {
                OwnerVoiceEnrollDialog.showLiveTest(
                    context = this,
                    scope = lifecycleScope,
                    store = ownerStore,
                    runner = engine.speakerModelRunner
                )
            }
        }
        btnLiveTest.isEnabled = modelEnabled
        val btnClearVoice = addButton("ভয়েসপ্রিন্ট মুছুন", false, ownerCard) {
            if (!ownerStore.hasEnrolledVoiceprint()) {
                Toast.makeText(this, "কোনো সেভ করা ভয়েসপ্রিন্ট নেই", Toast.LENGTH_SHORT).show()
                return@addButton
            }
            AlertDialog.Builder(this)
                .setTitle("মালিকের ভয়েসপ্রিন্ট মুছবেন?")
                .setMessage("মুছে ফেললে Owner Voice Lock স্বয়ংক্রিয়ভাবে বন্ধ হয়ে যাবে।")
                .setPositiveButton("মুছুন") { _, _ ->
                    ownerStore.clearOwnerVoiceprint()
                    swOwnerLock.isChecked = false
                    engine.liveSpeakerGate.resetForNewSession()
                    refreshOwnerLock()
                    Toast.makeText(this, "ভয়েসপ্রিন্ট মুছে ফেলা হয়েছে", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("বাতিল", null)
                .show()
        }
        btnClearVoice.isEnabled = modelEnabled

        refreshWake()
        refreshOwnerLock()
    }

    private fun buildModesSection() {
        val card = addCard("গার্লফ্রেন্ড ও পার্সোনাল মোড")
        val gfPrefs = GirlfriendPreferencesRepository(this)
        val gfStore = GirlfriendMemoryStore(this)

        addInfoText(
            "গার্লফ্রেন্ড মোডের (মারি) আবেগ, হাসি-খুনসুটি, অভিমান ও কথোপকথনের মাত্রা সিস্টেমের ভেতর ইনবিল্ট হিসেবে অপ্টিমাইজ করা আছে (আলাদা কমানো/বাড়ানোর প্রয়োজন নেই)।",
            card
        )

        val swMem = addSwitch("পার্সোনাল মেমরি সক্রিয়", gfPrefs.memoryEnabled, card)
        swMem.setOnCheckedChangeListener { _, checked ->
            gfPrefs.memoryEnabled = checked
            engine.store.girlfriendMemoryEnabled = checked
        }

        val tvCount = addInfoText(getString(R.string.girlfriend_memory_status_fmt, gfStore.getAllRecent(200).size), card)
        addButton("গার্লফ্রেন্ড মেমরি মুছুন", false, card) {
            gfStore.clear()
            tvCount.text = getString(R.string.girlfriend_memory_status_fmt, 0)
            Toast.makeText(this, R.string.girlfriend_memory_cleared, Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildSkillsSection() {
        val card = addCard("স্কিল ও সাব-এজেন্ট")
        addInfoText("• কমেডি, ধাঁধা ও বিনোদন স্কিল\n• WhatsApp ও মেসেজিং অটো-রিপ্লাই এজেন্ট\n• AI কলিং এজেন্ট (WhatsApp / Messenger / IMO)\n• রুট ও অ্যাক্সেসিবিলিটি টুলস", card)
        addButton("AI কলিং এজেন্ট খুলুন", true, card) {
            GlassNavHelper.openScreen(this, Intent(this, CallingAgentSettingsActivity::class.java))
        }
        addButton("সক্রিয় মোড পরিবর্তন করুন", false, card) {
            GlassScreenRouter.openSettings(this, SEC_PERSONA)
        }
    }

    private fun buildA11yOverlaySection() {
        val card1 = addCard(getString(R.string.sec_a11y))
        val tvA11y = addInfoText("", card1)
        addInfoText(getString(R.string.a11y_help), card1)
        addButton(getString(R.string.btn_open_a11y), true, card1) {
            app.accessController?.analytics?.logAutomationEnabled("accessibility_opened")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val card2 = addCard(getString(R.string.sec_overlay))
        val tvOverlay = addInfoText("", card2)
        addInfoText(getString(R.string.overlay_help), card2)
        val petPrefs = com.anas.ai.pet.PetPreferences.getInstance(this)
        val swPetEnabled = addSwitch("হোলোগ্রাফিক এআই পেট চালু রাখুন", petPrefs.current.enabled, card2)
        swPetEnabled.setOnCheckedChangeListener { _, checked ->
            petPrefs.update { it.copy(enabled = checked) }
        }
        val swPetOffline = addSwitch("ভয়েস অফলাইনে থাকলেও পেট দেখান", petPrefs.current.showWhenOffline, card2)
        swPetOffline.setOnCheckedChangeListener { _, checked ->
            petPrefs.update { it.copy(showWhenOffline = checked) }
        }
        val swPetMood = addSwitch("কথার প্রসঙ্গে স্মার্ট মুড", petPrefs.current.contextMoodEnabled, card2)
        swPetMood.setOnCheckedChangeListener { _, checked ->
            petPrefs.update { it.copy(contextMoodEnabled = checked) }
        }
        addButton(getString(R.string.btn_overlay_perm), false, card2) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        onResumeRefresh = {
            val st = when {
                AutomationCapabilityChecker.isAccessibilityConnected() -> R.string.a11y_connected
                AutomationCapabilityChecker.isAccessibilityEnabled(this) -> R.string.a11y_enabled_idle
                else -> R.string.a11y_disabled
            }
            tvA11y.text = getString(R.string.a11y_state_fmt, getString(st))
            val ov = if (Settings.canDrawOverlays(this)) getString(R.string.overlay_granted) else getString(R.string.overlay_missing)
            tvOverlay.text = getString(R.string.overlay_state_fmt, ov)
        }
        onResumeRefresh?.invoke()
    }

    private fun buildRootSection() {
        val card = addCard(getString(R.string.sec_root))
        val tvRoot = addInfoText("", card)
        val swRoot = addSwitch(getString(R.string.root_switch), engine.store.rootEnabled, card)
        swRoot.setOnCheckedChangeListener { _, checked ->
            engine.store.rootEnabled = checked
            if (checked) app.accessController?.analytics?.logAutomationEnabled("root")
        }

        val swAuto = addSwitch(getString(R.string.root_auto_switch), engine.store.autoApproveRoot, card)
        swAuto.setOnCheckedChangeListener { _, checked -> engine.store.autoApproveRoot = checked }

        fun refreshRoot() {
            val r = engine.rootChecker.lastReport
            val label = getString(
                when (r.status) {
                    RootStatus.UNKNOWN -> R.string.root_unknown
                    RootStatus.NOT_AVAILABLE -> R.string.root_na
                    RootStatus.DENIED -> R.string.root_denied
                    RootStatus.GRANTED -> R.string.root_granted
                }
            )
            val extra = if (r.status == RootStatus.UNKNOWN) "" else " (API ${r.sdk}, SELinux: ${r.selinux})"
            tvRoot.text = getString(R.string.root_state_fmt, label) + extra
        }
        refreshRoot()
        addButton(getString(R.string.btn_root_check), true, card) {
            tvRoot.setText(R.string.root_checking)
            lifecycleScope.launch {
                engine.rootChecker.check()
                refreshRoot()
            }
        }
    }

    private fun buildProactiveSection() {
        val pm = app.proactiveManager
        val card = addCard(getString(R.string.sec_proactive_assistant))
        if (pm == null) {
            addInfoText("Proactive manager unavailable.", card)
            return
        }
        val prefs = pm.prefs
        addSwitch("প্রোঅ্যাক্টিভ সহকারী চালু", prefs.isEnabled, card).setOnCheckedChangeListener { _, c -> prefs.isEnabled = c }
        addSwitch("সাময়িক বিরতি (Pause)", prefs.isPaused, card).setOnCheckedChangeListener { _, c -> prefs.isPaused = c }
        addSwitch("অ্যাপ ব্যবহার পর্যবেক্ষণ", prefs.allowAppUsageMonitoring, card).setOnCheckedChangeListener { _, c -> prefs.allowAppUsageMonitoring = c }
        addSwitch("পূর্বের চ্যাট ফলো-আপ", prefs.allowChatHistoryFollowUp, card).setOnCheckedChangeListener { _, c -> prefs.allowChatHistoryFollowUp = c }

        val tvInfo = addInfoText("", card)
        fun refresh() {
            val last = prefs.lastTriggerReason.ifBlank { getString(R.string.proactive_no_trigger_yet) }
            tvInfo.text = getString(R.string.proactive_daily_limit_fmt, prefs.dailyLimit) + "\n" +
                getString(R.string.proactive_quiet_hours_fmt, prefs.quietHoursStartHour, prefs.quietHoursEndHour) + "\n" +
                getString(R.string.proactive_fb_threshold_fmt, prefs.facebookBreakThresholdMinutes) + "\n" +
                getString(R.string.proactive_trigger_reason_fmt, last)
        }
        refresh()
        addButton("প্রোঅ্যাক্টিভ ইতিহাস মুছুন", false, card) {
            pm.clearHistory()
            refresh()
        }
    }

    private fun buildMessagingSection() {
        val mgr = app.messagingManager
        val card = addCard(getString(R.string.sec_messaging_auto))
        if (mgr == null) {
            addInfoText("Messaging automation manager unavailable.", card)
            return
        }
        val prefs = mgr.prefs
        val tvNotif = addInfoText("", card)
        addButton(getString(R.string.btn_open_notif_settings), false, card) {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }

        addSwitch(getString(R.string.msg_auto_master_switch), prefs.isAutomationEnabled, card)
            .setOnCheckedChangeListener { _, c -> prefs.isAutomationEnabled = c }
        addSwitch(getString(R.string.msg_mode_autoreply), prefs.automationMode == AutomationMode.AUTO_REPLY, card)
            .setOnCheckedChangeListener { _, c -> prefs.automationMode = if (c) AutomationMode.AUTO_REPLY else AutomationMode.SUGGESTION_ONLY }
        addSwitch(getString(R.string.msg_delayed_intro_switch), prefs.delayedIntroEnabled, card)
            .setOnCheckedChangeListener { _, c -> prefs.delayedIntroEnabled = c }

        val etIntro = addInput(getString(R.string.msg_intro_edit_title), prefs.introductoryMessage, card)
        addButton("ভূমিকা বার্তা সংরক্ষণ", true, card) {
            val txt = etIntro.text.toString().trim()
            if (txt.isNotEmpty()) prefs.introductoryMessage = txt
        }

        addSwitch("WhatsApp", prefs.whatsappEnabled, card).setOnCheckedChangeListener { _, c -> prefs.whatsappEnabled = c }
        addSwitch("Messenger", prefs.messengerEnabled, card).setOnCheckedChangeListener { _, c -> prefs.messengerEnabled = c }
        addSwitch("Facebook", prefs.facebookEnabled, card).setOnCheckedChangeListener { _, c -> prefs.facebookEnabled = c }
        addSwitch("Gmail", prefs.gmailEnabled, card).setOnCheckedChangeListener { _, c -> prefs.gmailEnabled = c }

        val tvLogs = addInfoText("", card)
        fun refresh() {
            val notifRes = when {
                AutomationCapabilityChecker.isNotificationListenerConnected() -> R.string.notif_perm_granted
                AutomationCapabilityChecker.isNotificationListenerEnabled(this) -> R.string.notif_perm_enabled_idle
                else -> R.string.notif_perm_missing
            }
            tvNotif.text = getString(R.string.msg_notif_state_fmt, getString(notifRes)) + "\n" +
                getString(R.string.email_provider_status_fmt, mgr.emailManager.providerStatus)

            val events = mgr.logger.getRecentEvents()
            tvLogs.text = if (events.isEmpty()) getString(R.string.no_recent_events) else buildString {
                val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                events.take(12).forEach { ev ->
                    append("[${sdf.format(Date(ev.timestamp))}] ${ev.status} • ${ev.packageName.substringAfterLast('.')}: ${ev.summary}\n")
                }
            }.trimEnd()
        }
        onResumeRefresh = ::refresh
        refresh()
        addButton(getString(R.string.btn_refresh_logs), false, card) { refresh() }
    }

    private fun buildConnectorsSection() {
        val connPrefs = getSharedPreferences("anas_connectors", Context.MODE_PRIVATE)
        val c1 = addCard("বাহ্যিক কানেক্টর (GitHub, Notion, Telegram)")
        val etGh = addInput("GitHub Repo / Handle (যেমন: owner/repo)", connPrefs.getString("github", "").orEmpty(), c1)
        val etNotion = addInput("Notion Workspace / Note ID", connPrefs.getString("notion", "").orEmpty(), c1)
        val etTg = addInput("Telegram Bot / Chat Handle", connPrefs.getString("telegram", "").orEmpty(), c1)
        addButton("কানেক্টর সংরক্ষণ করুন", true, c1) {
            connPrefs.edit()
                .putString("github", etGh.text.toString().trim())
                .putString("notion", etNotion.text.toString().trim())
                .putString("telegram", etTg.text.toString().trim())
                .apply()
            Toast.makeText(this, "কানেক্টর তথ্য সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
        }

        val c2 = addCard("AURELIA Vault ব্রিজ")
        val client = app.aureliaBridgeClient
        val permMgr = app.aureliaPermissionManager
        if (client == null || permMgr == null) {
            addInfoText("AURELIA ব্রিজ সার্ভিস পাওয়া যায়নি।", c2)
            return
        }
        val ownSha = AureliaPermissionStateManager.getOwnSigningCertSha256(this) ?: "Unavailable"
        addInfoText("SHA-256: $ownSha", c2)
        addButton("SHA-256 কপি করুন", false, c2) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("ANAS AI SHA-256", ownSha))
            Toast.makeText(this, "SHA-256 কপি হয়েছে", Toast.LENGTH_SHORT).show()
        }
        val tvStatus = addInfoText("", c2)
        val etCode = addInput("পেয়ারিং কোড দিন", "", c2)
        val tvRes = addInfoText("", c2)

        fun refresh() {
            val inst = if (client.isAureliaInstalled()) "Installed" else "Not Installed"
            val pair = if (permMgr.isPaired) "Paired" else "Not Paired"
            tvStatus.text = "Bridge: ${client.connectionState.value.name} • $inst • $pair\nMode: ${permMgr.lastKnownMode}"
        }
        refresh()

        addButton("পেয়ার করুন", true, c2) {
            val code = etCode.text.toString().trim()
            lifecycleScope.launch {
                val res = client.pairWithCode(code)
                tvRes.text = if (res.success) "সফলভাবে পেয়ার হয়েছে!" else AureliaVoiceResponseHandler.formatResponse("pair", res)
                refresh()
            }
        }
        addButton("সংযোগ পরীক্ষা (Test)", false, c2) {
            lifecycleScope.launch {
                val statusJson = client.fetchConnectionStatus()
                val res = client.execute("get_api_version")
                tvRes.text = if (res.success || statusJson != null) "সংযোগ সফল! v${res.protocolVersion}" else AureliaVoiceResponseHandler.formatResponse("get_api_version", res)
                refresh()
            }
        }
        addButton("Unpair করুন", false, c2) {
            client.unpairAndDisconnect()
            tvRes.text = "Unpaired"
            refresh()
        }
    }

    private fun buildPrivacySection() {
        val lock = AppLockManager(this)
        val card = addCard("App Lock ও প্রাইভেসি")
        val swLock = addSwitch("App Lock চালু করুন (PIN / ফিঙ্গারপ্রিন্ট)", lock.isLockEnabled, card)
        val swBio = addSwitch("ডিভাইস বায়োমেট্রিক/ফিঙ্গারপ্রিন্ট অনুমতি", lock.isBiometricEnabled, card)
        val etPin = addInput("নতুন ৪-৮ সংখ্যার PIN দিন", "", card, password = true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        addButton("PIN সেভ ও চালু করুন", true, card) {
            if (lock.setPin(etPin.text.toString())) {
                swLock.isChecked = true
                etPin.setText("")
                Toast.makeText(this, "App Lock PIN সক্রিয় হয়েছে", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "৪-৮ সংখ্যার সঠিক PIN দিন", Toast.LENGTH_SHORT).show()
            }
        }
        swLock.setOnCheckedChangeListener { _, checked ->
            if (checked && !lock.hasPin()) {
                swLock.isChecked = false
                Toast.makeText(this, "আগে নিচে একটি PIN সেট করুন", Toast.LENGTH_SHORT).show()
            } else {
                lock.isLockEnabled = checked
            }
        }
        swBio.setOnCheckedChangeListener { _, checked -> lock.isBiometricEnabled = checked }

        addInfoText("API কী Android Keystore (EncryptedSharedPreferences)-এ সংরক্ষিত থাকে। ওয়েক-ওয়ার্ড শোনার আগে কোনো অডিও নেটওয়ার্কে পাঠানো হয় না।", card)

        val analyticsCard = addCard("ব্যবহার পরিসংখ্যান ও গোপনীয়তা নীতি")
        val tracker = app.accessController?.analytics
        val swAnalytics = addSwitch(
            "ব্যবহার পরিসংখ্যান ও ক্র্যাশ রিপোর্ট শেয়ার করুন",
            tracker?.isCollectionEnabled ?: true,
            analyticsCard
        )
        swAnalytics.setOnCheckedChangeListener { _, checked ->
            tracker?.setAnalyticsEnabled(checked)
            Toast.makeText(
                this,
                if (checked) "ব্যবহার পরিসংখ্যান শেয়ার চালু হয়েছে" else "ব্যবহার পরিসংখ্যান ও ক্র্যাশ রিপোর্ট বন্ধ করা হয়েছে",
                Toast.LENGTH_SHORT
            ).show()
        }
        addInfoText(
            "এই সুইচ বন্ধ রাখলে Analytics ও Crashlytics ডেটা পাঠানো হবে না (শুধু অ্যাপের নিরাপত্তা/ব্লক/কিল-সুইচ যাচাই অব্যাহত থাকবে)। কোনো চ্যাট, ভয়েস বা স্ক্রিন কনটেন্ট কখনোই পাঠানো হয় না।",
            analyticsCard
        )
        addButton("গোপনীয়তা নীতি পড়ুন (বাংলা / English)", false, analyticsCard) {
            AlertDialog.Builder(this)
                .setTitle("গোপনীয়তা নীতি / Privacy Policy")
                .setMessage(com.anas.ai.access.AccessGateActivity.PRIVACY_POLICY_BILINGUAL)
                .setPositiveButton("বন্ধ করুন", null)
                .show()
        }
    }

    private fun buildDataSection() {
        val card = addCard("স্মৃতি, ব্যাকআপ ও চ্যাট হিস্ট্রি")
        addInfoText("সক্রিয় মোডে বার্তা: ${engine.repo.messages.value.size} টি\nগ্লোবাল মেমরি: ${engine.globalMemory.formatForPrompt()}", card)
        addButton("মেমরি ম্যানেজার খুলুন", true, card) { GlassScreenRouter.handleBottomTab(this, 2) }
        addButton("JSON ব্যাকআপ এক্সপোর্ট করুন", false, card) {
            exportBackupLauncher.launch("anas_ai_backup.json")
        }
        addButton(getString(R.string.btn_clear_history), false, card) {
            engine.repo.clear()
            Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildAboutSection() {
        val card = addCard("ANAS AI সম্পর্কে ও আপগ্রেড")
        addInfoText("সংস্করণ: v2.0.0\nঅ্যাপ আইডি: com.anas.ai\nডিজাইন: Sky-Pink Translucent Glass\nভয়েস ইঞ্জিন: Gemini Live WebSocket + On-Device openWakeWord (Hey Anas)", card)
        val swDark = addSwitch("ডার্ক গ্লাস থিম চালু (ডিফল্ট: হালকা থিম)", AnasTheme.currentMode == AnasThemeMode.DARK, card)
        swDark.setOnCheckedChangeListener { _, dark ->
            AnasTheme.currentMode = if (dark) AnasThemeMode.DARK else AnasThemeMode.LIGHT
            AnasTheme.applySystemBars(this)
            renderSection()
            b.bgGradient.applyTokens()
            b.topBar.applyTokens()
        }
        addButton("নোটিফিকেশন ও অনুমতি অবস্থা দেখুন", false, card) {
            GlassScreenRouter.openSettings(this, SEC_MESSAGING)
        }
    }

    // ---- Declarative Glass Builder Helpers ----

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addCard(title: String): LinearLayout {
        val t = AnasTheme.tokens
        val card = GlassCardView(this).apply {
            cornerRadiusDp = 26f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val tvHeader = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(this, 1.18f)
            setPadding(0, 0, 0, dp(8))
        }
        inner.addView(tvHeader)
        card.addView(inner)
        card.applyTokens(t)
        b.llDetailContent.addView(card)
        return inner
    }

    private fun addInfoText(text: String, parent: LinearLayout): TextView {
        val tv = TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(AnasTheme.tokens.textSecondary)
            AnasTheme.applyBengaliSafeTypography(this, 1.20f)
            setPadding(0, dp(4), 0, dp(6))
        }
        parent.addView(tv)
        return tv
    }

    private fun addInput(hint: String, initial: String, parent: LinearLayout, password: Boolean = false): EditText {
        val t = AnasTheme.tokens
        val et = EditText(this).apply {
            this.hint = hint
            setText(initial)
            setTextColor(t.textPrimary)
            setHintTextColor(t.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
            background = AnasTheme.buildGlassDrawable(this@SettingsDetailActivity, cornerRadiusDp = 16f, t = t)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(6) }
        }
        parent.addView(et)
        return et
    }

    private fun addSwitch(label: String, checked: Boolean, parent: LinearLayout): MaterialSwitch {
        val sw = MaterialSwitch(this).apply {
            text = label
            isChecked = checked
            setTextColor(AnasTheme.tokens.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
        }
        parent.addView(sw)
        return sw
    }

    private fun addSpinner(items: List<String>, selectedIndex: Int, parent: LinearLayout): Spinner {
        val sp = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsDetailActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(6) }
        }
        parent.addView(sp)
        return sp
    }

    private fun addButton(label: String, primary: Boolean, parent: LinearLayout, onClick: () -> Unit): GlassButtonView {
        val btn = GlassButtonView(this).apply {
            setVariant(if (primary) GlassButtonView.Variant.PRIMARY_BLUE else GlassButtonView.Variant.GLASS)
            setText(label)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }
        parent.addView(btn)
        return btn
    }

    companion object {
        const val EXTRA_SECTION = "extra_section"
        const val SEC_ACCOUNT = "account"
        const val SEC_PERSONA = "persona"
        const val SEC_ORB_STYLE = "orb_style"
        const val SEC_VOICE = "voice"
        const val SEC_MODES = "modes"
        const val SEC_SKILLS = "skills"
        const val SEC_A11Y_OVERLAY = "a11y_overlay"
        const val SEC_ROOT = "root"
        const val SEC_PROACTIVE = "proactive"
        const val SEC_MESSAGING = "messaging"
        const val SEC_CONNECTORS = "connectors"
        const val SEC_PRIVACY = "privacy"
        const val SEC_DATA = "data"
        const val SEC_ABOUT = "about"
    }
}
