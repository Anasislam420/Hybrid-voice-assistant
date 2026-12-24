package com.anas.ai.access

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anas.ai.AnasApp
import com.anas.ai.calling.controls.CallingAgentService
import com.anas.ai.core.VoiceService
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Firebase Auth + Firestore রিয়েলটাইম অ্যাক্সেস গেট, অফলাইন ৭-দিন ক্যাশ ও WorkManager (প্রতি ৬ ঘণ্টায়) নিয়ন্ত্রক।
 * সিদ্ধান্তের ক্রম: অ্যাপ বন্ধ -> ইউজার ব্লকড -> ভার্সন পুরনো -> সাইন-ইন -> চালু।
 * ব্লকড / অ্যাপ বন্ধ / পুরনো ভার্সন হলে তাৎক্ষণিকভাবে ভয়েস, ওয়েক-ওয়ার্ড ও সব ব্যাকগ্রাউন্ড অটোমেশন বন্ধ করে।
 */
class AccessController(private val app: AnasApp) {

    val cache = AccessStateCache(app)
    val authManager = AuthManager(app)
    val userRepo = UserRepository(app)
    val analytics = AnalyticsTracker(app, cache)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _decision = MutableStateFlow<AccessDecision>(evaluateInitialState())
    val decision: StateFlow<AccessDecision> = _decision.asStateFlow()

    @Volatile private var latestConfig: AppConfig = cache.loadSnapshot().config
    @Volatile private var latestUserState: UserAccessState? = null
    @Volatile private var lastObservedUid: String? = null

    private var configListener: ListenerRegistration? = null
    private var userListener: ListenerRegistration? = null
    private var hourlyLastSeenJob: Job? = null
    private var initialized = false

    fun initialize() {
        if (initialized) return
        initialized = true

        analytics.applyPersistedSetting()
        val uid = authManager.currentUid
        analytics.setUserUid(uid)

        schedulePeriodicCheck()
        attachRealtimeListenersIfSignedIn()
        if (uid != null) {
            startHourlyLastSeenUpdater()
        }
        scope.launch {
            verifyNow(updateLastSeenOnServer = true)
        }
    }

    fun onAppOpened() {
        cache.recordObservedWallClock(System.currentTimeMillis())
        attachRealtimeListenersIfSignedIn()
        scope.launch {
            verifyNow(updateLastSeenOnServer = true)
        }
    }

    fun hasAcceptedConsent(): Boolean = cache.consentAccepted

    fun acceptConsent() {
        cache.consentAccepted = true
    }

    suspend fun completeGoogleSignIn(activity: Activity): Result<AccessDecision> {
        val signInRes = authManager.signInWithGoogle(activity)
        val user = signInRes.getOrElse { return Result.failure(it) }

        analytics.setUserUid(user.uid)
        val upsertRes = userRepo.upsertUserOnSignIn(user)
        upsertRes.onSuccess { userState ->
            latestUserState = userState
        }

        attachRealtimeListenersIfSignedIn()
        startHourlyLastSeenUpdater()
        val finalDecision = verifyNow(updateLastSeenOnServer = false)
        return Result.success(finalDecision)
    }

    suspend fun signOut() {
        detachRealtimeListeners()
        hourlyLastSeenJob?.cancel()
        hourlyLastSeenJob = null
        latestUserState = null
        analytics.setUserUid(null)
        enforceServiceShutdown()
        cache.clearUserCache()
        authManager.signOut()
        publishDecision(AccessDecision.RequireSignIn())
    }

    suspend fun deleteMyDataAndAccount(): Result<Unit> {
        val uid = authManager.currentUid
        enforceServiceShutdown()
        detachRealtimeListeners()
        hourlyLastSeenJob?.cancel()
        hourlyLastSeenJob = null

        if (!uid.isNullOrBlank()) {
            val delDoc = userRepo.deleteUserDocument(uid)
            if (delDoc.isFailure) {
                return Result.failure(delDoc.exceptionOrNull() ?: IllegalStateException("সার্ভার ডেটা মোছা যায়নি।"))
            }
        }

        val delAuth = authManager.deleteCurrentAuthAccount()
        if (delAuth.isFailure) {
            return delAuth
        }

        analytics.setUserUid(null)
        latestUserState = null
        cache.clearUserCache()
        cache.consentAccepted = false
        publishDecision(AccessDecision.RequireSignIn())
        return Result.success(Unit)
    }

    suspend fun verifyNow(updateLastSeenOnServer: Boolean = false): AccessDecision {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        cache.recordObservedWallClock(nowWall)

        val user = authManager.currentUser
        val uid = user?.uid
        val isSignedIn = user != null

        val cfgResult = userRepo.fetchAppConfig()
        val userResult = if (uid != null) userRepo.fetchUserAccessState(uid) else Result.success(null)

        if (cfgResult.isSuccess && (uid == null || userResult.isSuccess)) {
            val cfg = cfgResult.getOrDefault(AppConfig())
            latestConfig = cfg
            val serverUserState = if (uid != null) {
                val fetched = userResult.getOrNull()
                if (fetched == null) {
                    userRepo.upsertUserOnSignIn(user).getOrNull()
                        ?: UserAccessState(uid = uid, email = user.email.orEmpty(), displayName = user.displayName.orEmpty())
                } else {
                    if (updateLastSeenOnServer) {
                        userRepo.updateLastSeen(user)
                    }
                    fetched
                }
            } else null

            latestUserState = serverUserState
            if (uid != null && serverUserState != null) {
                cache.saveServerState(
                    uid = uid,
                    config = cfg,
                    userBlocked = serverUserState.blocked,
                    blockedReason = serverUserState.blockedReason,
                    nowWallMs = nowWall,
                    nowElapsedMs = nowElapsed
                )
            }

            val next = AccessPolicyEvaluator.evaluate(
                config = cfg,
                userState = serverUserState,
                isSignedIn = isSignedIn,
                currentVersionCode = userRepo.currentVersionCode(),
                fromOfflineCache = false
            )
            publishDecision(next)
            return next
        }

        // অফলাইন বা নেটওয়ার্ক ব্যর্থ হলে ৭ দিনের এনক্রিপ্টেড ক্যাশ + elapsedRealtime পরীক্ষা
        val fallback = AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = cache.loadSnapshot(),
            isSignedIn = isSignedIn,
            currentUid = uid,
            currentVersionCode = userRepo.currentVersionCode(),
            nowWallMs = nowWall,
            nowElapsedMs = nowElapsed
        )
        publishDecision(fallback)
        return fallback
    }

    private fun evaluateInitialState(): AccessDecision {
        val snap = cache.loadSnapshot()
        val user = authManager.currentUser
        if (user == null) {
            return if (!snap.config.appEnabled) {
                AccessPolicyEvaluator.evaluate(snap.config, null, false, userRepo.currentVersionCode(), true)
            } else {
                AccessDecision.RequireSignIn()
            }
        }
        return AccessPolicyEvaluator.evaluateOfflineFallback(
            snapshot = snap,
            isSignedIn = true,
            currentUid = user.uid,
            currentVersionCode = userRepo.currentVersionCode(),
            nowWallMs = System.currentTimeMillis(),
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
    }

    private fun attachRealtimeListenersIfSignedIn() {
        val uid = authManager.currentUid
        if (uid == null) {
            detachRealtimeListeners()
            return
        }
        if (lastObservedUid == uid && configListener != null && userListener != null) return

        detachRealtimeListeners()
        lastObservedUid = uid

        configListener = userRepo.observeAppConfig(
            onSnapshot = { cfg ->
                latestConfig = cfg
                persistAndEvaluateFromRealtime(uid)
            },
            onError = { err ->
                Log.w(TAG, "config/app listener error: ${err.message}")
            }
        )

        userListener = userRepo.observeUserState(
            uid = uid,
            onSnapshot = { uState ->
                if (uState != null) {
                    latestUserState = uState
                    persistAndEvaluateFromRealtime(uid)
                }
            },
            onError = { err ->
                Log.w(TAG, "users/$uid listener error: ${err.message}")
            }
        )
    }

    private fun persistAndEvaluateFromRealtime(uid: String) {
        val cfg = latestConfig
        val uState = latestUserState
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()

        if (uState != null) {
            cache.saveServerState(
                uid = uid,
                config = cfg,
                userBlocked = uState.blocked,
                blockedReason = uState.blockedReason,
                nowWallMs = nowWall,
                nowElapsedMs = nowElapsed
            )
        }

        val next = AccessPolicyEvaluator.evaluate(
            config = cfg,
            userState = uState,
            isSignedIn = authManager.isSignedIn,
            currentVersionCode = userRepo.currentVersionCode(),
            fromOfflineCache = false
        )
        publishDecision(next)
    }

    private fun detachRealtimeListeners() {
        lastObservedUid = null
        try { configListener?.remove() } catch (_: Throwable) {}
        configListener = null
        try { userListener?.remove() } catch (_: Throwable) {}
        userListener = null
    }

    private fun startHourlyLastSeenUpdater() {
        if (hourlyLastSeenJob?.isActive == true) return
        hourlyLastSeenJob = scope.launch {
            while (authManager.isSignedIn) {
                delay(ONE_HOUR_MS)
                val user = authManager.currentUser ?: break
                userRepo.updateLastSeen(user)
            }
        }
    }

    private fun schedulePeriodicCheck() {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val work = PeriodicWorkRequestBuilder<AccessCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                work
            )
        } catch (t: Throwable) {
            Log.w(TAG, "WorkManager schedule skipped: ${t.message}")
        }
    }

    private fun publishDecision(next: AccessDecision) {
        _decision.value = next
        if (next is AccessDecision.Allow) {
            try {
                app.engine.coordinator.setAccessLocked(false)
            } catch (_: Throwable) {}
        } else {
            enforceServiceShutdown()
        }
    }

    /** ব্লকড বা অ্যাপ বন্ধ হলে সব ভয়েস সার্ভিস, wake word, অটোমেশন ও ব্যাকগ্রাউন্ড সার্ভিস বন্ধ করে। */
    fun enforceServiceShutdown() {
        try {
            val eng = app.engine
            eng.disableWakeWordListening(persist = false)
            eng.stopSession()
            eng.coordinator.setAccessLocked(true)
        } catch (_: Throwable) {}
        try { VoiceService.stop(app) } catch (_: Throwable) {}
        try { CallingAgentService.stop(app) } catch (_: Throwable) {}
        try { app.messagingManager?.conversationManager?.stopConversation(null, "Access restricted") } catch (_: Throwable) {}
        try { app.proactiveManager?.stopPeriodicCheck() } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "AccessController"
        private const val WORK_NAME = "anas_access_check_6h"
        private const val ONE_HOUR_MS = 60L * 60L * 1000L
    }
}

class AccessCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val anasApp = applicationContext as? AnasApp ?: return Result.success()
        anasApp.accessController?.verifyNow(updateLastSeenOnServer = true)
        return Result.success()
    }
}
