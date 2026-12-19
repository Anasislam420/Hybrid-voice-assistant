package com.anas.ai.access

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * শেষ সফল সার্ভার যাচাইয়ের অবস্থা এনক্রিপ্টেড প্রেফারেন্সে (EncryptedSharedPreferences) সংরক্ষণ করে।
 * ৭ দিনের অফলাইন মেয়াদ ও ঘড়ি পেছানো প্রতিরোধে wall clock + elapsedRealtime উভয়ই রাখে।
 */
class AccessStateCache(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    var consentAccepted: Boolean
        get() = prefs.getBoolean(KEY_CONSENT_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT_ACCEPTED, value).apply()

    var analyticsOptIn: Boolean
        get() = prefs.getBoolean(KEY_ANALYTICS_OPT_IN, true)
        set(value) = prefs.edit().putBoolean(KEY_ANALYTICS_OPT_IN, value).apply()

    fun saveServerState(
        uid: String,
        config: AppConfig,
        userBlocked: Boolean,
        blockedReason: String,
        nowWallMs: Long,
        nowElapsedMs: Long
    ) {
        prefs.edit()
            .putString(KEY_UID, uid)
            .putBoolean(KEY_APP_ENABLED, config.appEnabled)
            .putInt(KEY_MIN_VERSION_CODE, config.minVersionCode)
            .putString(KEY_MAINTENANCE_MSG, config.maintenanceMessage)
            .putString(KEY_UPDATE_URL, config.updateUrl)
            .putString(KEY_ANNOUNCEMENT, config.announcement)
            .putBoolean(KEY_SIGN_IN_REQUIRED, config.signInRequired)
            .putBoolean(KEY_USER_BLOCKED, userBlocked)
            .putString(KEY_BLOCKED_REASON, blockedReason)
            .putLong(KEY_CACHED_WALL_MS, nowWallMs)
            .putLong(KEY_CACHED_ELAPSED_MS, nowElapsedMs)
            .putLong(KEY_LAST_OBSERVED_WALL_MS, nowWallMs)
            .putBoolean(KEY_HAS_SERVER_CHECK, true)
            .apply()
    }

    fun recordObservedWallClock(nowWallMs: Long) {
        val prev = prefs.getLong(KEY_LAST_OBSERVED_WALL_MS, 0L)
        if (nowWallMs > prev) {
            prefs.edit().putLong(KEY_LAST_OBSERVED_WALL_MS, nowWallMs).apply()
        }
    }

    fun loadSnapshot(): CachedAccessSnapshot {
        val hasServer = prefs.getBoolean(KEY_HAS_SERVER_CHECK, false)
        val config = AppConfig(
            appEnabled = prefs.getBoolean(KEY_APP_ENABLED, true),
            minVersionCode = prefs.getInt(KEY_MIN_VERSION_CODE, 0),
            maintenanceMessage = prefs.getString(KEY_MAINTENANCE_MSG, "").orEmpty(),
            updateUrl = prefs.getString(KEY_UPDATE_URL, "").orEmpty(),
            announcement = prefs.getString(KEY_ANNOUNCEMENT, "").orEmpty(),
            signInRequired = prefs.getBoolean(KEY_SIGN_IN_REQUIRED, true)
        )
        return CachedAccessSnapshot(
            uid = prefs.getString(KEY_UID, "").orEmpty(),
            config = config,
            userBlocked = prefs.getBoolean(KEY_USER_BLOCKED, false),
            blockedReason = prefs.getString(KEY_BLOCKED_REASON, "").orEmpty(),
            cachedWallMs = prefs.getLong(KEY_CACHED_WALL_MS, 0L),
            cachedElapsedMs = prefs.getLong(KEY_CACHED_ELAPSED_MS, -1L),
            lastObservedWallMs = prefs.getLong(KEY_LAST_OBSERVED_WALL_MS, 0L),
            hasServerCheck = hasServer
        )
    }

    fun clearUserCache() {
        prefs.edit()
            .remove(KEY_UID)
            .remove(KEY_USER_BLOCKED)
            .remove(KEY_BLOCKED_REASON)
            .remove(KEY_CACHED_WALL_MS)
            .remove(KEY_CACHED_ELAPSED_MS)
            .remove(KEY_LAST_OBSERVED_WALL_MS)
            .putBoolean(KEY_HAS_SERVER_CHECK, false)
            .apply()
    }

    companion object {
        private const val PREF_FILE = "anas_access_cache_enc"
        private const val KEY_CONSENT_ACCEPTED = "consent_accepted"
        private const val KEY_ANALYTICS_OPT_IN = "analytics_opt_in"
        private const val KEY_UID = "cached_uid"
        private const val KEY_APP_ENABLED = "cfg_app_enabled"
        private const val KEY_MIN_VERSION_CODE = "cfg_min_version_code"
        private const val KEY_MAINTENANCE_MSG = "cfg_maintenance_msg"
        private const val KEY_UPDATE_URL = "cfg_update_url"
        private const val KEY_ANNOUNCEMENT = "cfg_announcement"
        private const val KEY_SIGN_IN_REQUIRED = "cfg_sign_in_required"
        private const val KEY_USER_BLOCKED = "user_blocked"
        private const val KEY_BLOCKED_REASON = "blocked_reason"
        private const val KEY_CACHED_WALL_MS = "cached_wall_ms"
        private const val KEY_CACHED_ELAPSED_MS = "cached_elapsed_ms"
        private const val KEY_LAST_OBSERVED_WALL_MS = "last_observed_wall_ms"
        private const val KEY_HAS_SERVER_CHECK = "has_server_check"

        private fun createEncryptedPrefs(context: Context): SharedPreferences = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            context.getSharedPreferences(PREF_FILE + "_fb", Context.MODE_PRIVATE)
        }
    }
}
