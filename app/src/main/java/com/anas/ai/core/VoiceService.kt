package com.anas.ai.core

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.ui.MainActivity

/**
 * পারসিস্টেন্ট ফোরগ্রাউন্ড সার্ভিস (microphone|dataSync + WakeLock),
 * যাতে ব্যাকগ্রাউন্ডেও রিয়েল-টাইম ভয়েস সেশন সচল থাকে ও Dead Mic হলে রিস্টার্ট করা যায়।
 */
class VoiceService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            manuallyStopped = true
            isDeafStandby = false
            cancelStandbyReviveAlarm(applicationContext)
            releaseAllWakeLocks()
            val engine = (application as AnasApp).engine
            engine.disableWakeWordListening(persist = true)
            engine.stopSession()
            engine.flushChatOnServiceStop()
            stopSelf()
            return START_NOT_STICKY
        }

        if (action != ACTION_ENSURE_STANDBY && action != ACTION_BOOT_STANDBY) {
            manuallyStopped = false
        }

        val engine = (application as AnasApp).engine
        // Android 12-15-এ ForegroundServiceDidNotStartInTimeException এড়াতে অবিলম্বে ServiceCompat.startForeground() কল
        startForegroundCompat(engine)

        when (action) {
            ACTION_TOGGLE_MUTE -> {
                val muted = engine.toggleMicMute()
                isDeafStandby = muted
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        this,
                        if (muted) "মাইক্রোফোন মিউট করা হয়েছে" else getString(R.string.notif_text),
                        muted
                    )
                )
            }
            ACTION_REARM_MIC -> {
                isDeafStandby = false
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DEAD_MIC_NOTIF_ID)
                engine.rearmMic()
                if (engine.store.wakeWordEnabled &&
                    engine.wakeWordState.value != com.anas.ai.wakeword.WakeWordSessionState.LISTENING
                ) {
                    engine.enableWakeWordListening(persist = false)
                }
                refreshNotification(this)
            }
            ACTION_ENSURE_STANDBY, ACTION_BOOT_STANDBY -> {
                if (!manuallyStopped && engine.store.wakeWordEnabled) {
                    val started = runCatching {
                        if (engine.wakeWordState.value != com.anas.ai.wakeword.WakeWordSessionState.LISTENING) {
                            engine.enableWakeWordListening(persist = false)
                        } else true
                    }.getOrDefault(false)
                    isDeafStandby = !started
                    Log.d(TAG, "$action handled | wakeState=${engine.wakeWordState.value}, deafStandby=$isDeafStandby")
                    refreshNotification(this)
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val engine = (application as? AnasApp)?.engine
        val wakeEnabled = engine?.store?.wakeWordEnabled == true
        if (wakeEnabled && !manuallyStopped) {
            scheduleStandbyReviveAlarm(applicationContext)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun resolveGrantedFgsTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        return types
    }

    private fun startForegroundCompat(engine: AssistantEngine) {
        acquireWakeLock()
        createChannel(this)
        val isMuted = engine.isMicMuted.value
        val n = buildNotification(this, statusTextForEngine(this, engine, isMuted), isMuted)
        val grantedTypes = resolveGrantedFgsTypes()
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, n, grantedTypes)
        } catch (se: SecurityException) {
            Log.w(TAG, "FGS type restricted from background; falling back to DATA_SYNC: ${se.message}")
            isDeafStandby = true
            val safeFallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIF_ID, n, safeFallback)
        }
    }

    override fun onDestroy() {
        runCatching { (application as? AnasApp)?.engine?.flushChatOnServiceStop() }
        releaseAllWakeLocks()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "anas:session").apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L) // সর্বোচ্চ ১ ঘণ্টার নিরাপদ টাইমআউট
            }
        } catch (_: Throwable) {}
    }

    private fun acquireProximityWakeLockInternal() {
        try {
            if (proximityWakeLock?.isHeld == true) return
            val pm = getSystemService(PowerManager::class.java) ?: return
            if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
            proximityWakeLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "anas:proximity").apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L)
            }
        } catch (_: Throwable) {}
    }

    private fun releaseProximityWakeLockInternal() {
        try {
            if (proximityWakeLock?.isHeld == true) proximityWakeLock?.release()
        } catch (_: Throwable) {}
        proximityWakeLock = null
    }

    private fun releaseAllWakeLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {}
        wakeLock = null
        releaseProximityWakeLockInternal()
    }

    companion object {
        private const val TAG = "VoiceService"
        private const val CHANNEL = "voice_session"
        private const val DEAD_MIC_CHANNEL = "dead_mic_alert"
        private const val NOTIF_ID = 42
        private const val DEAD_MIC_NOTIF_ID = 43
        private const val BOOT_READY_NOTIF_ID = 44
        private const val REQ_ENSURE_STANDBY = 45
        private const val ACTION_STOP = "com.anas.ai.STOP"
        private const val ACTION_TOGGLE_MUTE = "com.anas.ai.TOGGLE_MUTE"
        const val ACTION_REARM_MIC = "com.anas.ai.REARM_MIC"
        const val ACTION_ENSURE_STANDBY = "com.anas.ai.ACTION_ENSURE_STANDBY"
        const val ACTION_BOOT_STANDBY = "com.anas.ai.ACTION_BOOT_STANDBY"

        @Volatile
        private var manuallyStopped = false

        @Volatile
        var isDeafStandby: Boolean = false
            internal set

        fun start(ctx: Context) {
            manuallyStopped = false
            isDeafStandby = false
            cancelStandbyReviveAlarm(ctx)
            ContextCompat.startForegroundService(ctx, Intent(ctx, VoiceService::class.java))
        }

        fun stop(ctx: Context) {
            manuallyStopped = true
            isDeafStandby = false
            cancelStandbyReviveAlarm(ctx)
            ctx.stopService(Intent(ctx, VoiceService::class.java))
        }

        private fun buildStandbyRevivePendingIntent(ctx: Context): PendingIntent {
            val appCtx = ctx.applicationContext
            val reviveIntent = Intent(appCtx, VoiceService::class.java).apply {
                action = ACTION_ENSURE_STANDBY
            }
            return PendingIntent.getForegroundService(
                appCtx,
                REQ_ENSURE_STANDBY,
                reviveIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun scheduleStandbyReviveAlarm(ctx: Context) {
            try {
                val appCtx = ctx.applicationContext
                val am = appCtx.getSystemService(AlarmManager::class.java) ?: return
                val pi = buildStandbyRevivePendingIntent(appCtx)
                val triggerAt = SystemClock.elapsedRealtime() + 1_000L
                val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
                if (canExact) {
                    try {
                        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                    } catch (_: SecurityException) {
                        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                    }
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
                Log.d(TAG, "onTaskRemoved scheduled: ACTION_ENSURE_STANDBY in 1000ms (exact=$canExact)")
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to schedule standby revive alarm: ${t.message}")
            }
        }

        private fun cancelStandbyReviveAlarm(ctx: Context) {
            try {
                val appCtx = ctx.applicationContext
                val am = appCtx.getSystemService(AlarmManager::class.java) ?: return
                am.cancel(buildStandbyRevivePendingIntent(appCtx))
            } catch (_: Throwable) {}
        }

        fun refreshNotification(ctx: Context) {
            try {
                val engine = (ctx.applicationContext as AnasApp).engine
                val muted = engine.isMicMuted.value
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_ID, buildNotification(ctx, statusTextForEngine(ctx, engine, muted), muted))
            } catch (_: Exception) {}
        }

        private fun statusTextForEngine(ctx: Context, engine: AssistantEngine, muted: Boolean): String {
            if (muted) return "মাইক্রোফোন মিউট করা হয়েছে"
            return when (engine.wakeWordState.value) {
                com.anas.ai.wakeword.WakeWordSessionState.LISTENING ->
                    if (engine.wakeWordPausedForCall.value) "কলের কারণে ওয়েক-ওয়ার্ড বিরতিতে আছে"
                    else "ওয়েক-ওয়ার্ড শুনছি (Hey Anas)…"
                com.anas.ai.wakeword.WakeWordSessionState.DETECTED,
                com.anas.ai.wakeword.WakeWordSessionState.CONNECTING -> "সংযুক্ত হচ্ছে…"
                else -> ctx.getString(R.string.notif_text)
            }
        }

        fun notifyConfirmation(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val isMuted = (ctx.applicationContext as AnasApp).engine.isMicMuted.value
            try {
                nm.notify(NOTIF_ID, buildNotification(ctx, "নিশ্চিতকরণ প্রয়োজন — অ্যাপ খুলে অনুমতি দিন", isMuted))
            } catch (_: Exception) {}
        }

        /**
         * টানা ৫ মিনিট 0.0f (ডিজিটাল সাইলেন্স) শনাক্ত হলে Dead Mic রিকভারি নোটিফিকেশন দেখায়।
         * ট্যাপ করলে ফোরগ্রাউন্ড থেকে মাইক্রোফোন re-arm হয়।
         */
        fun notifyDeadMic(ctx: Context) {
            isDeafStandby = true
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(
                        DEAD_MIC_CHANNEL,
                        "মাইক্রোফোন রিকভারি সতর্কতা",
                        NotificationManager.IMPORTANCE_HIGH
                    )
                )
                val rearmIntent = Intent(ctx, WakeRearmActivity::class.java).apply {
                    action = ACTION_REARM_MIC
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    ctx,
                    43,
                    rearmIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val notification = NotificationCompat.Builder(ctx, DEAD_MIC_CHANNEL)
                    .setSmallIcon(R.drawable.ic_orb)
                    .setContentTitle("মাইক্রোফোন পজ হয়েছে — চালু করতে ট্যাপ করুন")
                    .setContentText("টানা নীরবতা শনাক্ত হয়েছে — মাইক ও ওয়েক-ওয়ার্ড পুনরায় চালু করতে ট্যাপ করুন")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .build()
                nm.notify(DEAD_MIC_NOTIF_ID, notification)
            } catch (_: Exception) {}
        }

        fun cancelDeadMicNotification(ctx: Context) {
            try {
                ctx.getSystemService(NotificationManager::class.java).cancel(DEAD_MIC_NOTIF_ID)
            } catch (_: Exception) {}
        }

        /**
         * Android 14+ নীতিমালা অনুযায়ী বুট থেকে সরাসরি microphone FGS চালু না করে
         * ব্যবহারকারীর ট্যাপ করার জন্য একটি নোটিফিকেশন দেখায়।
         */
        fun notifyBootReady(ctx: Context) {
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                createChannel(ctx)
                val openIntent = Intent(ctx, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val pi = PendingIntent.getActivity(
                    ctx,
                    BOOT_READY_NOTIF_ID,
                    openIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val notification = NotificationCompat.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_orb)
                    .setContentTitle(ctx.getString(R.string.notif_title))
                    .setContentText("ANAS AI প্রস্তুত — ভয়েস সেশন চালু করতে ট্যাপ করুন")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(BOOT_READY_NOTIF_ID, notification)
            } catch (_: Exception) {}
        }

        private fun createChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }

        private fun buildNotification(ctx: Context, text: String, muted: Boolean = false): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                ctx, 1, Intent(ctx, VoiceService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val muteToggle = PendingIntent.getService(
                ctx, 2, Intent(ctx, VoiceService::class.java).setAction(ACTION_TOGGLE_MUTE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val muteLabel = if (muted) "আনমিউট করুন" else "মিউট করুন"
            return NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_orb)
                .setContentTitle(ctx.getString(R.string.notif_title))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(0, muteLabel, muteToggle)
                .addAction(0, ctx.getString(R.string.notif_stop), stop)
                .build()
        }
    }
}
