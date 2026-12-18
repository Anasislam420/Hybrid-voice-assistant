package com.anas.ai.ui.design

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.anas.ai.AnasApp
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.databinding.ActivityAppsBinding
import com.anas.ai.ui.SettingsDetailActivity

class AppsActivity : AppCompatActivity() {

    private lateinit var b: ActivityAppsBinding
    private val app by lazy { application as AnasApp }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@AppsActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        app.messagingManager?.prefs?.let { prefs ->
            b.swWhatsApp.isChecked = prefs.whatsappEnabled
            b.swWhatsApp.setOnCheckedChangeListener { _, v -> prefs.whatsappEnabled = v }

            b.swMessenger.isChecked = prefs.messengerEnabled
            b.swMessenger.setOnCheckedChangeListener { _, v -> prefs.messengerEnabled = v }

            b.swFacebook.isChecked = prefs.facebookEnabled
            b.swFacebook.setOnCheckedChangeListener { _, v -> prefs.facebookEnabled = v }

            b.swGmail.isChecked = prefs.gmailEnabled
            b.swGmail.setOnCheckedChangeListener { _, v -> prefs.gmailEnabled = v }
        }

        b.btnNotifPerm.setOnClickListener {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        b.btnOpenCalling.setOnClickListener { GlassScreenRouter.openCallingAgent(this) }
        b.btnOpenConnectors.setOnClickListener {
            GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_CONNECTORS)
        }

        b.bottomNav.setSelectedTab(0)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener { GlassScreenRouter.handleBottomTab(this, 0) }
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardApps.applyTokens(t)
        b.cardCalling.applyTokens(t)
        b.bottomNav.applyTokens(t)
        b.tvAppsTitle.setTextColor(t.textPrimary)
        b.tvCallingHeader.setTextColor(t.textPrimary)
        b.tvNotifStatus.setTextColor(t.textSecondary)
        b.tvBridgeSummary.setTextColor(t.textSecondary)
        listOf(b.swWhatsApp, b.swMessenger, b.swFacebook, b.swGmail).forEach { it.setTextColor(t.textPrimary) }

        val notifConnected = AutomationCapabilityChecker.isNotificationListenerConnected()
        b.tvNotifStatus.text = if (notifConnected) "নোটিফিকেশন লিসেনার: সংযুক্ত ও সক্রিয়" else "নোটিফিকেশন লিসেনার: অনুমতি প্রয়োজন"
        val paired = if (app.aureliaPermissionManager?.isPaired == true) "Paired" else "Not Paired"
        val callingOn = if (app.callingAgentManager?.config?.masterEnabled == true) "চালু" else "বন্ধ"
        b.tvBridgeSummary.text = "কলিং এজেন্ট: $callingOn • AURELIA ব্রিজ: $paired"
    }
}
