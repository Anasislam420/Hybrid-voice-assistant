package com.anas.ai.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterProfile
import com.anas.ai.character.CharacterType
import com.anas.ai.core.Personality
import com.anas.ai.core.RootStatus
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.databinding.ActivitySettingsBinding
import com.anas.ai.gemini.GeminiKeyValidator
import com.anas.ai.gemini.KeyValidation
import com.anas.ai.girlfriend.GirlfriendMemoryStore
import com.anas.ai.girlfriend.GirlfriendPreferencesRepository
import com.anas.ai.girlfriend.InitiativeLevel
import com.anas.ai.girlfriend.QuietTimeBehavior
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private val engine by lazy { (application as AnasApp).engine }
    private val messagingManager by lazy { (application as AnasApp).messagingManager }
    private val proactiveManager by lazy { (application as AnasApp).proactiveManager }
    private val charManager by lazy { CharacterManager.getInstance(this) }

    private val wakeWordPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        val micOk = res[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            val started = engine.enableWakeWordListening()
            b.switchWakeWord.isChecked = started
        } else {
            b.switchWakeWord.isChecked = false
            engine.store.wakeWordEnabled = false
            Toast.makeText(this, "ওয়েক-ওয়ার্ডের জন্য RECORD_AUDIO অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
        }
        refreshWakeWordStatus()
    }

    private val importModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        importCustomWakeWordModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.etModel.setText(engine.store.model)
        refreshKeyState()

        b.btnSaveKey.setOnClickListener { validateAndSave() }

        val items = Personality.entries
        b.spPersonality.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items.map { it.labelBn })
        b.spPersonality.setSelection(items.indexOf(engine.store.personality))
        b.spPersonality.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val selected = items[pos]
                if (selected != engine.store.personality) {
                    engine.switchMode(selected)
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        setupCharacterUI()

        b.btnA11y.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        b.switchRoot.isChecked = engine.store.rootEnabled
        b.switchRoot.setOnCheckedChangeListener { _, checked -> engine.store.rootEnabled = checked }
        b.switchRootAuto.isChecked = engine.store.autoApproveRoot
        b.switchRootAuto.setOnCheckedChangeListener { _, checked -> engine.store.autoApproveRoot = checked }
        b.btnRootCheck.setOnClickListener {
            b.tvRootState.setText(R.string.root_checking)
            lifecycleScope.launch {
                engine.rootChecker.check()
                refreshRoot()
            }
        }
        b.btnClearHistory.setOnClickListener {
            engine.repo.clear()
            b.tvKeyResult.setText(R.string.history_cleared)
        }

        setupMessagingAutomationUI()
        setupProactiveUI()
        setupGirlfriendUI()
        setupAureliaBridgeUI()
        setupWakeWordUI()
        b.btnOpenCallingAgentSettings.setOnClickListener {
            startActivity(Intent(this, CallingAgentSettingsActivity::class.java))
        }
    }

    private fun setupProactiveUI() {
        val pm = proactiveManager ?: return
        val prefs = pm.prefs

        b.switchProactiveMaster.isChecked = prefs.isEnabled
        b.switchProactiveMaster.setOnCheckedChangeListener { _, checked ->
            prefs.isEnabled = checked
        }

        b.switchProactivePause.isChecked = prefs.isPaused
        b.switchProactivePause.setOnCheckedChangeListener { _, checked ->
            prefs.isPaused = checked
        }

        b.switchProactiveAppMonitoring.isChecked = prefs.allowAppUsageMonitoring
        b.switchProactiveAppMonitoring.setOnCheckedChangeListener { _, checked ->
            prefs.allowAppUsageMonitoring = checked
        }

        b.switchProactiveHistory.isChecked = prefs.allowChatHistoryFollowUp
        b.switchProactiveHistory.setOnCheckedChangeListener { _, checked ->
            prefs.allowChatHistoryFollowUp = checked
        }

        b.btnClearProactiveHistory.setOnClickListener {
            pm.clearHistory()
            refreshProactiveState()
        }

        refreshProactiveState()
    }

    private fun refreshProactiveState() {
        val pm = proactiveManager ?: return
        val prefs = pm.prefs

        b.tvProactiveDailyLimit.text = getString(R.string.proactive_daily_limit_fmt, prefs.dailyLimit)
        b.tvProactiveQuietHours.text = getString(R.string.proactive_quiet_hours_fmt, prefs.quietHoursStartHour, prefs.quietHoursEndHour)
        b.tvProactiveFbThreshold.text = getString(R.string.proactive_fb_threshold_fmt, prefs.facebookBreakThresholdMinutes)

        val lastReason = prefs.lastTriggerReason
        b.tvProactiveTriggerReason.text = if (lastReason.isBlank()) {
            getString(R.string.proactive_no_trigger_yet)
        } else {
            getString(R.string.proactive_trigger_reason_fmt, lastReason)
        }
    }

    private fun setupGirlfriendUI() {
        val gfPrefs = GirlfriendPreferencesRepository(this)
        val gfStore = GirlfriendMemoryStore(this)

        b.switchGfProactive.isChecked = gfPrefs.proactiveConversationEnabled
        b.switchGfProactive.setOnCheckedChangeListener { _, checked ->
            gfPrefs.proactiveConversationEnabled = checked
            engine.store.girlfriendProactiveEnabled = checked
            proactiveManager?.prefs?.allowGirlfriendConversation = checked
        }

        b.switchGfMemory.isChecked = gfPrefs.memoryEnabled
        b.switchGfMemory.setOnCheckedChangeListener { _, checked ->
            gfPrefs.memoryEnabled = checked
            engine.store.girlfriendMemoryEnabled = checked
        }

        val initiatives = listOf("কম (LOW)", "মাঝারি (MEDIUM)", "বেশি (HIGH)")
        val initiativeValues = listOf(InitiativeLevel.LOW, InitiativeLevel.MEDIUM, InitiativeLevel.HIGH)
        b.spGfInitiative.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, initiatives)
        val currentInitIndex = initiativeValues.indexOf(gfPrefs.initiativeLevel).coerceAtLeast(0)
        b.spGfInitiative.setSelection(currentInitIndex)
        b.spGfInitiative.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val selected = initiativeValues[pos]
                gfPrefs.initiativeLevel = selected
                engine.store.girlfriendInitiativeLevel = selected.name
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val quietBehaviors = listOf("সম্পূর্ণ নীরব থাকা (STAY_SILENT)", "হালকা খোঁজখবর (GENTLE_FOLLOWUP)")
        val quietValues = listOf(QuietTimeBehavior.STAY_SILENT, QuietTimeBehavior.GENTLE_FOLLOWUP)
        b.spGfQuiet.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, quietBehaviors)
        val currentQuietIndex = quietValues.indexOf(gfPrefs.quietTimeBehavior).coerceAtLeast(0)
        b.spGfQuiet.setSelection(currentQuietIndex)
        b.spGfQuiet.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val selected = quietValues[pos]
                gfPrefs.quietTimeBehavior = selected
                engine.store.girlfriendQuietTimeBehavior = selected.name
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        refreshGirlfriendMemoryCount()

        b.btnClearGfMemory.setOnClickListener {
            gfStore.clear()
            refreshGirlfriendMemoryCount()
            b.tvKeyResult.setText(R.string.girlfriend_memory_cleared)
        }
    }

    private fun refreshGirlfriendMemoryCount() {
        val gfStore = GirlfriendMemoryStore(this)
        val count = gfStore.getAllRecent(200).size
        b.tvGfMemoryCount.text = getString(R.string.girlfriend_memory_status_fmt, count)
    }

    private fun setupAureliaBridgeUI() {
        val app = application as AnasApp
        val client = app.aureliaBridgeClient ?: return
        val permMgr = app.aureliaPermissionManager ?: return

        val ownSha = com.anas.ai.bridge.aurelia.AureliaPermissionStateManager.getOwnSigningCertSha256(this) ?: "Unavailable"
        b.tvAnasSha256.text = "ANAS AI SHA-256: $ownSha"
        b.btnCopyAnasSha256.setOnClickListener {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("ANAS AI SHA-256", ownSha))
            b.tvAureliaResult.text = "SHA-256 কপি করা হয়েছে।"
        }

        lifecycleScope.launch {
            client.connectionState.collect {
                refreshAureliaState()
            }
        }

        b.btnAureliaPair.setOnClickListener {
            val code = b.etAureliaPairingCode.text?.toString()?.trim().orEmpty()
            b.btnAureliaPair.isEnabled = false
            b.tvAureliaResult.text = "Aurelia-এর সাথে পেয়ারিং করা হচ্ছে..."
            lifecycleScope.launch {
                val res = client.pairWithCode(code)
                b.tvAureliaResult.text = if (res.success) {
                    b.etAureliaPairingCode.setText("")
                    "সফলভাবে Aurelia-এর সাথে পেয়ার হয়েছে!"
                } else {
                    com.anas.ai.bridge.aurelia.AureliaVoiceResponseHandler.formatResponse("pair", res)
                }
                b.btnAureliaPair.isEnabled = true
                refreshAureliaState()
            }
        }

        b.btnAureliaTest.setOnClickListener {
            b.btnAureliaTest.isEnabled = false
            b.tvAureliaResult.text = "সংযোগ পরীক্ষা করা হচ্ছে..."
            lifecycleScope.launch {
                val statusJson = client.fetchConnectionStatus()
                val res = client.execute("get_api_version")
                b.tvAureliaResult.text = if (res.success || statusJson != null) {
                    "সংযোগ সফল! Protocol v${res.protocolVersion} | Mode: ${permMgr.lastKnownMode}"
                } else {
                    com.anas.ai.bridge.aurelia.AureliaVoiceResponseHandler.formatResponse("get_api_version", res)
                }
                b.btnAureliaTest.isEnabled = true
                refreshAureliaState()
            }
        }

        b.btnAureliaUnpair.setOnClickListener {
            client.unpairAndDisconnect()
            b.tvAureliaResult.text = "Aurelia সংযোগ বিচ্ছিন্ন (Unpaired) করা হয়েছে।"
            refreshAureliaState()
        }

        refreshAureliaState()
    }

    private fun refreshAureliaState() {
        val app = application as AnasApp
        val client = app.aureliaBridgeClient ?: return
        val permMgr = app.aureliaPermissionManager ?: return
        val installed = if (client.isAureliaInstalled()) "Installed" else "Not Installed"
        val paired = if (permMgr.isPaired) "Paired" else "Not Paired"
        val connState = client.connectionState.value.name
        b.tvAureliaStatus.text = "Bridge: $connState • Aurelia: $installed • $paired"
        b.tvAureliaModeInfo.text = "Mode: ${permMgr.lastKnownMode} • Max Auto: ${permMgr.lastKnownMaxAutoAmount}"
    }

    private fun setupMessagingAutomationUI() {
        val mgr = messagingManager ?: return
        val prefs = mgr.prefs

        b.btnNotifPerm.setOnClickListener {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }

        b.switchMessagingMaster.isChecked = prefs.isAutomationEnabled
        b.switchMessagingMaster.setOnCheckedChangeListener { _, checked ->
            prefs.isAutomationEnabled = checked
        }

        b.switchAutoReplyMode.isChecked = (prefs.automationMode == com.anas.ai.messaging.AutomationMode.AUTO_REPLY)
        b.switchAutoReplyMode.setOnCheckedChangeListener { _, checked ->
            prefs.automationMode = if (checked) {
                com.anas.ai.messaging.AutomationMode.AUTO_REPLY
            } else {
                com.anas.ai.messaging.AutomationMode.SUGGESTION_ONLY
            }
        }

        b.switchDelayedIntro.isChecked = prefs.delayedIntroEnabled
        b.switchDelayedIntro.setOnCheckedChangeListener { _, checked ->
            prefs.delayedIntroEnabled = checked
        }

        b.etIntroMessage.setText(prefs.introductoryMessage)
        b.btnSaveIntroMessage.setOnClickListener {
            val txt = b.etIntroMessage.text.toString().trim()
            if (txt.isNotEmpty()) {
                prefs.introductoryMessage = txt
                b.etIntroMessage.setText(prefs.introductoryMessage)
            }
        }

        b.switchWhatsApp.isChecked = prefs.whatsappEnabled
        b.switchWhatsApp.setOnCheckedChangeListener { _, checked -> prefs.whatsappEnabled = checked }

        b.switchMessenger.isChecked = prefs.messengerEnabled
        b.switchMessenger.setOnCheckedChangeListener { _, checked -> prefs.messengerEnabled = checked }

        b.switchFacebook.isChecked = prefs.facebookEnabled
        b.switchFacebook.setOnCheckedChangeListener { _, checked -> prefs.facebookEnabled = checked }

        b.switchGmail.isChecked = prefs.gmailEnabled
        b.switchGmail.setOnCheckedChangeListener { _, checked -> prefs.gmailEnabled = checked }

        b.btnRefreshLogs.setOnClickListener { refreshDiagnostics() }
    }

    override fun onResume() {
        super.onResume()
        val state = when {
            AutomationCapabilityChecker.isAccessibilityConnected() -> R.string.a11y_connected
            AutomationCapabilityChecker.isAccessibilityEnabled(this) -> R.string.a11y_enabled_idle
            else -> R.string.a11y_disabled
        }
        b.tvA11yState.text = getString(R.string.a11y_state_fmt, getString(state))
        refreshRoot()
        refreshNotifState()
        refreshDiagnostics()
        refreshProactiveState()
        refreshGirlfriendMemoryCount()
        refreshAureliaState()
    }

    private fun refreshNotifState() {
        val notifStateRes = when {
            AutomationCapabilityChecker.isNotificationListenerConnected() -> R.string.notif_perm_granted
            AutomationCapabilityChecker.isNotificationListenerEnabled(this) -> R.string.notif_perm_enabled_idle
            else -> R.string.notif_perm_missing
        }
        b.tvNotifState.text = getString(R.string.msg_notif_state_fmt, getString(notifStateRes))

        val emailStatus = messagingManager?.emailManager?.providerStatus ?: "Unknown"
        b.tvEmailProviderState.text = getString(R.string.email_provider_status_fmt, emailStatus)
    }

    private fun refreshDiagnostics() {
        val mgr = messagingManager ?: return
        val events = mgr.logger.getRecentEvents()
        if (events.isEmpty()) {
            b.tvDiagnosticLogs.setText(R.string.no_recent_events)
        } else {
            val sb = StringBuilder()
            val sdf = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            for (ev in events.take(15)) {
                sb.append("[${sdf.format(java.util.Date(ev.timestamp))}] ")
                    .append("${ev.status} • ${ev.packageName.substringAfterLast('.')}: ${ev.summary}\n")
                if (ev.details.isNotBlank()) {
                    sb.append("   ↪ ${ev.details.take(80)}\n")
                }
            }
            b.tvDiagnosticLogs.text = sb.toString().trimEnd()
        }
    }

    private fun refreshRoot() {
        val r = engine.rootChecker.lastReport
        val label = getString(
            when (r.status) {
                RootStatus.UNKNOWN -> R.string.root_unknown
                RootStatus.NOT_AVAILABLE -> R.string.root_na
                RootStatus.DENIED -> R.string.root_denied
                RootStatus.GRANTED -> R.string.root_granted
            },
        )
        val extra = if (r.status == RootStatus.UNKNOWN) "" else " (Android API ${r.sdk}, SELinux: ${r.selinux})"
        b.tvRootState.text = getString(R.string.root_state_fmt, label) + extra
    }

    private fun refreshKeyState() {
        val key = engine.store.apiKey
        b.tvKeyState.text = if (key == null) getString(R.string.key_none)
        else getString(R.string.key_saved_fmt, SecureKeyStore.mask(key))
    }

    private fun validateAndSave() {
        val key = b.etApiKey.text.toString().trim().ifEmpty { engine.store.apiKey.orEmpty() }
        val model = b.etModel.text.toString().trim().ifEmpty { SecureKeyStore.DEFAULT_MODEL }
        if (key.isEmpty()) { b.tvKeyResult.setText(R.string.key_empty); return }
        if (!engine.store.isSecureAvailable) { b.tvKeyResult.setText(R.string.key_secure_unavailable); return }
        b.tvKeyResult.setText(R.string.validating)
        b.btnSaveKey.isEnabled = false
        lifecycleScope.launch {
            val result = GeminiKeyValidator.validate(engine.http, key, model)
            when (result) {
                KeyValidation.Valid -> { save(key, model); b.tvKeyResult.setText(R.string.key_ok) }
                KeyValidation.ValidModelMissing -> { save(key, model); b.tvKeyResult.setText(R.string.key_ok_model_missing) }
                is KeyValidation.Invalid -> b.tvKeyResult.text = getString(R.string.key_invalid, result.message)
                is KeyValidation.NetworkError -> b.tvKeyResult.text = getString(R.string.err_network, result.message)
            }
            b.btnSaveKey.isEnabled = true
        }
    }

    private fun setupCharacterUI() {
        val profiles = charManager.getAllProfiles()
        val names = profiles.map { it.name }
        b.spCharacter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)

        val activeIndex = profiles.indexOfFirst { it.id == charManager.activeProfile.value.id }.coerceAtLeast(0)
        b.spCharacter.setSelection(activeIndex)
        updateCharacterPreview(profiles[activeIndex])

        b.spCharacter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val selected = profiles[pos]
                charManager.setActiveProfile(selected.id)
                updateCharacterPreview(selected)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun updateCharacterPreview(profile: CharacterProfile) {
        b.tvCharacterDesc.text = profile.description
        when (profile.type) {
            CharacterType.IMAGE_RESOURCE -> {
                b.ivSettingsAvatarPreview.setImageResource(profile.drawableResId ?: R.drawable.char_anas_operator)
            }
            CharacterType.HOLOGRAPHIC_ORB -> {
                b.ivSettingsAvatarPreview.setImageResource(R.drawable.ic_orb)
            }
            CharacterType.WEB_ANIME -> {
                b.ivSettingsAvatarPreview.setImageResource(R.drawable.char_anas_operator)
            }
            CharacterType.CUSTOM_URI -> {
                try {
                    b.ivSettingsAvatarPreview.setImageURI(android.net.Uri.parse(profile.customUriString))
                } catch (_: Exception) {
                    b.ivSettingsAvatarPreview.setImageResource(R.drawable.char_anas_operator)
                }
            }
        }
    }

    private fun setupWakeWordUI() {
        b.switchWakeWord.isChecked = engine.store.wakeWordEnabled
        b.switchWakeWord.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                val need = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    need += Manifest.permission.RECORD_AUDIO
                }
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    need += Manifest.permission.POST_NOTIFICATIONS
                }
                if (need.isNotEmpty()) {
                    wakeWordPermLauncher.launch(need.toTypedArray())
                } else {
                    val started = engine.enableWakeWordListening()
                    if (!started) {
                        b.switchWakeWord.isChecked = false
                        Toast.makeText(this, engine.lastError.value ?: "Wake-word start failed", Toast.LENGTH_SHORT).show()
                    }
                    refreshWakeWordStatus()
                }
            } else {
                engine.disableWakeWordListening()
                refreshWakeWordStatus()
            }
        }

        b.btnImportWakeWordModel.setOnClickListener {
            importModelLauncher.launch(arrayOf("*/*"))
        }

        val initThresh = engine.store.wakeWordThreshold
        b.sbWakeWordThreshold.progress = ((initThresh - 0.10f) * 100f).toInt().coerceIn(0, 75)
        b.tvWakeWordThreshLabel.text = String.format(
            java.util.Locale.US,
            "সেন্সিটিভিটি থ্রেশহোল্ড: %.2f (কম = দূর থেকে সহজে ধরবে)",
            initThresh
        )
        b.sbWakeWordThreshold.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val thresh = 0.10f + progress / 100f
                b.tvWakeWordThreshLabel.text = String.format(
                    java.util.Locale.US,
                    "সেন্সিটিভিটি থ্রেশহোল্ড: %.2f (কম = দূর থেকে সহজে ধরবে)",
                    thresh
                )
                if (fromUser) {
                    engine.updateWakeWordThreshold(thresh)
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        b.btnBatteryOpt.setOnClickListener {
            try {
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        b.btnDefaultAssistant.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }

        refreshWakeWordStatus()
    }

    private fun importCustomWakeWordModel(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || !com.anas.ai.wakeword.WakeWordModelResolver.isValidTfliteBytes(bytes)) {
                Toast.makeText(this, "বৈধ .tflite মডেল ফাইল বেছে নিন", Toast.LENGTH_SHORT).show()
                return
            }
            val dest = com.anas.ai.wakeword.WakeWordModelResolver.customModelFile(this)
            dest.parentFile?.mkdirs()
            dest.writeBytes(bytes)
            val ok = engine.reloadWakeWordModel()
            Toast.makeText(
                this,
                if (ok) "hey_anas.tflite সফলভাবে ইমপোর্ট হয়েছে" else "ফাইল সেভ হয়েছে, তবে মডেল লোড হয়নি",
                Toast.LENGTH_SHORT
            ).show()
            refreshWakeWordStatus()
        } catch (t: Throwable) {
            Toast.makeText(this, "ইমপোর্ট ব্যর্থ: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshWakeWordStatus() {
        val resolved = com.anas.ai.wakeword.WakeWordModelResolver.resolveClassifier(this)
        val modelLabel = when {
            resolved == null -> "পাওয়া যায়নি (hey_anas.tflite ইমপোর্ট করুন)"
            resolved.isCustomHeyAnas -> "hey_anas.tflite (কাস্টম প্রস্তুত)"
            else -> "${resolved.modelName} (Debug টেস্ট মডেল)"
        }
        val pm = getSystemService(PowerManager::class.java)
        val batteryExempt = pm?.isIgnoringBatteryOptimizations(packageName) == true
        val stateLabel = if (engine.wakeWordPausedForCall.value) "PAUSED_FOR_CALL" else engine.wakeWordState.value.name
        b.tvWakeWordStatus.text = "অবস্থা: $stateLabel\nমডেল: $modelLabel\nব্যাটারি ছাড়: ${if (batteryExempt) "অনুমোদিত" else "চালু করুন (স্ক্রিন বন্ধে স্থিরতার জন্য)"}"
    }

    private fun save(key: String, model: String) {
        engine.store.apiKey = key
        engine.store.model = model
        b.etApiKey.setText("")
        refreshKeyState()
    }
}
