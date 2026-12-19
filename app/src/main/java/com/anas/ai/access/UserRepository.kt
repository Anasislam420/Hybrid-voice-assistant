package com.anas.ai.access

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await

/**
 * Firestore `users/{uid}` এবং `config/app` ডকুমেন্ট পরিচালনা করে।
 * - চ্যাট, ভয়েস, স্ক্রিন, কন্টাক্ট বা কোনো ব্যক্তিগত কনটেন্ট কখনো আপলোড করে না।
 * - সাইন-ইনে ডকুমেন্ট তৈরি/আপডেট করে এবং ওপেন ও প্রতি ১ ঘণ্টায় `lastSeen` আপডেট করে।
 */
class UserRepository(private val context: Context) {

    private val appContext = context.applicationContext
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    suspend fun upsertUserOnSignIn(user: FirebaseUser): Result<UserAccessState> {
        return try {
            val docRef = db.collection(COLLECTION_USERS).document(user.uid)
            val existing = docRef.get().await()
            val deviceMeta = collectDeviceMetadata()

            if (!existing.exists()) {
                val createPayload = hashMapOf<String, Any?>(
                    "email" to user.email.orEmpty(),
                    "displayName" to user.displayName.orEmpty(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "lastSeen" to FieldValue.serverTimestamp(),
                    "appVersion" to deviceMeta.appVersion,
                    "versionCode" to deviceMeta.versionCode,
                    "deviceModel" to deviceMeta.deviceModel,
                    "androidVersion" to deviceMeta.androidVersion,
                    "blocked" to false,
                    "blockedReason" to null,
                    "blockedAt" to null
                )
                docRef.set(createPayload).await()
                Result.success(
                    UserAccessState(
                        uid = user.uid,
                        email = user.email.orEmpty(),
                        displayName = user.displayName.orEmpty(),
                        blocked = false,
                        blockedReason = ""
                    )
                )
            } else {
                val updatePayload = hashMapOf<String, Any?>(
                    "email" to user.email.orEmpty(),
                    "displayName" to user.displayName.orEmpty(),
                    "lastSeen" to FieldValue.serverTimestamp(),
                    "appVersion" to deviceMeta.appVersion,
                    "versionCode" to deviceMeta.versionCode,
                    "deviceModel" to deviceMeta.deviceModel,
                    "androidVersion" to deviceMeta.androidVersion
                )
                docRef.update(updatePayload).await()
                Result.success(parseUserSnapshot(existing, user.uid))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "upsertUserOnSignIn failed: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun updateLastSeen(user: FirebaseUser): Result<Unit> {
        return try {
            val deviceMeta = collectDeviceMetadata()
            val updatePayload = hashMapOf<String, Any?>(
                "email" to user.email.orEmpty(),
                "displayName" to user.displayName.orEmpty(),
                "lastSeen" to FieldValue.serverTimestamp(),
                "appVersion" to deviceMeta.appVersion,
                "versionCode" to deviceMeta.versionCode,
                "deviceModel" to deviceMeta.deviceModel,
                "androidVersion" to deviceMeta.androidVersion
            )
            db.collection(COLLECTION_USERS).document(user.uid).update(updatePayload).await()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "updateLastSeen failed: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun fetchUserAccessState(uid: String): Result<UserAccessState?> {
        return try {
            val snap = db.collection(COLLECTION_USERS).document(uid).get().await()
            if (!snap.exists()) Result.success(null) else Result.success(parseUserSnapshot(snap, uid))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun fetchAppConfig(): Result<AppConfig> {
        return try {
            val snap = db.collection(COLLECTION_CONFIG).document(DOC_APP).get().await()
            Result.success(parseAppConfigSnapshot(snap))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteUserDocument(uid: String): Result<Unit> {
        return try {
            db.collection(COLLECTION_USERS).document(uid).delete().await()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "deleteUserDocument failed: ${t.message}")
            Result.failure(t)
        }
    }

    fun observeAppConfig(
        onSnapshot: (AppConfig) -> Unit,
        onError: (Throwable) -> Unit
    ): ListenerRegistration {
        return db.collection(COLLECTION_CONFIG).document(DOC_APP)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    onError(err)
                    return@addSnapshotListener
                }
                if (snap != null) {
                    onSnapshot(parseAppConfigSnapshot(snap))
                }
            }
    }

    fun observeUserState(
        uid: String,
        onSnapshot: (UserAccessState?) -> Unit,
        onError: (Throwable) -> Unit
    ): ListenerRegistration {
        return db.collection(COLLECTION_USERS).document(uid)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    onError(err)
                    return@addSnapshotListener
                }
                onSnapshot(if (snap != null && snap.exists()) parseUserSnapshot(snap, uid) else null)
            }
    }

    fun currentVersionCode(): Int = collectDeviceMetadata().versionCode

    private fun parseUserSnapshot(snap: DocumentSnapshot, uid: String): UserAccessState =
        UserAccessState(
            uid = uid,
            email = snap.getString("email").orEmpty(),
            displayName = snap.getString("displayName").orEmpty(),
            blocked = snap.getBoolean("blocked") ?: false,
            blockedReason = snap.getString("blockedReason").orEmpty()
        )

    private fun parseAppConfigSnapshot(snap: DocumentSnapshot): AppConfig {
        if (!snap.exists()) return AppConfig()
        val minVerAny = snap.get("minVersionCode")
        val minVer = when (minVerAny) {
            is Number -> minVerAny.toInt()
            else -> 0
        }
        return AppConfig(
            appEnabled = snap.getBoolean("appEnabled") ?: true,
            minVersionCode = minVer,
            maintenanceMessage = snap.getString("maintenanceMessage").orEmpty(),
            updateUrl = snap.getString("updateUrl").orEmpty(),
            announcement = snap.getString("announcement").orEmpty(),
            signInRequired = snap.getBoolean("signInRequired") ?: true
        )
    }

    private data class DeviceMeta(
        val appVersion: String,
        val versionCode: Int,
        val deviceModel: String,
        val androidVersion: String
    )

    private fun collectDeviceMetadata(): DeviceMeta {
        val pkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            }
        } catch (_: Throwable) {
            null
        }
        val verName = (pkgInfo?.versionName ?: "2.0.0").take(64)
        val verCode = if (pkgInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo?.versionCode ?: 3
        }
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(128)
        val androidVer = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})".take(64)
        return DeviceMeta(verName, verCode, model, androidVer)
    }

    companion object {
        private const val TAG = "UserRepository"
        private const val COLLECTION_USERS = "users"
        private const val COLLECTION_CONFIG = "config"
        private const val DOC_APP = "app"
    }
}
