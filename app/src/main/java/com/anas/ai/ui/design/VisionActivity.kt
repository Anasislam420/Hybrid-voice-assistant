package com.anas.ai.ui.design

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.automation.JarvisAccessibilityService
import com.anas.ai.core.AssistantState
import com.anas.ai.databinding.ActivityVisionBinding
import com.anas.ai.vision.VisionFrameEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class VisionActivity : AppCompatActivity() {

    private lateinit var b: ActivityVisionBinding
    private val engine by lazy { (application as AnasApp).engine }

    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null
    private var liveVisionActive = false
    private var lastFrameSentMs = 0L
    private var liveFrameCount = 0

    private var pendingCameraOutputUri: Uri? = null
    private var lastVisionJpeg: ByteArray? = null
    private var lastCaptureNote = "বর্তমান স্ক্যান"

    private val highResCameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraOutputUri
        if (success && uri != null) {
            processSelectedImageUri(uri, "ক্যামেরায় তোলা হাই-রেজ ছবি")
        } else {
            b.tvVisionStatus.text = "ছবি তোলা বাতিল হয়েছে।"
        }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            processSelectedImageUri(uri, "গ্যালারি থেকে নেওয়া ছবি")
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingActionAfterCameraPerm == PendingCameraAction.LIVE_VISION) {
                startLiveVision()
            } else if (pendingActionAfterCameraPerm == PendingCameraAction.STILL_CAPTURE) {
                launchHighResCameraCapture()
            }
        } else {
            Toast.makeText(this, "ক্যামেরা ভিশনের জন্য ক্যামেরা অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
        }
        pendingActionAfterCameraPerm = PendingCameraAction.NONE
    }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) toggleVoice() else Toast.makeText(this, "মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
    }

    private enum class PendingCameraAction { NONE, LIVE_VISION, STILL_CAPTURE }
    private var pendingActionAfterCameraPerm = PendingCameraAction.NONE

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityVisionBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@VisionActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        b.btnToggleLiveVision.setOnClickListener {
            if (liveVisionActive) {
                stopLiveVision()
            } else {
                ensureCameraAndRun(PendingCameraAction.LIVE_VISION)
            }
        }

        b.btnCapturePhoto.setOnClickListener {
            if (liveVisionActive) stopLiveVision()
            ensureCameraAndRun(PendingCameraAction.STILL_CAPTURE)
        }

        b.btnPickGallery.setOnClickListener {
            if (liveVisionActive) stopLiveVision()
            galleryLauncher.launch("image/*")
        }

        b.btnAskWhat.setOnClickListener { dispatchPrompt("আমি যে ছবি দেখাচ্ছি তা ভালোভাবে দেখে বিস্তারিত বিশ্লেষণ করো।") }
        b.btnAskTranslate.setOnClickListener { dispatchPrompt("ছবিতে থাকা লেখা বাংলা ও ইংরেজিতে সহজভাবে অনুবাদ করো।") }
        b.btnReadScreen.setOnClickListener { captureAndReadScreen() }
        b.btnOverlaySettings.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        b.bottomNav.setSelectedTab(1)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                toggleVoice()
            } else {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    private fun ensureCameraAndRun(action: PendingCameraAction) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (action == PendingCameraAction.LIVE_VISION) startLiveVision() else launchHighResCameraCapture()
        } else {
            pendingActionAfterCameraPerm = action
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchHighResCameraCapture() {
        try {
            val dir = File(cacheDir, "vision").apply { mkdirs() }
            val photoFile = File(dir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
            pendingCameraOutputUri = uri
            highResCameraLauncher.launch(uri)
        } catch (_: Throwable) {
            Toast.makeText(this, "হাই-রেজ ক্যামেরা চালু করা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    private fun processSelectedImageUri(uri: Uri, label: String) {
        b.tvVisionStatus.text = "ছবি প্রক্রিয়াকরণ হচ্ছে..."
        lifecycleScope.launch {
            val (bmp, jpeg) = withContext(Dispatchers.IO) {
                VisionFrameEncoder.loadAndEncodeUri(
                    this@VisionActivity,
                    uri,
                    maxDim = VisionFrameEncoder.DEFAULT_STILL_MAX_DIM,
                    quality = 75
                )
            }
            if (bmp != null && jpeg != null && jpeg.isNotEmpty()) {
                lastVisionJpeg = jpeg
                lastCaptureNote = "$label (${bmp.width}x${bmp.height}, ${jpeg.size / 1024} KB)"
                showStillPreview(bmp)
                val sentNow = engine.sendVisionFrame(jpeg)
                b.tvVisionStatus.text = if (sentNow) {
                    "$lastCaptureNote লাইভ সেশনে পাঠানো হয়েছে।"
                } else {
                    "$lastCaptureNote প্রস্তুত — নিচের যেকোনো নির্দেশে ক্লিক করুন।"
                }
            } else {
                b.tvVisionStatus.text = "ছবি লোড করা যায়নি।"
            }
        }
    }

    private fun showStillPreview(bmp: Bitmap) {
        b.previewViewCamera.visibility = View.GONE
        b.tvLiveBadge.visibility = View.GONE
        b.ivVisionPreview.visibility = View.VISIBLE
        b.ivVisionPreview.setImageBitmap(bmp)
    }

    private fun startLiveVision() {
        if (liveVisionActive) return
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val exec = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(b.previewViewCamera.surfaceProvider)
                }

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(exec) { imageProxy ->
                    val now = SystemClock.elapsedRealtime()
                    if (!liveVisionActive || now - lastFrameSentMs < LIVE_FRAME_INTERVAL_MS) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    lastFrameSentMs = now
                    val jpeg = VisionFrameEncoder.imageProxyToJpeg(
                        imageProxy,
                        maxDim = VisionFrameEncoder.DEFAULT_LIVE_MAX_DIM,
                        quality = VisionFrameEncoder.DEFAULT_JPEG_QUALITY
                    )
                    if (jpeg != null && jpeg.isNotEmpty() && liveVisionActive) {
                        lastVisionJpeg = jpeg
                        liveFrameCount++
                        val sent = engine.sendVisionFrame(jpeg)
                        runOnUiThread {
                            if (liveVisionActive) {
                                b.tvVisionStatus.text = if (sent) {
                                    "লাইভ স্ট্রিমিং চলছে • ফ্রেম #$liveFrameCount (${jpeg.size / 1024} KB)"
                                } else {
                                    "লাইভ ক্যামেরা প্রস্তুত • ফ্রেম #${liveFrameCount} (ভয়েস সেশন চালু হলেই যাবে)"
                                }
                            }
                        }
                    }
                }

                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)

                liveVisionActive = true
                liveFrameCount = 0
                lastFrameSentMs = 0L
                b.ivVisionPreview.visibility = View.GONE
                b.previewViewCamera.visibility = View.VISIBLE
                b.tvLiveBadge.visibility = View.VISIBLE
                b.btnToggleLiveVision.setText("লাইভ ভিশন বন্ধ করুন")
                b.tvVisionStatus.text = "লাইভ 1 FPS ভিশন চালু হয়েছে..."

                if (engine.state.value == AssistantState.OFFLINE && engine.store.apiKey != null &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                ) {
                    engine.startSession()
                }
            } catch (_: Throwable) {
                liveVisionActive = false
                Toast.makeText(this, "লাইভ ক্যামেরা শুরু করা যায়নি", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopLiveVision() {
        liveVisionActive = false
        try {
            cameraProvider?.unbindAll()
        } catch (_: Throwable) {}
        b.previewViewCamera.visibility = View.GONE
        b.tvLiveBadge.visibility = View.GONE
        b.ivVisionPreview.visibility = View.VISIBLE
        b.btnToggleLiveVision.setText("লাইভ ভিশন চালু করুন (1 FPS)")
        b.tvVisionStatus.text = "লাইভ ভিশন বন্ধ।"
    }

    private fun captureAndReadScreen() {
        val svc = JarvisAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "স্ক্রিন পড়ার জন্য প্রথমে Accessibility Service চালু করুন", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (liveVisionActive) stopLiveVision()
        b.tvVisionStatus.text = "বর্তমান স্ক্রিন ক্যাপচার করা হচ্ছে..."
        lifecycleScope.launch {
            val captured = svc.captureScreenJpeg(
                maxDim = VisionFrameEncoder.DEFAULT_STILL_MAX_DIM,
                quality = VisionFrameEncoder.DEFAULT_JPEG_QUALITY
            )
            if (captured != null) {
                val (bmp, jpeg) = captured
                lastVisionJpeg = jpeg
                lastCaptureNote = "স্ক্রিনশট (${jpeg.size / 1024} KB)"
                if (bmp != null) showStillPreview(bmp)
                b.tvVisionStatus.text = "$lastCaptureNote এআই-তে পাঠানো হচ্ছে..."
                engine.sendVisionSnapshotWithPrompt(
                    jpegBytes = jpeg,
                    prompt = "আমার ফোনের বর্তমান স্ক্রিনের ছবি দেখো এবং মূল বিষয়বস্তু বাংলায় সংক্ষেপে পড়ে শোনাও।"
                )
                GlassScreenRouter.handleBottomTab(this@VisionActivity, 3)
            } else {
                val fallbackText = withContext(Dispatchers.Default) { svc.buildVisibleScreenSummary() }
                if (!fallbackText.isNullOrBlank()) {
                    engine.sendTextMessage("আমার ফোনের বর্তমান স্ক্রিনে এই লেখাগুলো দেখা যাচ্ছে—সংক্ষেপে পড়ে সারাংশ বলো:\n$fallbackText")
                    GlassScreenRouter.handleBottomTab(this@VisionActivity, 3)
                } else {
                    b.tvVisionStatus.text = "স্ক্রিন ক্যাপচার সম্ভব হয়নি (নিরাপদ/সুরক্ষিত স্ক্রিন হতে পারে)।"
                    Toast.makeText(this@VisionActivity, "স্ক্রিন ক্যাপচার ব্যর্থ হয়েছে", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun dispatchPrompt(prompt: String) {
        val jpeg = lastVisionJpeg
        if (jpeg != null && jpeg.isNotEmpty()) {
            engine.sendVisionSnapshotWithPrompt(jpeg, prompt)
            GlassScreenRouter.handleBottomTab(this, 3)
        } else if (liveVisionActive) {
            engine.sendTextMessage(prompt)
            GlassScreenRouter.handleBottomTab(this, 3)
        } else {
            Toast.makeText(this, "প্রথমে ছবি তুলুন, গ্যালারি থেকে নিন, বা লাইভ ভিশন চালু করুন", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleVoice() {
        if (engine.state.value == AssistantState.OFFLINE) engine.startSession() else engine.stopSession()
    }

    override fun onPause() {
        super.onPause()
        if (liveVisionActive) stopLiveVision()
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor?.shutdownNow()
        analysisExecutor = null
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        b.bgGradient.applyTokens()
        b.topBar.applyTokens()
        b.cardPreview.applyTokens()
        b.cardPrompts.applyTokens()
        b.bottomNav.applyTokens()
        b.tvVisionStatus.setTextColor(AnasTheme.tokens.textSecondary)
        b.tvPromptHeader.setTextColor(AnasTheme.tokens.textPrimary)
    }

    companion object {
        private const val LIVE_FRAME_INTERVAL_MS = 1_000L
    }
}
