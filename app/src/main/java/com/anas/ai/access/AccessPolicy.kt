package com.anas.ai.access

import kotlin.math.max

/**
 * Firestore `config/app` ডকুমেন্টের মডেল (ডিফল্ট: সব চালু)।
 */
data class AppConfig(
    val appEnabled: Boolean = true,
    val minVersionCode: Int = 0,
    val maintenanceMessage: String = "",
    val updateUrl: String = "",
    val announcement: String = "",
    val signInRequired: Boolean = true
)

/**
 * Firestore `users/{uid}` ডকুমেন্টের অ্যাক্সেস-সম্পর্কিত অবস্থা।
 */
data class UserAccessState(
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val blocked: Boolean = false,
    val blockedReason: String = ""
)

data class CachedAccessSnapshot(
    val uid: String = "",
    val config: AppConfig = AppConfig(),
    val userBlocked: Boolean = false,
    val blockedReason: String = "",
    val cachedWallMs: Long = 0L,
    val cachedElapsedMs: Long = 0L,
    val lastObservedWallMs: Long = 0L,
    val hasServerCheck: Boolean = false
)

sealed class CacheValidity {
    data object Valid : CacheValidity()
    data object Missing : CacheValidity()
    data class Expired(val ageDays: Long) : CacheValidity()
    data object ClockTampered : CacheValidity()
}

sealed class AccessDecision {
    data class Allow(val announcement: String = "", val fromOfflineCache: Boolean = false) : AccessDecision()
    data class RequireSignIn(val reason: String = "") : AccessDecision()
    data class AppDisabled(val message: String) : AccessDecision()
    data class UserBlocked(val reason: String) : AccessDecision()
    data class UpdateRequired(
        val minVersionCode: Int,
        val updateUrl: String,
        val message: String
    ) : AccessDecision()
    data class OfflineVerificationRequired(val staleDays: Long, val clockTampered: Boolean = false) : AccessDecision()
}

/**
 * অ্যাক্সেস নিয়ন্ত্রণের বিশুদ্ধ ও টেস্টযোগ্য নীতি-মূল্যায়ক:
 * সিদ্ধান্তের ক্রম:
 * ১) অ্যাপ বন্ধ (`!appEnabled`) -> [AccessDecision.AppDisabled]
 * ২) ইউজার ব্লকড (`blocked == true`) -> [AccessDecision.UserBlocked]
 * ৩) ভার্সন পুরনো (`currentVersionCode < minVersionCode`) -> [AccessDecision.UpdateRequired]
 * ৪) সাইন-ইন আবশ্যক (`signInRequired && !isSignedIn`) -> [AccessDecision.RequireSignIn]
 * ৫) চালু -> [AccessDecision.Allow]
 */
object AccessPolicyEvaluator {

    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val CACHE_MAX_AGE_MS = 7L * DAY_MS
    const val CLOCK_ROLLBACK_TOLERANCE_MS = 2L * 60L * 1000L

    fun evaluate(
        config: AppConfig,
        userState: UserAccessState?,
        isSignedIn: Boolean,
        currentVersionCode: Int,
        fromOfflineCache: Boolean = false
    ): AccessDecision {
        if (!config.appEnabled) {
            val msg = config.maintenanceMessage.ifBlank {
                "রক্ষণাবেক্ষণের জন্য ANAS AI সাময়িকভাবে বন্ধ রাখা হয়েছে।"
            }
            return AccessDecision.AppDisabled(msg)
        }

        if (userState?.blocked == true) {
            val reason = userState.blockedReason.ifBlank {
                "অ্যাডমিনিস্ট্রেটর কর্তৃক আপনার অ্যাকাউন্টটির অ্যাক্সেস স্থগিত করা হয়েছে।"
            }
            return AccessDecision.UserBlocked(reason)
        }

        if (config.minVersionCode > 0 && currentVersionCode < config.minVersionCode) {
            val msg = config.maintenanceMessage.ifBlank {
                "আপনার অ্যাপ সংস্করণটি পুরনো। চালু রাখতে সর্বশেষ সংস্করণে আপডেট করুন।"
            }
            return AccessDecision.UpdateRequired(
                minVersionCode = config.minVersionCode,
                updateUrl = config.updateUrl,
                message = msg
            )
        }

        if (config.signInRequired && !isSignedIn) {
            return AccessDecision.RequireSignIn()
        }

        return AccessDecision.Allow(
            announcement = config.announcement,
            fromOfflineCache = fromOfflineCache
        )
    }

    fun checkOfflineCacheValidity(
        snapshot: CachedAccessSnapshot,
        currentUid: String?,
        nowWallMs: Long,
        nowElapsedMs: Long
    ): CacheValidity {
        if (!snapshot.hasServerCheck || snapshot.cachedWallMs <= 0L) {
            return CacheValidity.Missing
        }
        if (!currentUid.isNullOrBlank() && snapshot.uid.isNotBlank() && snapshot.uid != currentUid) {
            return CacheValidity.Missing
        }

        // ঘড়ি পিছিয়ে ফাঁকি রোধ: বর্তমান সময় ক্যাশ বা সর্বশেষ পর্যবেক্ষিত সময়ের চেয়ে ২ মিনিটের বেশি কম হলে বাতিল
        if (nowWallMs + CLOCK_ROLLBACK_TOLERANCE_MS < snapshot.cachedWallMs ||
            (snapshot.lastObservedWallMs > 0L && nowWallMs + CLOCK_ROLLBACK_TOLERANCE_MS < snapshot.lastObservedWallMs)
        ) {
            return CacheValidity.ClockTampered
        }

        val wallAgeMs = max(0L, nowWallMs - snapshot.cachedWallMs)
        val monotonicDeltaMs = if (snapshot.cachedElapsedMs >= 0L && nowElapsedMs >= snapshot.cachedElapsedMs) {
            nowElapsedMs - snapshot.cachedElapsedMs
        } else {
            0L
        }
        val effectiveAgeMs = max(wallAgeMs, monotonicDeltaMs)

        if (effectiveAgeMs > CACHE_MAX_AGE_MS) {
            val days = max(7L, effectiveAgeMs / DAY_MS)
            return CacheValidity.Expired(days)
        }

        return CacheValidity.Valid
    }

    fun evaluateOfflineFallback(
        snapshot: CachedAccessSnapshot,
        isSignedIn: Boolean,
        currentUid: String?,
        currentVersionCode: Int,
        nowWallMs: Long,
        nowElapsedMs: Long
    ): AccessDecision {
        if (!isSignedIn) {
            return AccessDecision.RequireSignIn("সাইন-ইন যাচাইয়ের জন্য ইন্টারনেট প্রয়োজন।")
        }
        return when (val validity = checkOfflineCacheValidity(snapshot, currentUid, nowWallMs, nowElapsedMs)) {
            CacheValidity.Valid -> {
                evaluate(
                    config = snapshot.config,
                    userState = UserAccessState(
                        uid = snapshot.uid,
                        blocked = snapshot.userBlocked,
                        blockedReason = snapshot.blockedReason
                    ),
                    isSignedIn = true,
                    currentVersionCode = currentVersionCode,
                    fromOfflineCache = true
                )
            }
            CacheValidity.ClockTampered -> AccessDecision.OfflineVerificationRequired(staleDays = 7L, clockTampered = true)
            is CacheValidity.Expired -> AccessDecision.OfflineVerificationRequired(staleDays = validity.ageDays)
            CacheValidity.Missing -> AccessDecision.OfflineVerificationRequired(staleDays = 0L)
        }
    }
}
