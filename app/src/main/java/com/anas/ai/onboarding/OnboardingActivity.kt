package com.anas.ai.onboarding

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.access.AccessDecision
import com.anas.ai.access.AuthManager
import com.anas.ai.access.BlockedActivity
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.core.GlobalUserMemory
import com.anas.ai.core.Personality
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.databinding.ActivityOnboardingBinding
import com.anas.ai.ui.MainActivity
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.PersonalityAvatarHelper
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.sin

/**
 * প্রথমবার লঞ্চের ৬-ধাপের Cine-HUD ও সিনেমাটিক অনবোর্ডিং ফ্লো:
 * - ধাপ ১: #000000 স্ক্রিনে গ্লোয়িং অরবে ট্যাপ -> res/raw/cosmic_awakening.mp4 প্লে।
 * - ধাপ ২: res/raw/step2_calibration অডিওর আসল duration-এর সাথে রিয়েল-টাইম সিঙ্ক:
 *   ০-২০% HUD রিং পালস -> ২০-৪৫% অ্যাপস ও স্টোরেজ -> ৪৫-৬৫% ব্যাটারি ও মডেল ->
 *   ৬৫-৮৫% আসল ব্রাইটনেস ক্যালিব্রেশন -> ৮৫-১০০% সবুজ ✓ টিক ও ধাপ ৩-এ ট্রানজিশন।
 * - ধাপ ৩-৬: step3_permission, step4_name, step5_persona, step6_api অডিও স্লটসহ
 *   পারমিশন, নাম, পারসোনা (গোল অ্যাভাটারসহ) এবং Gemini API সেটআপ।
 */
class OnboardingActivity : AppCompatActivity() {

    private enum class Step {
        VIDEO_AWAKENING,
        STEP2_CALIBRATION,
        STEP3_PERMISSIONS,
        STEP4_NAME,
        STEP5_PERSONA,
        STEP6_GOOGLE_LOGIN,
        STEP7_API
    }

    private lateinit var b: ActivityOnboardingBinding
    private var videoPlayer: ExoPlayer? = null
    private var voiceoverPlayer: ExoPlayer? = null
    private var bgmPlayer: MediaPlayer? = null
    private var orbPulseAnimator: AnimatorSet? = null
    private var brightnessAnimator: ValueAnimator? = null
    private var shimmerAnimator: ValueAnimator? = null
    private var nameIntroAnimator: AnimatorSet? = null
    private var nameBlurAnimator: ValueAnimator? = null
    private var step4CinematicPlaying = false
    private var step4NameSavedForAdvance = false
    private var googleSignInBusy = false
    private var lastAutoPastedKey: String? = null
    private var personaCarouselAdapter: PersonalityAvatarHelper.PersonaPhotoCardAdapter? = null

    private var currentStep = Step.VIDEO_AWAKENING
    private var hasStartedVideo = false
    private var videoCompleted = false
    private var navigatingOut = false
    private var reLoginOnlyMode = false

    // ধাপ ২ ক্যালিব্রেশন সিঙ্ক স্টেট
    private val hudHandler = Handler(Looper.getMainLooper())
    private var calibrationDurationMs = FALLBACK_STEP2_DURATION_MS
    private var calibrationFallbackElapsedMs = 0L
    private var useFallbackClock = false
    private var brightnessSweepStarted = false
    private var calibrationDone = false
    private var coreMarkedDone = false
    private var appsMarkedDone = false
    private var batteryMarkedDone = false
    private var brightnessMarkedDone = false

    // আসল ডিভাইস টেলিমেট্রি মান
    private var realAppCount = 0
    private var realFreeGb = 0.0
    private var realTotalGb = 0.0
    private var realBatteryPct = 0
    private var realDeviceLabel = ""
    private var realCpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private var realRamGb = 4.0
    private var realRefreshHz = 60
    private var lastGrantedPermCount = -1

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val before = lastGrantedPermCount
        refreshPermissionCards()
        if (lastGrantedPermCount > before) {
            triggerHapticPulse()
        }
        if (areStep3PermissionsGranted()) {
            onAllStep3PermissionsReady()
        } else {
            // রানটাইম পারমিশন শেষ হলে বাকি সিস্টেম পারমিশনগুলোর পরবর্তীটি অটোমেটিক দেখানো
            val runtimeMissing = missingRuntimePermissions()
            if (runtimeMissing.isEmpty()) {
                requestNextSpecialPermission()
            }
        }
    }

    private val specialPermLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val before = lastGrantedPermCount
        refreshPermissionCards()
        if (lastGrantedPermCount > before) {
            triggerHapticPulse()
        }
        if (areStep3PermissionsGranted()) {
            onAllStep3PermissionsReady()
        }
    }

    private val step3HudTickRunnable = object : Runnable {
        override fun run() {
            if (currentStep != Step.STEP3_PERMISSIONS || isFinishing || isDestroyed) return
            val vp = voiceoverPlayer
            val audioActive = vp != null && vp.isPlaying
            val pos = vp?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val dur = vp?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: FALLBACK_STEP3_DURATION_MS
            val p = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val pulseWave = if (audioActive) {
                0.72f + 0.45f * kotlin.math.abs(sin((pos / 140.0)).toFloat())
            } else {
                0.48f
            }
            b.step3HudView.pulseIntensity = pulseWave
            if (!areStep3PermissionsGranted()) {
                b.step3HudView.progress = (0.15f + p * 0.70f).coerceIn(0f, 0.84f)
            }
            hudHandler.postDelayed(this, CALIBRATION_TICK_MS)
        }
    }

    private val step4HudTickRunnable = object : Runnable {
        override fun run() {
            if (currentStep != Step.STEP4_NAME || isFinishing || isDestroyed) return
            val vp = voiceoverPlayer
            val audioActive = vp != null && vp.isPlaying
            val pos = vp?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val dur = vp?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: FALLBACK_STEP4_DURATION_MS
            val p = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            if (step4CinematicPlaying) {
                b.step4HudView.pulseIntensity = 1.28f + 0.18f * kotlin.math.abs(sin((pos / 95.0)).toFloat())
                b.step4HudView.progress = 1f
            } else {
                b.step4HudView.pulseIntensity = if (audioActive) {
                    0.70f + 0.45f * kotlin.math.abs(sin((pos / 135.0)).toFloat())
                } else {
                    0.46f
                }
                b.step4HudView.progress = (0.20f + p * 0.65f).coerceIn(0f, 0.85f)
            }
            hudHandler.postDelayed(this, CALIBRATION_TICK_MS)
        }
    }

    private val step4AdvanceRunnable = Runnable {
        step4CinematicPlaying = false
        if (!isFinishing && !isDestroyed && currentStep == Step.STEP4_NAME) {
            enterStep(Step.STEP5_PERSONA)
        }
    }

    private val step6LoginHudTickRunnable = object : Runnable {
        override fun run() {
            if (currentStep != Step.STEP6_GOOGLE_LOGIN || isFinishing || isDestroyed) return
            val vp = voiceoverPlayer
            val audioActive = vp != null && vp.isPlaying
            val pos = vp?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val dur = vp?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: FALLBACK_STEP6_LOGIN_DURATION_MS
            val p = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            b.step6LoginHudView.pulseIntensity = if (audioActive) {
                0.72f + 0.45f * kotlin.math.abs(sin((pos / 130.0)).toFloat())
            } else {
                0.48f
            }
            if (!googleSignInBusy) {
                b.step6LoginHudView.progress = (0.20f + p * 0.65f).coerceIn(0f, 0.85f)
            }
            hudHandler.postDelayed(this, CALIBRATION_TICK_MS)
        }
    }

    private val step7HudTickRunnable = object : Runnable {
        override fun run() {
            if (currentStep != Step.STEP7_API || isFinishing || isDestroyed) return
            val vp = voiceoverPlayer
            val audioActive = vp != null && vp.isPlaying
            val pos = vp?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val dur = vp?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: FALLBACK_STEP7_API_DURATION_MS
            val p = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            b.step7HudView.pulseIntensity = if (audioActive) {
                0.72f + 0.45f * kotlin.math.abs(sin((pos / 130.0)).toFloat())
            } else {
                0.48f
            }
            if (!isValidGeminiKey(b.etApiKey.text?.toString())) {
                b.step7HudView.progress = (0.22f + p * 0.63f).coerceIn(0f, 0.85f)
            }
            hudHandler.postDelayed(this, CALIBRATION_TICK_MS)
        }
    }

    private val calibrationTickRunnable = object : Runnable {
        override fun run() {
            if (currentStep != Step.STEP2_CALIBRATION || isFinishing || isDestroyed) return

            val vp = voiceoverPlayer
            val progress: Float
            if (!useFallbackClock && vp != null) {
                val dur = vp.duration
                if (dur > 0L && dur != C.TIME_UNSET) {
                    calibrationDurationMs = dur
                }
                val pos = vp.currentPosition.coerceAtLeast(0L)
                progress = if (vp.playbackState == Player.STATE_ENDED) {
                    1f
                } else {
                    (pos.toFloat() / calibrationDurationMs.coerceAtLeast(1000L)).coerceIn(0f, 1f)
                }
            } else {
                calibrationFallbackElapsedMs += CALIBRATION_TICK_MS
                progress = (calibrationFallbackElapsedMs.toFloat() / calibrationDurationMs.coerceAtLeast(1000L)).coerceIn(0f, 1f)
            }

            applyStep2SyncedAnimations(progress)

            if (progress < 1f && !calibrationDone) {
                hudHandler.postDelayed(this, CALIBRATION_TICK_MS)
            } else if (useFallbackClock && !calibrationDone) {
                finishCalibrationAndMoveToStep3()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyCosmicSystemBars()

        b = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyInsets()
        setupTypographyAndSteps()
        startIdleOrbGlowAnimation()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAffinity()
            }
        })

        prepareVideoPlayer()
        startOnboardingBgm()

        b.startOrbContainer.setOnClickListener { beginCosmicAwakeningPlayback() }
        b.btnGrantPermissions.setOnClickListener { requestEssentialPermissions() }
        b.cardPermMic.setOnClickListener { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        b.cardPermNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
        b.cardPermCamera.setOnClickListener { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) }
        b.cardPermOverlay.setOnClickListener { launchOverlayPermissionScreen() }
        b.cardPermAssistant.setOnClickListener { launchDefaultAssistantRequest() }
        b.cardPermA11y.setOnClickListener { launchAccessibilitySettingsScreen() }
        b.cardPermBattery.setOnClickListener { launchBatteryOptimizationRequest() }
        b.btnSaveName.setOnClickListener { onSaveNameClicked() }
        b.btnNextFromPersona.setOnClickListener { confirmSelectedPersonaAndContinue() }
        b.btnGoogleLogin.setOnClickListener { startOnboardingGoogleLogin() }
        b.btnGetApiKey.setOnClickListener { openGoogleAiStudioCustomTab() }
        b.btnPasteApiKey.setOnClickListener { pasteApiKeyFromClipboard(explicitUserTap = true) }
        b.btnSaveAndLaunch.setOnClickListener { saveApiKeyAndLaunchMain() }

        if (intent?.getStringExtra(EXTRA_START_STEP) == START_STEP_GOOGLE_LOGIN) {
            reLoginOnlyMode = isOnboardingCompleted(this)
            enterStep(Step.STEP6_GOOGLE_LOGIN)
        }
    }

    private fun applyCosmicSystemBars() {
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

    private fun applyInsets() {
        val sidePad = AnasTheme.dpInt(this, 18f)
        val topPad = AnasTheme.dpInt(this, 14f)
        val stepSide = AnasTheme.dpInt(this, 22f)
        val stepBottom = AnasTheme.dpInt(this, 32f)

        ViewCompat.setOnApplyWindowInsetsListener(b.onboardingRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.skipContainer.setPadding(sidePad, bars.top + topPad, sidePad, 0)
            insets
        }
        ViewCompat.requestApplyInsets(b.onboardingRoot)
    }

    private fun setupTypographyAndSteps() {
        listOf(
            b.tvTapToStart, b.tvStep2Title, b.tvStep2Sub, b.tvStep3Title, b.tvStep3Sub,
            b.tvPermMicTitle, b.tvPermMicDetail, b.tvPermNotifTitle, b.tvPermNotifDetail,
            b.tvStep4Title, b.tvStep4Sub, b.tvCinematicName, b.tvCinematicWelcome,
            b.tvStep5Title, b.tvStep5Sub, b.tvConfirmPersona, b.tvGoogleLoginBtn,
            b.tvStep7Title, b.tvStep7Sub, b.tvGetApiKeyTitle, b.tvGetApiKeySub,
            b.tvPasteChip, b.tvApiDetectStatus, b.tvSaveAndLaunch, b.btnSkipApi,
            b.etUserName, b.etApiKey
        ).forEach { AnasTheme.applyBengaliSafeTypography(it, 1.2f) }

        AnasTheme.attachPressScale(b.btnSkipOnboarding, 0.94f)
        AnasTheme.attachPressScale(b.btnNextFromPersona, 0.96f)
        AnasTheme.attachPressScale(b.btnGoogleLogin, 0.96f)
        AnasTheme.attachPressScale(b.btnGetApiKey, 0.97f)
        AnasTheme.attachPressScale(b.btnPasteApiKey, 0.94f)
        AnasTheme.attachPressScale(b.btnSaveAndLaunch, 0.96f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            b.btnNextFromPersona.outlineAmbientShadowColor = 0x80F472B6.toInt()
            b.btnNextFromPersona.outlineSpotShadowColor = 0xAA38BDF8.toInt()
            b.btnGoogleLogin.outlineAmbientShadowColor = 0x8038BDF8.toInt()
            b.btnGoogleLogin.outlineSpotShadowColor = 0xAA38BDF8.toInt()
            b.btnGetApiKey.outlineAmbientShadowColor = 0x6638BDF8.toInt()
            b.btnGetApiKey.outlineSpotShadowColor = 0x88FDE68A.toInt()
            b.btnSaveAndLaunch.outlineAmbientShadowColor = 0x992563EB.toInt()
            b.btnSaveAndLaunch.outlineSpotShadowColor = 0xCC8B5CF6.toInt()
        }

        val savedName = resolveUserMemory().userName
        if (savedName != GlobalUserMemory.DEFAULT_USER_NAME) {
            b.etUserName.setText(savedName)
        }
        resolveKeyStore().apiKey?.takeIf { it.isNotBlank() }?.let { savedKey ->
            b.etApiKey.setText(savedKey)
            if (isValidGeminiKey(savedKey)) {
                applyDetectedKeyVisualState()
            }
        }
        setupPersonaStepList()
        refreshPermissionCards()
    }

    private fun setupPersonaStepList() {
        val initial = resolveKeyStore().personality
        personaCarouselAdapter = PersonalityAvatarHelper.configurePhotoCarousel(
            viewPager = b.vpOnboardingPersonas,
            dotsContainer = b.llPersonaDots,
            initialSelection = initial
        ) { _ ->
            // শুধু কনফার্ম বাটনে ট্যাপ করলেই অ্যাক্টিভ পারসোনা সেভ হবে
        }
    }

    private fun confirmSelectedPersonaAndContinue() {
        val selected = personaCarouselAdapter?.selectedPersonality ?: Personality.GIRLFRIEND
        val engine = (application as? AnasApp)?.engine
        if (engine != null) {
            engine.switchMode(selected)
        } else {
            resolveKeyStore().personality = selected
        }
        enterStep(Step.STEP6_GOOGLE_LOGIN)
    }

    private fun startIdleOrbGlowAnimation() {
        val scaleX = ObjectAnimator.ofFloat(b.orbOuterAura, View.SCALE_X, 0.92f, 1.14f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1600L
        }
        val scaleY = ObjectAnimator.ofFloat(b.orbOuterAura, View.SCALE_Y, 0.92f, 1.14f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1600L
        }
        val alphaPulse = ObjectAnimator.ofFloat(b.orbOuterAura, View.ALPHA, 0.60f, 1.0f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1600L
        }
        val coreScaleX = ObjectAnimator.ofFloat(b.orbInnerCore, View.SCALE_X, 0.95f, 1.08f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1200L
        }
        val coreScaleY = ObjectAnimator.ofFloat(b.orbInnerCore, View.SCALE_Y, 0.95f, 1.08f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1200L
        }

        orbPulseAnimator = AnimatorSet().apply {
            interpolator = AccelerateDecelerateInterpolator()
            playTogether(scaleX, scaleY, alphaPulse, coreScaleX, coreScaleY)
            start()
        }
    }

    private fun prepareVideoPlayer() {
        if (videoPlayer != null) return
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val exo = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(audioAttrs, true)
            volume = 1.0f // ভিডিওর ভয়েস/অডিও মিউট থাকবে না, পূর্ণ ভলিউমে চলবে
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = false
            val videoUri = Uri.parse("android.resource://$packageName/${R.raw.cosmic_awakening}")
            setMediaItem(MediaItem.fromUri(videoUri))
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncOnboardingBgmVolume()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && !videoCompleted) {
                        videoCompleted = true
                        syncOnboardingBgmVolume()
                        enterStep(Step.STEP2_CALIBRATION)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!videoCompleted) {
                        videoCompleted = true
                        syncOnboardingBgmVolume()
                        enterStep(Step.STEP2_CALIBRATION)
                    }
                }
            })
            prepare()
        }
        videoPlayer = exo
        b.playerView.useController = false
        b.playerView.player = exo
    }

    private fun beginCosmicAwakeningPlayback() {
        if (hasStartedVideo) return
        hasStartedVideo = true
        orbPulseAnimator?.cancel()
        orbPulseAnimator = null

        b.playerView.visibility = View.VISIBLE
        b.playerView.alpha = 0f
        b.playerView.animate()
            .alpha(1f)
            .setDuration(350L)
            .start()

        b.startOrbContainer.isClickable = false
        b.startOrbContainer.animate()
            .alpha(0f)
            .setDuration(320L)
            .withEndAction {
                b.startOrbContainer.visibility = View.GONE
            }
            .start()

        val exo = videoPlayer ?: run {
            prepareVideoPlayer()
        startOnboardingBgm()
            videoPlayer
        }
        exo?.volume = 1.0f
        exo?.playWhenReady = true
        exo?.play()
    }

    private fun enterStep(next: Step) {
        if (isFinishing || isDestroyed) return
        currentStep = next

        orbPulseAnimator?.cancel()
        orbPulseAnimator = null
        b.startOrbContainer.visibility = View.GONE

        if (b.scrimOverlay.visibility != View.VISIBLE) {
            b.scrimOverlay.visibility = View.VISIBLE
            b.scrimOverlay.alpha = 0f
            b.scrimOverlay.animate()
                .alpha(1f)
                .setDuration(460L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        if (next != Step.STEP2_CALIBRATION) {
            stopCalibrationSyncAndRestoreBrightness()
            b.calibrationHudView.pauseHud()
        }
        if (next != Step.STEP3_PERMISSIONS) {
            hudHandler.removeCallbacks(step3HudTickRunnable)
            b.step3HudView.pauseHud()
        }
        if (next != Step.STEP4_NAME) {
            stopStep4AnimationsAndHud()
        }
        if (next != Step.STEP6_GOOGLE_LOGIN) {
            hudHandler.removeCallbacks(step6LoginHudTickRunnable)
            b.step6LoginHudView.pauseHud()
        }
        if (next != Step.STEP7_API) {
            hudHandler.removeCallbacks(step7HudTickRunnable)
            b.step7HudView.pauseHud()
        }

        val allStepViews = listOf(
            b.step2HudContainer,
            b.step3PermissionContainer,
            b.step4NameContainer,
            b.step5PersonaContainer,
            b.step6GoogleLoginContainer,
            b.step7ApiContainer
        )
        val targetView: View = when (next) {
            Step.VIDEO_AWAKENING -> b.startOrbContainer
            Step.STEP2_CALIBRATION -> b.step2HudContainer
            Step.STEP3_PERMISSIONS -> b.step3PermissionContainer
            Step.STEP4_NAME -> b.step4NameContainer
            Step.STEP5_PERSONA -> b.step5PersonaContainer
            Step.STEP6_GOOGLE_LOGIN -> b.step6GoogleLoginContainer
            Step.STEP7_API -> b.step7ApiContainer
        }

        allStepViews.filter { it !== targetView && it.visibility == View.VISIBLE }.forEach { v ->
            v.animate()
                .alpha(0f)
                .setDuration(240L)
                .withEndAction { v.visibility = View.GONE }
                .start()
        }

        targetView.visibility = View.VISIBLE
        targetView.alpha = 0f
        targetView.translationY = AnasTheme.dp(this, 18f)
        targetView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(440L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        when (next) {
            Step.STEP2_CALIBRATION -> startStep2Calibration()
            Step.STEP3_PERMISSIONS -> startStep3Permissions()
            Step.STEP4_NAME -> startStep4Identity()
            Step.STEP5_PERSONA -> playOptionalVoiceoverSlot(SLOT_STEP5_PERSONA)
            Step.STEP6_GOOGLE_LOGIN -> startStep6GoogleLogin()
            Step.STEP7_API -> startStep7ApiSetup()
            Step.VIDEO_AWAKENING -> Unit
        }
    }

    private fun startStep2Calibration() {
        collectRealDeviceTelemetry()
        calibrationDone = false
        brightnessSweepStarted = false
        coreMarkedDone = false
        appsMarkedDone = false
        batteryMarkedDone = false
        brightnessMarkedDone = false
        calibrationFallbackElapsedMs = 0L
        calibrationDurationMs = FALLBACK_STEP2_DURATION_MS

        b.calibrationHudView.hackerMode = true
        b.calibrationHudView.progress = 0f
        b.calibrationHudView.startHud()

        val step2ResId = resolveRawAudioResId(SLOT_STEP2_CALIBRATION)
        if (step2ResId == 0) {
            useFallbackClock = true
            hudHandler.post(calibrationTickRunnable)
            return
        }

        useFallbackClock = false
        releaseVoiceoverPlayer()

        val speechAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val vp = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(speechAttrs, true)
            volume = 1.0f
            repeatMode = Player.REPEAT_MODE_OFF
            setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://$packageName/$step2ResId")))
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncOnboardingBgmVolume()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        val dur = duration
                        if (dur > 0L && dur != C.TIME_UNSET) {
                            calibrationDurationMs = dur
                        }
                    } else if (playbackState == Player.STATE_ENDED) {
                        syncOnboardingBgmVolume()
                        applyStep2SyncedAnimations(1f)
                        finishCalibrationAndMoveToStep3()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    useFallbackClock = true
                    syncOnboardingBgmVolume()
                }
            })
            prepare()
            playWhenReady = true
        }
        voiceoverPlayer = vp
        hudHandler.removeCallbacks(calibrationTickRunnable)
        hudHandler.post(calibrationTickRunnable)
    }

    private fun collectRealDeviceTelemetry() {
        realAppCount = runCatching {
            val pm = packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0)).size
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0).size
            }
        }.getOrDefault(0)

        runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val bytesPerGb = 1024.0 * 1024.0 * 1024.0
            realFreeGb = stat.availableBytes / bytesPerGb
            realTotalGb = stat.totalBytes / bytesPerGb
        }

        realBatteryPct = runCatching {
            val bm = getSystemService(BatteryManager::class.java)
            val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (prop in 0..100) {
                prop
            } else {
                val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (lvl >= 0 && scale > 0) (lvl * 100 / scale).coerceIn(0, 100) else 85
            }
        }.getOrDefault(85)

        val manu = Build.MANUFACTURER.orEmpty().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
        }
        val model = Build.MODEL.orEmpty()
        val displayModel = if (model.startsWith(manu, ignoreCase = true)) model else "$manu $model".trim()
        realDeviceLabel = "$displayModel (Android ${Build.VERSION.RELEASE})"
        realCpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        runCatching {
            val am = getSystemService(ActivityManager::class.java)
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            if (mi.totalMem > 0L) {
                realRamGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
            }
        }
        runCatching {
            @Suppress("DEPRECATION")
            val hz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display?.refreshRate?.toInt()
            } else {
                windowManager.defaultDisplay?.refreshRate?.toInt()
            }
            if (hz != null && hz > 0) realRefreshHz = hz
        }
    }

    private fun triggerHapticPulse() {
        runCatching {
            b.onboardingRoot.performHapticFeedback(
                HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }
    }

    private fun updateHackerTerminalDisplay(p: Float) {
        val hexAddr = String.format(Locale.US, "0x%04X", (0x7F00 + (p * 255).toInt()))
        b.tvHexStreamHeader.text = String.format(
            Locale.US,
            "%s • NEURAL_SYNC • %dC • %.1fGB RAM • API %d • %dHz",
            hexAddr, realCpuCores, realRamGb, Build.VERSION.SDK_INT, realRefreshHz
        )
        val lines = listOf(
            "[SCAN] HARDWARE_BUS & SOC_PROFILE .......... VERIFIED",
            "[INIT] DUAL_ECHO_CANCELLER & NOISE_GATE ...... ARMED",
            "[SYNC] GEMINI_LIVE_NEURAL_BRIDGE ............. READY",
            "[LOCK] ANAS_CORE_ENCRYPTION_MATRIX ........... 100%"
        )
        val thresholds = floatArrayOf(0.05f, 0.28f, 0.55f, 0.84f)
        val activeBuilder = StringBuilder()
        lines.forEachIndexed { idx, fullLine ->
            val startP = thresholds[idx]
            if (p >= startP) {
                val localProgress = ((p - startP) / 0.16f).coerceIn(0f, 1f)
                val chars = (fullLine.length * localProgress).toInt().coerceIn(1, fullLine.length)
                if (activeBuilder.isNotEmpty()) activeBuilder.append('\n')
                activeBuilder.append(fullLine.substring(0, chars))
                if (chars < fullLine.length) activeBuilder.append("▌")
            }
        }
        if (activeBuilder.isEmpty()) {
            activeBuilder.append("[BOOT] PROBING_SYSTEM_BUS_TELEMETRY...")
        }
        b.tvTerminalLog.text = activeBuilder.toString()
    }

    private fun applyStep2SyncedAnimations(p: Float) {
        b.calibrationHudView.progress = p
        val waveMod = 0.55f + 0.45f * kotlin.math.abs(sin((p * 26f).toDouble()).toFloat())
        b.calibrationHudView.pulseIntensity = if (p < 0.20f) 0.9f + waveMod * 0.45f else 0.55f + waveMod * 0.35f
        updateHackerTerminalDisplay(p)

        // ১. ০% - ২০%: ডার্ক গ্লাস-HUD ও পালসিং এনার্জি রিং
        if (p < 0.20f) {
            b.tvCoreScanDetail.text = "সিস্টেম বেসলাইন ও এনার্জি রিং সিঙ্ক হচ্ছে…"
            b.tvCoreCheck.text = "${((p / 0.20f) * 100).toInt()}%"
        } else if (!coreMarkedDone) {
            coreMarkedDone = true
            triggerHapticPulse()
            markCardDone(b.cardScanCore, b.tvCoreCheck)
            b.tvCoreScanDetail.text = "নিউরাল HUD কোর সক্রিয় • অডিও সিঙ্ক প্রস্তুত"
        }

        // ২. ২০% - ৪৫%: অ্যাপস ও স্টোরেজ স্ক্যান
        if (p in 0.20f..0.45f) {
            val local = ((p - 0.20f) / 0.25f).coerceIn(0f, 1f)
            val animApps = (realAppCount * local).toInt()
            val animFree = realFreeGb * local
            b.pbAppsStorage.progress = (local * 100f).toInt()
            b.tvAppsStorageDetail.text = String.format(
                Locale.US,
                "অ্যাপস: %d টি • ফ্রি স্টোরেজ: %.1f / %.1f GB",
                animApps, animFree, realTotalGb
            )
            b.tvAppsStorageCheck.text = "${(local * 100).toInt()}%"
            b.tvAppsStorageCheck.setTextColor(0xFF38BDF8.toInt())
        } else if (p > 0.45f && !appsMarkedDone) {
            appsMarkedDone = true
            triggerHapticPulse()
            b.pbAppsStorage.progress = 100
            b.tvAppsStorageDetail.text = String.format(
                Locale.US,
                "অ্যাপস: %d টি পাওয়া গেছে • ফ্রি: %.1f / %.1f GB",
                realAppCount, realFreeGb, realTotalGb
            )
            markCardDone(b.cardScanAppsStorage, b.tvAppsStorageCheck)
        }

        // ৩. ৪৫% - ৬৫%: ব্যাটারি ও ডিভাইস মডেল
        if (p in 0.45f..0.65f) {
            val local = ((p - 0.45f) / 0.20f).coerceIn(0f, 1f)
            val animBatt = (realBatteryPct * local).toInt()
            b.tvBatteryDeviceDetail.text = "ব্যাটারি: $animBatt% • $realDeviceLabel"
            b.tvBatteryDeviceCheck.text = "$animBatt%"
            b.tvBatteryDeviceCheck.setTextColor(0xFFA78BFA.toInt())
        } else if (p > 0.65f && !batteryMarkedDone) {
            batteryMarkedDone = true
            triggerHapticPulse()
            b.tvBatteryDeviceDetail.text = "ব্যাটারি: $realBatteryPct% • $realDeviceLabel"
            markCardDone(b.cardScanBatteryDevice, b.tvBatteryDeviceCheck)
        }

        // ৪. ৬৫% - ৮৫%: আসল স্ক্রিন ব্রাইটনেস ক্যালিব্রেশন
        if (p in 0.65f..0.85f) {
            val local = ((p - 0.65f) / 0.20f).coerceIn(0f, 1f)
            if (!brightnessSweepStarted) {
                brightnessSweepStarted = true
                startRealBrightnessCalibrationSweep()
            }
            b.pbBrightnessCalib.progress = (local * 100f).toInt()
            b.tvBrightnessDetail.text = "ডিসপ্লে লুমিন্যান্স ও কনট্রাস্ট সমন্বয় হচ্ছে…"
            b.tvBrightnessCheck.text = "${(local * 100).toInt()}%"
            b.tvBrightnessCheck.setTextColor(0xFF38BDF8.toInt())
        } else if (p > 0.85f && !brightnessMarkedDone) {
            brightnessMarkedDone = true
            triggerHapticPulse()
            b.pbBrightnessCalib.progress = 100
            b.tvBrightnessDetail.text = "স্ক্রিন ব্রাইটনেস ও Cine-HUD প্রোফাইল সমন্বিত"
            markCardDone(b.cardScanBrightness, b.tvBrightnessCheck)
        }

        // ৫. ৮৫% - ১০০%: সবগুলো কার্ডে সবুজ ✓ টিক নিশ্চিত করা
        if (p >= 0.85f) {
            b.tvStep2Sub.text = "সবগুলো সিস্টেম যাচাই সম্পন্ন হয়েছে (✓)"
            if (!coreMarkedDone) {
                coreMarkedDone = true
                markCardDone(b.cardScanCore, b.tvCoreCheck)
            }
            if (!appsMarkedDone) {
                appsMarkedDone = true
                b.pbAppsStorage.progress = 100
                markCardDone(b.cardScanAppsStorage, b.tvAppsStorageCheck)
            }
            if (!batteryMarkedDone) {
                batteryMarkedDone = true
                markCardDone(b.cardScanBatteryDevice, b.tvBatteryDeviceCheck)
            }
            if (!brightnessMarkedDone) {
                brightnessMarkedDone = true
                b.pbBrightnessCalib.progress = 100
                markCardDone(b.cardScanBrightness, b.tvBrightnessCheck)
            }
        }
    }

    private fun startRealBrightnessCalibrationSweep() {
        brightnessAnimator?.cancel()
        val calibWindowMs = (calibrationDurationMs * 0.19f).toLong().coerceIn(1400L, 7000L)
        brightnessAnimator = ValueAnimator.ofFloat(0.85f, 0.18f, 0.82f).apply {
            duration = calibWindowMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                if (!isFinishing && !isDestroyed && currentStep == Step.STEP2_CALIBRATION) {
                    val v = (anim.animatedValue as Float).coerceIn(0.08f, 1.0f)
                    val lp = window.attributes
                    lp.screenBrightness = v
                    window.attributes = lp
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    restoreDefaultBrightness()
                }
            })
            start()
        }
    }

    private fun restoreDefaultBrightness() {
        runCatching {
            val lp = window.attributes
            if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }
        }
    }

    private fun markCardDone(cardView: LinearLayout, checkText: TextView) {
        cardView.setBackgroundResource(R.drawable.bg_cine_hud_card_done)
        checkText.text = "✓"
        checkText.setTextColor(0xFF10B981.toInt())
    }

    private fun finishCalibrationAndMoveToStep3(immediate: Boolean = false) {
        if (calibrationDone || currentStep != Step.STEP2_CALIBRATION) return
        calibrationDone = true
        stopCalibrationSyncAndRestoreBrightness()

        if (immediate) {
            enterStep(Step.STEP3_PERMISSIONS)
        } else {
            hudHandler.postDelayed({
                if (!isFinishing && !isDestroyed && currentStep == Step.STEP2_CALIBRATION) {
                    enterStep(Step.STEP3_PERMISSIONS)
                }
            }, 420L)
        }
    }

    private fun stopCalibrationSyncAndRestoreBrightness() {
        hudHandler.removeCallbacks(calibrationTickRunnable)
        brightnessAnimator?.cancel()
        brightnessAnimator = null
        restoreDefaultBrightness()
    }

    /**
     * ধাপ ৩, ৪, ৫ ও ৬-এর ঐচ্ছিক ভয়েসওভার স্লট প্লে করে (ফাইল না থাকলে কোনো ক্র্যাশ ছাড়াই নীরব থাকে)।
     */
    private fun playOptionalVoiceoverSlot(rawSlotName: String) {
        releaseVoiceoverPlayer()
        val resId = resolveRawAudioResId(rawSlotName)
        if (resId == 0) return

        val speechAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        voiceoverPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(speechAttrs, true)
            volume = 1.0f
            repeatMode = Player.REPEAT_MODE_OFF
            setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://$packageName/$resId")))
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncOnboardingBgmVolume()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        syncOnboardingBgmVolume()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // ঐচ্ছিক স্লট অডিও সমস্যায় কোনো ক্র্যাশ করবে না
                    syncOnboardingBgmVolume()
                }
            })
            prepare()
            playWhenReady = true
        }
        voiceoverPlayer?.let { syncOnboardingBgmVolume() }
    }

    private fun resolveRawAudioResId(rawName: String): Int =
        runCatching { resources.getIdentifier(rawName, "raw", packageName) }.getOrDefault(0)

    private fun startStep4Identity() {
        step4CinematicPlaying = false
        step4NameSavedForAdvance = false
        b.btnSaveName.isEnabled = true
        b.step4InputCard.visibility = View.VISIBLE
        b.step4InputCard.alpha = 1f
        b.step4BottomSpacer.visibility = View.VISIBLE
        b.cinematicNameContainer.visibility = View.GONE
        b.cinematicNameContainer.alpha = 0f

        b.step4HudView.customCenterTitle = "ID"
        b.step4HudView.customCenterTag = "VOICE"
        b.step4HudView.progress = 0.22f
        b.step4HudView.startHud()

        playOptionalVoiceoverSlot(SLOT_STEP4_NAME)
        hudHandler.removeCallbacks(step4HudTickRunnable)
        hudHandler.post(step4HudTickRunnable)
    }

    private fun onSaveNameClicked() {
        if (step4CinematicPlaying || currentStep != Step.STEP4_NAME) return
        step4CinematicPlaying = true
        step4NameSavedForAdvance = true
        b.btnSaveName.isEnabled = false

        // সফট কীবোর্ড বন্ধ করা যাতে সিনেমাটিক অ্যানিমেশন পরিষ্কার দেখায়
        runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(b.etUserName.windowToken, 0)
        }

        val entered = b.etUserName.text?.toString()?.trim().orEmpty()
        val resolvedName = entered.ifBlank { GlobalUserMemory.DEFAULT_USER_NAME }
        resolveUserMemory().userName = resolvedName

        // Cine-HUD উজ্জ্বল স্পন্দন + লকড স্ট্যাটাস
        b.step4HudView.progress = 1f
        b.step4HudView.pulseIntensity = 1.35f
        b.step4HudView.customCenterTitle = "✓"
        b.step4HudView.customCenterTag = "LOCKED"

        b.step4InputCard.animate()
            .alpha(0f)
            .setDuration(260L)
            .withEndAction {
                b.step4InputCard.visibility = View.GONE
                b.step4BottomSpacer.visibility = View.GONE
            }
            .start()

        showCinematicNameReveal(resolvedName)
    }

    private fun showCinematicNameReveal(displayName: String) {
        shimmerAnimator?.cancel()
        nameIntroAnimator?.cancel()
        nameBlurAnimator?.cancel()
        hudHandler.removeCallbacks(step4AdvanceRunnable)

        b.cinematicNameContainer.visibility = View.VISIBLE
        b.cinematicNameContainer.alpha = 1f

        val nameView = b.tvCinematicName
        val welcomeView = b.tvCinematicWelcome
        nameView.text = displayName
        nameView.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        nameView.alpha = 0f
        nameView.scaleX = 0.75f
        nameView.scaleY = 0.75f

        welcomeView.text = if (displayName == GlobalUserMemory.DEFAULT_USER_NAME) {
            "স্বাগতম, বস • আইডেন্টিটি লকড ✓"
        } else {
            "স্বাগতম, বস ($displayName) • আইডেন্টিটি লকড ✓"
        }
        welcomeView.alpha = 0f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            nameBlurAnimator = ValueAnimator.ofFloat(10f, 0f).apply {
                duration = 560L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val r = anim.animatedValue as Float
                    if (r <= 0.35f) {
                        nameView.setRenderEffect(null)
                    } else {
                        nameView.setRenderEffect(
                            RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                        )
                    }
                }
                start()
            }
        }

        val scaleUpX = ObjectAnimator.ofFloat(nameView, View.SCALE_X, 0.75f, 1.05f, 1.0f).apply {
            duration = 680L
            interpolator = DecelerateInterpolator()
        }
        val scaleUpY = ObjectAnimator.ofFloat(nameView, View.SCALE_Y, 0.75f, 1.05f, 1.0f).apply {
            duration = 680L
            interpolator = DecelerateInterpolator()
        }
        val fadeInName = ObjectAnimator.ofFloat(nameView, View.ALPHA, 0f, 1f).apply {
            duration = 460L
        }
        val fadeInSub = ObjectAnimator.ofFloat(welcomeView, View.ALPHA, 0f, 1f).apply {
            startDelay = 220L
            duration = 440L
        }

        nameIntroAnimator = AnimatorSet().apply {
            playTogether(scaleUpX, scaleUpY, fadeInName, fadeInSub)
            start()
        }

        nameView.post {
            if (isFinishing || isDestroyed || currentStep != Step.STEP4_NAME) return@post
            val textWidth = nameView.paint.measureText(displayName).coerceAtLeast(180f)
            val shimmerShader = LinearGradient(
                -textWidth, 0f, 0f, 0f,
                intArrayOf(
                    0xFF7DD3FC.toInt(),
                    0xFFFDE68A.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFFA78BFA.toInt(),
                    0xFF7DD3FC.toInt()
                ),
                floatArrayOf(0f, 0.35f, 0.50f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            val shaderMatrix = Matrix()
            nameView.paint.shader = shimmerShader
            shimmerAnimator = ValueAnimator.ofFloat(-textWidth * 0.4f, textWidth * 2.2f).apply {
                duration = 1550L
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    val dx = anim.animatedValue as Float
                    shaderMatrix.setTranslate(dx, 0f)
                    shimmerShader.setLocalMatrix(shaderMatrix)
                    nameView.invalidate()
                }
                start()
            }
        }

        // প্রায় ২.০ সেকেন্ড সিনেমাটিক ডিসপ্লে দেখিয়ে ধাপ ৫-এ ট্রানজিশন
        hudHandler.postDelayed(step4AdvanceRunnable, 2000L)
    }

    private fun stopStep4AnimationsAndHud() {
        hudHandler.removeCallbacks(step4HudTickRunnable)
        hudHandler.removeCallbacks(step4AdvanceRunnable)
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        nameIntroAnimator?.cancel()
        nameIntroAnimator = null
        nameBlurAnimator?.cancel()
        nameBlurAnimator = null
        b.tvCinematicName.paint.shader = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.tvCinematicName.setRenderEffect(null)
        }
        b.step4HudView.pauseHud()
        step4CinematicPlaying = false
    }

    private fun startStep6GoogleLogin() {
        googleSignInBusy = false
        b.btnGoogleLogin.isEnabled = true
        b.pbGoogleLogin.visibility = View.GONE
        b.step6LoginHudView.customCenterTitle = "G"
        b.step6LoginHudView.customCenterTag = "ACCOUNT"
        b.step6LoginHudView.progress = 0.25f
        b.step6LoginHudView.startHud()

        playOptionalVoiceoverSlot(SLOT_STEP6_GOOGLE_LOGIN)
        hudHandler.removeCallbacks(step6LoginHudTickRunnable)
        hudHandler.post(step6LoginHudTickRunnable)
    }

    private fun startOnboardingGoogleLogin() {
        if (googleSignInBusy || currentStep != Step.STEP6_GOOGLE_LOGIN) return
        googleSignInBusy = true
        b.btnGoogleLogin.isEnabled = false
        b.pbGoogleLogin.visibility = View.VISIBLE
        b.step6LoginHudView.pulseIntensity = 1.15f

        val ac = (application as? AnasApp)?.accessController
        ac?.acceptConsent()
        lifecycleScope.launch {
            if (ac != null) {
                val res = ac.completeGoogleSignIn(this@OnboardingActivity)
                googleSignInBusy = false
                b.btnGoogleLogin.isEnabled = true
                b.pbGoogleLogin.visibility = View.GONE
                res.onSuccess { decision ->
                    when (decision) {
                        is AccessDecision.Allow -> {
                            val user = ac.authManager.currentUser
                            saveSignedInAccountMeta(user?.uid, user?.email)
                            completeGoogleStepAndAdvance()
                        }
                        is AccessDecision.AppDisabled,
                        is AccessDecision.UserBlocked,
                        is AccessDecision.UpdateRequired,
                        is AccessDecision.OfflineVerificationRequired -> {
                            startActivity(Intent(this@OnboardingActivity, BlockedActivity::class.java))
                            finish()
                        }
                        is AccessDecision.RequireSignIn -> {
                            Toast.makeText(
                                this@OnboardingActivity,
                                decision.reason.ifBlank { "Google সাইন-ইন সম্পন্ন হয়নি" },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        this@OnboardingActivity,
                        err.message ?: "Google সাইন-ইন বাতিল বা ব্যর্থ হয়েছে",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                val authRes = AuthManager(this@OnboardingActivity).signInWithGoogle(this@OnboardingActivity)
                googleSignInBusy = false
                b.btnGoogleLogin.isEnabled = true
                b.pbGoogleLogin.visibility = View.GONE
                authRes.onSuccess { user ->
                    saveSignedInAccountMeta(user.uid, user.email)
                    completeGoogleStepAndAdvance()
                }.onFailure { err ->
                    Toast.makeText(
                        this@OnboardingActivity,
                        err.message ?: "Google সাইন-ইন বাতিল বা ব্যর্থ হয়েছে",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun saveSignedInAccountMeta(uid: String?, email: String?) {
        applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GOOGLE_UID, uid.orEmpty())
            .putString(KEY_GOOGLE_EMAIL, email.orEmpty())
            .apply()
    }

    private fun completeGoogleStepAndAdvance() {
        b.step6LoginHudView.progress = 1f
        b.step6LoginHudView.pulseIntensity = 1.35f
        b.step6LoginHudView.customCenterTitle = "✓"
        b.step6LoginHudView.customCenterTag = "LINKED"
        hudHandler.postDelayed({
            if (!isFinishing && !isDestroyed && currentStep == Step.STEP6_GOOGLE_LOGIN) {
                if (reLoginOnlyMode) {
                    completeAndOpenMain()
                } else {
                    enterStep(Step.STEP7_API)
                }
            }
        }, 420L)
    }

    private fun startStep7ApiSetup() {
        val currentText = b.etApiKey.text?.toString()?.trim().orEmpty()
        if (isValidGeminiKey(currentText)) {
            applyDetectedKeyVisualState()
        } else {
            b.apiInputBox.setBackgroundResource(R.drawable.bg_classic_api_input_box)
            b.tvApiDetectStatus.visibility = View.GONE
            b.step7HudView.customCenterTitle = "KEY"
            b.step7HudView.customCenterTag = "GEMINI"
            b.step7HudView.progress = 0.28f
        }
        b.step7HudView.startHud()

        playOptionalVoiceoverSlot(SLOT_STEP7_API)
        hudHandler.removeCallbacks(step7HudTickRunnable)
        hudHandler.post(step7HudTickRunnable)

        // আগে থেকেই ক্লিপবোর্ডে API Key থাকলে অটো-ডিটেক্ট করে বসিয়ে দেওয়া
        pasteApiKeyFromClipboard(explicitUserTap = false)
    }

    private fun openGoogleAiStudioCustomTab() {
        val uri = Uri.parse(GEMINI_API_STUDIO_URL)
        runCatching {
            val colors = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(0xFF0B1324.toInt())
                .build()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colors)
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(this, uri)
        }.onFailure {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }.onFailure {
                Toast.makeText(this, "ব্রাউজার খোলা যায়নি", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pasteApiKeyFromClipboard(explicitUserTap: Boolean) {
        val clipText = readClipboardText()?.trim().orEmpty()
        if (clipText.isEmpty()) {
            if (explicitUserTap) {
                Toast.makeText(this, "ক্লিপবোর্ডে কোনো টেক্সট পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val valid = isValidGeminiKey(clipText)
        if (!explicitUserTap) {
            // স্মার্ট অটো-পেস্ট: শুধু বৈধ Gemini Key প্যাটার্ন (AIza...) হলেই অটো-পেস্ট করবে
            if (!valid) return
            val existing = b.etApiKey.text?.toString()?.trim().orEmpty()
            if (clipText == lastAutoPastedKey || clipText == existing) return
            lastAutoPastedKey = clipText
        }

        b.etApiKey.setText(clipText)
        b.etApiKey.setSelection(clipText.length)

        if (valid) {
            applyDetectedKeyVisualState()
            Toast.makeText(this, "Key ডিটেক্টেড ✓", Toast.LENGTH_SHORT).show()
        } else if (explicitUserTap) {
            b.apiInputBox.setBackgroundResource(R.drawable.bg_classic_api_input_box)
            b.tvApiDetectStatus.visibility = View.GONE
            Toast.makeText(this, "ক্লিপবোর্ড থেকে পেস্ট করা হয়েছে", Toast.LENGTH_SHORT).show()
        }
    }

    private fun readClipboardText(): String? = runCatching {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip
        if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this)?.toString()
        } else {
            null
        }
    }.getOrNull()

    private fun isValidGeminiKey(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        return GEMINI_KEY_REGEX.matches(trimmed)
    }

    private fun applyDetectedKeyVisualState() {
        b.apiInputBox.setBackgroundResource(R.drawable.bg_classic_api_input_box_detected)
        b.tvApiDetectStatus.text = "✓ Key ডিটেক্টেড • প্রস্তুত"
        b.tvApiDetectStatus.visibility = View.VISIBLE
        b.step7HudView.progress = 1f
        b.step7HudView.pulseIntensity = 1.32f
        b.step7HudView.customCenterTitle = "✓"
        b.step7HudView.customCenterTag = "READY"
    }

    private fun saveApiKeyAndLaunchMain() {
        val key = b.etApiKey.text?.toString()?.trim().orEmpty()
        if (key.isEmpty()) {
            Toast.makeText(this, "API Key পেস্ট করুন অথবা 'পরে সেট করব' চাপুন", Toast.LENGTH_SHORT).show()
            return
        }
        resolveKeyStore().apiKey = key
        completeAndOpenMain()
    }

    private fun startStep3Permissions() {
        val grantedCount = refreshPermissionCards()
        b.step3HudView.customCenterTitle = if (grantedCount == REQUIRED_STEP3_PERM_COUNT) "✓" else "$grantedCount/$REQUIRED_STEP3_PERM_COUNT"
        b.step3HudView.customCenterTag = if (grantedCount == REQUIRED_STEP3_PERM_COUNT) "READY" else "VAULT"
        b.step3HudView.progress = (grantedCount / REQUIRED_STEP3_PERM_COUNT.toFloat()).coerceAtLeast(0.14f)
        b.step3HudView.startHud()
        playOptionalVoiceoverSlot(SLOT_STEP3_PERMISSION)
        hudHandler.removeCallbacks(step3HudTickRunnable)
        hudHandler.post(step3HudTickRunnable)
    }

    private fun onAllStep3PermissionsReady() {
        b.step3HudView.progress = 1f
        b.step3HudView.customCenterTitle = "✓"
        b.step3HudView.customCenterTag = "READY"
        b.btnGrantPermissions.setText("পরবর্তী ধাপে এগিয়ে যান ✓")
        triggerHapticPulse()
    }

    private fun missingRuntimePermissions(): List<String> {
        val needed = mutableListOf<String>()
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPerm(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (!hasPerm(Manifest.permission.CAMERA)) needed += Manifest.permission.CAMERA
        return needed
    }

    private fun requestEssentialPermissions() {
        if (areStep3PermissionsGranted()) {
            enterStep(Step.STEP4_NAME)
            return
        }
        val runtimeNeeded = missingRuntimePermissions()
        if (runtimeNeeded.isNotEmpty()) {
            permLauncher.launch(runtimeNeeded.toTypedArray())
            return
        }
        requestNextSpecialPermission()
    }

    private fun requestNextSpecialPermission() {
        when {
            !hasOverlayPerm() -> launchOverlayPermissionScreen()
            !hasBatteryIgnorePerm() -> launchBatteryOptimizationRequest()
            else -> {
                refreshPermissionCards()
                onAllStep3PermissionsReady()
            }
        }
    }

    private fun launchOverlayPermissionScreen() {
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            specialPermLauncher.launch(intent)
        }.onFailure {
            Toast.makeText(this, "সেটিংস থেকে ফ্লোটিং ওভারলে অনুমতি দিন", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchDefaultAssistantRequest() {
        var launched = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                runCatching {
                    specialPermLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                    launched = true
                }
            }
        }
        if (!launched) {
            runCatching { specialPermLauncher.launch(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                .onFailure {
                    runCatching { specialPermLauncher.launch(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
                }
        }
    }

    private fun launchAccessibilitySettingsScreen() {
        Toast.makeText(this, "তালিকা থেকে ANAS AI Accessibility চালু করুন", Toast.LENGTH_LONG).show()
        runCatching { specialPermLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }

    private fun launchBatteryOptimizationRequest() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            specialPermLauncher.launch(intent)
        }.onFailure {
            runCatching { specialPermLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun hasOverlayPerm(): Boolean = Settings.canDrawOverlays(this)

    private fun hasAssistantRole(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        return false
    }

    private fun hasBatteryIgnorePerm(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(packageName) == true
    }

    private fun areStep3PermissionsGranted(): Boolean =
        hasPerm(Manifest.permission.RECORD_AUDIO) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasPerm(Manifest.permission.POST_NOTIFICATIONS)) &&
            hasPerm(Manifest.permission.CAMERA) &&
            hasOverlayPerm() &&
            hasBatteryIgnorePerm()

    private fun refreshPermissionCards(): Int {
        val requiredStates = listOf(
            Triple(b.cardPermMic, b.tvPermMicCheck, hasPerm(Manifest.permission.RECORD_AUDIO)),
            Triple(
                b.cardPermNotif,
                b.tvPermNotifCheck,
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasPerm(Manifest.permission.POST_NOTIFICATIONS)
            ),
            Triple(b.cardPermCamera, b.tvPermCameraCheck, hasPerm(Manifest.permission.CAMERA)),
            Triple(b.cardPermOverlay, b.tvPermOverlayCheck, hasOverlayPerm()),
            Triple(b.cardPermBattery, b.tvPermBatteryCheck, hasBatteryIgnorePerm())
        )

        var grantedCount = 0
        requiredStates.forEach { (card, chip, granted) ->
            if (granted) {
                grantedCount++
                card.setBackgroundResource(R.drawable.bg_cine_hud_card_done)
                chip.setBackgroundResource(R.drawable.bg_perm_chip_active)
                chip.text = "✓ সক্রিয়"
                chip.setTextColor(0xFF10B981.toInt())
            } else {
                card.setBackgroundResource(R.drawable.bg_cine_hud_card)
                chip.setBackgroundResource(R.drawable.bg_perm_chip_pending)
                chip.text = "অপেক্ষমাণ"
                chip.setTextColor(0xFF38BDF8.toInt())
            }
        }

        val optionalStates = listOf(
            Triple(b.cardPermAssistant, b.tvPermAssistantCheck, hasAssistantRole()),
            Triple(b.cardPermA11y, b.tvPermA11yCheck, AutomationCapabilityChecker.isAccessibilityConnected())
        )
        optionalStates.forEach { (card, chip, granted) ->
            if (granted) {
                card.setBackgroundResource(R.drawable.bg_cine_hud_card_done)
                chip.setBackgroundResource(R.drawable.bg_perm_chip_active)
                chip.text = "✓ সক্রিয়"
                chip.setTextColor(0xFF10B981.toInt())
            } else {
                card.setBackgroundResource(R.drawable.bg_cine_hud_card)
                chip.setBackgroundResource(R.drawable.bg_perm_chip_pending)
                chip.text = "ঐচ্ছিক"
                chip.setTextColor(0xFF94A3B8.toInt())
            }
        }

        lastGrantedPermCount = grantedCount
        if (grantedCount == REQUIRED_STEP3_PERM_COUNT) {
            b.btnGrantPermissions.setText("পরবর্তী ধাপে এগিয়ে যান ✓")
        } else {
            b.btnGrantPermissions.setText("পারমিশন সক্রিয় করুন ($grantedCount/$REQUIRED_STEP3_PERM_COUNT)")
        }
        return grantedCount
    }

    private fun hasPerm(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun resolveUserMemory(): GlobalUserMemory =
        (application as? AnasApp)?.engine?.globalMemory ?: GlobalUserMemory(this)

    private fun resolveKeyStore(): SecureKeyStore =
        (application as? AnasApp)?.engine?.store ?: SecureKeyStore(this)

    private fun completeAndOpenMain() {
        if (navigatingOut) return
        val ac = (application as? AnasApp)?.accessController
        if (ac != null) {
            ac.acceptConsent()
            if (!ac.authManager.isSignedIn) {
                Toast.makeText(this, "চালিয়ে যেতে Google অ্যাকাউন্ট দিয়ে সাইন-ইন করুন", Toast.LENGTH_SHORT).show()
                if (currentStep != Step.STEP6_GOOGLE_LOGIN) {
                    enterStep(Step.STEP6_GOOGLE_LOGIN)
                }
                return
            }
        }
        navigatingOut = true

        stopCalibrationSyncAndRestoreBrightness()
        markOnboardingCompleted(this)

        runCatching { videoPlayer?.stop() }
        runCatching { voiceoverPlayer?.stop() }
        releaseOnboardingBgm()

        val forward = Intent(this, MainActivity::class.java).apply {
            action = intent?.action
            intent?.extras?.let { putExtras(it) }
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(forward)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun releaseVoiceoverPlayer() {
        runCatching { voiceoverPlayer?.stop() }
        runCatching { voiceoverPlayer?.release() }
        voiceoverPlayer = null
        syncOnboardingBgmVolume()
    }

    /** সিনেমাটিক অনবোর্ডিং শুরু থেকেই ব্যাকগ্রাউন্ড মিউজিক (৫০%) লুপে চালায়; ExoPlayer-এর বদলে সরাসরি MediaPlayer ব্যবহার করে যাতে ভিডিও/ভয়েসওভারের অডিও ফোকাস বা কোডেকের সাথে কনফ্লিক্ট না হয়। */
    private fun startOnboardingBgm() {
        if (bgmPlayer != null || navigatingOut) return

        val bgmAttrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(bgmAttrs)
                resources.openRawResourceFd(R.raw.onboarding_bgm).use { afd ->
                    setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                isLooping = true
                prepare()
                val vol = currentOnboardingBgmVolume()
                setVolume(vol, vol)
                setOnErrorListener { _, _, _ ->
                    releaseOnboardingBgm()
                    true
                }
                start()
            }
            bgmPlayer = mp
            syncOnboardingBgmVolume()
        }.onFailure {
            releaseOnboardingBgm()
        }
    }

    private fun currentOnboardingBgmVolume(): Float {
        val speechActive = (videoPlayer?.isPlaying == true) ||
            (voiceoverPlayer?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playbackState != Player.STATE_IDLE } == true)
        return if (speechActive) BGM_VOLUME_DUCKED else BGM_VOLUME_AMBIENT
    }

    private fun syncOnboardingBgmVolume() {
        val bgm = bgmPlayer ?: return
        val vol = currentOnboardingBgmVolume()
        runCatching { bgm.setVolume(vol, vol) }
    }

    private fun releaseOnboardingBgm() {
        runCatching {
            bgmPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        bgmPlayer = null
    }

    override fun onResume() {
        super.onResume()
        applyCosmicSystemBars()
        if (!navigatingOut) {
            if (bgmPlayer == null) startOnboardingBgm()
            bgmPlayer?.let { mp ->
                runCatching {
                    if (!mp.isPlaying) mp.start()
                }.onFailure {
                    releaseOnboardingBgm()
                    startOnboardingBgm()
                }
            }
            syncOnboardingBgmVolume()
        }
        if (currentStep == Step.VIDEO_AWAKENING && hasStartedVideo && !videoCompleted) {
            videoPlayer?.volume = 1.0f
            videoPlayer?.playWhenReady = true
            videoPlayer?.play()
        } else if (currentStep == Step.STEP2_CALIBRATION && !calibrationDone) {
            b.calibrationHudView.startHud()
            voiceoverPlayer?.let {
                it.volume = 1.0f
                it.playWhenReady = true
                it.play()
            }
            hudHandler.removeCallbacks(calibrationTickRunnable)
            hudHandler.post(calibrationTickRunnable)
        } else if (currentStep == Step.STEP3_PERMISSIONS) {
            val before = lastGrantedPermCount
            val count = refreshPermissionCards()
            if (before >= 0 && count > before) {
                triggerHapticPulse()
            }
            if (count == REQUIRED_STEP3_PERM_COUNT) {
                b.step3HudView.progress = 1f
                b.step3HudView.customCenterTitle = "✓"
                b.step3HudView.customCenterTag = "READY"
            } else {
                b.step3HudView.customCenterTitle = "$count/$REQUIRED_STEP3_PERM_COUNT"
                b.step3HudView.customCenterTag = "VAULT"
            }
            b.step3HudView.startHud()
            voiceoverPlayer?.let {
                if (it.playbackState != Player.STATE_ENDED) {
                    it.volume = 1.0f
                    it.playWhenReady = true
                    it.play()
                }
            }
            hudHandler.removeCallbacks(step3HudTickRunnable)
            hudHandler.post(step3HudTickRunnable)
        } else if (currentStep == Step.STEP4_NAME) {
            if (step4NameSavedForAdvance) {
                step4NameSavedForAdvance = false
                enterStep(Step.STEP5_PERSONA)
                return
            }
            b.step4HudView.startHud()
            voiceoverPlayer?.let {
                if (it.playbackState != Player.STATE_ENDED) {
                    it.volume = 1.0f
                    it.playWhenReady = true
                    it.play()
                }
            }
            hudHandler.removeCallbacks(step4HudTickRunnable)
            hudHandler.post(step4HudTickRunnable)
        } else if (currentStep == Step.STEP6_GOOGLE_LOGIN) {
            b.step6LoginHudView.startHud()
            voiceoverPlayer?.let {
                if (it.playbackState != Player.STATE_ENDED) {
                    it.volume = 1.0f
                    it.playWhenReady = true
                    it.play()
                }
            }
            hudHandler.removeCallbacks(step6LoginHudTickRunnable)
            hudHandler.post(step6LoginHudTickRunnable)
        } else if (currentStep == Step.STEP7_API) {
            b.step7HudView.startHud()
            voiceoverPlayer?.let {
                if (it.playbackState != Player.STATE_ENDED) {
                    it.volume = 1.0f
                    it.playWhenReady = true
                    it.play()
                }
            }
            hudHandler.removeCallbacks(step7HudTickRunnable)
            hudHandler.post(step7HudTickRunnable)
            // ব্রাউজার থেকে ফিরে এলে স্মার্ট অটো-পেস্ট (AIza... কী ডিটেক্ট হলে)
            pasteApiKeyFromClipboard(explicitUserTap = false)
        } else {
            voiceoverPlayer?.let {
                if (it.playbackState != Player.STATE_ENDED) {
                    it.volume = 1.0f
                    it.playWhenReady = true
                    it.play()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        videoPlayer?.pause()
        voiceoverPlayer?.pause()
        runCatching {
            bgmPlayer?.let { if (it.isPlaying) it.pause() }
        }
        b.calibrationHudView.pauseHud()
        b.step3HudView.pauseHud()
        hudHandler.removeCallbacks(step3HudTickRunnable)
        hudHandler.removeCallbacks(step6LoginHudTickRunnable)
        b.step6LoginHudView.pauseHud()
        hudHandler.removeCallbacks(step7HudTickRunnable)
        b.step7HudView.pauseHud()
        stopStep4AnimationsAndHud()
        stopCalibrationSyncAndRestoreBrightness()
    }

    override fun onStop() {
        super.onStop()
        videoPlayer?.pause()
        voiceoverPlayer?.pause()
        runCatching {
            bgmPlayer?.let { if (it.isPlaying) it.pause() }
        }
        b.calibrationHudView.pauseHud()
        b.step3HudView.pauseHud()
        hudHandler.removeCallbacks(step3HudTickRunnable)
        hudHandler.removeCallbacks(step6LoginHudTickRunnable)
        b.step6LoginHudView.pauseHud()
        hudHandler.removeCallbacks(step7HudTickRunnable)
        b.step7HudView.pauseHud()
        stopStep4AnimationsAndHud()
        stopCalibrationSyncAndRestoreBrightness()
    }

    override fun onDestroy() {
        hudHandler.removeCallbacksAndMessages(null)
        orbPulseAnimator?.cancel()
        orbPulseAnimator = null
        stopCalibrationSyncAndRestoreBrightness()
        stopStep4AnimationsAndHud()
        b.playerView.player = null
        b.step3HudView.pauseHud()
        b.step6LoginHudView.pauseHud()
        b.step7HudView.pauseHud()
        runCatching { videoPlayer?.release() }
        videoPlayer = null
        releaseVoiceoverPlayer()
        releaseOnboardingBgm()
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "anas_onboarding_prefs"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        const val EXTRA_START_STEP = "extra_start_step"
        const val START_STEP_GOOGLE_LOGIN = "STEP6_GOOGLE_LOGIN"
        private const val KEY_GOOGLE_UID = "google_uid"
        private const val KEY_GOOGLE_EMAIL = "google_email"

        private const val GEMINI_API_STUDIO_URL = "https://aistudio.google.com/app/apikey"
        private val GEMINI_KEY_REGEX = Regex("^AIza[0-9A-Za-z_-]{20,}$")

        private const val REQUIRED_STEP3_PERM_COUNT = 5

        private const val CALIBRATION_TICK_MS = 33L
        private const val FALLBACK_STEP2_DURATION_MS = 31_280L
        private const val FALLBACK_STEP3_DURATION_MS = 30_200L
        private const val FALLBACK_STEP4_DURATION_MS = 12_010L
        private const val FALLBACK_STEP6_LOGIN_DURATION_MS = 8_420L
        private const val FALLBACK_STEP7_API_DURATION_MS = 15_290L

        private const val BGM_VOLUME_AMBIENT = 0.50f
        private const val BGM_VOLUME_DUCKED = 0.30f
        const val SLOT_ONBOARDING_BGM = "onboarding_bgm"
        const val SLOT_STEP2_CALIBRATION = "step2_calibration"
        const val SLOT_STEP3_PERMISSION = "step3_permission"
        const val SLOT_STEP4_NAME = "step4_name"
        const val SLOT_STEP5_PERSONA = "step5_persona"
        const val SLOT_STEP6_GOOGLE_LOGIN = "step6_google_login"
        const val SLOT_STEP7_API = "step7_api"

        fun isOnboardingCompleted(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONBOARDING_COMPLETED, false)

        fun markOnboardingCompleted(context: Context, completed: Boolean = true) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ONBOARDING_COMPLETED, completed)
                .apply()
        }
    }
}
