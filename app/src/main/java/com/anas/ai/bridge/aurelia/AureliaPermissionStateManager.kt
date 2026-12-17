package com.anas.ai.bridge.aurelia

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest

/**
 * Securely persists AURELIA pairing credentials (pairing_token, mode, max_auto_amount,
 * and SHA-256 certificate fingerprints) using Android Keystore-backed AES-256-GCM.
 * Falls back to in-memory storage when Context is null (for JVM unit tests).
 */
class AureliaPermissionStateManager(private val context: Context? = null) {

    private var memToken: String? = null
    private var memMode: String = AureliaBridgeContract.MODE_CONFIRMATION
    private var memMaxAutoAmount: Double = 0.0
    private var memPairedCert: String? = null
    private var memPinnedCert: String? = null

    private val prefs: SharedPreferences? by lazy {
        val ctx = context ?: return@lazy null
        try {
            val masterKey = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                ctx,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            null
        }
    }

    var pairingToken: String?
        get() = prefs?.getString(KEY_PAIRING_TOKEN, null) ?: memToken
        private set(value) {
            memToken = value
            prefs?.edit()?.apply {
                if (value == null) remove(KEY_PAIRING_TOKEN) else putString(KEY_PAIRING_TOKEN, value)
            }?.apply()
        }

    val isPaired: Boolean
        get() = !pairingToken.isNullOrBlank()

    var lastKnownMode: String
        get() = prefs?.getString(KEY_MODE, AureliaBridgeContract.MODE_CONFIRMATION) ?: memMode
        private set(value) {
            memMode = value
            prefs?.edit()?.putString(KEY_MODE, value)?.apply()
        }

    var lastKnownMaxAutoAmount: Double
        get() {
            val p = prefs ?: return memMaxAutoAmount
            return java.lang.Double.longBitsToDouble(p.getLong(KEY_MAX_AUTO_AMOUNT, java.lang.Double.doubleToRawLongBits(0.0)))
        }
        private set(value) {
            memMaxAutoAmount = value
            prefs?.edit()?.putLong(KEY_MAX_AUTO_AMOUNT, java.lang.Double.doubleToRawLongBits(value))?.apply()
        }

    var pairedAureliaCertSha256: String?
        get() = prefs?.getString(KEY_PAIRED_CERT, null) ?: memPairedCert
        private set(value) {
            memPairedCert = value
            prefs?.edit()?.apply {
                if (value == null) remove(KEY_PAIRED_CERT) else putString(KEY_PAIRED_CERT, value)
            }?.apply()
        }

    var pinnedAureliaCertSha256: String?
        get() = prefs?.getString(KEY_PINNED_CERT, null) ?: memPinnedCert
        set(value) {
            memPinnedCert = value?.trim()?.uppercase()
            prefs?.edit()?.apply {
                if (memPinnedCert.isNullOrBlank()) remove(KEY_PINNED_CERT) else putString(KEY_PINNED_CERT, memPinnedCert)
            }?.apply()
        }

    fun savePairing(
        token: String,
        mode: String = AureliaBridgeContract.MODE_CONFIRMATION,
        maxAutoAmount: Double = 0.0,
        aureliaCertSha256: String? = null
    ) {
        pairingToken = token
        lastKnownMode = mode.ifBlank { AureliaBridgeContract.MODE_CONFIRMATION }
        lastKnownMaxAutoAmount = maxAutoAmount
        if (!aureliaCertSha256.isNullOrBlank()) {
            pairedAureliaCertSha256 = aureliaCertSha256.uppercase()
        }
    }

    fun updateStatusFromServer(mode: String?, maxAutoAmount: Double?) {
        if (!mode.isNullOrBlank()) {
            lastKnownMode = mode
        }
        if (maxAutoAmount != null) {
            lastKnownMaxAutoAmount = maxAutoAmount
        }
    }

    fun clearPairing() {
        pairingToken = null
        lastKnownMode = AureliaBridgeContract.MODE_CONFIRMATION
        lastKnownMaxAutoAmount = 0.0
        pairedAureliaCertSha256 = null
    }

    companion object {
        private const val PREFS_NAME = "anas_aurelia_bridge_secure"
        private const val KEY_PAIRING_TOKEN = "pairing_token"
        private const val KEY_MODE = "last_known_mode"
        private const val KEY_MAX_AUTO_AMOUNT = "last_known_max_auto_amount"
        private const val KEY_PAIRED_CERT = "paired_aurelia_cert_sha256"
        private const val KEY_PINNED_CERT = "pinned_aurelia_cert_sha256"

        fun getOwnSigningCertSha256(context: Context): String? =
            getPackageSigningCertSha256(context, context.packageName)

        @Suppress("DEPRECATION")
        fun getPackageSigningCertSha256(context: Context, packageName: String): String? {
            return try {
                val pm = context.packageManager
                val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    val signingInfo = info.signingInfo ?: return null
                    if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
                } else {
                    val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                    info.signatures
                }
                val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
                val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
                digest.joinToString(":") { "%02X".format(it) }
            } catch (_: Throwable) {
                null
            }
        }
    }
}
