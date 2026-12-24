package com.anas.ai.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anas.ai.AnasApp
import com.anas.ai.proactive.ProactiveAssistantManager
import com.anas.ai.ui.MainActivity
import kotlinx.coroutines.launch

/**
 * লক স্ক্রিন (`showWhenLocked` + `turnScreenOn`) থেকে অ্যাসিস্ট্যান্ট বা ওয়েক-ওয়ার্ড ট্রিগার হলে
 * স্ক্রিন আনলক ছাড়াই ভয়েস সেশন চালু ও মাইক রি-আর্ম করার হালকা ওভারলে অ্যাক্টিভিটি।
 */
class WakeRearmActivity : AppCompatActivity() {

    private val engine by lazy { (application as AnasApp).engine }
    private lateinit var tvState: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        applyLockScreenFlags()
        super.onCreate(savedInstanceState)
        setContentView(buildUi())

        if (intent?.action == VoiceService.ACTION_REARM_MIC) {
            VoiceService.start(this)
            engine.rearmMic()
            tvState.text = "মাইক্রোফোন পুনরায় সচল হয়েছে ✓"
            window.decorView.postDelayed({ if (!isFinishing && !isDestroyed) finish() }, 650L)
            return
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (engine.state.value == AssistantState.OFFLINE) {
                engine.startSession()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                engine.state.collect { st ->
                    tvState.text = when (st) {
                        AssistantState.OFFLINE -> "প্রস্তুত (অফলাইন)"
                        AssistantState.CONNECTING -> "সংযোগ হচ্ছে..."
                        AssistantState.LISTENING -> "শুনছি... কথা বলুন"
                        AssistantState.THINKING -> "ভাবছি..."
                        AssistantState.SPEAKING -> "উত্তর দিচ্ছে..."
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == VoiceService.ACTION_REARM_MIC) {
            VoiceService.start(this)
            engine.rearmMic()
            window.decorView.postDelayed({ if (!isFinishing && !isDestroyed) finish() }, 650L)
        } else if (engine.state.value == AssistantState.OFFLINE &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            engine.startSession()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLockScreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun buildUi(): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xD9030816.toInt())
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        val cardBg = GradientDrawable().apply {
            setColor(0xFF0E1B36.toInt())
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), 0x6638BDF8)
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardBg
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        val tvTitle = TextView(this).apply {
            text = "ANAS AI অ্যাসিস্ট্যান্ট"
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }
        tvState = TextView(this).apply {
            text = "শুনছি..."
            setTextColor(0xFF7DD3FC.toInt())
            textSize = 15f
            setPadding(0, dp(10), 0, dp(20))
        }

        val btnOpenApp = Button(this).apply {
            text = "মূল অ্যাপ খুলুন"
            setOnClickListener {
                startActivity(Intent(this@WakeRearmActivity, MainActivity::class.java).apply {
                    action = Intent.ACTION_ASSIST
                    putExtra(ProactiveAssistantManager.EXTRA_START_VOICE, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                })
                finish()
            }
        }
        val btnClose = Button(this).apply {
            text = "বন্ধ করুন"
            setOnClickListener {
                if (engine.state.value != AssistantState.OFFLINE) {
                    engine.stopSession()
                }
                finish()
            }
        }

        card.addView(tvTitle)
        card.addView(tvState)
        card.addView(btnOpenApp)
        card.addView(btnClose)
        root.addView(card)
        return root
    }
}
