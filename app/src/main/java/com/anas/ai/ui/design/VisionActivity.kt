package com.anas.ai.ui.design

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp
import com.anas.ai.core.AssistantState
import com.anas.ai.databinding.ActivityVisionBinding

class VisionActivity : AppCompatActivity() {

    private lateinit var b: ActivityVisionBinding
    private val engine by lazy { (application as AnasApp).engine }
    private var lastCaptureNote = "বর্তমান স্ক্যান"

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val bmp = res.data?.extras?.get("data") as? Bitmap
        if (bmp != null) {
            b.ivVisionPreview.setImageBitmap(bmp)
            lastCaptureNote = "ক্যামেরায় তোলা নতুন ছবি (${bmp.width}x${bmp.height})"
            b.tvVisionStatus.text = "$lastCaptureNote প্রস্তুত।"
        } else if (res.resultCode == RESULT_OK) {
            lastCaptureNote = "ক্যামেরায় ক্যাপচার করা ছবি"
            b.tvVisionStatus.text = "ছবি ক্যাপচার সম্পন্ন।"
        }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            b.ivVisionPreview.setImageURI(uri)
            lastCaptureNote = "গ্যালারি থেকে নেওয়া ছবি"
            b.tvVisionStatus.text = "গ্যালারি ছবি নির্বাচিত।"
        }
    }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) toggleVoice() else Toast.makeText(this, "মাইক্রোফোন অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
    }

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

        b.btnCapturePhoto.setOnClickListener {
            try {
                cameraLauncher.launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            } catch (_: Throwable) {
                Toast.makeText(this, "ক্যামেরা খোলা যায়নি", Toast.LENGTH_SHORT).show()
            }
        }
        b.btnPickGallery.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        b.btnAskWhat.setOnClickListener { dispatchPrompt("আমি একটি $lastCaptureNote স্ক্যান করেছি—বিস্তারিত বিশ্লেষণ করো।") }
        b.btnAskTranslate.setOnClickListener { dispatchPrompt("$lastCaptureNote-এর লেখা বাংলা ও ইংরেজিতে সহজভাবে অনুবাদ করো।") }
        b.btnReadScreen.setOnClickListener { dispatchPrompt("আমার ফোনের বর্তমান স্ক্রিনের লেখা পড়ে সারাংশ বলো।") }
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

    private fun dispatchPrompt(prompt: String) {
        engine.sendTextMessage(prompt)
        GlassScreenRouter.handleBottomTab(this, 3)
    }

    private fun toggleVoice() {
        if (engine.state.value == AssistantState.OFFLINE) engine.startSession() else engine.stopSession()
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
}
