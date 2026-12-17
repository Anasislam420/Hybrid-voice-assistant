package com.anas.ai.bridge.aurelia

import com.example.bridge.IAureliaBridgeCallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Abstraction over the AIDL bridge so AureliaBridgeClient can be unit-tested on JVM
 * without requiring an Android Binder IPC peer.
 */
interface AureliaBridgeTransport {
    val connectionState: StateFlow<BridgeConnectionState>
    suspend fun getProtocolVersion(): Int?
    suspend fun completePairing(pairingRequestJson: String): String?
    suspend fun executeRequest(requestJson: String): String?
    suspend fun getConnectionStatusJson(): String?
    fun getAureliaCertSha256(): String?
    fun isAureliaInstalled(): Boolean
    fun disconnect()
}

class AidlBridgeTransport(
    private val connectionManager: AureliaConnectionManager
) : AureliaBridgeTransport {

    override val connectionState: StateFlow<BridgeConnectionState> = connectionManager.connectionState

    override suspend fun getProtocolVersion(): Int? = withContext(Dispatchers.IO) {
        val svc = connectionManager.ensureConnected() ?: return@withContext null
        try {
            svc.protocolVersion
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun completePairing(pairingRequestJson: String): String? = withContext(Dispatchers.IO) {
        val svc = connectionManager.ensureConnected() ?: return@withContext null
        val deferred = CompletableDeferred<String?>()
        val cb = object : IAureliaBridgeCallback.Stub() {
            override fun onResult(responseJson: String?) {
                deferred.complete(responseJson)
            }
        }
        try {
            svc.completePairing(pairingRequestJson, cb)
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun executeRequest(requestJson: String): String? = withContext(Dispatchers.IO) {
        val svc = connectionManager.ensureConnected() ?: return@withContext null
        val deferred = CompletableDeferred<String?>()
        val cb = object : IAureliaBridgeCallback.Stub() {
            override fun onResult(responseJson: String?) {
                deferred.complete(responseJson)
            }
        }
        try {
            svc.executeRequest(requestJson, cb)
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun getConnectionStatusJson(): String? = withContext(Dispatchers.IO) {
        val svc = connectionManager.ensureConnected() ?: return@withContext null
        try {
            svc.connectionStatusJson
        } catch (_: Throwable) {
            null
        }
    }

    override fun getAureliaCertSha256(): String? = connectionManager.getVerifiedAureliaCertSha256()

    override fun isAureliaInstalled(): Boolean = connectionManager.isAureliaInstalled()

    override fun disconnect() = connectionManager.disconnect()

    companion object {
        private const val REQUEST_TIMEOUT_MS = 15_000L
    }
}

/**
 * High-level client for ANAS AI <-> AURELIA AIDL Hybrid Bridge v1.
 */
class AureliaBridgeClient(
    private val permissionManager: AureliaPermissionStateManager,
    private val transport: AureliaBridgeTransport
) {
    val connectionState: StateFlow<BridgeConnectionState> = transport.connectionState

    private val _isPairedFlow = MutableStateFlow(permissionManager.isPaired)
    val isPairedFlow: StateFlow<Boolean> = _isPairedFlow.asStateFlow()

    fun isAureliaInstalled(): Boolean = transport.isAureliaInstalled()

    suspend fun pairWithCode(code: String): AureliaResponse = withContext(Dispatchers.IO) {
        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            return@withContext AureliaResponse(
                success = false,
                status = "INVALID_INPUT",
                errorCode = "INVALID_PAIRING_CODE",
                message = "Pairing code must be a 6-digit number."
            )
        }

        val version = transport.getProtocolVersion()
        if (version == null) {
            return@withContext AureliaResponse(
                success = false,
                status = "CONNECTION_FAILED",
                errorCode = "BRIDGE_UNAVAILABLE",
                message = "Could not connect to Aurelia bridge service."
            )
        }
        if (version != AureliaBridgeContract.PROTOCOL_VERSION) {
            return@withContext AureliaResponse(
                protocolVersion = version,
                success = false,
                status = "VERSION_MISMATCH",
                errorCode = "VERSION_MISMATCH",
                message = "Incompatible Aurelia bridge protocol version: $version"
            )
        }

        val reqId = AureliaRequestBuilder.generateRequestId()
        val reqJson = AureliaRequestBuilder.buildPairingRequest(cleanCode, reqId)
        val raw = transport.completePairing(reqJson)
        val parsed = AureliaResponseParser.parse(raw)

        if (parsed.success && parsed.data != null) {
            val token = parsed.data.optString("pairing_token", "")
            if (token.isNotBlank()) {
                val mode = parsed.data.optString("mode", AureliaBridgeContract.MODE_CONFIRMATION)
                val maxAuto = parsed.data.optDouble("max_auto_amount", 0.0)
                val cert = transport.getAureliaCertSha256()
                permissionManager.savePairing(token, mode, maxAuto, cert)
                _isPairedFlow.value = true
            }
        }
        parsed
    }

    suspend fun execute(
        action: String,
        payload: JSONObject = JSONObject(),
        requestId: String? = null
    ): AureliaResponse = withContext(Dispatchers.IO) {
        if (action !in AureliaBridgeContract.ALLOWED_ACTIONS) {
            return@withContext AureliaResponse(
                success = false,
                status = "INVALID_ACTION",
                errorCode = "UNSUPPORTED_ACTION",
                message = "Action '$action' is not in AURELIA v1 allowlist."
            )
        }

        val token = permissionManager.pairingToken
        if (token.isNullOrBlank()) {
            _isPairedFlow.value = false
            return@withContext AureliaResponse(
                success = false,
                status = "APP_NOT_PAIRED",
                errorCode = "APP_NOT_PAIRED",
                message = "ANAS AI is not paired with Aurelia yet."
            )
        }

        val version = transport.getProtocolVersion()
        if (version == null) {
            return@withContext AureliaResponse(
                success = false,
                status = "CONNECTION_FAILED",
                errorCode = "BRIDGE_UNAVAILABLE",
                message = "Could not connect to Aurelia bridge service."
            )
        }
        if (version != AureliaBridgeContract.PROTOCOL_VERSION) {
            return@withContext AureliaResponse(
                protocolVersion = version,
                success = false,
                status = "VERSION_MISMATCH",
                errorCode = "VERSION_MISMATCH",
                message = "Incompatible Aurelia bridge protocol version: $version"
            )
        }

        val safeReqId = requestId ?: AureliaRequestBuilder.generateRequestId()
        val reqJson = AureliaRequestBuilder.buildActionRequest(action, token, payload, safeReqId)
        val raw = transport.executeRequest(reqJson)
        val parsed = AureliaResponseParser.parse(raw)

        if (parsed.errorCode == "APP_NOT_PAIRED" || parsed.errorCode == "PERMISSION_DENIED") {
            permissionManager.clearPairing()
            _isPairedFlow.value = false
        } else if (parsed.success && parsed.data != null && parsed.data.has("mode")) {
            val mode = parsed.data.optString("mode", permissionManager.lastKnownMode)
            val maxAuto = if (parsed.data.has("max_auto_amount")) parsed.data.optDouble("max_auto_amount") else null
            permissionManager.updateStatusFromServer(mode, maxAuto)
        }

        parsed
    }

    suspend fun fetchConnectionStatus(): JSONObject? = withContext(Dispatchers.IO) {
        val raw = transport.getConnectionStatusJson() ?: return@withContext null
        try {
            val obj = JSONObject(raw)
            val mode = if (obj.has("mode")) obj.optString("mode") else null
            val maxAuto = if (obj.has("max_auto_amount")) obj.optDouble("max_auto_amount") else null
            permissionManager.updateStatusFromServer(mode, maxAuto)
            obj
        } catch (_: Throwable) {
            null
        }
    }

    fun unpairAndDisconnect() {
        permissionManager.clearPairing()
        _isPairedFlow.value = false
        transport.disconnect()
    }
}
