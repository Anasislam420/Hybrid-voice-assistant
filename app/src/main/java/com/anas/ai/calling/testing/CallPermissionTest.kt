package com.anas.ai.calling.testing

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.anas.ai.automation.AutomationCapabilityChecker
import com.anas.ai.calling.permission.ContactPermissionManager
import com.anas.ai.core.RootStatus
import com.anas.ai.root.RootCapabilityChecker

data class PermissionAuditResult(
    val recordAudioGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val accessibilityConnected: Boolean,
    val notificationListenerConnected: Boolean,
    val batteryOptimizationIgnored: Boolean = false,
    val storedContactsCount: Int = 0,
    val rootStatus: RootStatus = RootStatus.UNKNOWN
) {
    val allCoreGranted: Boolean
        get() = recordAudioGranted && postNotificationsGranted && (accessibilityConnected || notificationListenerConnected)
}

class CallPermissionTest(
    private val context: Context,
    private val permissionManager: ContactPermissionManager? = null,
    private val rootChecker: RootCapabilityChecker? = null
) {
    fun audit(): PermissionAuditResult {
        val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifPerm = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        val a11y = AutomationCapabilityChecker.isAccessibilityConnected()
        val notifListener = AutomationCapabilityChecker.isNotificationListenerConnected()
        val batteryIgnored = try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        } catch (_: Throwable) {
            false
        }
        val storedCount = permissionManager?.listAllContacts()?.size ?: 0
        val rStatus = rootChecker?.status ?: RootStatus.UNKNOWN
        return PermissionAuditResult(
            recordAudioGranted = mic,
            postNotificationsGranted = notifPerm,
            accessibilityConnected = a11y,
            notificationListenerConnected = notifListener,
            batteryOptimizationIgnored = batteryIgnored,
            storedContactsCount = storedCount,
            rootStatus = rStatus
        )
    }
}
