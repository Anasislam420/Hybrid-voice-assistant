package com.anas.ai.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DeviceStatusSnapshot(
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val networkLabel: String,
    val networkWeakOrOffline: Boolean,
    val timeFormatted: String,
    val dayPeriodBn: String
) {
    fun toPromptContextLine(): String {
        val parts = mutableListOf("সময়: $timeFormatted ($dayPeriodBn)")
        if (batteryPercent != null && batteryPercent in 0..100) {
            val chargeText = if (isCharging) "চার্জ হচ্ছে" else "চার্জে নেই"
            parts += "ডিভাইস ব্যাটারি: $batteryPercent% ($chargeText)"
        }
        parts += "নেটওয়ার্ক: $networkLabel"
        return parts.joinToString(" | ")
    }

    fun toIdleCheckInNote(): String = buildString {
        append("সময়: ").append(timeFormatted).append(" (").append(dayPeriodBn).append(")।")
        if (batteryPercent != null && batteryPercent in 0..100) {
            append(" ব্যাটারি: ").append(batteryPercent).append("%")
            append(if (isCharging) " (চার্জে যুক্ত)।" else if (batteryPercent <= 20) " (ব্যাটারি কম!)।" else "।")
        }
        append(" নেটওয়ার্ক: ").append(networkLabel).append("।")
    }
}

/**
 * রিয়েল-টাইম ফোন স্ট্যাটাস প্রোভাইডার: ব্যাটারি %, চার্জিং, নেটওয়ার্ক ও দিনের সময় সংগ্রহ করে।
 */
object DeviceStatusProvider {

    fun capture(context: Context): DeviceStatusSnapshot {
        val now = Date()
        val cal = Calendar.getInstance().apply { time = now }
        val hour24 = cal.get(Calendar.HOUR_OF_DAY)
        val timeFormatted = SimpleDateFormat("HH:mm", Locale.US).format(now)
        val dayPeriod = resolveDayPeriodBn(hour24)

        var batteryPct: Int? = null
        var isCharging = false
        try {
            val bm = context.getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (pct in 0..100) batteryPct = pct
        } catch (_: Throwable) {}

        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                if (batteryPct == null) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    if (level >= 0 && scale > 0) {
                        batteryPct = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
                    }
                }
            }
        } catch (_: Throwable) {}

        val (netLabel, netWeak) = readNetworkStatus(context)
        return DeviceStatusSnapshot(
            batteryPercent = batteryPct,
            isCharging = isCharging,
            networkLabel = netLabel,
            networkWeakOrOffline = netWeak,
            timeFormatted = timeFormatted,
            dayPeriodBn = dayPeriod
        )
    }

    private fun readNetworkStatus(context: Context): Pair<String, Boolean> {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
                ?: return "অজানা" to false
            val active = cm.activeNetwork ?: return "অফলাইন (সংযোগ বিচ্ছিন্ন)" to true
            val caps = cm.getNetworkCapabilities(active) ?: return "অফলাইন (সংযোগ বিচ্ছিন্ন)" to true
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (!hasInternet) return "অফলাইন (ইন্টারনেট নেই)" to true

            val downKbps = caps.linkDownstreamBandwidthKbps
            val quality = when {
                downKbps in 1..1500 -> "দুর্বল সংযোগ"
                else -> "ভালো সংযোগ"
            }
            val typeName = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "নেটওয়ার্ক"
            }
            val weak = downKbps in 1..1500
            "$typeName ($quality)" to weak
        } catch (_: Throwable) {
            "সক্রিয়" to false
        }
    }

    fun resolveDayPeriodBn(hour24: Int): String = when (hour24) {
        in 4..5 -> "ভোর"
        in 6..11 -> "সকাল"
        in 12..15 -> "দুপুর"
        in 16..17 -> "বিকাল"
        in 18..19 -> "সন্ধ্যা"
        in 20..23 -> "রাত"
        else -> "গভীর রাত"
    }
}
