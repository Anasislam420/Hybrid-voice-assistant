package com.anas.ai.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.calling.permission.ApprovalDecision
import com.anas.ai.databinding.ActivityCallingAgentSettingsBinding
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallingAgentSettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivityCallingAgentSettingsBinding
    private val manager by lazy { (application as AnasApp).callingAgentManager }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityCallingAgentSettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        AnasTheme.applySystemBars(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@CallingAgentSettingsActivity)
            }
        })

        val mgr = manager ?: return
        val cfg = mgr.config

        b.switchCallingMaster.isChecked = cfg.masterEnabled
        b.switchCallingMaster.setOnCheckedChangeListener { _, checked ->
            cfg.masterEnabled = checked
            refreshAll()
        }

        b.switchCallingAutoDetect.isChecked = cfg.automaticCallDetection
        b.switchCallingAutoDetect.setOnCheckedChangeListener { _, checked ->
            cfg.automaticCallDetection = checked
            refreshAll()
        }

        b.switchCallingWhatsapp.isChecked = cfg.whatsappEnabled
        b.switchCallingWhatsapp.setOnCheckedChangeListener { _, checked -> cfg.whatsappEnabled = checked }

        b.switchCallingMessenger.isChecked = cfg.messengerEnabled
        b.switchCallingMessenger.setOnCheckedChangeListener { _, checked -> cfg.messengerEnabled = checked }

        b.switchCallingImo.isChecked = cfg.imoEnabled
        b.switchCallingImo.setOnCheckedChangeListener { _, checked -> cfg.imoEnabled = checked }

        b.switchCallingAutoApproved.isChecked = cfg.autoActivateApprovedContacts
        b.switchCallingAutoApproved.setOnCheckedChangeListener { _, checked -> cfg.autoActivateApprovedContacts = checked }

        b.switchCallingDisclosure.isChecked = cfg.remoteIdentityDisclosureEnabled
        b.switchCallingDisclosure.setOnCheckedChangeListener { _, checked -> cfg.remoteIdentityDisclosureEnabled = checked }

        b.switchCallingConsent.isChecked = cfg.remoteConsentRequired
        b.switchCallingConsent.setOnCheckedChangeListener { _, checked -> cfg.remoteConsentRequired = checked }

        b.switchCallingFloatingStop.isChecked = cfg.floatingStopEnabled
        b.switchCallingFloatingStop.setOnCheckedChangeListener { _, checked -> cfg.floatingStopEnabled = checked }

        b.etCallingPurpose.setText(cfg.ownerPurposeInstruction)
        b.btnSaveCallingPurpose.setOnClickListener {
            cfg.ownerPurposeInstruction = b.etCallingPurpose.text?.toString()?.trim().orEmpty()
            b.tvCallingTestOutput.text = "Call purpose instruction saved."
        }

        b.btnManageContactPermissions.setOnClickListener {
            startActivity(Intent(this, ContactPermissionsActivity::class.java))
        }

        b.btnEmergencyStop.setOnClickListener {
            mgr.emergencyStop()
            b.tvCallingTestOutput.text = "Emergency Stop executed (underlying phone call preserved)."
            refreshAll()
        }

        b.btnApproveAlways.setOnClickListener {
            mgr.modeController.submitOwnerApproval(ApprovalDecision.APPROVE_PERMANENTLY)
            refreshAll()
        }
        b.btnApproveOnce.setOnClickListener {
            mgr.modeController.submitOwnerApproval(ApprovalDecision.APPROVE_THIS_CALL_ONLY)
            refreshAll()
        }
        b.btnApproveBlock.setOnClickListener {
            mgr.modeController.submitOwnerApproval(ApprovalDecision.BLOCK)
            refreshAll()
        }

        b.btnTestMicCapture.setOnClickListener {
            b.btnTestMicCapture.isEnabled = false
            b.tvCallingTestOutput.text = "Testing microphone capture..."
            lifecycleScope.launch {
                val res = mgr.testManager.testAudioCapture(lifecycleScope)
                b.tvCallingTestOutput.text = "Mic Test: ${if (res.passed) "PASSED" else "FAILED"} • ${res.detail} (peak=${"%.2f".format(res.peakLevel)})"
                b.btnTestMicCapture.isEnabled = true
                refreshAll()
            }
        }

        b.btnTestSpeakerOutput.setOnClickListener {
            b.btnTestSpeakerOutput.isEnabled = false
            b.tvCallingTestOutput.text = "Testing speaker output..."
            lifecycleScope.launch {
                val res = mgr.testManager.testSpeakerOutput()
                b.tvCallingTestOutput.text = "Speaker Test: ${if (res.passed) "PASSED" else "FAILED"} • ${res.detail}"
                b.btnTestSpeakerOutput.isEnabled = true
                refreshAll()
            }
        }

        b.btnTestFullDuplex.setOnClickListener {
            b.btnTestFullDuplex.isEnabled = false
            b.tvCallingTestOutput.text = "Running full duplex acoustic check..."
            lifecycleScope.launch {
                val res = mgr.testManager.testFullDuplex(lifecycleScope)
                b.tvCallingTestOutput.text = "Full Duplex: ${if (res.passed) "PASSED" else "FAILED"} • ${res.detail}"
                b.btnTestFullDuplex.isEnabled = true
                refreshAll()
            }
        }

        b.btnOpenTestingDashboard.setOnClickListener {
            startActivity(Intent(this, CallingTestingDashboardActivity::class.java))
        }

        b.btnRefreshCallingLogs.setOnClickListener { refreshAll() }

        b.btnCopyCallingDiagnostics.setOnClickListener {
            val report = mgr.historyManager.buildDiagnosticReportText(
                "Overall=${mgr.testManager.getHealthSnapshot(mgr.callEngine.geminiConnectionStatus.value).overallLabel.labelEn}"
            )
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("ANAS Calling Diagnostics", report))
            b.tvCallingTestOutput.text = "Diagnostic report copied to clipboard."
        }

        b.btnClearCallingLogs.setOnClickListener {
            mgr.historyManager.clearDiagnosticLogs()
            b.tvCallingTestOutput.text = "Diagnostic logs cleared."
            refreshAll()
        }

        lifecycleScope.launch {
            mgr.approvalController.pendingRequest.collect { refreshPendingCard() }
        }
        lifecycleScope.launch {
            mgr.modeController.state.collect { refreshAll() }
        }

        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    private fun refreshPendingCard() {
        val req = manager?.approvalController?.pendingRequest?.value
        if (req == null) {
            b.cardPendingApproval.visibility = View.GONE
        } else {
            b.cardPendingApproval.visibility = View.VISIBLE
            b.tvPendingApprovalTitle.text = "Pending Caller Approval: ${req.displayName} (${req.app.displayName})"
        }
    }

    private fun refreshAll() {
        val mgr = manager ?: return
        val geminiStr = mgr.callEngine.geminiConnectionStatus.value
        val snap = mgr.testManager.getHealthSnapshot(geminiStr)
        val agentState = mgr.modeController.state.value

        b.tvOverallStatus.text = "Agent State: ${agentState.name} • Status: ${snap.overallLabel.labelEn} (${snap.overallLabel.labelBn})"
        b.tvCallingAudioLabels.text =
            "Detection: ${snap.detectionLabel.labelEn}\n" +
            "Audio Input: ${snap.audioInputLabel.labelEn}\n" +
            "Audio Output: ${snap.audioOutputLabel.labelEn}\n" +
            "Full Duplex: ${snap.fullDuplexLabel.labelEn}"

        b.tvCallingEchoStatus.text = "Echo Cancellation: ${snap.echoCancellationStatus}"
        b.tvCallingGeminiStatus.text = "Gemini Live Status: ${snap.geminiStatus}"
        b.tvCallingRootStatus.text = "Root Availability: ${snap.rootStatus}"
        b.tvCallingServiceStatus.text =
            "Permissions -> Mic=${snap.permissionAudit.recordAudioGranted}, " +
            "Notif=${snap.permissionAudit.postNotificationsGranted}, " +
            "A11y=${snap.permissionAudit.accessibilityConnected}, " +
            "NotifListener=${snap.permissionAudit.notificationListenerConnected}"

        val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val summaries = mgr.historyManager.getSummaries()
        b.tvCallingHistory.text = if (summaries.isEmpty()) {
            "No call sessions recorded yet."
        } else {
            summaries.take(8).joinToString("\n") { s ->
                "[${sdf.format(Date(s.startedAtMs))}] ${s.app.displayName} • ${s.contactDisplayName} -> ${s.finalState.name}"
            }
        }

        val logs = mgr.historyManager.getDiagnostics()
        b.tvCallingDiagnostics.text = if (logs.isEmpty()) {
            "No diagnostic logs yet."
        } else {
            logs.take(15).joinToString("\n") { d ->
                "[${sdf.format(Date(d.timestampMs))}] ${d.category}: ${d.message}"
            }
        }

        refreshPendingCard()
    }
}
