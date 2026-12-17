package com.anas.ai.bridge.aurelia

import org.json.JSONObject
import java.util.UUID

object AureliaRequestBuilder {

    private val REQUEST_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,128}$")

    fun generateRequestId(): String {
        val raw = "anas_" + UUID.randomUUID().toString().replace("-", "_")
        return raw.take(128)
    }

    fun isValidRequestId(requestId: String): Boolean = REQUEST_ID_REGEX.matches(requestId)

    fun buildPairingRequest(
        pairingCode: String,
        requestId: String = generateRequestId()
    ): String {
        val safeId = if (isValidRequestId(requestId)) requestId else generateRequestId()
        return JSONObject()
            .put("protocol_version", AureliaBridgeContract.PROTOCOL_VERSION)
            .put("request_id", safeId)
            .put("pairing_code", pairingCode.trim())
            .toString()
    }

    fun buildActionRequest(
        action: String,
        pairingToken: String,
        payload: JSONObject = JSONObject(),
        requestId: String = generateRequestId()
    ): String {
        val safeId = if (isValidRequestId(requestId)) requestId else generateRequestId()
        return JSONObject()
            .put("protocol_version", AureliaBridgeContract.PROTOCOL_VERSION)
            .put("request_id", safeId)
            .put("action", action)
            .put("pairing_token", pairingToken)
            .put("payload", payload)
            .toString()
    }
}

object AureliaResponseParser {

    fun parse(responseJson: String?): AureliaResponse {
        if (responseJson.isNullOrBlank()) {
            return AureliaResponse(
                success = false,
                status = "TIMEOUT_OR_EMPTY",
                errorCode = "EMPTY_RESPONSE",
                message = "No response received from Aurelia."
            )
        }
        return try {
            val obj = JSONObject(responseJson)
            val errorCode = if (obj.isNull("error_code")) null else obj.optString("error_code").takeIf { it.isNotBlank() }
            val data = obj.optJSONObject("data")
            AureliaResponse(
                protocolVersion = obj.optInt("protocol_version", AureliaBridgeContract.PROTOCOL_VERSION),
                requestId = obj.optString("request_id", ""),
                success = obj.optBoolean("success", false),
                status = obj.optString("status", if (obj.optBoolean("success", false)) "SUCCESS" else "ERROR"),
                errorCode = errorCode,
                data = data,
                message = obj.optString("message", "")
            )
        } catch (e: Exception) {
            AureliaResponse(
                success = false,
                status = "PARSE_ERROR",
                errorCode = "INVALID_JSON",
                message = e.message ?: "Failed to parse Aurelia response JSON."
            )
        }
    }
}
