package com.anas.ai.calling.testing

import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.gemini.GeminiKeyValidator
import com.anas.ai.gemini.KeyValidation
import com.anas.ai.voice.LiveEvent
import com.anas.ai.voice.VoiceEngineAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray

data class GeminiLiveSelfTestResult(
    val verdict: TestVerdict,
    val apiConfigured: Boolean,
    val wsConnected: Boolean,
    val latencyMs: Long,
    val detail: String
)

data class CompleteCallChecklist(
    var appDetected: TestVerdict = TestVerdict.NOT_TESTED,
    var contactIdentified: TestVerdict = TestVerdict.NOT_TESTED,
    var permissionVerified: TestVerdict = TestVerdict.NOT_TESTED,
    var callConnected: TestVerdict = TestVerdict.NOT_TESTED,
    var micCaptured: TestVerdict = TestVerdict.NOT_TESTED,
    var remoteSpeechAudible: TestVerdict = TestVerdict.NOT_TESTED,
    var geminiUnderstood: TestVerdict = TestVerdict.NOT_TESTED,
    var aiSpeechGenerated: TestVerdict = TestVerdict.NOT_TESTED,
    var remoteHeardAi: TestVerdict = TestVerdict.NOT_TESTED,
    var stopVerified: TestVerdict = TestVerdict.NOT_TESTED
) {
    fun overallVerdict(): TestVerdict {
        val all = listOf(
            appDetected, contactIdentified, permissionVerified, callConnected,
            micCaptured, remoteSpeechAudible, geminiUnderstood, aiSpeechGenerated,
            remoteHeardAi, stopVerified
        )
        return when {
            all.any { it == TestVerdict.FAIL } -> TestVerdict.FAIL
            all.all { it == TestVerdict.PASS } -> TestVerdict.PASS
            else -> TestVerdict.NOT_TESTED
        }
    }
}

class CallingAgentTestManager(
    val loopbackTest: AudioLoopbackTest,
    val detectionTest: CallDetectionTest,
    val permissionTest: CallPermissionTest,
    val diagnosticController: CallDiagnosticController,
    private val http: OkHttpClient? = null,
    private val keyStore: SecureKeyStore? = null
) {
    val completeCallChecklist = CompleteCallChecklist()

    fun runCategoryADetectionTests(): CategoryATestReport = detectionTest.runCategoryATests()

    fun runCategoryBPermissionAudit(): PermissionAuditResult = permissionTest.audit()

    suspend fun testAudioCapture(
        scope: CoroutineScope,
        onLiveLevel: (Float) -> Unit = {}
    ): AudioTestResult = loopbackTest.runMicCaptureTest(scope, onLiveLevel)

    suspend fun testSpeakerOutput(): AudioTestResult = loopbackTest.runSpeakerOutputTest()

    fun stopSpeakerOutput() = loopbackTest.stopPlayback()

    suspend fun testFullDuplex(
        scope: CoroutineScope,
        onLiveLevel: (Float) -> Unit = {}
    ): AudioTestResult = loopbackTest.runExperimentalAcousticLoopback(scope, onLiveLevel)

    suspend fun runCategoryFGeminiLiveTest(): GeminiLiveSelfTestResult = withContext(Dispatchers.IO) {
        val store = keyStore
        val clientHttp = http
        if (store == null || clientHttp == null) {
            return@withContext GeminiLiveSelfTestResult(
                TestVerdict.NOT_TESTED, false, false, 0L, "HTTP/KeyStore unavailable"
            )
        }
        val key = store.apiKey
        if (key.isNullOrBlank()) {
            return@withContext GeminiLiveSelfTestResult(
                TestVerdict.FAIL, false, false, 0L, "Gemini API Key missing in Settings"
            )
        }

        val t0 = System.currentTimeMillis()
        val keyCheck = GeminiKeyValidator.validate(clientHttp, key, store.model)
        if (keyCheck is KeyValidation.Invalid || keyCheck is KeyValidation.NetworkError) {
            return@withContext GeminiLiveSelfTestResult(
                TestVerdict.FAIL, true, false, System.currentTimeMillis() - t0,
                "API validation failed: $keyCheck"
            )
        }

        val liveClient = VoiceEngineAdapter(clientHttp)
        val tWsStart = System.currentTimeMillis()
        var connected = false
        var errNote = ""
        liveClient.connect(
            apiKey = key,
            model = store.model,
            systemPrompt = "You are ANAS AI testing connection. Reply briefly if prompted.",
            tools = JSONArray(),
            voiceName = store.personality.voice
        )

        val ev = withTimeoutOrNull(8_000L) {
            liveClient.events.first { it is LiveEvent.Connected || it is LiveEvent.Closed }
        }
        val latency = System.currentTimeMillis() - tWsStart
        if (ev is LiveEvent.Connected) {
            connected = true
        } else if (ev is LiveEvent.Closed) {
            errNote = "Closed (${ev.code}): ${ev.reason}"
        } else {
            errNote = "WebSocket handshake timed out (8s)"
        }
        liveClient.close()

        GeminiLiveSelfTestResult(
            verdict = if (connected) TestVerdict.PASS else TestVerdict.FAIL,
            apiConfigured = true,
            wsConnected = connected,
            latencyMs = latency,
            detail = if (connected) "Handshake PASSED in ${latency}ms (Model: ${store.model})" else errNote
        )
    }

    fun getHealthSnapshot(geminiStatus: String): CallingAgentHealthSnapshot = diagnosticController.snapshot(geminiStatus)
}
