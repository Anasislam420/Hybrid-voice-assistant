package com.anas.ai.access

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.tasks.await

/**
 * Credential Manager + Firebase Auth দিয়ে Google সাইন-ইন, সাইন-আউট ও অ্যাকাউন্ট মোছার ম্যানেজার।
 */
class AuthManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val credentialManager: CredentialManager by lazy { CredentialManager.create(appContext) }

    val currentUser: FirebaseUser?
        get() = runCatching { auth.currentUser }.getOrNull()

    val isSignedIn: Boolean
        get() = currentUser != null

    val currentUid: String?
        get() = currentUser?.uid

    fun resolveWebClientId(): String? {
        val id = appContext.resources.getIdentifier("default_web_client_id", "string", appContext.packageName)
        if (id == 0) return null
        return runCatching { appContext.getString(id) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun signInWithGoogle(activity: Activity): Result<FirebaseUser> {
        val webClientId = resolveWebClientId()
            ?: return Result.failure(
                IllegalStateException(
                    "Google Sign-In কনফিগার করা হয়নি (default_web_client_id অনুপস্থিত)। Firebase Console-এ Google Sign-In চালু করে নতুন google-services.json যোগ করুন।"
                )
            )

        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setAutoSelectEnabled(true)
                .setServerClientId(webClientId)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val response = credentialManager.getCredential(activity, request)
            val credential = response.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.failure(IllegalStateException("Google ID টোকেন পাওয়া যায়নি।"))
            }

            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = auth.signInWithCredential(firebaseCred).await()
            val user = authResult.user
                ?: return Result.failure(IllegalStateException("Firebase Auth সাইন-ইন সম্পন্ন হয়নি।"))
            Result.success(user)
        } catch (e: GetCredentialCancellationException) {
            Result.failure(IllegalStateException("সাইন-ইন বাতিল করা হয়েছে।", e))
        } catch (e: NoCredentialException) {
            Result.failure(IllegalStateException("এই ডিভাইসে সক্রিয় Google অ্যাকাউন্ট পাওয়া যায়নি।", e))
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message ?: "Google সাইন-ইন ব্যর্থ হয়েছে।", t))
        }
    }

    suspend fun signOut() {
        try {
            auth.signOut()
        } catch (_: Throwable) {}
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Throwable) {}
    }

    suspend fun deleteCurrentAuthAccount(): Result<Unit> {
        val user = currentUser ?: return Result.success(Unit)
        return try {
            user.delete().await()
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (_: Throwable) {}
            Result.success(Unit)
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            Result.failure(e)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
