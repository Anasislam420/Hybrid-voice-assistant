package com.anas.ai.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.anas.ai.R
import com.anas.ai.character.CharacterManager
import com.anas.ai.character.CharacterProfile
import com.anas.ai.character.CharacterType
import com.anas.ai.core.AppUiMode
import com.anas.ai.core.AssistantState
import com.anas.ai.core.Confirmation
import com.anas.ai.core.Personality
import com.anas.ai.core.Role
import com.anas.ai.core.RootStatus
import com.anas.ai.databinding.ActivityMainBinding
import com.anas.ai.databinding.DialogCharacterSelectorBinding
import com.anas.ai.databinding.DialogChatModalBinding
import com.anas.ai.ui.anime.AnimeAssistantBridge
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val vm: MainViewModel by viewModels()
    private val adapter = MessageAdapter()
    private var confirmationDialog: AlertDialog? = null
    private var animeBridge: AnimeAssistantBridge? = null
    private var webViewAnime: WebView? = null
    private var lastState: AssistantState = AssistantState.OFFLINE
    private lateinit var charManager: CharacterManager

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndGreeting()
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

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        Toast.makeText(this, "Vision image captured. Ready for neural analysis.", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        charManager = CharacterManager.getInstance(this)

        setupHeaderAndNavigation()
        setupActionCards()
        setupCockpitDeck()
        setupAvatarUi()
        setupAnimeBridge()

        applyUiMode(vm.engine.store.uiMode)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.state.collect(::renderState) }
                launch {
                    vm.level.collect { lvl ->
                        b.holographicEarth.setAudioLevel(lvl)
                        b.waveHeader.setAudioLevel(lvl)
                        b.waveDeckLeft.setAudioLevel(lvl)
                        b.waveDeckRight.setAudioLevel(lvl)
                        b.orb.level = lvl
                        b.waveAvatar.setAudioLevel(lvl)
                        if (vm.state.value == AssistantState.SPEAKING) {
                            animeBridge?.pushAudioRms(lvl)
                        }
                    }
                }
                launch {
                    vm.messages.collect { list ->
                        adapter.submitList(list)
                        val lastAi = list.lastOrNull { it.role == Role.AI }
                        if (lastAi != null) {
                            animeBridge?.sendAssistantMessage(lastAi.text)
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
                    vm.automationPaused.collect { paused ->
                        renderAutomationStatus(paused)
                    }
                }
                launch {
                    vm.isMicMuted.collect { muted ->
                        renderMicMuteState(muted)
                    }
                }
                launch {
                    charManager.activeProfile.collect(::renderCharacter)
                }
            }
        }

        handleIntent(intent)
    }

    private fun setupHeaderAndNavigation() {
        b.btnClassicSwitchMode.setOnClickListener {
            switchUiMode(AppUiMode.AVATAR)
        }

        b.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        b.btnCharacter.setOnClickListener {
            showCharacterSelectorDialog()
        }

        b.btnSearch.setOnClickListener {
            showTypeMessageDialog()
        }

        // Navigation dock tabs
        b.navHome.setOnClickListener {
            highlightNavTab(0)
            b.scrollContainer.smoothScrollTo(0, 0)
        }
        b.navMemory.setOnClickListener {
            highlightNavTab(1)
            showChatModalDialog()
        }
        b.navApps.setOnClickListener {
            highlightNavTab(2)
            Toast.makeText(this, "Supported Apps: WhatsApp, Messenger, Facebook, Gmail", Toast.LENGTH_SHORT).show()
        }
        b.navRoutines.setOnClickListener {
            highlightNavTab(3)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        b.navProfile.setOnClickListener {
            highlightNavTab(4)
            showPersonalityChooser()
        }
    }

    private fun setupActionCards() {
        b.cardChat.setOnClickListener {
            showChatModalDialog()
        }

        b.cardVision.setOnClickListener {
            launchCameraVision()
        }

        b.cardAutomation.setOnClickListener {
            vm.toggleAutomation()
            val isNowPaused = vm.automationPaused.value
            val msg = if (isNowPaused) "Automation resumed" else "Automation paused"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        b.cardTools.setOnClickListener {
            lifecycleScope.launch {
                try {
                    vm.engine.rootChecker.check()
                } catch (_: Throwable) {}
                refreshSystemStatus()
                Toast.makeText(
                    this@MainActivity,
                    "Root status: " + vm.engine.rootChecker.status.name,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        // Floating Badges shortcuts
        b.badgeAi.setOnClickListener {
            Toast.makeText(this, "AI Engine: " + vm.state.value.name, Toast.LENGTH_SHORT).show()
        }
        b.badgeAutomation.setOnClickListener {
            vm.toggleAutomation()
        }
        b.badgeVision.setOnClickListener {
            launchCameraVision()
        }
        b.badgeTools.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        b.badgeInternet.setOnClickListener {
            refreshSystemStatus()
            Toast.makeText(this, "Internet Check: " + b.tvNetStatus.text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupCockpitDeck() {
        b.btnMic.setOnClickListener {
            if (vm.state.value != AssistantState.OFFLINE) {
                vm.toggleSession()
            } else {
                ensurePermissionThenStart()
            }
        }

        b.btnMicMute.setOnClickListener {
            val muted = vm.toggleMicMute()
            val msg = if (muted) {
                "মাইক্রোফোন মিউট করা হয়েছে। মেসেজিং অটোমেশন চালু থাকবে।"
            } else {
                "মাইক্রোফোন চালু করা হয়েছে।"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        b.btnTypeChat.setOnClickListener {
            showTypeMessageDialog()
        }

        b.btnCamera.setOnClickListener {
            launchCameraVision()
        }
    }

    private fun setupAvatarUi() {
        b.btnAvatarSwitchMode.setOnClickListener {
            switchUiMode(AppUiMode.CLASSIC)
        }

        b.btnAvatarSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        b.btnAvatarMic.setOnClickListener {
            if (vm.state.value != AssistantState.OFFLINE) {
                vm.toggleSession()
            } else {
                ensurePermissionThenStart()
            }
        }

        b.btnAvatarMicMute.setOnClickListener {
            val muted = vm.toggleMicMute()
            val msg = if (muted) {
                "মাইক্রোফোন মিউট করা হয়েছে। মেসেজিং অটোমেশন চালু থাকবে।"
            } else {
                "মাইক্রোফোন চালু করা হয়েছে।"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        b.btnAvatarTypeChat.setOnClickListener {
            showTypeMessageDialog()
        }

        b.btnAvatarHistory.setOnClickListener {
            showChatModalDialog()
        }

        b.btnAvatarCamera.setOnClickListener {
            launchCameraVision()
        }
    }

    private fun switchUiMode(mode: AppUiMode) {
        vm.engine.store.uiMode = mode
        applyUiMode(mode)
    }

    private fun applyUiMode(mode: AppUiMode) {
        val isAvatar = mode == AppUiMode.AVATAR
        b.layoutClassicUi.visibility = if (isAvatar) View.GONE else View.VISIBLE
        b.layoutAvatarUi.visibility = if (isAvatar) View.VISIBLE else View.GONE
        if (isAvatar) {
            b.avatarVideoView.resumePlayback()
            b.avatarVideoView.setAssistantState(vm.state.value)
        } else {
            b.avatarVideoView.pausePlayback()
        }
    }

    private fun launchCameraVision() {
        try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            cameraLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Camera not accessible on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun highlightNavTab(index: Int) {
        val cyan = ContextCompat.getColor(this, R.color.cyan)
        val muted = ContextCompat.getColor(this, R.color.muted)

        b.ivNavHome.setColorFilter(if (index == 0) cyan else muted)
        b.tvNavHome.setTextColor(if (index == 0) cyan else muted)

        b.ivNavMemory.setColorFilter(if (index == 1) cyan else muted)
        b.tvNavMemory.setTextColor(if (index == 1) cyan else muted)

        b.ivNavApps.setColorFilter(if (index == 2) cyan else muted)
        b.tvNavApps.setTextColor(if (index == 2) cyan else muted)

        b.ivNavRoutines.setColorFilter(if (index == 3) cyan else muted)
        b.tvNavRoutines.setTextColor(if (index == 3) cyan else muted)

        b.ivNavProfile.setColorFilter(if (index == 4) cyan else muted)
        b.tvNavProfile.setTextColor(if (index == 4) cyan else muted)
    }

    private fun showChatModalDialog() {
        val dialogView = DialogChatModalBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView.root)
            .create()

        dialogView.rvModalMessages.layoutManager = LinearLayoutManager(this)
        dialogView.rvModalMessages.adapter = adapter
        if (adapter.itemCount > 0) {
            dialogView.rvModalMessages.scrollToPosition(adapter.itemCount - 1)
        }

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

    private fun showTypeMessageDialog() {
        val input = EditText(this).apply {
            hint = "Type message or task command…"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass_neon_card)
            setPadding(32, 24, 32, 24)
        }

        AlertDialog.Builder(this)
            .setTitle("Direct Command Input")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    vm.engine.sendTextMessage(text)
                    showChatModalDialog()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCharacterSelectorDialog() {
        val dialogBinding = DialogCharacterSelectorBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .create()

        dialogBinding.btnCharOperator.setOnClickListener {
            charManager.setActiveProfile(CharacterManager.ID_ANAS_OPERATOR)
            dialog.dismiss()
        }

        dialogBinding.btnCharOrb.setOnClickListener {
            charManager.setActiveProfile(CharacterManager.ID_QUANTUM_ORB)
            dialog.dismiss()
        }

        dialogBinding.btnCharAnime.setOnClickListener {
            charManager.setActiveProfile(CharacterManager.ID_ANIME_COMPANION)
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showPersonalityChooser() {
        val items = Personality.entries
        AlertDialog.Builder(this)
            .setTitle(R.string.mode_title)
            .setSingleChoiceItems(
                items.map { it.labelBn }.toTypedArray(),
                items.indexOf(vm.engine.store.personality),
            ) { d, which ->
                d.dismiss()
                vm.engine.switchMode(items[which])
            }
            .show()
    }

    private fun renderCharacter(profile: CharacterProfile) {
        when (profile.type) {
            CharacterType.IMAGE_RESOURCE -> {
                b.ivCharacterAvatar.visibility = View.VISIBLE
                b.orb.visibility = View.GONE
                b.webViewContainer.visibility = View.GONE
                val res = profile.drawableResId ?: R.drawable.char_anas_operator
                b.ivCharacterAvatar.setImageResource(res)
            }
            CharacterType.HOLOGRAPHIC_ORB -> {
                b.ivCharacterAvatar.visibility = View.GONE
                b.orb.visibility = View.VISIBLE
                b.webViewContainer.visibility = View.GONE
            }
            CharacterType.WEB_ANIME -> {
                if (webViewAnime != null) {
                    b.ivCharacterAvatar.visibility = View.GONE
                    b.orb.visibility = View.GONE
                    b.webViewContainer.visibility = View.VISIBLE
                } else {
                    b.ivCharacterAvatar.visibility = View.VISIBLE
                    b.orb.visibility = View.GONE
                    b.webViewContainer.visibility = View.GONE
                    b.ivCharacterAvatar.setImageResource(R.drawable.char_anas_operator)
                }
            }
            CharacterType.CUSTOM_URI -> {
                b.ivCharacterAvatar.visibility = View.VISIBLE
                b.orb.visibility = View.GONE
                b.webViewContainer.visibility = View.GONE
                try {
                    val uri = Uri.parse(profile.customUriString)
                    b.ivCharacterAvatar.setImageURI(uri)
                } catch (_: Exception) {
                    b.ivCharacterAvatar.setImageResource(R.drawable.char_anas_operator)
                }
            }
        }
    }

    private fun setupAnimeBridge() {
        try {
            val wv = WebView(this)
            b.webViewContainer.addView(
                wv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            webViewAnime = wv
            val bridge = AnimeAssistantBridge(this, wv, object : AnimeAssistantBridge.HostListener {
                override fun onUserTextMessage(text: String) {
                    vm.engine.sendTextMessage(text)
                }

                override fun onStartListeningRequested() {
                    if (vm.state.value == AssistantState.OFFLINE) ensurePermissionThenStart()
                }

                override fun onStopListeningRequested() {
                    if (vm.state.value != AssistantState.OFFLINE) vm.toggleSession()
                }

                override fun onQuickActionTriggered(category: String) {
                    when (category) {
                        "SETTINGS" -> startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                        "AUTOMATION" -> vm.toggleAutomation()
                        else -> {}
                    }
                }

                override fun onCharacterInteraction(interactionType: String) {
                    animeBridge?.setEmotion("HAPPY")
                }
            })
            bridge.setupWebView()
            animeBridge = bridge
        } catch (t: Throwable) {
            Log.w("MainActivity", "WebView initialization unavailable or disabled on this device", t)
            webViewAnime = null
            animeBridge = null
        }
    }

    private fun updateClockAndGreeting() {
        try {
            val now = Calendar.getInstance()
            val timeFmt = SimpleDateFormat("hh:mm a", Locale.getDefault())
            val dateFmt = SimpleDateFormat("EEE, dd MMM", Locale.US)

            b.tvClock.text = timeFmt.format(now.time).uppercase(Locale.US)
            b.tvDate.text = dateFmt.format(now.time).uppercase(Locale.US)

            val hour = now.get(Calendar.HOUR_OF_DAY)
            val greeting = when (hour) {
                in 5..11 -> "Good Morning, Commander"
                in 12..16 -> "Good Afternoon, Commander"
                in 17..21 -> "Good Evening, Commander"
                else -> "Night Watch, Commander"
            }
            b.tvGreeting.text = greeting
        } catch (_: Throwable) {}
    }

    private fun renderAutomationStatus(paused: Boolean) {
        try {
            b.tvAutoStatus.text = if (paused) "Paused" else "Active"
            b.tvAutoStatus.setTextColor(ContextCompat.getColor(this, if (paused) R.color.amber else R.color.cyan))
            b.dotAutomation.setImageResource(if (paused) R.drawable.dot_amber else R.drawable.dot_cyan)
            b.tvAutoCardStatus.text = if (paused) "Tasks Paused" else "Accessibility Active"
        } catch (_: Throwable) {}
    }

    private fun refreshSystemStatus() {
        try {
            // AI Engine
            val isAiConnected = vm.state.value != AssistantState.OFFLINE
            b.tvAiStatus.text = if (isAiConnected) "Connected" else "Offline"
            b.dotAi.setImageResource(if (isAiConnected) R.drawable.dot_green else R.drawable.dot_gray)

            // Root
            val rootStatus = vm.engine.rootChecker.status
            b.tvRootStatus.text = when (rootStatus) {
                RootStatus.GRANTED -> "Granted"
                RootStatus.DENIED -> "Denied"
                RootStatus.NOT_AVAILABLE -> "N/A"
                RootStatus.UNKNOWN -> "Unknown"
            }
            b.dotRoot.setImageResource(
                when (rootStatus) {
                    RootStatus.GRANTED -> R.drawable.dot_green
                    RootStatus.DENIED -> R.drawable.dot_red
                    else -> R.drawable.dot_amber
                }
            )

            // Internet
            val isOnline = isNetworkConnected()
            b.tvNetStatus.text = if (isOnline) "Online" else "Offline"
            b.dotInternet.setImageResource(if (isOnline) R.drawable.dot_green else R.drawable.dot_red)
            b.badgeInternet.text = if (isOnline) "[INTERNET: ONLINE]" else "[INTERNET: OFFLINE]"
            b.badgeInternet.setTextColor(ContextCompat.getColor(this, if (isOnline) R.color.success else R.color.danger))
        } catch (_: Throwable) {}
    }

    private fun isNetworkConnected(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            false
        }
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
        animeBridge?.onActivityPause()
        b.avatarVideoView.pausePlayback()
    }

    override fun onResume() {
        super.onResume()
        clockHandler.post(clockRunnable)
        refreshSystemStatus()
        animeBridge?.onActivityResume()
        if (vm.engine.store.uiMode == AppUiMode.AVATAR) {
            b.avatarVideoView.resumePlayback()
        }
        // অ্যাপ দৃশ্যমান থাকা অবস্থায় (Android 14+ FGS নীতিমালা মেনে) ওয়েক-ওয়ার্ড লিসেনিং চালু করা
        if (vm.engine.store.wakeWordEnabled &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            vm.engine.wakeWordState.value == com.anas.ai.wakeword.WakeWordSessionState.OFF
        ) {
            vm.engine.enableWakeWordListening(persist = false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        b.avatarVideoView.release()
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

    private fun renderState(s: AssistantState) {
        try {
            b.orb.state = s

            // Update header subtitle
            b.tvSubtitle.text = when (s) {
                AssistantState.OFFLINE -> "QUANTUM COCKPIT • READY"
                AssistantState.CONNECTING -> "ESTABLISHING QUANTUM LINK…"
                AssistantState.LISTENING -> "VOICE HARMONICS DETECTED • LISTENING"
                AssistantState.THINKING -> "NEURAL PROCESSING IN PROGRESS…"
                AssistantState.SPEAKING -> "TRANSMITTING SYNTHESIZED VOICE"
            }

            // Voice Status in System Status Card
            if (vm.isMicMuted.value) {
                b.tvVoiceStatus.text = "Muted"
                b.tvVoiceStatus.setTextColor(ContextCompat.getColor(this, R.color.danger))
                b.dotVoice.setImageResource(R.drawable.dot_red)
            } else {
                b.tvVoiceStatus.setTextColor(ContextCompat.getColor(this, R.color.text))
                b.tvVoiceStatus.text = when (s) {
                    AssistantState.OFFLINE -> "Ready"
                    AssistantState.CONNECTING -> "Connecting"
                    AssistantState.LISTENING -> "Listening"
                    AssistantState.THINKING -> "Thinking"
                    AssistantState.SPEAKING -> "Speaking"
                }
                b.dotVoice.setImageResource(
                    when (s) {
                        AssistantState.OFFLINE -> R.drawable.dot_gray
                        AssistantState.CONNECTING -> R.drawable.dot_cyan
                        AssistantState.LISTENING -> R.drawable.dot_purple
                        AssistantState.THINKING -> R.drawable.dot_amber
                        AssistantState.SPEAKING -> R.drawable.dot_green
                    }
                )
            }

            // Mic Button State in Cockpit Deck
            if (s == AssistantState.OFFLINE) {
                b.btnMic.setBackgroundResource(R.drawable.bg_mic_glow)
                b.btnAvatarMic.setBackgroundResource(R.drawable.bg_mic_glow)
            } else {
                b.btnMic.setBackgroundResource(R.drawable.bg_mic_glow_active)
                b.btnAvatarMic.setBackgroundResource(R.drawable.bg_mic_glow_active)
            }

            // Video Avatar State synchronization
            b.avatarVideoView.setAssistantState(s)
            b.tvAvatarStatusText.text = when (s) {
                AssistantState.OFFLINE -> "READY"
                AssistantState.CONNECTING -> "CONNECTING"
                AssistantState.LISTENING -> "LISTENING"
                AssistantState.THINKING -> "THINKING"
                AssistantState.SPEAKING -> "SPEAKING"
            }
            b.dotAvatarStatus.setImageResource(
                when (s) {
                    AssistantState.OFFLINE -> R.drawable.dot_gray
                    AssistantState.CONNECTING -> R.drawable.dot_cyan
                    AssistantState.LISTENING -> R.drawable.dot_purple
                    AssistantState.THINKING -> R.drawable.dot_amber
                    AssistantState.SPEAKING -> R.drawable.dot_green
                }
            )
            b.tvAvatarSubtitle.text = when (s) {
                AssistantState.OFFLINE -> "QUANTUM AVATAR • READY"
                AssistantState.CONNECTING -> "ESTABLISHING QUANTUM LINK…"
                AssistantState.LISTENING -> "VOICE HARMONICS • LISTENING"
                AssistantState.THINKING -> "NEURAL PROCESSING IN PROGRESS…"
                AssistantState.SPEAKING -> "TRANSMITTING SYNTHESIZED VOICE"
            }

            refreshSystemStatus()

            animeBridge?.let { bridge ->
                when (s) {
                    AssistantState.OFFLINE -> {
                        if (lastState == AssistantState.SPEAKING) bridge.notifySpeechEnd()
                        bridge.setConnectionState("DISCONNECTED")
                        bridge.setListeningState(false)
                        bridge.setEmotion("IDLE")
                    }
                    AssistantState.CONNECTING -> {
                        if (lastState == AssistantState.SPEAKING) bridge.notifySpeechEnd()
                        bridge.setConnectionState("CONNECTED")
                        bridge.setListeningState(false)
                        bridge.setEmotion("THINKING")
                    }
                    AssistantState.LISTENING -> {
                        if (lastState == AssistantState.SPEAKING) bridge.notifySpeechEnd()
                        bridge.setConnectionState("CONNECTED")
                        bridge.setListeningState(true)
                        bridge.setEmotion("LISTENING")
                    }
                    AssistantState.THINKING -> {
                        if (lastState == AssistantState.SPEAKING) bridge.notifySpeechEnd()
                        bridge.setConnectionState("CONNECTED")
                        bridge.setListeningState(false)
                        bridge.setEmotion("THINKING")
                    }
                    AssistantState.SPEAKING -> {
                        bridge.setConnectionState("CONNECTED")
                        bridge.setListeningState(false)
                        val emotion = when (vm.engine.store.personality) {
                            Personality.GIRLFRIEND -> "HAPPY"
                            Personality.COMIC -> "LAUGHING"
                            else -> "SPEAKING"
                        }
                        bridge.setEmotion(emotion)
                        if (lastState != AssistantState.SPEAKING) {
                            bridge.notifySpeechStart("AMPLITUDE_FALLBACK")
                        }
                    }
                }
            }
            lastState = s
        } catch (_: Throwable) {}
    }

    private fun renderMicMuteState(muted: Boolean) {
        try {
            if (muted) {
                b.btnMicMute.setImageResource(R.drawable.ic_cockpit_mic_off)
                b.btnMicMute.setBackgroundResource(R.drawable.bg_glass_pill_muted)
                b.btnAvatarMicMute.setImageResource(R.drawable.ic_cockpit_mic_off)
                b.btnAvatarMicMute.setBackgroundResource(R.drawable.bg_glass_pill_muted)
                b.tvVoiceStatus.text = "Muted"
                b.tvVoiceStatus.setTextColor(ContextCompat.getColor(this, R.color.danger))
                b.dotVoice.setImageResource(R.drawable.dot_red)
            } else {
                b.btnMicMute.setImageResource(R.drawable.ic_cockpit_mic)
                b.btnMicMute.setBackgroundResource(R.drawable.bg_glass_pill)
                b.btnAvatarMicMute.setImageResource(R.drawable.ic_cockpit_mic)
                b.btnAvatarMicMute.setBackgroundResource(R.drawable.bg_glass_pill)
                b.tvVoiceStatus.setTextColor(ContextCompat.getColor(this, R.color.text))
                renderState(vm.state.value)
            }
        } catch (_: Throwable) {}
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
