package com.anas.ai.bridge.aurelia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeAureliaBridgeTransport : AureliaBridgeTransport {
    override val connectionState: StateFlow<BridgeConnectionState> = MutableStateFlow(BridgeConnectionState.CONNECTED)
    var protocolVersionToReturn: Int? = 1
    var installed: Boolean = true
    var certSha256: String? = "AA:BB:CC"
    var nextPairingResponse: String? = null
    var nextExecuteResponse: String? = null
    var statusJson: String? = """{"mode":"CONFIRMATION","max_auto_amount":500.0}"""
    var lastPairingRequest: String? = null
    var lastExecuteRequest: String? = null
    var disconnected = false

    override suspend fun getProtocolVersion(): Int? = protocolVersionToReturn

    override suspend fun completePairing(pairingRequestJson: String): String? {
        lastPairingRequest = pairingRequestJson
        return nextPairingResponse
    }

    override suspend fun executeRequest(requestJson: String): String? {
        lastExecuteRequest = requestJson
        return nextExecuteResponse
    }

    override suspend fun getConnectionStatusJson(): String? = statusJson
    override fun getAureliaCertSha256(): String? = certSha256
    override fun isAureliaInstalled(): Boolean = installed
    override fun disconnect() {
        disconnected = true
    }
}

class AureliaBridgeClientTest {

    private lateinit var permManager: AureliaPermissionStateManager
    private lateinit var transport: FakeAureliaBridgeTransport
    private lateinit var client: AureliaBridgeClient

    @Before
    fun setup() {
        permManager = AureliaPermissionStateManager(context = null)
        transport = FakeAureliaBridgeTransport()
        client = AureliaBridgeClient(permManager, transport)
    }

    @Test
    fun testRequestBuilderFormat() {
        val reqId = AureliaRequestBuilder.generateRequestId()
        assertTrue(AureliaRequestBuilder.isValidRequestId(reqId))

        val pairJson = JSONObject(AureliaRequestBuilder.buildPairingRequest("123456", reqId))
        assertEquals(1, pairJson.getInt("protocol_version"))
        assertEquals(reqId, pairJson.getString("request_id"))
        assertEquals("123456", pairJson.getString("pairing_code"))

        val actionJson = JSONObject(
            AureliaRequestBuilder.buildActionRequest("add_expense", "tok_abc", JSONObject().put("amount", 100.0), reqId)
        )
        assertEquals(1, actionJson.getInt("protocol_version"))
        assertEquals("add_expense", actionJson.getString("action"))
        assertEquals("tok_abc", actionJson.getString("pairing_token"))
        assertEquals(100.0, actionJson.getJSONObject("payload").getDouble("amount"), 0.01)
    }

    @Test
    fun testPairingSuccessSavesTokenAndMode() = runBlocking {
        transport.nextPairingResponse = JSONObject()
            .put("protocol_version", 1)
            .put("request_id", "anas_1")
            .put("success", true)
            .put("status", "SUCCESS")
            .put("data", JSONObject()
                .put("pairing_token", "secret_tok_999")
                .put("paired_package", "com.anas.ai")
                .put("mode", "AUTOMATIC")
                .put("max_auto_amount", 1500.0)
                .put("protocol_version", 1))
            .toString()

        val res = client.pairWithCode("654321")
        assertTrue(res.success)
        assertTrue(permManager.isPaired)
        assertEquals("secret_tok_999", permManager.pairingToken)
        assertEquals("AUTOMATIC", permManager.lastKnownMode)
        assertEquals(1500.0, permManager.lastKnownMaxAutoAmount, 0.01)
    }

    @Test
    fun testInvalidPairingCodeRejectedLocally() = runBlocking {
        val res = client.pairWithCode("12ab")
        assertFalse(res.success)
        assertEquals("INVALID_PAIRING_CODE", res.errorCode)
        assertNull(transport.lastPairingRequest)
    }

    @Test
    fun testVersionMismatchReturnsError() = runBlocking {
        permManager.savePairing("tok_123")
        transport.protocolVersionToReturn = 2

        val res = client.execute("get_total_balance")
        assertFalse(res.success)
        assertEquals("VERSION_MISMATCH", res.errorCode)
        assertNull(transport.lastExecuteRequest)
    }

    @Test
    fun testAppNotPairedClearsLocalToken() = runBlocking {
        permManager.savePairing("stale_tok")
        transport.nextExecuteResponse = JSONObject()
            .put("protocol_version", 1)
            .put("request_id", "anas_2")
            .put("success", false)
            .put("status", "ERROR")
            .put("error_code", "APP_NOT_PAIRED")
            .put("message", "Token revoked")
            .toString()

        val res = client.execute("get_wallets")
        assertFalse(res.success)
        assertEquals("APP_NOT_PAIRED", res.errorCode)
        assertFalse(permManager.isPaired)
        assertNull(permManager.pairingToken)
    }

    @Test
    fun testApprovalRequiredAndSyncPendingFormatting() {
        val approvalResp = AureliaResponseParser.parse(
            """{"protocol_version":1,"request_id":"r1","success":false,"status":"APPROVAL_REQUIRED","error_code":"APPROVAL_REQUIRED"}"""
        )
        val approvalMsg = AureliaVoiceResponseHandler.formatResponse("add_expense", approvalResp)
        assertTrue(approvalMsg.contains("APPROVAL_REQUIRED"))
        assertTrue(approvalMsg.contains("সম্পন্ন হয়নি"))

        val syncResp = AureliaResponseParser.parse(
            """{"protocol_version":1,"request_id":"r2","success":true,"status":"SYNC_PENDING","error_code":"SYNC_PENDING"}"""
        )
        val syncMsg = AureliaVoiceResponseHandler.formatResponse("add_expense", syncResp)
        assertTrue(syncMsg.contains("SYNC_PENDING"))
        assertTrue(syncMsg.contains("অফলাইন"))
    }

    @Test
    fun testUnpairAndDisconnect() {
        permManager.savePairing("tok_1")
        client.unpairAndDisconnect()
        assertFalse(permManager.isPaired)
        assertTrue(transport.disconnected)
    }
}
