package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

object GoogleAuthHelper {
  private const val TAG = "VuzGoogleAuth"

  private fun safeAuth(): FirebaseAuth? =
    runCatching {
      FirebaseApp.getInstance()
      Firebase.auth
    }.getOrNull()

  private fun resolveWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    if (resId == 0) return null
    return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  fun currentUser(): FirebaseUser? = safeAuth()?.currentUser

  suspend fun attemptAutoSignIn(context: Context): FirebaseUser? {
    val auth = safeAuth() ?: return null
    auth.currentUser?.let { return it }
    val clientId = resolveWebClientId(context) ?: return null

    val credentialManager = CredentialManager.create(context)
    val googleIdOption = GetGoogleIdOption.Builder()
      .setFilterByAuthorizedAccounts(true)
      .setServerClientId(clientId)
      .setAutoSelectEnabled(true)
      .build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(googleIdOption)
      .build()

    return try {
      val cred = credentialManager.getCredential(context, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        result.user
      } else null
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.d(TAG, "Silent auto sign-in skipped: ${e.message}")
      null
    }
  }

  suspend fun signInInteractive(activityContext: Context): Result<FirebaseUser> {
    val auth = safeAuth()
      ?: return Result.failure(IllegalStateException("Firebase chưa được cấu hình trong bản APK này (thiếu google-services.json)."))
    val clientId = resolveWebClientId(activityContext)
      ?: return Result.failure(IllegalStateException("Google Sign-In chưa được cấu hình (thiếu default_web_client_id)."))
    val activity = activityContext as? Activity
      ?: return Result.failure(IllegalStateException("Cần Activity context để mở Google Sign-In."))

    val credentialManager = CredentialManager.create(activity)
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(signInOption)
      .build()

    return try {
      val cred = credentialManager.getCredential(activity, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        val authResult = auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        val user = authResult.user
          ?: return Result.failure(IllegalStateException("Không lấy được thông tin tài khoản Google."))
        Result.success(user)
      } else {
        Result.failure(IllegalArgumentException("Loại thông tin xác thực không hợp lệ."))
      }
    } catch (e: GetCredentialCancellationException) {
      Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
      Result.failure(CancelledAuthException())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Google Sign-In failed", e)
      Result.failure(e)
    }
  }

  fun signOut(context: Context, scope: CoroutineScope, onComplete: () -> Unit = {}) {
    val credentialManager = CredentialManager.create(context.applicationContext)
    scope.launch {
      withContext(NonCancellable) {
        try {
          credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
          Log.w(TAG, "Failed to clear credential state: ${e.message}")
        } finally {
          safeAuth()?.signOut()
          onComplete()
        }
      }
    }
  }
}

class CancelledAuthException : Exception("Sign-In cancelled")
