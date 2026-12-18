package com.anas.ai.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.calling.testing.TestVerdict
import com.anas.ai.databinding.ActivityCallingTestingDashboardBinding
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import kotlinx.coroutines.launch

class CallingTestingDashboardActivity : AppCompatActivity() {

    private lateinit var b: ActivityCallingTestingDashboardBinding
    private val manager by lazy { (application as AnasApp).callingAgentManager }

    private var catASummary = "NOT TESTED"
    private var catBSummary = "NOT TESTED"
    private var catCSummary = "NOT TESTED"
    private var catDSummary = "NOT TESTED"
    private var catESummary = "NOT TESTED"
    private var catFSummary = "NOT TESTED"

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityCallingTestingDashboardBinding.inflate(layoutInflater)
        setContentView(b.root)
        AnasTheme.applySystemBars(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@CallingTestingDashboardActivity)
            }
        })

        val mgr = manager ?: return
        val testMgr = mgr.testManager

        b.btnRunCatA.setOnClickListener {
            val res = testMgr.runCategoryADetectionTests()
            catASummary = res.summaryText
            b.tvCatAResult.text = catASummary
            mgr.historyManager.logDiagnostic("TEST_CAT_A", "AvgConf=${"%.2f".format(res.averageConfidence)}")
        }

        b.btnRunCatB.setOnClickListener {
            val audit = testMgr.runCategoryBPermissionAudit()
            catBSummary = buildString {
                appendLine("Mic Permission: ${verdict(audit.recordAudioGranted)}")
                appendLine("Notification Permission: ${verdict(audit.postNotificationsGranted)}")
                appendLine("Accessibility Service: ${verdict(audit.accessibilityConnected)}")
                appendLine("Notification Listener: ${verdict(audit.notificationListenerConnected)}")
                appendLine("Battery Unrestricted: ${if (audit.batteryOptimizationIgnored) "PASS" else "WARN (Optimize Off Recommended)"}")
                appendLine("Contact Storage: PASS (${audit.storedContactsCount} records)")
                append("Root Status: ${audit.rootStatus}")
            }
            b.tvCatBResult.text = catBSummary
            mgr.historyManager.logDiagnostic("TEST_CAT_B", "CoreGranted=${audit.allCoreGranted}")
        }

        b.btnRunCatC.setOnClickListener {
            b.btnRunCatC.isEnabled = false
            b.tvCatCResult.text = "Running Local Microphone Test..."
            lifecycleScope.launch {
                val res = testMgr.testAudioCapture(lifecycleScope) { lvl ->
                    runOnUiThread { b.pbMicLevel.progress = (lvl * 100).toInt().coerceIn(0, 100) }
                }
                catCSummary = buildString {
                    appendLine("Result: ${if (res.passed) "PASS" else "FAIL"} (Local Microphone Test)")
                    appendLine("Sample Rate: ${res.sampleRateHz} Hz | Channel: ${res.channelConfig}")
                    appendLine("Peak Level: ${"%.2f".format(res.peakLevel)} | Buffer: ${res.bufferHealth}")
                    append("Detail: ${res.detail}")
                }
                b.tvCatCResult.text = catCSummary
                b.btnRunCatC.isEnabled = true
                mgr.historyManager.logDiagnostic("TEST_CAT_C", res.detail)
            }
        }

        b.btnRunCatD.setOnClickListener {
            b.btnRunCatD.isEnabled = false
            b.tvCatDResult.text = "Playing test tone..."
            lifecycleScope.launch {
                val res = testMgr.testSpeakerOutput()
                catDSummary = buildString {
                    appendLine("Result: ${if (res.passed) "PASS" else "FAIL"}")
                    appendLine("Route: ${res.routeDescription}")
                    append("Playback State: ${res.bufferHealth}")
                }
                b.tvCatDResult.text = catDSummary
                b.btnRunCatD.isEnabled = true
                mgr.historyManager.logDiagnostic("TEST_CAT_D", res.detail)
            }
        }

        b.btnStopCatD.setOnClickListener {
            testMgr.stopSpeakerOutput()
            b.tvCatDResult.text = "Playback stopped by user."
        }

        b.btnRunCatE.setOnClickListener {
            b.btnRunCatE.isEnabled = false
            b.tvCatEResult.text = "Running Experimental Local Acoustic Loopback..."
            lifecycleScope.launch {
                val res = testMgr.testFullDuplex(lifecycleScope) { lvl ->
                    runOnUiThread { b.pbMicLevel.progress = (lvl * 100).toInt().coerceIn(0, 100) }
                }
                catESummary = buildString {
                    appendLine("Result: ${if (res.passed) "PASS" else "FAIL"} (Local Loopback Only)")
                    appendLine("Signal Captured: ${res.signalDetectedInLoopback}")
                    appendLine("AEC Status: ${res.aecStatus}")
                    append("Buffer/Metrics: ${res.bufferHealth}")
                }
                b.tvCatEResult.text = catESummary
                b.btnRunCatE.isEnabled = true
                mgr.historyManager.logDiagnostic("TEST_CAT_E", res.detail)
            }
        }

        b.btnRunCatF.setOnClickListener {
            b.btnRunCatF.isEnabled = false
            b.tvCatFResult.text = "Testing Gemini Live API & WebSocket..."
            lifecycleScope.launch {
                val res = testMgr.runCategoryFGeminiLiveTest()
                catFSummary = buildString {
                    appendLine("Result: ${res.verdict.name}")
                    appendLine("API Configured: ${res.apiConfigured} | WS Connected: ${res.wsConnected}")
                    appendLine("Handshake Latency: ${res.latencyMs} ms")
                    append("Detail: ${res.detail}")
                }
                b.tvCatFResult.text = catFSummary
                b.btnRunCatF.isEnabled = true
                mgr.historyManager.logDiagnostic("TEST_CAT_F", res.detail)
            }
        }

        b.btnExportDashboardReport.setOnClickListener {
            val fullReport = buildFullTechnicalExport()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("ANAS Calling Test Report", fullReport))
            b.tvDashboardExportStatus.text = "Technical Test Results copied to clipboard (${fullReport.length} chars)."
        }

        renderCategoryG()
    }

    private fun renderCategoryG() {
        val c = manager?.testManager?.completeCallChecklist ?: return
        b.tvCatGChecklist.text = buildString {
            appendLine("Overall Real-Call Verdict: ${c.overallVerdict().name} (Requires real call on device)")
            appendLine("1. App Detected: ${c.appDetected.name}")
            appendLine("2. Contact Identified: ${c.contactIdentified.name}")
            appendLine("3. Permission Verified: ${c.permissionVerified.name}")
            appendLine("4. Call Connected: ${c.callConnected.name}")
            appendLine("5. Mic Captured: ${c.micCaptured.name}")
            appendLine("6. Remote Speech Audible: ${c.remoteSpeechAudible.name}")
            appendLine("7. Gemini Understood: ${c.geminiUnderstood.name}")
            appendLine("8. AI Speech Generated: ${c.aiSpeechGenerated.name}")
            appendLine("9. Remote Heard AI: ${c.remoteHeardAi.name}")
            append("10. Stop Verified: ${c.stopVerified.name}")
        }
    }

    private fun buildFullTechnicalExport(): String {
        val mgr = manager ?: return ""
        val health = buildString {
            appendLine("[Category A] $catASummary")
            appendLine("[Category B] $catBSummary")
            appendLine("[Category C] $catCSummary")
            appendLine("[Category D] $catDSummary")
            appendLine("[Category E] $catESummary")
            appendLine("[Category F] $catFSummary")
            appendLine("[Category G] Overall=${mgr.testManager.completeCallChecklist.overallVerdict().name}")
        }
        return mgr.historyManager.buildDiagnosticReportText(health)
    }

    private fun verdict(ok: Boolean): String = if (ok) TestVerdict.PASS.name else TestVerdict.FAIL.name
}
