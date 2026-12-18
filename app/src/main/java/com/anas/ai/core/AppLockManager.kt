package com.anas.ai.core

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest

/**
 * অ্যাপ প্রাইভেসি লক (PIN ও বায়োমেট্রিক প্রেফারেন্স স্টোর)।
 * PIN সরাসরি প্লেইন টেক্সটে না রেখে SHA-256 হ্যাশ আকারে সংরক্ষণ করে।
 */
class AppLockManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("anas_privacy_lock", Context.MODE_PRIVATE)

    var isLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var isBiometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC, true)
        set(value) = prefs.edit().putBoolean(KEY_BIOMETRIC, value).apply()

    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun setPin(rawPin: String): Boolean {
        val clean = rawPin.trim()
        if (clean.length !in 4..8 || !clean.all { it.isDigit() }) return false
        prefs.edit()
            .putString(KEY_PIN_HASH, sha256(clean))
            .putBoolean(KEY_ENABLED, true)
            .apply()
        return true
    }

    fun verifyPin(rawPin: String): Boolean {
        val saved = prefs.getString(KEY_PIN_HASH, null) ?: return true
        return saved == sha256(rawPin.trim())
    }

    fun clearLock() {
        prefs.edit()
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_ENABLED, false)
            .apply()
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest("anas_lock:$value".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val KEY_ENABLED = "lock_enabled"
        private const val KEY_BIOMETRIC = "lock_biometric"
        private const val KEY_PIN_HASH = "lock_pin_hash"
    }
}
