package com.anas.ai.ui.design

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.databinding.ActivityRoutinesBinding
import kotlinx.coroutines.launch

class RoutinesActivity : AppCompatActivity() {

    private lateinit var b: ActivityRoutinesBinding
    private val app by lazy { application as AnasApp }
    private val engine by lazy { app.engine }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityRoutinesBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@RoutinesActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        app.proactiveManager?.prefs?.let { prefs ->
            b.swProactiveMaster.isChecked = prefs.isEnabled
            b.swProactiveMaster.setOnCheckedChangeListener { _, v -> prefs.isEnabled = v }
            b.swProactivePause.isChecked = prefs.isPaused
            b.swProactivePause.setOnCheckedChangeListener { _, v -> prefs.isPaused = v }
        }

        b.swAutoActive.isChecked = !engine.coordinator.paused.value
        b.swAutoActive.setOnCheckedChangeListener { _, active ->
            engine.coordinator.setPaused(!active)
            refreshStatus()
        }

        b.swRootEnabled.isChecked = engine.store.rootEnabled
        b.swRootEnabled.setOnCheckedChangeListener { _, v -> engine.store.rootEnabled = v }

        b.btnOpenA11y.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        b.btnCheckRoot.setOnClickListener {
            lifecycleScope.launch {
                engine.rootChecker.check()
                refreshStatus()
            }
        }

        b.bottomNav.setSelectedTab(0)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener { GlassScreenRouter.handleBottomTab(this, 0) }
    }

    private fun refreshStatus() {
        val prefs = app.proactiveManager?.prefs
        b.tvProactiveInfo.text = if (prefs != null) {
            "দৈনিক সীমা: ${prefs.dailyLimit} বার • নীরব সময়: ${prefs.quietHoursStartHour}:00 - ${prefs.quietHoursEndHour}:00"
        } else {
            "প্রোঅ্যাক্টিভ ম্যানেজার নিষ্ক্রিয়"
        }
        val a11y = if (AutomationCapabilityChecker.isAccessibilityConnected()) "সংযুক্ত" else "বন্ধ"
        val root = engine.rootChecker.status.name
        b.tvSystemStatus.text = "Accessibility: $a11y • Root: $root"
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardProactive.applyTokens(t)
        b.cardSystemAuto.applyTokens(t)
        b.bottomNav.applyTokens(t)
        b.tvProactiveTitle.setTextColor(t.textPrimary)
        b.tvAutoHeader.setTextColor(t.textPrimary)
        b.tvProactiveInfo.setTextColor(t.textSecondary)
        b.tvSystemStatus.setTextColor(t.textSecondary)
        listOf(b.swProactiveMaster, b.swProactivePause, b.swAutoActive, b.swRootEnabled).forEach { it.setTextColor(t.textPrimary) }
        refreshStatus()
    }
}
