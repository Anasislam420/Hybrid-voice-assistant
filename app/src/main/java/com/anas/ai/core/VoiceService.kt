package com.anas.ai.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseWakeLock()
                val engine = (application as AnasApp).engine
                engine.disableWakeWordListening(persist = true)
                engine.stopSession()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                val engine = (application as AnasApp).engine
                val muted = engine.toggleMicMute()
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        this,
                        if (muted) "মাইক্রোফোন মিউট করা হয়েছে" else getString(R.string.notif_text),
                        muted
                    )
                )
                return START_STICKY
            }
            ACTION_REARM_MIC -> {
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DEAD_MIC_NOTIF_ID)
                (application as AnasApp).engine.rearmMic()
            }
        }

        acquireWakeLock()
        createChannel(this)
        val engine = (application as AnasApp).engine
        val isMuted = engine.isMicMuted.value
        val n = buildNotification(this, statusTextForEngine(this, engine, isMuted), isMuted)
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(
                NOTIF_ID,
                n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AnasAI:VoiceServiceWakeLock").apply {
                setReferenceCounted(false)
                acquire(10 * 60 * 60 * 1000L) // max 10 hours safety cap
            }
        } catch (_: Throwable) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {}
        wakeLock = null
    }

    companion object {
        private const val CHANNEL = "voice_session"
        private const val DEAD_MIC_CHANNEL = "dead_mic_alert"
        private const val NOTIF_ID = 42
        private const val DEAD_MIC_NOTIF_ID = 43
        private const val BOOT_READY_NOTIF_ID = 44
        private const val ACTION_STOP = "com.anas.ai.STOP"
        private const val ACTION_TOGGLE_MUTE = "com.anas.ai.TOGGLE_MUTE"
        const val ACTION_REARM_MIC = "com.anas.ai.REARM_MIC"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, VoiceService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, VoiceService::class.java))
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
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(
                        DEAD_MIC_CHANNEL,
                        "মাইক্রোফোন রিকভারি সতর্কতা",
                        NotificationManager.IMPORTANCE_HIGH
                    )
                )
                val rearmIntent = Intent(ctx, MainActivity::class.java).apply {
                    action = ACTION_REARM_MIC
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val pi = PendingIntent.getActivity(
                    ctx,
                    43,
                    rearmIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val notification = NotificationCompat.Builder(ctx, DEAD_MIC_CHANNEL)
                    .setSmallIcon(R.drawable.ic_orb)
                    .setContentTitle("মাইক্রোফোন সাড়া দিচ্ছে না")
                    .setContentText("টানা নীরবতা শনাক্ত হয়েছে — মাইক পুনরায় চালু (Re-arm) করতে ট্যাপ করুন")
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
